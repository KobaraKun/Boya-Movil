package es.boya.movil

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.PowerManager
import android.util.Base64
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Pide los datos al PC una sola vez para todos los widgets puestos y los pinta. Usa el mismo enlace cifrado que la app. */
object Widgets {
    const val ACT_PLAY = "es.boya.movil.W_PLAY"
    const val ACT_NEXT = "es.boya.movil.W_NEXT"
    const val ACT_PREV = "es.boya.movil.W_PREV"
    const val ACT_REFRESH = "es.boya.movil.W_REFRESH"
    const val ACT_MINUS = "es.boya.movil.W_MINUS"
    const val ACT_PLUS = "es.boya.movil.W_PLUS"

    // qué se sabe del PC
    const val NONE = 0       // aún no se ha preguntado
    const val OK = 1
    const val OFFLINE = 2
    const val DISABLED = 3   // en el PC está apagado «Dejar que el móvil controle el PC»

    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastSync = 0L
    @Volatile private var art: Bitmap? = null
    private var artKey = ""

    // la clase y si es del segundo estilo (fondo morado, barras)
    private val MUSIC = listOf(PcWidget::class.java to false, PcWidgetB::class.java to true)
    private val STATS = listOf(PcStatsWidget::class.java to false, PcStatsWidgetB::class.java to true)

    private fun musicLayout(s: WidgetSize, b: Boolean, h: Int) = when (s) {
        WidgetSize.ROW -> if (b) R.layout.widget_pc_row_b else R.layout.widget_pc_row
        WidgetSize.SMALL -> if (h < 290) R.layout.widget_pc_small else if (b) R.layout.widget_pc_tall_b else R.layout.widget_pc_tall
        WidgetSize.MID -> if (b) R.layout.widget_pc_b else R.layout.widget_pc
        WidgetSize.BIG -> if (b) R.layout.widget_pc_big_b else R.layout.widget_pc_big
    }

    /** Con anillos, muy alto: tarjetas con un anillo cada una. */
    private fun huge(s: WidgetSize, b: Boolean, h: Int) = s == WidgetSize.BIG && !b && h >= 500

    private fun statsLayout(s: WidgetSize, b: Boolean, h: Int) = when (s) {
        WidgetSize.ROW -> if (b) R.layout.widget_stats_row_b else R.layout.widget_stats_row
        WidgetSize.SMALL -> if (b) R.layout.widget_stats_small_b else if (h >= 290) R.layout.widget_stats_tall else R.layout.widget_stats_small
        WidgetSize.MID -> if (b) R.layout.widget_stats_b else R.layout.widget_stats
        WidgetSize.BIG -> if (b) R.layout.widget_stats_big_b else if (huge(s, b, h)) R.layout.widget_stats_huge else R.layout.widget_stats_big
    }

