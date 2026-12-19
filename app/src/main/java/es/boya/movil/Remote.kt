package es.boya.movil

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** Un ajuste de Boya tal y como lo describe el PC (tipo, texto y opciones). La pantalla se genera a partir de esto. */
class RItem(
    val key: String, val type: String, val label: String, val options: List<Pair<String, Any>>,
    val min: Double, val max: Double, val step: Double, val factor: Double, val unit: String, val inverted: Boolean
)

class RGroup(val id: String, val title: String, val items: List<RItem>)

/** Control remoto: lee y cambia los ajustes de Boya en el PC por el enlace cifrado (mensajes cfg-get / cfg-set). */
object Remote {
    var groups by mutableStateOf<List<RGroup>>(emptyList())
    val values = mutableStateMapOf<String, Any>()
    var loading by mutableStateOf(false)
    var error by mutableStateOf("")
    var disabled by mutableStateOf(false)

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val pending = LinkedHashMap<String, Any>()   // cambios por enviar; se agrupan unos 250 ms (solo hilo principal)
    private var flushScheduled = false

    private fun norm(v: Any?): Any? = when (v) {
        is Boolean -> v
        is Number -> v.toDouble()
        is String -> v
        is JSONArray -> (0 until v.length()).map { v.optString(it) }
        else -> null
    }

    private fun parseSchema(arr: JSONArray): List<RGroup> {
        val out = ArrayList<RGroup>()
        for (i in 0 until minOf(arr.length(), 30)) {
            val g = arr.optJSONObject(i) ?: continue
            val its = g.optJSONArray("items") ?: continue
            val items = ArrayList<RItem>()
            for (j in 0 until minOf(its.length(), 60)) {
                val o = its.optJSONObject(j) ?: continue
                val key = o.optString("k")
                val t = o.optString("t")
                if (key.isEmpty() || (t != "bool" && t != "seg" && t != "num" && t != "multi" && t != "list")) continue
                val opts = ArrayList<Pair<String, Any>>()
                val oa = o.optJSONArray("o")
                if (oa != null) for (m in 0 until minOf(oa.length(), 20)) {
                    val p = oa.optJSONArray(m) ?: continue
                    val v = norm(p.opt(1)) ?: continue
                    opts.add(Pair(p.optString(0), v))
                }
                items.add(
                    RItem(
                        key, t, o.optString("l", key), opts, o.optDouble("min", 0.0), o.optDouble("max", 100.0),
                        o.optDouble("step", 1.0), o.optDouble("f", 1.0), o.optString("u", ""), o.optBoolean("inv", false)
                    )
                )
            }
            if (items.isNotEmpty()) out.add(RGroup(g.optString("id"), g.optString("t", "Ajustes"), items))
        }
        return out
    }

    private fun applyValues(vals: JSONObject?) {
        if (vals == null) return
        val iter = vals.keys()
        while (iter.hasNext()) {
            val k = iter.next()
            if (pending.containsKey(k)) continue   // el usuario está tocando este ajuste: no se pisa
            val v = norm(vals.opt(k))
            if (v == null) values.remove(k) else values[k] = v
        }
    }

    private fun explain(code: Int): String = when (code) {
        400 -> "Este Boya no admite el control remoto. Actualiza Boya en el PC (0.15 o superior)."
        401 -> "El PC no reconoce la clave. Vuelve a vincular."
        429 -> "El PC está ocupado. Inténtalo de nuevo en un momento."
        else -> "No encuentro el PC en la red. ¿Está Boya abierto y los dos en la misma red?"
    }

    /** Pide el esquema y los valores actuales. */
    fun load(ctx: Context) {
        val app = ctx.applicationContext
        loading = true
        exec.execute {
            val r = request(app, JSONObject().put("type", "cfg-get"))
            main.post {
                loading = false
                handle(r, true)
            }
        }
    }

    private fun request(app: Context, json: JSONObject): Net.Result? {
        val store = Store(app)
        if (!store.linked) return null
        val key = try { Crypto.keyBytes(store.key) } catch (e: Exception) { return null }
        json.put("id", UUID.randomUUID().toString())
        Device.fill(app, json)
        val r = Net.post(key, store.hostList, store.port, store.lastHost, json, 6000)
        if (r.code == 200) {
            store.lastHost = r.host
            Status.lastOk = System.currentTimeMillis()
        }
        return r
    }

    private fun handle(r: Net.Result?, full: Boolean) {
        if (r == null) { error = "Primero vincula el PC."; return }
        val j = r.json
        if (r.code != 200 || j == null) { error = explain(r.code); return }
        error = ""
        disabled = j.optBoolean("disabled", false)
        if (disabled) return
        val sch = j.optJSONArray("schema")
        if (full && sch != null) groups = parseSchema(sch)
        applyValues(j.optJSONObject("values"))
        val e = j.optString("error", "")
        if (e.isNotEmpty()) error = e
    }

    /** Cambia un ajuste: se ve al instante en el móvil y se manda al PC (agrupando cambios seguidos, como al mover una barra). */
    fun set(ctx: Context, key: String, value: Any) {
        val app = ctx.applicationContext
        values[key] = value
        pending[key] = value
        if (flushScheduled) return
        flushScheduled = true
        main.postDelayed({
            flushScheduled = false
            val batch = LinkedHashMap(pending)
            pending.clear()
            val patch = JSONObject()
            for ((k, v) in batch) {
                when (v) {
                    is List<*> -> patch.put(k, JSONArray(v.map { it.toString() }))
                    else -> patch.put(k, v)
                }
            }
            exec.execute {
                val r = request(app, JSONObject().put("type", "cfg-set").put("patch", patch))
                main.post { handle(r, false) }
            }
        }, 250)
    }
}
