package es.boya.movil

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Estado visible en la pantalla principal. */
object Status {
    var lastOk by mutableStateOf(0L)
    var error by mutableStateOf("")
    var ringing by mutableStateOf(false)
}

/** Envía avisos cifrados a Boya. Un solo hilo; si el PC no responde reintenta unos minutos. */
object Sender {
    private const val OK = 0
    private const val REJECTED = 1
    private const val NETWORK = 2
    private const val MAX_QUEUE = 20
    private const val MAX_AGE_MS = 4 * 60 * 1000L

    private class Item(val json: JSONObject, val born: Long, var attempts: Int = 0, val pending: MutableSet<String> = HashSet())

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Item>()          // solo se toca desde el hilo de `exec`
    private val retryPending = AtomicBoolean(false)

    fun enqueue(
        ctx: Context, type: String, app: String = "", pkg: String = "", title: String = "", text: String = "",
        nid: String = "", reply: Boolean = false, ico: String = ""
    ) {
        val appCtx = ctx.applicationContext
        val json = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("type", type)
            .put("app", app).put("pkg", pkg).put("title", title).put("text", text)
        if (nid.isNotEmpty()) json.put("nid", nid).put("reply", reply)
        if (ico.isNotEmpty()) json.put("ico", ico)
        Device.fill(appCtx, json)
        // Con varios PC: los avisos van a todos los que tienen el envío activado; lo que compartes desde otra app, solo al PC activo.
        val store = Store(appCtx)
        val all = store.pcs.filter { it.valid }
        val targets = if (type == "share") listOfNotNull(all.firstOrNull { it.id == store.activeId } ?: all.firstOrNull()) else all.filter { it.notify }
        if (targets.isEmpty()) return
        exec.execute {
            queue.addLast(Item(json, System.currentTimeMillis(), 0, targets.map { it.id }.toMutableSet()))
            while (queue.size > MAX_QUEUE) queue.removeFirst()
            drain(appCtx)
        }
    }

    private fun drain(ctx: Context) {
        val store = Store(ctx)
        val offline = HashSet<String>()          // PC que no han respondido en esta pasada: no se insiste con cada aviso
        val done = ArrayList<Item>()
        var retry = false
        val active = store.activeId
        for (item in queue.toList()) {
            if (System.currentTimeMillis() - item.born > MAX_AGE_MS) { done.add(item); continue }
            val pcs = store.pcs
            for (id in item.pending.toList()) {
                val pc = pcs.firstOrNull { it.id == id && it.valid }
                if (pc == null) { item.pending.remove(id); continue }
                if (id in offline) { retry = true; continue }
                val report = id == active || pcs.size == 1
                val r = attempt(pc.key, pc.hostList, pc.port, pc.lastHost, item, report)
                if (r.first == NETWORK) { offline.add(id); retry = true; continue }
                if (r.first == OK) store.updatePc(id, r.second, r.third)
                item.pending.remove(id)
            }
            if (item.pending.isEmpty()) done.add(item)
        }
        queue.removeAll(done.toSet())
        if (retry && queue.isNotEmpty()) scheduleRetry(ctx)
    }

    private fun scheduleRetry(ctx: Context) {
        if (!retryPending.compareAndSet(false, true)) return
        main.postDelayed({ retryPending.set(false); exec.execute { drain(ctx) } }, 15_000)
    }

    /** Resultado: (código, host que respondió, nombre del PC). */
    private fun attempt(keyStr: String, hosts: List<String>, port: Int, lastHost: String, item: Item, report: Boolean = true): Triple<Int, String, String> {
        val key = try { Crypto.keyBytes(keyStr) } catch (e: Exception) { if (report) Status.error = "La clave guardada no es válida. Vuelve a vincular."; return Triple(REJECTED, "", "") }
        item.attempts++
        val r = Net.post(key, hosts, port, lastHost, item.json, 5000)
        when (r.code) {
            200 -> {
                val name = r.json?.optString("name", "") ?: ""
                if (report) { Status.lastOk = System.currentTimeMillis(); Status.error = "" }
                return Triple(OK, r.host, name)
            }
            401 -> { if (report) Status.error = "El PC no reconoce la clave. Vuelve a vincular."; return Triple(REJECTED, r.host, "") }
            400 -> {
                // Si ya se había intentado, lo más probable es que el aviso llegara y se perdiera la respuesta.
                if (item.attempts == 1 && report) Status.error = "El PC rechazó el aviso: revisa que la hora del móvil y la del PC coincidan."
                return Triple(REJECTED, r.host, "")
            }
            429 -> return Triple(NETWORK, r.host, "")
        }
        if (report) Status.error = "No encuentro el PC en la red. ¿Está Boya abierto y los dos en el mismo Wi-Fi?"
        return Triple(NETWORK, "", "")
    }

    /** Comprobación directa (sin cola) con unos datos de vinculación: done(null, host) si va bien, o done(motivo, ""). */
    fun pingAsync(data: Pairing.Data, done: (String?, String) -> Unit) {
        exec.execute {
            val item = Item(JSONObject().put("id", UUID.randomUUID().toString()).put("type", "ping"), System.currentTimeMillis())
            val r = attempt(data.key, data.hosts, data.port, "", item)
            val err = if (r.first == OK) null else Status.error.ifEmpty { "No se pudo conectar con el PC." }
            main.post { done(err, r.second) }
        }
    }
}