    private fun ids(ctx: Context, c: Class<*>): IntArray = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, c))

    private fun tap(ctx: Context, action: String, req: Int): PendingIntent =
        PendingIntent.getBroadcast(ctx, req, Intent(ctx, PcWidget::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun any(ctx: Context): Boolean = (MUSIC + STATS).any { ids(ctx, it.first).isNotEmpty() }

    /** Los widgets enseñan solo el PC activo. */
    fun follows(store: Store, pcId: String): Boolean {
        val l = store.pcs
        return pcId.isEmpty() || (l.firstOrNull { it.id == store.activeId } ?: l.firstOrNull())?.id == pcId
    }

    private val waiting = AtomicBoolean(false)
    @Volatile private var goneAt = 0L   // al suspenderse, el PC aún contesta un momento: no hay que volver a darlo por encendido

    /** Algo ha cambiado en el PC. Con la pantalla apagada no se hace nada: al desbloquear ya se ponen al día. */
    fun push(ctx: Context) {
        val app = ctx.applicationContext
        val on = (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        if (!on || System.currentTimeMillis() - goneAt < 20_000 || !any(app) || !waiting.compareAndSet(false, true)) return
        exec.execute { waiting.set(false) }   // lo que llegue desde ahora es un cambio nuevo
        sync(app, null, false, force = true)
    }

    /** El PC avisa de que se suspende o se apaga. */
    fun gone(ctx: Context) {
        val app = ctx.applicationContext
        goneAt = System.currentTimeMillis()
        exec.execute {
            if (!any(app)) return@execute
            Store(app).setWidget(OFFLINE, "")
            lastSync = System.currentTimeMillis()
            paint(app)
        }
    }

    /**
     * Manda la acción (si la hay), pide el estado y repinta, todo en segundo plano. `user`: lo ha tocado alguien.
     * `volume`: lo que hay que subir o bajar el volumen. `woke`: se acaba de desbloquear el móvil. `force`: aunque se acabe de preguntar.
     */
    fun sync(ctx: Context, action: String?, user: Boolean, pending: BroadcastReceiver.PendingResult? = null, volume: Double = 0.0, woke: Boolean = false, force: Boolean = false) {
        val app = ctx.applicationContext
        exec.execute {
            try {
                // Android avisa a cada tipo de widget por separado: con una pregunta basta para todos
                if (!user && !force && System.currentTimeMillis() - lastSync < 5000) return@execute
                val music = MUSIC.any { ids(app, it.first).isNotEmpty() }
                val stats = STATS.any { ids(app, it.first).isNotEmpty() }
                if (!music && !stats) return@execute
                val store = Store(app)
                if (store.linked) {
                    if (user && action == null && store.widgetKind != OK) paint(app, true)
                    if (music) loadArt(app, store)
                    fun ask() = try { Remote.widgetData(app, action, stats, if (music) artKey else null) } catch (e: Exception) { null }
                    if (volume != 0.0) try { Remote.widgetVolume(app, volume) } catch (e: Exception) { }
                    var r = ask()
                    if (r == null && woke) { Thread.sleep(2500); r = ask() }   // recién desbloqueado, el Wi-Fi puede estar volviendo
                    if (r == null) store.setWidget(OFFLINE, "")
                    else if (r.optBoolean("disabled", false)) store.setWidget(DISABLED, "")
                    else {
                        val st = r.optJSONObject("state") ?: JSONObject()
                        if (music) takeArt(app, store, st.optString("artKey", ""), r.optString("art", ""))
                        if (stats) {
                            val fill = unknown(st) && action == null && volume == 0.0   // tras tocar un botón no se espera: el siguiente toque iría con retraso
                            keepSys(store, st)
                            if (fill) { store.setWidget(OK, st.toString()); paint(app); fillSys(app, st) }
                        }
                        store.setWidget(OK, st.toString())
                    }
                }
                lastSync = System.currentTimeMillis()
                paint(app)
            } finally { try { pending?.finish() } catch (e: Exception) { } }
        }
    }

    private fun unknown(st: JSONObject): Boolean { val s = st.optJSONObject("sys") ?: return false; return s.optInt("cpu", -1) < 0 || s.optInt("gpu", -1) < 0 }

    /** Lo que el PC aún no sabe se queda como estaba, en vez de poner una raya. */
    private fun keepSys(store: Store, st: JSONObject) {
        val now = st.optJSONObject("sys") ?: return
        val old = try { JSONObject(store.widgetJson).optJSONObject("sys") } catch (e: Exception) { null } ?: return
        for (k in arrayOf("cpu", "gpu")) if (now.optInt(k, -1) < 0 && old.optInt(k, -1) >= 0) now.put(k, old.optInt(k))
    }

    /** El PC mide el uso entre dos lecturas y solo mientras alguien pregunta: a la primera puede no saberlo todavía. */
    private fun fillSys(app: Context, st: JSONObject) {
        for (wait in longArrayOf(800, 1500)) {
            Thread.sleep(wait)
            val more = try { Remote.widgetData(app, null, true, null) } catch (e: Exception) { null }
            st.put("sys", more?.optJSONObject("state")?.optJSONObject("sys") ?: return)
            if (!unknown(st)) return
        }
    }

    // ---------- portada ----------
    private fun artFile(ctx: Context) = File(ctx.cacheDir, "portada.jpg")

    internal fun decode(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth !in 1..1024 || o.outHeight !in 1..1024) return null
        return BitmapFactory.decodeByteArray(b, 0, b.size)
    }

    private fun loadArt(ctx: Context, store: Store) {
        if (art != null || store.artKey.isEmpty()) return
        try { art = decode(artFile(ctx).readBytes()) } catch (e: Exception) { }
        artKey = if (art != null) store.artKey else ""
    }

    private fun takeArt(ctx: Context, store: Store, key: String, data: String) {
        if (key.isNotEmpty() && key == artKey && art != null) return
        art = null
        artKey = ""
        if (key.isNotEmpty() && data.length in 1..300_000) try {
            val b = Base64.decode(data, Base64.DEFAULT)
            art = decode(b)
            if (art != null) { artKey = key; artFile(ctx).writeBytes(b) }
        } catch (e: Exception) { }
        store.artKey = artKey
    }

    /** Recorta la portada en cuadrado y con las esquinas redondeadas (`r`: radio respecto al lado). */
    private fun rounded(src: Bitmap, side: Int, r: Float): Bitmap {
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val k = side.toFloat() / minOf(src.width, src.height)
        val m = Matrix()
        m.setScale(k, k)
        m.postTranslate((side - src.width * k) / 2f, (side - src.height * k) / 2f)
        val sh = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        sh.setLocalMatrix(m)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = sh
        Canvas(out).drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), side * r, side * r, p)
        return out
    }

    /** La portada llenando el widget pequeño, oscurecida por abajo para que se lea el título. Sin portada, un degradado. */
    private fun cover(src: Bitmap?, wDp: Int, hDp: Int, density: Float): Bitmap {
        val k = minOf(density, 900f / maxOf(wDp, hDp))
        val w = (wDp * k).toInt().coerceAtLeast(1)
        val h = (hDp * k).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val box = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (src != null) {
            val z = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
            val m = Matrix()
            m.setScale(z, z)
            m.postTranslate((w - src.width * z) / 2f, (h - src.height * z) / 2f)
            p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { it.setLocalMatrix(m) }
        } else p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF2A1F55.toInt(), 0xFF0E0E16.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(box, 28 * k, 28 * k, p)
        if (src != null) {
            p.shader = LinearGradient(0f, h * 0.25f, 0f, h * 0.85f, 0x000A0A12, 0xEE0A0A12.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(box, 28 * k, 28 * k, p)
        }
        return out
    }

    private fun ring(value: Int, color: Int, thick: Float): Bitmap {
        val n = 220
        val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = n * thick
        val box = RectF(w / 2 + 1, w / 2 + 1, n - w / 2 - 1, n - w / 2 - 1)
        p.style = Paint.Style.STROKE
        p.strokeWidth = w
        p.color = 0x1CFFFFFF
        c.drawArc(box, 0f, 360f, false, p)
        if (value > 0) {
            p.color = color
            p.strokeCap = Paint.Cap.ROUND
            c.drawArc(box, -90f, value.coerceAtMost(100) * 3.6f, false, p)
        }
        return out
    }

    // ---------- pintar ----------
    private fun time(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

    private fun seen(ms: Long): String {
        if (ms <= 0) return "¿Está Boya abierta y en el mismo Wi-Fi?"
        val a = Calendar.getInstance()
        val b = Calendar.getInstance()
        b.timeInMillis = ms
        val today = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        return if (today) "Visto por última vez a las " + time(ms) else "Visto por última vez el " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
    }

    /** Repinta todos los widgets con lo último guardado. `busy`: se está buscando el PC. */
    fun paint(ctx: Context, busy: Boolean = false) {
        val app = ctx.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        val store = Store(app)
        val st = try { JSONObject(store.widgetJson) } catch (e: Exception) { JSONObject() }
        val on = store.linked && (store.widgetKind == OK || store.widgetKind == NONE)
        for ((cls, b) in MUSIC + STATS) {
            val music = MUSIC.any { it.first == cls }
            for (id in ids(app, cls)) {
                // en vertical, el ancho es el mínimo y el alto el máximo de los que da el lanzador
                val o = mgr.getAppWidgetOptions(id)
                val w = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
                val h = o?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
                val size = WidgetSize.of(w, h)
                val rv = RemoteViews(app.packageName, if (music) musicLayout(size, b, h) else statsLayout(size, b, h))
                rv.setViewVisibility(R.id.w_on, if (on) View.VISIBLE else View.GONE)
                rv.setViewVisibility(R.id.w_off, if (on) View.GONE else View.VISIBLE)
                if (!on) off(app, rv, store, busy, size, w)
                else if (music) music(app, rv, st, size, b, w, h)
                else stats(app, rv, store, st, size, b, w, h)
                rv.setOnClickPendingIntent(if (music) R.id.w_root else R.id.s_root, if (store.linked) tap(app, ACT_REFRESH, 4) else open(app))
                mgr.updateAppWidget(id, rv)
            }
        }
    }

    private fun open(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 9, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun off(ctx: Context, rv: RemoteViews, store: Store, busy: Boolean, size: WidgetSize, w: Int) {
        val linked = store.linked
        if (size == WidgetSize.ROW && w in 1 until 200) {   // dos huecos: no cabe la frase
            rv.setTextViewText(R.id.o_title, if (linked) "Sin PC" else "Boya")
            rv.setTextViewText(R.id.o_sub, if (!linked) "Vincular" else if (busy) "Buscando…" else "Reintentar")
            return
        }
        if (size == WidgetSize.MID || size == WidgetSize.BIG) rv.setTextViewText(R.id.o_name, if (linked) store.pcName.ifEmpty { "Tu PC" } else "Boya")
        rv.setTextViewText(R.id.o_title, if (!linked) "Sin vincular" else if (store.widgetKind == DISABLED) "Desactivado en el PC" else "PC apagado o sin conexión")
        // la fila no tiene botón (se toca entera) y el pequeño no tiene segunda línea
        if (size != WidgetSize.SMALL) rv.setTextViewText(R.id.o_sub, if (!linked) "Vincula tu PC desde la app" else if (busy && size == WidgetSize.ROW) "Buscando el PC…" else if (store.widgetKind == DISABLED) "Actívalo en Boya → Ajustes → Boya Móvil" else seen(store.seen))
        if (size == WidgetSize.ROW) return
        rv.setTextViewText(R.id.o_go, if (!linked) (if (size == WidgetSize.SMALL) "Abrir" else "Abrir Boya Móvil") else if (busy) (if (size == WidgetSize.SMALL) "Buscando…" else "Buscando el PC…") else "Reintentar")
        rv.setOnClickPendingIntent(R.id.o_go, if (linked) tap(ctx, ACT_REFRESH, 4) else open(ctx))
    }

    private fun show(rv: RemoteViews, id: Int, v: Boolean) = rv.setViewVisibility(id, if (v) View.VISIBLE else View.GONE)

    private fun music(ctx: Context, rv: RemoteViews, st: JSONObject, size: WidgetSize, b: Boolean, w: Int, h: Int) {
        val name = st.optString("title", "").ifBlank { st.optString("artist", "") }
        val playing = st.optBoolean("has", false) && st.optBoolean("playing", false)
        val has = playing || (st.optBoolean("has", false) && name.isNotBlank())   // en pausa y sin título: un reproductor que ya no tiene nada
        val tall = size == WidgetSize.SMALL && h >= 290   // estrecho y alto: la portada entera arriba y los botones abajo
        if (size == WidgetSize.MID || size == WidgetSize.BIG || tall) rv.setTextViewText(R.id.w_status, if (playing) "Sonando en el PC" else if (has) "En pausa en el PC" else "Música del PC")
        rv.setTextViewText(R.id.w_title, if (has) name.ifBlank { "Sonando" } else if (size == WidgetSize.SMALL && !tall) "Sin música" else "Nada sonando")
        val who = if (has && st.optString("title", "").isNotBlank()) st.optString("artist", "") else ""
        rv.setTextViewText(R.id.w_artist, who)
        show(rv, R.id.w_artist, who.isNotBlank())
        loadArt(ctx, Store(ctx))
        val a = if (has && artKey == st.optString("artKey", "")) art else null
        if (size == WidgetSize.SMALL && !tall) {
            rv.setImageViewBitmap(R.id.w_cover, cover(a, w.coerceAtLeast(110), if (h > 0) h else 180, ctx.resources.displayMetrics.density))
            show(rv, R.id.w_note, a == null)
        } else if (a != null) {
            val small = size == WidgetSize.ROW || (size == WidgetSize.MID && b)
            rv.setImageViewBitmap(R.id.w_art, rounded(a, if (size == WidgetSize.ROW) 200 else if (small) 340 else 540, if (size == WidgetSize.ROW) 0.24f else if (small) 0.19f else 0.115f))
        } else rv.setImageViewResource(R.id.w_art, R.drawable.ic_w_art)
        rv.setImageViewResource(R.id.w_play, if (playing) R.drawable.ic_w_pause_d else R.drawable.ic_w_play_d)
        rv.setOnClickPendingIntent(R.id.w_play, tap(ctx, ACT_PLAY, 2))
        rv.setOnClickPendingIntent(R.id.w_next, tap(ctx, ACT_NEXT, 3))
        if (size != WidgetSize.ROW) rv.setOnClickPendingIntent(R.id.w_prev, tap(ctx, ACT_PREV, 1))
        when (size) {
            WidgetSize.ROW -> { show(rv, R.id.w_text, w == 0 || w >= 200); show(rv, R.id.w_next, w == 0 || w >= 280) }   // en dos huecos solo caben la portada y el botón
            WidgetSize.SMALL -> if (tall) { volume(ctx, rv, st, ""); show(rv, R.id.w_volrow, h >= 370) } else { show(rv, R.id.w_prev, w >= 240); show(rv, R.id.w_next, w >= 200) }
            WidgetSize.MID -> if (!b) rv.setInt(R.id.w_title, "setMaxLines", if (h in 1 until 165) 1 else 2)   // dos líneas solo si es alto; si no, pisaría los botones
            WidgetSize.BIG -> volume(ctx, rv, st, "Volumen ")
        }
    }

    private fun volume(ctx: Context, rv: RemoteViews, st: JSONObject, label: String) {
        val v = st.optDouble("vol", -1.0)
        rv.setTextViewText(R.id.w_vol, if (v < 0) "" else if (st.optBoolean("mute", false)) (if (label.isEmpty()) "Silencio" else "Silenciado") else "$label${Math.round(v * 100)} %")
        rv.setOnClickPendingIntent(R.id.w_minus, tap(ctx, ACT_MINUS, 5))
        rv.setOnClickPendingIntent(R.id.w_plus, tap(ctx, ACT_PLUS, 6))
    }

    private fun stats(ctx: Context, rv: RemoteViews, store: Store, st: JSONObject, size: WidgetSize, bars: Boolean, w: Int, h: Int) {
        val sys = st.optJSONObject("sys")
        fun n(k: String) = sys?.optInt(k, -1) ?: -1
        val bat = st.optInt("bat", -1)
        val vals = intArrayOf(n("cpu"), n("ram"), n("gpu"), bat)
        val texts = intArrayOf(R.id.s_cpu, R.id.s_ram, R.id.s_gpu, R.id.s_bat)
        for (i in vals.indices) rv.setTextViewText(texts[i], if (vals[i] < 0) "–" else if (bars && size == WidgetSize.MID) "${vals[i]} %" else "${vals[i]}")
        if (bars || (size == WidgetSize.BIG && !huge(size, bars, h))) {
            val b = intArrayOf(R.id.p_cpu, R.id.p_ram, R.id.p_gpu, R.id.p_bat)
            for (i in vals.indices) rv.setProgressBar(b[i], 100, vals[i].coerceIn(0, 100), false)
        } else {
            val rings = intArrayOf(R.id.r_cpu, R.id.r_ram, R.id.r_gpu, R.id.r_bat)
            val colors = intArrayOf(0xFF9B7BFF.toInt(), 0xFF6AA8FF.toInt(), 0xFFFBBF24.toInt(), 0xFF34D399.toInt())
            for (i in vals.indices) rv.setImageViewBitmap(rings[i], ring(vals[i], colors[i], if (size == WidgetSize.ROW) 0.12f else 0.1f))
        }
        if (size == WidgetSize.ROW) {   // si es estrecha, lo que quepa
            show(rv, R.id.i_ram, w == 0 || w >= 200)
            show(rv, R.id.i_gpu, w == 0 || w >= 280)
            val d = ctx.resources.displayMetrics.density
            if (w in 1 until 200) rv.setViewPadding(R.id.s_root, (7 * d).toInt(), (10 * d).toInt(), (7 * d).toInt(), (10 * d).toInt())
            return
        }
        if (size == WidgetSize.SMALL) return
        rv.setTextViewText(R.id.s_name, store.pcName.ifEmpty { "Tu PC" })
        rv.setTextViewText(R.id.s_time, if (store.widgetKind == OK) time(store.widgetAt) else "")
        if (size == WidgetSize.MID && bars) return
        val d = LiveData.of(st)
        val used = sys?.optDouble("ramUsed", -1.0) ?: -1.0
        val temp = n("temp")
        rv.setTextViewText(R.id.n_cpu, d.ghz.ifEmpty { if (vals[0] < 0) "" else "En uso" })
        rv.setTextViewText(R.id.n_ram, if (size == WidgetSize.BIG) d.ramNote else if (used > 0) String.format(java.util.Locale.getDefault(), "%.1f GB", used) else "")
        rv.setTextViewText(R.id.n_gpu, if (temp > 0) "$temp °C" else "")
        rv.setTextViewText(R.id.n_bat, if (bat < 0) "" else if (st.optBoolean("chg", false)) "Cargando" else "Sin enchufar")
        if (size != WidgetSize.BIG) return
        val units = intArrayOf(R.id.u_cpu, R.id.u_ram, R.id.u_gpu, R.id.u_bat)
        for (i in vals.indices) show(rv, units[i], vals[i] >= 0)
        show(rv, R.id.s_net, h >= 370 && (d.down != null || d.ping >= 0))
        rv.setTextViewText(R.id.x_dn, d.down?.value ?: "–")
        rv.setTextViewText(R.id.x_dn_u, d.down?.unit ?: "")
        rv.setTextViewText(R.id.x_up, d.up?.value ?: "–")
        rv.setTextViewText(R.id.x_up_u, d.up?.unit ?: "")
        rv.setTextViewText(R.id.x_ping, if (d.ping >= 0) "${d.ping}" else "–")
        rv.setTextViewText(R.id.x_ping_u, if (d.ping >= 0) "ms" else "")
    }
}
