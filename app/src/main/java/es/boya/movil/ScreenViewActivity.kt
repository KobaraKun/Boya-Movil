package es.boya.movil

import android.app.KeyguardManager
import android.graphics.Color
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
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.Executors

/** Ver la pantalla del PC: el PC captura y codifica (H.264), el móvil pide los fotogramas por el enlace cifrado y los decodifica en una SurfaceView. Solo ver. */
class ScreenViewActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var panel: LinearLayout
    private lateinit var panelHost: ScrollView
    private lateinit var status: TextView
    private lateinit var monRow: LinearLayout
    private lateinit var closeBtn: Button
    private lateinit var ctlBox: CheckBox
    private lateinit var ctlNote: TextView
    private lateinit var overlay: ControlOverlay
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> if (r.resultCode == RESULT_OK) begin(true) else status.text = "Sin confirmar que eres tú no se puede controlar." }

    @Volatile private var running = false
    @Volatile private var holder: SurfaceHolder? = null
    @Volatile private var stream: ScreenStream? = null
    private var worker: Thread? = null
    private var q = "mid"
    private var mon = 0
    private var fps = 30
    private lateinit var fpsLabel: TextView
    private val qBtns = HashMap<String, Button>()
    private val monBtns = ArrayList<Pair<Int, Button>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val ic = WindowInsetsControllerCompat(window, window.decorView)
        ic.hide(WindowInsetsCompat.Type.systemBars())
        ic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val sp = getSharedPreferences("boya_scr", MODE_PRIVATE)
        q = sp.getString("q", "mid") ?: "mid"
        if (q !in listOf("low", "mid", "high")) q = "mid"
        mon = sp.getInt("mon", 0)
        fps = sp.getInt("fps", 30).coerceIn(10, 120)

        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        root.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.gravity = Gravity.CENTER
        panel.setPadding(48, 24, 48, 24)
        panel.addView(label("Ver la pantalla del PC", 20f, Color.WHITE))
        panel.addView(label("El PC te pedirá permiso cada vez.", 13f, Color.parseColor("#AAAAAA")))
        panel.addView(label("Pantalla", 13f, Color.parseColor("#AAAAAA")).also { it.setPadding(0, 20, 0, 4) })
        monRow = LinearLayout(this)
        monRow.orientation = LinearLayout.HORIZONTAL
        monRow.gravity = Gravity.CENTER
        panel.addView(monRow)
        panel.addView(label("Calidad", 13f, Color.parseColor("#AAAAAA")).also { it.setPadding(0, 16, 0, 4) })
        val qRow = LinearLayout(this)
        qRow.orientation = LinearLayout.HORIZONTAL
        qRow.gravity = Gravity.CENTER
        for ((k, t) in listOf("low" to "Baja", "mid" to "Media", "high" to "Alta")) {
            val b = Button(this)
            b.text = t
            b.isAllCaps = false
            b.setOnClickListener { q = k; getSharedPreferences("boya_scr", MODE_PRIVATE).edit().putString("q", k).apply(); paintChoices() }
            qBtns[k] = b
            qRow.addView(b)
        }
        panel.addView(qRow)
        fpsLabel = label("", 13f, Color.parseColor("#AAAAAA"))
        fpsLabel.setPadding(0, 16, 0, 4)
        panel.addView(fpsLabel)
        val bar = SeekBar(this)
        bar.max = 22   // 10, 15, 20 … 120 FPS
        bar.progress = (fps - 10) / 5
        paintFps()
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { fps = 10 + p * 5; paintFps() }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { getSharedPreferences("boya_scr", MODE_PRIVATE).edit().putInt("fps", fps).apply() }
        })
        panel.addView(bar, LinearLayout.LayoutParams(720, LinearLayout.LayoutParams.WRAP_CONTENT))
        ctlBox = CheckBox(this)
        ctlBox.text = "Controlar también el ratón y el teclado"
        ctlBox.setTextColor(Color.WHITE)
        ctlBox.isEnabled = false
        ctlBox.setOnCheckedChangeListener { _, v -> if (ctlBox.isEnabled) getSharedPreferences("boya_scr", MODE_PRIVATE).edit().putBoolean("ctl", v).apply() }
        panel.addView(ctlBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.setMargins(0, 16, 0, 0) })
        ctlNote = label("", 12f, Color.parseColor("#AAAAAA"))
        panel.addView(ctlNote)
        val go = Button(this)
        go.text = "Ver"
        go.isAllCaps = false
        go.filterTouchesWhenObscured = true   // que otra app no pueda engañarte poniéndose encima
        go.setOnClickListener { if (ctlBox.isEnabled && ctlBox.isChecked) confirmUser() else begin(false) }
        panel.addView(go)
        status = label("", 13f, Color.parseColor("#FFCC66"))
        status.setPadding(0, 16, 0, 0)
        panel.addView(status)
        panelHost = ScrollView(this)
        panelHost.isFillViewport = true
        panelHost.setBackgroundColor(Color.parseColor("#E6050506"))
        panelHost.addView(panel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        root.addView(panelHost, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        closeBtn = Button(this)
        closeBtn.text = "Cerrar"
        closeBtn.isAllCaps = false
        closeBtn.alpha = 0.6f
        closeBtn.visibility = View.GONE
        closeBtn.setOnClickListener { stopAll(); finish() }
        val clp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        clp.gravity = Gravity.TOP or Gravity.END
        clp.setMargins(16, 16, 16, 16)
        root.addView(closeBtn, clp)
        overlay = ControlOverlay(this, root, surface) { closeBtn.visibility = if (running) View.VISIBLE else View.GONE }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, i -> overlay.keyboard(i.getInsets(WindowInsetsCompat.Type.ime()).bottom); i }
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)   // la pantalla del PC no se queda en «apps recientes»
        paintChoices()
        loadScreens()
    }

    private fun label(t: String, size: Float, color: Int): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = size
        v.setTextColor(color)
        v.gravity = Gravity.CENTER
        return v
    }

    private fun paintFps() { fpsLabel.text = "Fluidez: $fps FPS" + (if (fps > 60) " (solo si el PC y el Wi-Fi aguantan)" else "") }

    private fun paintChoices() {
        for ((k, b) in qBtns) b.alpha = if (k == q) 1f else 0.45f
        for ((i, b) in monBtns) b.alpha = if (i == mon) 1f else 0.45f
    }

    private fun setStatus(t: String) { runOnUiThread { status.text = t } }

    /** Pregunta al PC qué pantallas tiene. */
    private fun loadScreens() {
        val app = applicationContext
        Thread {
            val r = try { Remote.request(app, JSONObject().put("type", "scr-info")) } catch (e: Exception) { null }
            val j = r?.json
            runOnUiThread {
                if (r == null || r.code != 200 || j == null) { status.text = "No se puede hablar con el PC. ¿Está Boya abierta en el mismo Wi-Fi?"; return@runOnUiThread }
                if (!j.optBoolean("on", true)) { status.text = "El PC no deja ver su pantalla (ajuste en Boya → Ajustes → Móvil)."; return@runOnUiThread }
                val can = j.optBoolean("ctl", false)
                ctlNote.text = if (can) "Te pedirá la huella o el PIN del móvil." else "Para controlar, actívalo en el PC: Boya → Ajustes → Boya Móvil."
                ctlBox.isChecked = can && getSharedPreferences("boya_scr", MODE_PRIVATE).getBoolean("ctl", false)
                ctlBox.isEnabled = can
                val arr = j.optJSONArray("screens")
                monRow.removeAllViews()
                monBtns.clear()
                if (arr != null) for (i in 0 until arr.length()) {
                    val s = arr.optJSONArray(i) ?: continue
                    val idx = s.optInt(0)
                    val b = Button(this)
                    b.text = s.optString(1, "Pantalla")
                    b.isAllCaps = false
                    b.setOnClickListener { mon = idx; getSharedPreferences("boya_scr", MODE_PRIVATE).edit().putInt("mon", idx).apply(); paintChoices() }
                    monBtns.add(idx to b)
                    monRow.addView(b)
                }
                if (monBtns.none { it.first == mon }) mon = monBtns.firstOrNull()?.first ?: 0
                paintChoices()
            }
        }.start()
    }

    override fun surfaceCreated(h: SurfaceHolder) { holder = h }
    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) { holder = h }
    override fun surfaceDestroyed(h: SurfaceHolder) { holder = null; if (running) stopAll() }

    override fun onStop() { super.onStop(); stopAll(); panelHost.visibility = View.VISIBLE; closeBtn.visibility = View.GONE }
    override fun onDestroy() { stopAll(); super.onDestroy() }

    private fun stopAll() {
        running = false
        if (overlay.running) overlay.stop()
        val s = stream
        if (s != null) Thread { s.close() }.start()   // despierta al hilo que espera datos (cerrar es red: fuera del hilo principal)
    }

    /** Antes de controlar el PC hay que demostrar que eres tú: huella, cara o PIN del móvil. */
    private fun confirmUser() {
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) { status.text = "Pon un bloqueo de pantalla (PIN o huella) en el móvil para poder controlar el PC."; return }
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt.Builder(this)
                .setTitle("Controlar el PC")
                .setSubtitle("Confirma que eres tú")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
                .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) { begin(true) }
                    override fun onAuthenticationError(code: Int, msg: CharSequence?) { status.text = "Sin confirmar que eres tú no se puede controlar." }
                })
        } else {
            @Suppress("DEPRECATION") val i = km.createConfirmDeviceCredentialIntent("Controlar el PC", "Confirma que eres tú")
            if (i != null) unlock.launch(i)
        }
    }

    private fun begin(ctl: Boolean) {
        if (running) return
        if (worker?.isAlive == true) { status.text = "Cerrando la sesión anterior… prueba en unos segundos."; return }
        running = true
        status.text = "Pidiendo la pantalla al PC…"
        val app = applicationContext
        val sid = randomSid()
        val m = mon
        val quality = q
        val f = fps
        worker = Thread { session(app, sid, m, quality, f, ctl) }.also { it.start() }
    }

    private fun randomSid(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val r = SecureRandom()
        return (1..20).map { chars[r.nextInt(chars.length)] }.joinToString("")
    }

    private fun fail(msg: String) {
        running = false
        runOnUiThread { if (overlay.running) overlay.stop(); status.text = msg; panelHost.visibility = View.VISIBLE; closeBtn.visibility = View.GONE }
    }

    private fun session(app: android.content.Context, sid: String, mon: Int, quality: String, fps: Int, ctl: Boolean) {
        var codec: MediaCodec? = null
        var started = false
        try {
            // 1) Pedir la pantalla y esperar a que se acepte en el PC
            val t0 = System.currentTimeMillis()
            var cfg: JSONObject? = null
            while (running) {
                val r = Remote.request(app, JSONObject().put("type", "scr-start").put("sid", sid).put("mon", mon).put("q", quality).put("fps", fps).put("ctl", ctl).put("name", Device.name(this)))
                val j = r?.json
                if (r == null || r.code != 200 || j == null) { fail("No se puede hablar con el PC."); return }
                started = true
                when (j.optString("state")) {
                    "ok" -> { cfg = j; break }
                    "deny" -> { fail(if (j.optString("err") == "off") "El PC no deja ver su pantalla (ajuste de Boya)." else "El PC no aceptó la petición."); return }
                    "err" -> { fail(j.optString("err", "Error al capturar la pantalla en el PC.")); return }
                }
                if (System.currentTimeMillis() - t0 > 50000) { fail("Nadie respondió en el PC."); return }
                setStatus("Esperando a que aceptes en el PC…")
                Thread.sleep(700)
            }
            if (!running || cfg == null) return
            val w = cfg.optInt("w", 1280)
            val h = cfg.optInt("h", 720)
            val mime = if (cfg.optString("codec") == "vp8") MediaFormat.MIMETYPE_VIDEO_VP8 else MediaFormat.MIMETYPE_VIDEO_AVC

            // 2) Esperar a la superficie y arrancar el decodificador
            var sh: SurfaceHolder? = holder
            var waited = 0
            while ((sh == null || !sh.surface.isValid) && waited < 5000 && running) { Thread.sleep(50); waited += 50; sh = holder }
            if (sh == null || !sh.surface.isValid) { fail("No hay superficie para el vídeo."); return }
            runOnUiThread { fit(w, h); panelHost.visibility = View.GONE; closeBtn.visibility = View.VISIBLE; displayRate(fps) }
            if (cfg.optBoolean("ctl", false)) control(app, sid) else if (ctl) runOnUiThread { Toast.makeText(this, "En el PC han elegido «Solo ver».", Toast.LENGTH_LONG).show() }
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
                l = ControlLink(t.up) { e -> runOnUiThread { if (e == ControlLink.ON) { if (running) { closeBtn.visibility = View.GONE; overlay.start(l) } else l.stop() } else overlay.event(e) } }
                l.start()
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "No se pudo empezar a controlar. Sigues viendo la pantalla.", Toast.LENGTH_LONG).show() }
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
