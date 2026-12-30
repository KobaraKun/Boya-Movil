package es.boya.movil

import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.util.Base64
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.Executors

/** Ver la pantalla del PC: el PC captura y codifica (H.264), el móvil pide los fotogramas por el enlace cifrado y los decodifica en una SurfaceView. Solo ver. */
class ScreenViewActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var panel: ComposeView
    private lateinit var note: TextView               // «Acepta en el PC», al volver a pedir el control sin salir
    private lateinit var overlay: ControlOverlay
    private var status by mutableStateOf("")
    private var screens by mutableStateOf<List<Pair<Int, String>>>(emptyList())
    private var canCtl by mutableStateOf(false)
    private var asked by mutableStateOf(false)
    private var wantCtl by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var leaving by mutableStateOf(false)      // «Cancelar» pulsado: se está avisando al PC
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> if (r.resultCode == RESULT_OK) granted() else tell("Sin confirmar que eres tú no se puede controlar.") }

    @Volatile private var running = false
    @Volatile private var holder: SurfaceHolder? = null
    @Volatile private var stream: ScreenStream? = null
    private var worker: Thread? = null
    @Volatile private var playing = false
    private var q by mutableStateOf("mid")
    private var mon by mutableStateOf(0)
    private var fps by mutableStateOf(30)
    private var ext by mutableStateOf(false)         // «Ampliar»: el móvil es otra pantalla del PC
    private var extLeft by mutableStateOf(false)
    private var extSize by mutableStateOf("normal")
    private var extPc by mutableStateOf("")          // lo que dice el PC (Extend); vacío mientras no contesta
    private var asking = false
    private val noPc = "No se puede hablar con el PC. ¿Está Boya abierta en el mismo Wi-Fi?"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val sp = getSharedPreferences("boya_scr", MODE_PRIVATE)
        q = sp.getString("q", "mid") ?: "mid"
        if (q !in listOf("low", "mid", "high")) q = "mid"
        mon = sp.getInt("mon", 0)
        fps = sp.getInt("fps", 30).coerceIn(10, 120)
        wantCtl = sp.getBoolean("ctl", false)
        ext = sp.getBoolean("ext", false)
        extLeft = sp.getBoolean("extLeft", false)
        extSize = sp.getString("extSize", "normal") ?: "normal"
        if (extSize !in Extend.sizes) extSize = "normal"

        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        root.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        panel = ComposeView(this)
        panel.filterTouchesWhenObscured = true   // que otra app no pueda engañarte poniéndose encima
        panel.setContent { Panel() }
        root.addView(panel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val d = resources.displayMetrics.density
        note = TextView(this)
        note.text = "Acepta en el PC para controlarlo"
        note.textSize = 14f
        note.setTextColor(Color.WHITE)
        note.background = GradientDrawable().also { it.setColor(Color.parseColor("#F2181821")); it.cornerRadius = 22 * d }
        note.setPadding((20 * d).toInt(), (12 * d).toInt(), (20 * d).toInt(), (12 * d).toInt())
        note.visibility = View.GONE
        val np = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        np.gravity = Gravity.CENTER
        root.addView(note, np)
        overlay = ControlOverlay(this, root, surface, { if (running) overlay.watch(ext, canCtl) }, { confirmUser() }, { stopAll(); finish() })
        // la ventana llega también a la franja de la cámara (root no: sigue apartado), para poder poner ahí el punto de estado
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, i ->
            overlay.keyboard(i.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            // lo normal es que Android ya aparte la imagen de la cámara y aquí llegue 0; si no, se aparta ahora
            val c = i.getInsets(WindowInsetsCompat.Type.displayCutout())
            val lp = root.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null && (lp.leftMargin != c.left || lp.rightMargin != c.right)) { lp.leftMargin = c.left; lp.rightMargin = c.right; root.layoutParams = lp }
            root.post { if (overlay.visible) overlay.place() }
            i
        }
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)   // la pantalla del PC no se queda en «apps recientes»
    }

    @Composable
    private fun Panel() {
        val list = rememberLazyListState()
        // el aviso sale debajo de todo: que se vea sin tener que bajar a buscarlo
        LaunchedEffect(status) { if (status.isNotEmpty()) list.animateScrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) }
        // si falta instalarla en el PC, se vuelve a mirar mientras se está aquí: al acabar allí el botón se enciende solo
        LaunchedEffect(ext, extPc) { while (ext && (extPc == Extend.NONE || extPc == Extend.OFF)) { delay(4000); if (!busy && shown) loadScreens() } }
        BoyaPage("Ver el PC", "El PC te pedirá permiso cada vez", { finish() }, list) {
            item(key = "v:mode") {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) { Seg(listOf("Duplicar", "Ampliar"), if (ext) 1 else 0, !busy) { i -> ext = i == 1; status = ""; save { putBoolean("ext", ext) } } }
            }
            item(key = "v:pic") { DuoPicture(ext, extLeft) }
            val need = if (ext) Extend.missing(extPc) else null
            if (need != null) item(key = "v:need") { NeedCard(need.first, need.second) }
            else if (ext) item(key = "v:ext") {
                Group("Segunda pantalla") {
                    Field("Tu móvil está a la…") { Seg(listOf("Izquierda", "Derecha"), if (extLeft) 0 else 1, !busy) { i -> extLeft = i == 0; save { putBoolean("extLeft", extLeft) } } }
                    Field("Tamaño de la letra") { Seg(listOf("Pequeña", "Normal", "Grande"), Extend.sizes.indexOf(extSize), !busy) { i -> extSize = Extend.sizes[i]; save { putString("extSize", extSize) } } }
                }
            }
            item(key = "v:img") {
                Group("Imagen") {
                    if (!ext && screens.size > 1) Field("Pantalla") { Seg(screens.map { it.second }, screens.indexOfFirst { it.first == mon }) { mon = screens[it].first; save { putInt("mon", mon) } } }
                    QualityFields(q, fps, true, { q = it; save { putString("q", it) } }, { fps = it; save { putInt("fps", it) } })
                }
            }
            item(key = "v:ctl") {
                val c = MaterialTheme.colorScheme.primary
                Group("Control") {
                    SwitchLine("Usar ratón y teclado", if (canCtl) "Lo aceptas en el PC cada vez" else if (asked) "Actívalo en el PC: Boya → Ajustes → Pantalla y control" else "Preguntando al PC…", R.drawable.ic_s_mouse, c, canCtl && wantCtl, canCtl) { wantCtl = it; save { putBoolean("ctl", it) } }
                    Rule()
                    Line2("Ajustes de control", "Velocidad, inercia, pulsación larga", R.drawable.ic_s_wheel, c, { startActivity(Intent(this@ScreenViewActivity, ScreenTuneActivity::class.java)) }) { Arrow() }
                }
            }
            if (ext) item(key = "v:help") {
                Group("Ayuda") {
                    Fold("Si el PC se queda en negro", "Guía paso a paso, sin necesitar el PC", R.drawable.ic_h_pc) {
                        for ((n, t) in Extend.guide.withIndex()) Text("${n + 1}. $t", fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item(key = "v:go") {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (status.isNotEmpty()) Banner(status, if (busy) Tone.INFO else Tone.WARN)
                    if (busy) Soft(if (leaving) "Cancelando…" else "Cancelar", !leaving) { cancelAsk() }
                    else Primary(if (ext) "Usar como pantalla" else "Ver el PC", !ext || extPc == Extend.OK) { if (canCtl && wantCtl) confirmUser() else begin(false) }
                }
            }
        }
    }

    private fun save(f: android.content.SharedPreferences.Editor.() -> Unit) { val e = getSharedPreferences("boya_scr", MODE_PRIVATE).edit(); e.f(); e.apply() }

    /** Se elige en vertical y con la barra de Android; el PC se ve apaisado y a pantalla completa. */
    private fun wide(on: Boolean) {
        window.setBackgroundDrawable(ColorDrawable(if (on) Color.BLACK else getColor(R.color.boya_bg)))   // con la pantalla del PC, la franja de la cámara en negro
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        val ic = WindowInsetsControllerCompat(window, window.decorView)
        ic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) ic.hide(WindowInsetsCompat.Type.systemBars()) else ic.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun say(t: String) { runOnUiThread { if (running) status = t } }

    /** Pregunta al PC qué pantallas tiene. */
    private fun loadScreens() {
        if (asking) return
        asking = true
        val app = applicationContext
        Thread {
            val r = try { Remote.request(app, JSONObject().put("type", "scr-info")) } catch (e: Exception) { null }
            val j = r?.json
            runOnUiThread {
                asking = false
                if (r == null || r.code != 200 || j == null) { status = noPc; return@runOnUiThread }
                if (status == noPc) status = ""
                if (!j.optBoolean("on", true)) { status = "El PC no deja ver su pantalla (Boya → Ajustes → Pantalla y control)."; return@runOnUiThread }
                val can = j.optBoolean("ctl", false)
                canCtl = can
                extPc = Extend.state(j)
                asked = true
                val arr = j.optJSONArray("screens")
                val list = ArrayList<Pair<Int, String>>()
                if (arr != null) for (i in 0 until arr.length()) {
                    val s = arr.optJSONArray(i) ?: continue
                    list.add(s.optInt(0) to s.optString(1, "Pantalla"))
                }
                screens = list
                if (list.none { it.first == mon }) mon = list.firstOrNull()?.first ?: 0
            }
        }.start()
    }

    override fun surfaceCreated(h: SurfaceHolder) { holder = h }
    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) { holder = h }
    // al girar para empezar a ver, Android puede rehacer la superficie: solo se corta si ya se estaba viendo
    override fun surfaceDestroyed(h: SurfaceHolder) { holder = null; if (running && playing) stopAll() }

    @Volatile private var shown = false
    override fun onStart() { super.onStart(); shown = true; loadScreens() }   // también al volver: puede que se acabe de instalar en el PC
    override fun onStop() { super.onStop(); shown = false; stopAll(); busy = false; leaving = false; showPanel() }
    override fun onDestroy() { stopAll(); super.onDestroy() }

    /** Vuelve a la página de elegir, en vertical. */
    private fun showPanel() { overlay.hide(); note.visibility = View.GONE; wide(false); panel.visibility = View.VISIBLE }

    /** Un aviso: en la página, o encima de la imagen si ya se está viendo el PC. */
    private fun tell(t: String) { if (playing) Toast.makeText(this, t, Toast.LENGTH_LONG).show() else status = t }

    private fun stopAll() {
        running = false
        playing = false
        if (overlay.running) overlay.stop()
        val s = stream
        if (s != null) Thread { s.close() }.start()   // despierta al hilo que espera datos (cerrar es red: fuera del hilo principal)
    }

    /** Antes de controlar el PC hay que demostrar que eres tú: huella, cara o PIN del móvil. */
    private fun confirmUser() {
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) { tell("Pon un bloqueo de pantalla (PIN o huella) en el móvil para poder controlar el PC."); return }
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt.Builder(this)
                .setTitle("Controlar el PC")
                .setSubtitle("Confirma que eres tú")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
                .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) { granted() }
                    override fun onAuthenticationError(code: Int, msg: CharSequence?) { tell("Sin confirmar que eres tú no se puede controlar.") }
                })
        } else {
            @Suppress("DEPRECATION") val i = km.createConfirmDeviceCredentialIntent("Controlar el PC", "Confirma que eres tú")
            if (i != null) unlock.launch(i)
        }
    }

    /** Ya se sabe que eres tú. Si se estaba viendo el PC, se cierra esa sesión y se pide otra con control, sin quitar la imagen: el permiso del PC vale para una sola sesión. */
    private fun granted() {
        val old = worker
        if (old?.isAlive != true) { begin(true); return }
        val over = playing   // se sigue en apaisado, con la última imagen
        stopAll()
        busy = true
        if (over) { overlay.watch(ext, false); note.visibility = View.VISIBLE }
        Thread {
            old.join(6000)
            runOnUiThread {
                if (isFinishing || !shown || running) return@runOnUiThread
                if (old.isAlive) fail("No se pudo cerrar la sesión anterior. Vuelve a intentarlo.") else begin(true)
            }
        }.start()
    }

    /** Deja de esperar al PC. El hilo de la sesión sale solo y avisa al PC, que cierra su pregunta. */
    private fun cancelAsk() {
        if (!busy || playing) return
        leaving = true
        status = ""
        stopAll()
        if (worker?.isAlive != true) { leaving = false; busy = false }
    }

    private fun begin(ctl: Boolean) {
        if (running) return
        if (worker?.isAlive == true) { status = "Cerrando la sesión anterior… prueba en unos segundos."; return }
        running = true
        playing = false
        leaving = false
        busy = true
        status = if (ext) "Pidiendo al PC una segunda pantalla…" else "Pidiendo la pantalla al PC…"
        val app = applicationContext
        val sid = randomSid()
        val m = mon
        val quality = q
        val f = fps
        val more = if (ext) Extend.request(root.width, root.height, extSize, extLeft) else null
        worker = Thread { session(app, sid, m, quality, f, ctl, more) }.also { it.start() }
    }

    private fun randomSid(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val r = SecureRandom()
        return (1..20).map { chars[r.nextInt(chars.length)] }.joinToString("")
    }

    private fun fail(msg: String) {
        running = false
        runOnUiThread { if (overlay.running) overlay.stop(); status = msg; busy = false; showPanel() }
    }

    private fun session(app: android.content.Context, sid: String, mon: Int, quality: String, fps: Int, ctl: Boolean, more: JSONObject?) {
        var codec: MediaCodec? = null
        var started = false
        try {
            // 1) Pedir la pantalla y esperar a que se acepte en el PC
            val t0 = System.currentTimeMillis()
            var cfg: JSONObject? = null
            while (running) {
                val ask = JSONObject().put("type", "scr-start").put("sid", sid).put("mon", mon).put("q", quality).put("fps", fps).put("ctl", ctl).put("name", Device.name(this))
                if (more != null) ask.put("ext", more)
                val r = Remote.request(app, ask)
                if (!running) { started = true; break }   // cancelado mientras se preguntaba
                val j = r?.json
                if (r == null || r.code != 200 || j == null) { fail("No se puede hablar con el PC."); return }
                started = true
                when (j.optString("state")) {
                    "ok" -> { cfg = j; break }
                    "deny" -> { fail(if (j.optString("err") == "off") "El PC no deja ver su pantalla (ajuste de Boya)." else "El PC no aceptó la petición."); return }
                    "err" -> { fail(j.optString("err", "Error al capturar la pantalla en el PC.")); return }
                }
                if (System.currentTimeMillis() - t0 > 50000) { fail("Nadie respondió en el PC."); return }
                say("Esperando a que aceptes en el PC…")
                var n = 0
                while (running && n < 7) { Thread.sleep(100); n++ }
            }
            if (!running || cfg == null) return
            val w = cfg.optInt("w", 1280)
            val h = cfg.optInt("h", 720)
            val mime = if (cfg.optString("codec") == "vp8") MediaFormat.MIMETYPE_VIDEO_VP8 else MediaFormat.MIMETYPE_VIDEO_AVC

            // 2) Girar, esperar a la superficie y arrancar el decodificador
            runOnUiThread { if (running) { panel.visibility = View.GONE; wide(true) } }
            var turned = 0
            while (running && turned < 1500 && root.width <= root.height) { Thread.sleep(50); turned += 50 }
            Thread.sleep(120)   // que la superficie nueva se asiente
            var sh: SurfaceHolder? = holder
            var waited = 0
            while ((sh == null || !sh.surface.isValid) && waited < 5000 && running) { Thread.sleep(50); waited += 50; sh = holder }
            if (sh == null || !sh.surface.isValid) { fail("No hay superficie para el vídeo."); return }
            playing = true
            val given = cfg.optBoolean("ctl", false)   // en el PC han dejado controlar
            runOnUiThread { fit(w, h); status = ""; busy = false; panel.visibility = View.GONE; note.visibility = View.GONE; overlay.watch(ext, canCtl && !given); displayRate(fps) }
            if (given) control(app, sid) else if (ctl) runOnUiThread { Toast.makeText(this, "En el PC han elegido «Solo ver».", Toast.LENGTH_LONG).show() }
            if (playStream(app, sid, mime, w, h, sh.surface, fps)) return
            // El PC tiene una Boya anterior a la 0.37: se sigue pidiendo imagen a imagen
            val fmt = MediaFormat.createVideoFormat(mime, w, h)
            if (Build.VERSION.SDK_INT >= 30) fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(fmt, sh.surface, null, 0)
            c.start()

            // 3) Pedir fotogramas sin parar y pintarlos
            var seq = 0L
            var gotKey = false
            var needKey = false
            var errs = 0
            val info = MediaCodec.BufferInfo()
            while (running) {
                val req = JSONObject().put("type", "scr-pull").put("sid", sid).put("seq", seq)
                if (needKey) req.put("key", true)
                val r = Remote.request(app, req)
                val j = r?.json
                if (r == null || r.code != 200 || j == null) {
                    errs++
                    if (errs > 6) { fail("Se perdió la conexión con el PC."); return }
                    Thread.sleep(300)
                    continue
                }
                errs = 0
                when (j.optString("state")) {
                    "ok" -> {}
                    "wait" -> continue
                    else -> { fail("El PC dejó de compartir la pantalla."); return }
                }
                if (j.optBoolean("reset")) { try { c.flush() } catch (e: Exception) { } ; gotKey = false }
                val arr = j.optJSONArray("frames") ?: continue
                for (i in 0 until arr.length()) {
                    val f = arr.getJSONObject(i)
                    val key = f.optInt("k") == 1
                    seq = f.getLong("s")
                    if (!gotKey && !key) { needKey = true; continue }
                    if (key) { gotKey = true; needKey = false }
                    val data = Base64.decode(f.getString("d"), Base64.DEFAULT)
                    val idx = c.dequeueInputBuffer(20000)
                    if (idx < 0) { needKey = true; gotKey = false; continue }
                    val buf = c.getInputBuffer(idx)
                    if (buf == null || data.size > buf.capacity()) { c.queueInputBuffer(idx, 0, 0, 0, 0); needKey = true; gotKey = false; continue }
                    buf.clear()
                    buf.put(data)
                    c.queueInputBuffer(idx, 0, data.size, f.optLong("t", 0L), if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    while (true) {
                        val o = c.dequeueOutputBuffer(info, 0)
                        if (o >= 0) c.releaseOutputBuffer(o, true)
                        else if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    }
                }
            }
        } catch (e: Exception) {
            if (running) fail("Error al mostrar el vídeo: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            running = false
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            if (started) try { Remote.request(app, JSONObject().put("type", "scr-stop").put("sid", sid)) } catch (e: Exception) { }
            runOnUiThread { if (leaving) { leaving = false; busy = false } }
        }
    }

    /** Abre la conexión de control. Si se corta no se reintenta: habría que volver a aceptarlo en el PC. */
    private fun control(app: android.content.Context, sid: String) {
        Thread({
            try {
                val t = Remote.ctlReq(app, sid)
                val code = t?.up?.connect(t.host, t.port, t.sealed) ?: 0
                if (t == null || code != 101) { t?.up?.close(); throw IOException("HTTP $code") }
                lateinit var l: ControlLink
                l = ControlLink(t.up) { e -> runOnUiThread { if (e == ControlLink.ON) { if (running) overlay.start(l, ext, screens.size) else l.stop() } else overlay.event(e) } }
                l.start()
            } catch (e: Exception) {
                runOnUiThread { if (running) { overlay.watch(ext, canCtl); Toast.makeText(this, "No se pudo empezar a controlar. Sigues viendo la pantalla.", Toast.LENGTH_LONG).show() } }
            }
        }, "boya-control").start()
    }

    /** Conexión continua. Devuelve false solo si el PC no la conoce (Boya antigua). */
    private fun playStream(app: android.content.Context, sid: String, mime: String, w: Int, h: Int, surface: Surface, fps: Int): Boolean {
        val wifi = lowLatencyWifi(app)
        var player: ScreenPlayer? = null
        val stats = Executors.newSingleThreadExecutor()
        try {
            var first = true
            var lostAt = 0L
            while (running) {
                val q = Remote.streamReq(app, sid)
                if (q == null) { fail("No se puede hablar con el PC."); return true }
                stream = q.stream
                try {
                    val code = q.stream.open(q.host, q.port, q.sealed)
                    if (code != 200) {
                        if (first && code == 400) return false
                        if (code == 400) { fail("El PC dejó de compartir la pantalla."); return true }
                        throw IOException("HTTP $code")
                    }
                    first = false
                    val p = player ?: ScreenPlayer(mime, w, h, surface, fps).also { player = it }
                    p.needKey()
                    var statAt = System.nanoTime()
                    while (running) {
                        val r = q.stream.read()
                        lostAt = 0L
                        if (r.type == ScreenStream.END) { fail("El PC dejó de compartir la pantalla."); return true }
                        if (r.type == ScreenStream.FRAME || r.type == ScreenStream.KEY) p.feed(r)
                        p.error?.let { fail("Error al mostrar el vídeo: $it"); return true }
                        val dt = System.nanoTime() - statAt
                        if (r.seq > 0 && dt > 1_000_000_000L) {
                            statAt = System.nanoTime()
                            val s = p.stats()
                            val j = JSONObject().put("type", "scr-stat").put("sid", sid).put("fps", Math.round(s[0] * 1e9 / dt)).put("lat", s[1]).put("drop", s[2]).put("seq", r.seq)
                            stats.execute { try { Remote.request(app, j) } catch (e: Exception) { } }
                        }
                    }
                } catch (e: IOException) {
                    q.stream.close()
                } catch (e: GeneralSecurityException) {
                    q.stream.close()
                }
                if (!running) return true
                // corte de Wi-Fi: se reintenta unos segundos
                val now = System.currentTimeMillis()
                if (lostAt == 0L) lostAt = now
                if (now - lostAt > 8000) { fail("Se perdió la conexión con el PC."); return true }
                Thread.sleep(400)
            }
            return true
        } finally {
            stream?.close()
            stream = null
            stats.shutdown()
            player?.release()
            try { if (wifi != null && wifi.isHeld) wifi.release() } catch (e: Exception) { }
        }
    }

    /** Pide al Wi-Fi que no ahorre energía mientras se ve la pantalla: el ahorro junta los paquetes y da tirones. */
    private fun lowLatencyWifi(app: android.content.Context): WifiManager.WifiLock? = try {
        val wm = app.getSystemService(WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wm.createWifiLock(mode, "boya:pantalla").also { it.setReferenceCounted(false); it.acquire() }
    } catch (e: Exception) { null }

    /** Elige la frecuencia de pantalla más baja que llegue a los FPS pedidos (o la más alta que haya). */
    private fun displayRate(fps: Int) {
        try {
            @Suppress("DEPRECATION") val d = windowManager.defaultDisplay
            val cur = d.mode
            val modes = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            val m = modes.filter { it.refreshRate >= fps - 1f }.minByOrNull { it.refreshRate } ?: modes.maxByOrNull { it.refreshRate } ?: return
            val lp = window.attributes
            lp.preferredDisplayModeId = m.modeId
            window.attributes = lp
        } catch (e: Exception) { }
    }

    /** Ajusta la superficie a la proporción del vídeo, centrada. */
    private fun fit(w: Int, h: Int) {
        val rw = root.width
        val rh = root.height
        if (rw <= 0 || rh <= 0 || w <= 0 || h <= 0) return
        val s = minOf(rw.toFloat() / w, rh.toFloat() / h)
        val lp = FrameLayout.LayoutParams((w * s).toInt(), (h * s).toInt())
        lp.gravity = Gravity.CENTER
        surface.layoutParams = lp
    }
}
