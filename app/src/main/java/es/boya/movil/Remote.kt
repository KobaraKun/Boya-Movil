package es.boya.movil

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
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

/** Lo que el PC cuenta de su estado: música, volumen y brillo (vol y bright valen -1 si no se conocen). */
data class AState(val has: Boolean, val playing: Boolean, val title: String, val artist: String, val vol: Double, val mute: Boolean, val bright: Double)

/** Control remoto: lee y cambia los ajustes de Boya en el PC por el enlace cifrado (mensajes cfg-get / cfg-set). */
object Remote {
    var groups by mutableStateOf<List<RGroup>>(emptyList())
    val values = mutableStateMapOf<String, Any>()
    var loading by mutableStateOf(false)
    var error by mutableStateOf("")
    var disabled by mutableStateOf(false)

    var actState by mutableStateOf<AState?>(null)
    var actTabs by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var actApps by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var actOuts by mutableStateOf<List<Output>>(emptyList())   // salidas de sonido del PC (Boya 0.45)
    var actOut by mutableStateOf("")
    var actDisabled by mutableStateOf(false)
    var actPower by mutableStateOf(false)
    var actShutAt by mutableStateOf(0L)
    var actError by mutableStateOf("")
    var actArt by mutableStateOf<Bitmap?>(null)   // portada de lo que suena
    private var actArtKey = ""
    private val play = Held(2500)   // reproducir o pausar recién pulsado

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
        else -> "No encuentro el PC en la red. ¿Está Boya abierta y los dos en la misma red?"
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

    fun request(app: Context, json: JSONObject): Net.Result? {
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

    /** Prepara la conexión continua de vídeo con el PC activo: (flujo, dirección, puerto, petición cifrada). */
    class StreamReq(val stream: ScreenStream, val host: String, val port: Int, val sealed: String)

    fun streamReq(app: Context, sid: String): StreamReq? {
        val store = Store(app)
        if (!store.linked || store.lastHost.isEmpty()) return null
        val key = try { Crypto.keyBytes(store.key) } catch (e: Exception) { return null }
        val j = JSONObject().put("type", "scr-stream").put("sid", sid).put("id", UUID.randomUUID().toString()).put("v", 1).put("t", System.currentTimeMillis())
        return StreamReq(ScreenStream(key, sid), store.lastHost, store.port, Crypto.seal(key, j.toString(), Crypto.AAD_REQ))
    }

    /** Lo mismo para enseñar la pantalla del móvil en el PC. */
    class UpReq(val up: ScreenUp, val host: String, val port: Int, val sealed: String)

    fun upReq(app: Context, sid: String): UpReq? {
        val store = Store(app)
        if (!store.linked) return null
        val key = try { Crypto.keyBytes(store.key) } catch (e: Exception) { return null }
        // un «ping» normal encuentra al PC aunque haya cambiado de dirección
        request(app, JSONObject().put("type", "ping"))
        val host = store.lastHost
        if (host.isEmpty()) throw java.io.IOException("PC no encontrado")
        val j = JSONObject().put("type", "scr-up").put("sid", sid).put("name", Device.name(app)).put("id", UUID.randomUUID().toString()).put("v", 1).put("t", System.currentTimeMillis())
        return UpReq(ScreenUp(key, sid), host, store.port, Crypto.seal(key, j.toString(), Crypto.AAD_REQ))
    }

    /** Conexión para controlar el PC: solo sirve si en el PC se ha aceptado «Ver y controlar» para esta sesión. */
    fun ctlReq(app: Context, sid: String): UpReq? {
        val store = Store(app)
        if (!store.linked || store.lastHost.isEmpty()) return null
        val key = try { Crypto.keyBytes(store.key) } catch (e: Exception) { return null }
        val j = JSONObject().put("type", "scr-ctl").put("sid", sid).put("name", Device.name(app)).put("id", UUID.randomUUID().toString()).put("v", 1).put("t", System.currentTimeMillis())
        return UpReq(ScreenUp(key, sid, 'c', 'e'), store.lastHost, store.port, Crypto.seal(key, j.toString(), Crypto.AAD_REQ))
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
    /** Copia de los ajustes de Boya (solo los que el PC deja cambiar desde el móvil: nunca claves ni atajos). */
    fun exportJson(): String {
        val o = JSONObject()
        for ((k, v) in values) {
            when (v) {
                is List<*> -> o.put(k, JSONArray(v.map { it.toString() }))
                else -> o.put(k, v)
            }
        }
        return JSONObject().put("app", "boya-movil-ajustes").put("version", 1).put("settings", o).toString(2)
    }

    /** Restaura una copia: solo toca ajustes que el PC ha listado, y el PC vuelve a validar cada valor. Devuelve cuántos aplicó. */
    fun importJson(ctx: Context, text: String): Int {
        if (text.length > 256 * 1024) return -1
        val root = try { JSONObject(text) } catch (e: Exception) { return -1 }
        if (root.optString("app") != "boya-movil-ajustes") return -1
        val st = root.optJSONObject("settings") ?: return -1
        var n = 0
        val it = st.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (!values.containsKey(k)) continue
            val v = st.opt(k)
            val nv: Any? = when (v) {
                is Boolean -> v
                is Int -> v.toDouble()
                is Long -> v.toDouble()
                is Double -> v
                is String -> v
                is JSONArray -> (0 until v.length()).map { v.optString(it) }
                else -> null
            }
            if (nv != null) { set(ctx, k, nv); n++ }
        }
        return n
    }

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

    // ---------- acciones: música, volumen, brillo, isla, pestañas y apps fijadas ----------
    private val actQueue = ArrayList<Pair<String, Any?>>()   // solo hilo principal
    private var actScheduled = false

    private fun pairs(a: JSONArray?): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        if (a == null) return out
        for (i in 0 until minOf(a.length(), 40)) {
            val p = a.optJSONArray(i) ?: continue
            val id = p.optString(1)
            if (id.isNotEmpty()) out.add(Pair(p.optString(0), id))
        }
        return out
    }

