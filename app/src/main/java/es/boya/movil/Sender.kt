package es.boya.movil

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Estado visible en la pantalla principal. */
object Status {
    var lastOk by mutableStateOf(0L)
    var error by mutableStateOf("")
}

/** Envía avisos cifrados a Boya. Un solo hilo; si el PC no responde reintenta unos minutos. */
object Sender {
    private const val OK = 0
    private const val REJECTED = 1
    private const val NETWORK = 2
    private const val MAX_QUEUE = 20
    private const val MAX_AGE_MS = 4 * 60 * 1000L

    private class Item(val json: JSONObject, val born: Long, var attempts: Int = 0)

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Item>()          // solo se toca desde el hilo de `exec`
    private val retryPending = AtomicBoolean(false)

    fun enqueue(ctx: Context, type: String, app: String = "", pkg: String = "", title: String = "", text: String = "") {
        val appCtx = ctx.applicationContext
        val json = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("type", type)
            .put("app", app).put("pkg", pkg).put("title", title).put("text", text)
        exec.execute {
            queue.addLast(Item(json, System.currentTimeMillis()))
            while (queue.size > MAX_QUEUE) queue.removeFirst()
            drain(appCtx)
        }
    }

    private fun drain(ctx: Context) {
        val store = Store(ctx)
        while (queue.isNotEmpty()) {
            val item = queue.first()
            if (System.currentTimeMillis() - item.born > MAX_AGE_MS || !store.linked) { queue.removeFirst(); continue }
            val r = attempt(store.key, store.hostList, store.port, store.lastHost, item)
            if (r.first == NETWORK) { scheduleRetry(ctx); return }
            if (r.first == OK) {
                store.lastHost = r.second
                if (r.third.isNotEmpty()) store.pcName = r.third
            }
            queue.removeFirst()
        }
    }

    private fun scheduleRetry(ctx: Context) {
        if (!retryPending.compareAndSet(false, true)) return
        main.postDelayed({ retryPending.set(false); exec.execute { drain(ctx) } }, 15_000)
    }

    /** Resultado: (código, host que respondió, nombre del PC). */
    private fun attempt(keyStr: String, hosts: List<String>, port: Int, lastHost: String, item: Item): Triple<Int, String, String> {
        val key = try { Crypto.keyBytes(keyStr) } catch (e: Exception) { Status.error = "La clave guardada no es válida. Vuelve a vincular."; return Triple(REJECTED, "", "") }
        val ordered = if (lastHost in hosts) listOf(lastHost) + hosts.filter { it != lastHost } else hosts
        item.attempts++
        for (h in ordered) {
            var c: HttpURLConnection? = null
            try {
                item.json.put("v", 1).put("t", System.currentTimeMillis())
                val body = Crypto.seal(key, item.json.toString(), Crypto.AAD_REQ).toByteArray(Charsets.US_ASCII)
                c = URL("http://$h:$port/boya/v1").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = 2500
                c.readTimeout = 5000
                c.setRequestProperty("Content-Type", "text/plain")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
                when (val code = c.responseCode) {
                    200 -> {
                        val resp = c.inputStream.bufferedReader().use { it.readText() }
                        val name = try { JSONObject(Crypto.open(key, resp, Crypto.AAD_RES)).optString("name", "") } catch (e: Exception) { "" }
                        Status.lastOk = System.currentTimeMillis()
                        Status.error = ""
                        return Triple(OK, h, name)
                    }
                    401 -> { Status.error = "El PC no reconoce la clave. Vuelve a vincular."; return Triple(REJECTED, h, "") }
                    400 -> {
                        // Si ya se había intentado, lo más probable es que el aviso llegara y se perdiera la respuesta.
                        if (item.attempts == 1) Status.error = "El PC rechazó el aviso: revisa que la hora del móvil y la del PC coincidan."
                        return Triple(REJECTED, h, "")
                    }
                    else -> { /* 429, 5xx…: se reintenta */ if (code == 429) return Triple(NETWORK, h, "") }
                }
            } catch (e: Exception) {
                // siguiente dirección
            } finally {
                c?.disconnect()
            }
        }
        Status.error = "No encuentro el PC en la red. ¿Está Boya abierto y los dos en el mismo Wi-Fi?"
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
