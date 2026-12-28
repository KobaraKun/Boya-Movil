package es.boya.movil

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.security.SecureRandom

/**
 * Enseña la pantalla del móvil en el PC. Solo arranca con el permiso que Android pide cada vez, y mientras dura hay un aviso fijo con «Dejar de compartir».
 */
class ScreenShareService : Service() {
    companion object {
        const val ACT_START = "es.boya.movil.SHARE_START"
        const val ACT_STOP = "es.boya.movil.SHARE_STOP"
        const val ACT_STOP_CTL = "es.boya.movil.SHARE_STOP_CTL"
        private const val NID = 4300

        /** Estado para la pantalla de la app. */
        @Volatile var active = false
            private set
        @Volatile var message = ""
            private set
        @Volatile var onChange: (() -> Unit)? = null

        private fun set(on: Boolean, msg: String) {
            active = on
            message = msg
            val f = onChange ?: return
            Handler(Looper.getMainLooper()).post { f() }
        }

        fun start(ctx: Context, code: Int, data: Intent, quality: String, fps: Int, full: Boolean) {
            val i = Intent(ctx, ScreenShareService::class.java).setAction(ACT_START)
                .putExtra("code", code).putExtra("data", data).putExtra("q", quality).putExtra("fps", fps).putExtra("full", full)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            if (active) ctx.startService(Intent(ctx, ScreenShareService::class.java).setAction(ACT_STOP))
        }
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var wifi: WifiManager.WifiLock? = null
    private var displays: DisplayManager.DisplayListener? = null

    @Volatile private var running = false
    private var finished = false
    @Volatile private var codec: MediaCodec? = null
    @Volatile private var conn: ScreenUp? = null
    @Volatile private var wantW = 0
    @Volatile private var wantH = 0
    private var queue: UpQueue? = null
    private var full = false   // se comparte la pantalla entera seguro (y no una sola app): hace falta para que el PC toque donde ve
    private var fps = 60
    private var short = 1080
    private var rate = 8_000_000

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_STOP) { finish("Has dejado de compartir."); return START_NOT_STICKY }
        if (intent?.action == ACT_STOP_CTL) { PhoneControl.stop(PhoneGate.BY_USER); if (!running) stopSelf(startId); return START_NOT_STICKY }
        if (intent?.action != ACT_START) { if (!running) stopSelf(startId); return START_NOT_STICKY }
        Notif.ensureChannels(this)
        val n = notification()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(NID, n)
        if (running) return START_NOT_STICKY
        finished = false
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("data", Intent::class.java) else intent.getParcelableExtra("data")
        if (data == null) { finish("Android no dio permiso."); return START_NOT_STICKY }
        when (intent.getStringExtra("q")) {
            "low" -> { short = 720; rate = 3_000_000 }
            "high" -> { short = 1440; rate = 14_000_000 }
            else -> { short = 1080; rate = 8_000_000 }
        }
        fps = intent.getIntExtra("fps", 60).coerceIn(10, 120)
        full = Build.VERSION.SDK_INT < 34 || intent.getBooleanExtra("full", false)
        PhoneControl.onChange = { if (running) try { (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).notify(NID, notification()) } catch (e: Exception) { }; conn?.let { caps(it) }; onChange?.invoke() }
        rate = (rate * maxOf(1.0, Math.pow(fps / 30.0, 0.7))).toInt()
        try { begin(intent.getIntExtra("code", Activity.RESULT_CANCELED), data) } catch (e: Exception) { finish("No se pudo capturar la pantalla: " + (e.message ?: e.javaClass.simpleName)) }
        return START_NOT_STICKY
    }

    private fun begin(code: Int, data: Intent) {
        val th = HandlerThread("boya-captura").also { it.start() }
        val h = Handler(th.looper)
        thread = th
        handler = h
        val p = (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code, data) ?: throw IllegalStateException("sin permiso")
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { finish("Se dejó de compartir la pantalla.") }
            // al girar el móvil, o si solo se comparte una app y cambia de tamaño (Android 14+)
            override fun onCapturedContentResize(width: Int, height: Int) { resize(width, height) }
        }, h)
        val (w, hh) = screenSize()
        val s = fit(w, hh)
        wantW = s.first
        wantH = s.second
        running = true
        val q = UpQueue(maxOf(300_000, rate / 8 * 4 / 10)) { syncFrame() }
        queue = q
        if (Build.VERSION.SDK_INT < 34) {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val l = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(id: Int) {}
                override fun onDisplayRemoved(id: Int) {}
                override fun onDisplayChanged(id: Int) { if (id == 0) { val z = screenSize(); resize(z.first, z.second) } }
            }
            dm.registerDisplayListener(l, h)
            displays = l
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifi = wm.createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "boya:compartir").also { it.setReferenceCounted(false); it.acquire() }
        } catch (e: Exception) { }
        set(true, "Conectando con el PC…")
        Thread({ encode(p, q) }, "boya-codificar").start()
        Thread({ network(q) }, "boya-subir").start()
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= 30) { val b = wm.maximumWindowMetrics.bounds; return b.width() to b.height() }
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    /** Reduce al lado corto elegido, con medidas pares. */
    private fun fit(w: Int, h: Int): Pair<Int, Int> {
        val k = minOf(1.0, short.toDouble() / minOf(w, h))
        return maxOf(64, (w * k / 2).toInt() * 2) to maxOf(64, (h * k / 2).toInt() * 2)
    }

    private fun resize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val s = fit(w, h)
        wantW = s.first
        wantH = s.second   // el hilo que codifica lo ve y cambia de codificador
    }

    private fun newCodec(w: Int, h: Int): MediaCodec {
        fun format(high: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, rate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_LATENCY, 1)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L)   // con la pantalla quieta, una cada medio segundo
            if (Build.VERSION.SDK_INT >= 29) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
            if (high) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel52)
            }
        }
        for (high in listOf(true, false)) {
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try { c.configure(format(high), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); return c } catch (e: Exception) { c.release(); if (!high) throw e }
        }
        throw IllegalStateException("sin codificador")
    }

    private fun syncFrame() {
        try { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (e: Exception) { }
    }

    private fun encode(p: MediaProjection, q: UpQueue) {
        var c: MediaCodec? = null
        var surface: Surface? = null
        try {
            val info = MediaCodec.BufferInfo()
            val dpi = resources.displayMetrics.densityDpi
            while (running) {
                val w = wantW
                val h = wantH
                val old = c
                val oldSurface = surface
                val now = newCodec(w, h)
                c = now
                val s = now.createInputSurface()
                surface = s
                now.start()
                val vd = display
                // Android 14 solo deja crear una pantalla virtual por permiso: al girar se cambia el tamaño de la misma
                if (vd == null) display = p.createVirtualDisplay("Boya", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, s, null, handler)
                else { vd.surface = null; vd.resize(w, h, dpi); vd.surface = s }
                codec = now
                if (old != null) { try { old.stop() } catch (e: Exception) { }; old.release(); oldSurface?.release() }
                var head = ByteArray(0)   // SPS y PPS: van delante de cada imagen completa
                while (running && w == wantW && h == wantH) {
                    val i = now.dequeueOutputBuffer(info, 50_000)
                    if (i < 0) continue
                    val b = now.getOutputBuffer(i)
                    if (b != null && info.size > 0) {
                        b.position(info.offset)
                        b.limit(info.offset + info.size)
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) { head = ByteArray(info.size); b.get(head) }
                        else {
                            val pre = if (key) head.size else 0
                            val d = ByteArray(pre + info.size)
                            if (key) System.arraycopy(head, 0, d, 0, pre)
                            b.get(d, pre, info.size)
                            q.offer(key, info.presentationTimeUs, d)
                        }
                    }
                    now.releaseOutputBuffer(i, false)
                }
            }
        } catch (e: Exception) {
            if (running) finish("Error al capturar la pantalla: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            codec = null
            try { display?.release() } catch (e: Exception) { }
            display = null
            try { c?.stop() } catch (e: Exception) { }
            try { c?.release() } catch (e: Exception) { }
            try { surface?.release() } catch (e: Exception) { }
        }
    }

    private fun network(q: UpQueue) {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val r = SecureRandom()
        val sid = (1..20).map { chars[r.nextInt(chars.length)] }.joinToString("")
        var downSince = 0L
        while (running) {
            var u: ScreenUp? = null
            try {
                val t = Remote.upReq(applicationContext, sid)
                if (t == null) { finish("No hay ningún PC vinculado."); return }
                u = t.up
                conn = u
                val code = u.connect(t.host, t.port, t.sealed)
                if (code == 403) { finish("Boya no lo permite: actívalo en Ajustes → Pantalla y control del PC."); return }
                if (code != 101) { finish("Actualiza Boya en el PC (hace falta la 0.39 o posterior)."); return }
                downSince = 0L
                set(true, "Compartiendo la pantalla con el PC.")
                val up = u
                Thread({
                    try {
                        while (running) {
                            val r = up.read()
                            when (r.type) {
                                ScreenUp.NEED_KEY -> q.restart()
                                ScreenUp.END -> { finish("Se cerró la ventana en el PC."); return@Thread }
                                else -> if (r.type >= PhoneGate.ASK) PhoneControl.onRecord(applicationContext, up, full, r.type, r.data)
                            }
                        }
                    } catch (e: Exception) { up.close() }
                    PhoneControl.gone(up)
                }, "boya-avisos").start()
                caps(u)
                q.restart()
                while (running) {
                    val i = q.take(1000)
                    if (i != null) u.send(i.type, i.ptsUs, i.data) else if (running) u.send(ScreenUp.PING, 0, null)
                }
                try { u.send(ScreenUp.END, 0, null) } catch (e: Exception) { }
                u.close()
                return
            } catch (e: Exception) {
                PhoneControl.gone(u)
                u?.close()
                if (!running) return
                val now = System.currentTimeMillis()
                if (downSince == 0L) downSince = now
                if (now - downSince > 10_000) { finish("Se perdió la conexión con el PC."); return }
                set(true, "Reconectando con el PC…")
                try { Thread.sleep(500) } catch (e: InterruptedException) { }
            }
        }
    }

    /** Le dice al PC si puede pedir el control. */
    private fun caps(u: ScreenUp) = PhoneControl.tell(u, PhoneGate.CAPS, byteArrayOf(PhoneControl.state(applicationContext, full).toByte()))

    private fun notification(): android.app.Notification {
        val ctl = PhoneControl.active
        val stopCtl = PendingIntent.getService(this, 3, Intent(this, ScreenShareService::class.java).setAction(ACT_STOP_CTL), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, ScreenShareService::class.java).setAction(ACT_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 2, Intent(this, ScreenShareActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, Notif.CH_SHARE)
            .setSmallIcon(R.drawable.ic_stat_screen)
            .setContentTitle(if (ctl) "El PC controla tu móvil" else "Tu pantalla se ve en el PC")
            .setContentText(if (ctl) "Si tocas la pantalla, mandas tú. Bloquear el móvil lo corta." else "Se ve todo lo que hagas, también los avisos.")
            .setContentIntent(open)
            .also { if (ctl) it.addAction(0, "Dejar de controlar", stopCtl) }
            .addAction(0, "Dejar de compartir", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    @Synchronized private fun finish(msg: String) {
        if (finished) return   // parar la captura avisa otra vez de que se ha parado
        finished = true
        running = false
        queue?.close()
        // se deja un momento para que salga el aviso de fin; luego se corta la conexión, que también despierta al hilo que la escucha
        val c = conn
        conn = null
        PhoneControl.gone(c)
        PhoneControl.onChange = null
        Handler(Looper.getMainLooper()).postDelayed({ Thread { c?.close() }.start() }, 400)
        val p = projection
        projection = null
        try { p?.stop() } catch (e: Exception) { }
        val l = displays
        displays = null
        if (l != null) try { (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(l) } catch (e: Exception) { }
        try { wifi?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        wifi = null
        thread?.quitSafely()
        thread = null
        set(false, msg)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { if (running) finish("Se dejó de compartir la pantalla."); super.onDestroy() }
}