    private fun handleAct(r: Net.Result?) {
        if (r == null) { actError = "Primero vincula el PC."; return }
        val j = r.json
        if (r.code != 200 || j == null) { actError = explain(r.code); return }
        actError = ""
        actDisabled = j.optBoolean("disabled", false)
        if (actDisabled) return
        if (actQueue.isNotEmpty()) return   // hay órdenes en camino: no se pisa lo que el usuario acaba de tocar
        val st = j.optJSONObject("state")
        if (st != null) {
            actState = AState(
                st.optBoolean("has", false), play.pick(st.optBoolean("playing", false), SystemClock.elapsedRealtime()), st.optString("title", ""), st.optString("artist", ""),
                st.optDouble("vol", -1.0), st.optBoolean("mute", false), st.optDouble("bright", -1.0)
            )
        }
        val pw = j.optJSONObject("power")
        actPower = pw != null
        actShutAt = pw?.optLong("shutAt", 0L) ?: 0L
        actTabs = pairs(j.optJSONArray("tabs"))
        actApps = pairs(j.optJSONArray("apps"))
        actOuts = pairs(j.optJSONArray("outs")).map { Output.of(it.second, it.first) }
        actOut = j.optString("out", "")
    }

    /** Para el widget (hilo en segundo plano): manda una acción si hace falta y devuelve el estado del PC, o null si no se pudo. */
    fun widgetSync(app: Context, action: String?, sys: Boolean = false, live: Boolean = false): JSONObject? {
        if (action != null) request(app, JSONObject().put("type", "act").put("act", action))
        val r = request(app, JSONObject().put("type", "act-get").also { if (sys) it.put("sys", true); if (live) it.put("live", true) }) ?: return null
        val j = r.json
        if (r.code != 200 || j == null || j.optBoolean("disabled", false)) return null
        return j.optJSONObject("state")
    }

    /** Para los widgets de inicio (hilo en segundo plano): acción si la hay y respuesta entera del PC, o null si no contesta. `art`: portada que ya tiene el móvil. */
    fun widgetData(app: Context, action: String?, sys: Boolean, art: String?): JSONObject? {
        if (action != null) {
            request(app, JSONObject().put("type", "act").put("act", action))
            Thread.sleep(if (action == "playpause") 700L else 1500L)   // lo que tarda Windows en decir qué suena ahora
        }
        val q = JSONObject().put("type", "act-get")
        if (sys) q.put("sys", true)
        if (art != null) q.put("art", art)
        val r = request(app, q) ?: return null
        return if (r.code == 200) r.json else null
    }

    /** Sube o baja el volumen del PC desde un widget. Se pregunta antes cuánto hay: lo que sabe el widget puede ser de hace rato. */
    fun widgetVolume(app: Context, step: Double) {
        val now = widgetData(app, null, false, null)?.optJSONObject("state")?.optDouble("vol", -1.0) ?: -1.0
        if (now >= 0) request(app, JSONObject().put("type", "act").put("act", "vol").put("arg", Math.round((now + step).coerceIn(0.0, 1.0) * 100) / 100.0))
    }

    /** Pide el estado actual del PC. */
    fun refreshAct(ctx: Context) {
        val app = ctx.applicationContext
        val have = actArtKey
        exec.execute {
            val r = request(app, JSONObject().put("type", "act-get").put("art", have))
            val st = r?.json?.optJSONObject("state")
            val key = if (st != null && st.has("artKey")) st.optString("artKey") else null   // null: no se sabe
            val data = r?.json?.optString("art") ?: ""
            val pic = if (key.isNullOrEmpty() || key == have || data.length !in 1..300_000) null else try { Widgets.decode(Base64.decode(data, Base64.DEFAULT)) } catch (e: Exception) { null }
            main.post {
                if (key != null && key != actArtKey) { actArt = pic; actArtKey = if (pic != null) key else "" }
                handleAct(r)
            }
        }
    }

    /** Manda una acción al PC. vol/bright se agrupan (barras); lo demás sale enseguida. */
    fun act(ctx: Context, name: String, arg: Any? = null) {
        val app = ctx.applicationContext
        val s = actState
        if (s != null) {
            actState = when (name) {
                "vol" -> { val v = (arg as Number).toDouble(); s.copy(vol = v, mute = if (v > 0) false else s.mute) }
                "mute" -> s.copy(mute = arg == true)
                "bright" -> s.copy(bright = (arg as Number).toDouble())
                "playpause" -> { play.set(!s.playing, SystemClock.elapsedRealtime()); s.copy(playing = !s.playing) }
                else -> s
            }
        }
        if (name == "output") actOut = arg as String
        // la canción y el estado de verdad, en cuanto Windows los tenga (sin esperar al repaso de cada 4 s)
        if (name == "playpause" || name == "next" || name == "prev" || name == "output") for (ms in longArrayOf(1200, 2700)) main.postDelayed({ refreshAct(app) }, ms)
        val slider = name == "vol" || name == "bright"
        if (slider) actQueue.removeAll { it.first == name }
        actQueue.add(Pair(name, arg))
        if (actScheduled) return
        actScheduled = true
        main.postDelayed({
            actScheduled = false
            val batch = ArrayList(actQueue)
            actQueue.clear()
            exec.execute {
                var last: Net.Result? = null
                for ((n, a) in batch) {
                    val j = JSONObject().put("type", "act").put("act", n)
                    if (a != null) j.put("arg", a)
                    last = request(app, j)
                }
                val r = last
                main.post { handleAct(r) }
            }
        }, if (slider) 150L else 0L)
    }
}
