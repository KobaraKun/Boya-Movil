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
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.Base64
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.Executors

/** Pide los datos al PC una sola vez para todos los widgets puestos y los pinta. Usa el mismo enlace cifrado que la app. */
object Widgets {
    const val ACT_PLAY = "es.boya.movil.W_PLAY"
    const val ACT_NEXT = "es.boya.movil.W_NEXT"
    const val ACT_PREV = "es.boya.movil.W_PREV"
    const val ACT_REFRESH = "es.boya.movil.W_REFRESH"

    // qué se sabe del PC
    const val NONE = 0       // aún no se ha preguntado
    const val OK = 1
    const val OFFLINE = 2
    const val DISABLED = 3   // en el PC está apagado «Dejar que el móvil controle el PC»

    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var lastSync = 0L
    @Volatile private var art: Bitmap? = null
    private var artKey = ""

    private val MUSIC = listOf(PcWidget::class.java to R.layout.widget_pc, PcWidgetB::class.java to R.layout.widget_pc_b)
    private val STATS = listOf(PcStatsWidget::class.java to R.layout.widget_stats, PcStatsWidgetB::class.java to R.layout.widget_stats_b)

    private fun ids(ctx: Context, c: Class<*>): IntArray = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, c))

    private fun tap(ctx: Context, action: String, req: Int): PendingIntent =
        PendingIntent.getBroadcast(ctx, req, Intent(ctx, PcWidget::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Manda la acción (si la hay), pide el estado y repinta, todo en segundo plano. `user`: lo ha tocado alguien. */
    fun sync(ctx: Context, action: String?, user: Boolean, pending: BroadcastReceiver.PendingResult? = null) {
        val app = ctx.applicationContext
        exec.execute {
            try {
                // Android avisa a cada tipo de widget por separado: con una pregunta basta para todos
                if (!user && System.currentTimeMillis() - lastSync < 5000) return@execute
                val music = MUSIC.any { ids(app, it.first).isNotEmpty() }
                val stats = STATS.any { ids(app, it.first).isNotEmpty() }
                if (!music && !stats) return@execute
                val store = Store(app)
                if (store.linked) {
                    if (user && action == null && store.widgetKind != OK) paint(app, true)
                    if (music) loadArt(app, store)
                    val r = try { Remote.widgetData(app, action, stats, if (music) artKey else null) } catch (e: Exception) { null }
                    if (r == null) store.setWidget(OFFLINE, "")
                    else if (r.optBoolean("disabled", false)) store.setWidget(DISABLED, "")
                    else {
                        val st = r.optJSONObject("state") ?: JSONObject()
                        if (music) takeArt(app, store, st.optString("artKey", ""), r.optString("art", ""))
                        store.setWidget(OK, st.toString())
                    }
                }
                lastSync = System.currentTimeMillis()
                paint(app)
            } finally { try { pending?.finish() } catch (e: Exception) { } }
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

    private fun ring(value: Int, color: Int): Bitmap {
        val n = 220
        val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = n * 0.1f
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
        for ((cls, layout) in MUSIC + STATS) {
            val all = ids(app, cls)
            if (all.isEmpty()) continue
            val rv = RemoteViews(app.packageName, layout)
            val music = layout == R.layout.widget_pc || layout == R.layout.widget_pc_b
            val on = store.linked && (store.widgetKind == OK || store.widgetKind == NONE)
            rv.setViewVisibility(R.id.w_on, if (on) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.w_off, if (on) View.GONE else View.VISIBLE)
            if (!on) off(app, rv, store, busy)
            else if (music) music(app, rv, st, layout == R.layout.widget_pc_b)
            else stats(rv, store, st, layout == R.layout.widget_stats_b)
            rv.setOnClickPendingIntent(if (music) R.id.w_root else R.id.s_root, tap(app, ACT_REFRESH, 4))
            for (id in all) {
                if (layout == R.layout.widget_pc) {     // título en dos líneas, solo si el widget es alto; si no, pisaría los botones
                    val h = mgr.getAppWidgetOptions(id)?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
                    rv.setInt(R.id.w_title, "setMaxLines", if (h in 1 until 165) 1 else 2)
                }
                mgr.updateAppWidget(id, rv)
            }
        }
    }

    private fun off(ctx: Context, rv: RemoteViews, store: Store, busy: Boolean) {
        val linked = store.linked
        rv.setTextViewText(R.id.o_name, if (linked) store.pcName.ifEmpty { "Tu PC" } else "Boya")
        rv.setTextViewText(R.id.o_title, if (!linked) "Sin vincular" else if (store.widgetKind == DISABLED) "Desactivado en el PC" else "PC apagado o sin conexión")
        rv.setTextViewText(R.id.o_sub, if (!linked) "Vincula tu PC desde la app" else if (store.widgetKind == DISABLED) "Actívalo en Boya → Ajustes → Boya Móvil" else seen(store.seen))
        rv.setTextViewText(R.id.o_go, if (!linked) "Abrir Boya Móvil" else if (busy) "Buscando el PC…" else "Reintentar")
        val open = PendingIntent.getActivity(ctx, 9, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        rv.setOnClickPendingIntent(R.id.o_go, if (linked) tap(ctx, ACT_REFRESH, 4) else open)
    }

    private fun music(ctx: Context, rv: RemoteViews, st: JSONObject, small: Boolean) {
        val has = st.optBoolean("has", false)
        val playing = has && st.optBoolean("playing", false)
        rv.setTextViewText(R.id.w_status, if (playing) "Sonando en el PC" else if (has) "En pausa en el PC" else "Música del PC")
        rv.setTextViewText(R.id.w_title, if (has) st.optString("title", "").ifBlank { "Sonando" } else "Nada sonando")
        rv.setTextViewText(R.id.w_artist, if (has) st.optString("artist", "") else "")
        loadArt(ctx, Store(ctx))
        val a = art
        if (has && a != null && artKey == st.optString("artKey", "")) rv.setImageViewBitmap(R.id.w_art, rounded(a, if (small) 340 else 540, if (small) 0.19f else 0.115f))
        else rv.setImageViewResource(R.id.w_art, R.drawable.ic_w_art)
        rv.setImageViewResource(R.id.w_play, if (playing) R.drawable.ic_w_pause_d else R.drawable.ic_w_play_d)
        rv.setOnClickPendingIntent(R.id.w_prev, tap(ctx, ACT_PREV, 1))
        rv.setOnClickPendingIntent(R.id.w_play, tap(ctx, ACT_PLAY, 2))
        rv.setOnClickPendingIntent(R.id.w_next, tap(ctx, ACT_NEXT, 3))
    }

    private fun stats(rv: RemoteViews, store: Store, st: JSONObject, bars: Boolean) {
        val sys = st.optJSONObject("sys")
        fun n(k: String) = sys?.optInt(k, -1) ?: -1
        val bat = st.optInt("bat", -1)
        rv.setTextViewText(R.id.s_name, store.pcName.ifEmpty { "Tu PC" })
        rv.setTextViewText(R.id.s_time, if (store.widgetKind == OK) time(store.widgetAt) else "")
        val vals = intArrayOf(n("cpu"), n("ram"), n("gpu"), bat)
        val texts = intArrayOf(R.id.s_cpu, R.id.s_ram, R.id.s_gpu, R.id.s_bat)
        for (i in vals.indices) rv.setTextViewText(texts[i], if (vals[i] < 0) "–" else if (bars) "${vals[i]} %" else "${vals[i]}")
        if (bars) {
            val b = intArrayOf(R.id.p_cpu, R.id.p_ram, R.id.p_gpu, R.id.p_bat)
            for (i in vals.indices) rv.setProgressBar(b[i], 100, vals[i].coerceIn(0, 100), false)
            return
        }
        val rings = intArrayOf(R.id.r_cpu, R.id.r_ram, R.id.r_gpu, R.id.r_bat)
        val colors = intArrayOf(0xFF9B7BFF.toInt(), 0xFF6AA8FF.toInt(), 0xFFFBBF24.toInt(), 0xFF34D399.toInt())
        for (i in vals.indices) rv.setImageViewBitmap(rings[i], ring(vals[i], colors[i]))
        val used = sys?.optDouble("ramUsed", -1.0) ?: -1.0
        val temp = n("temp")
        rv.setTextViewText(R.id.n_ram, if (used > 0) String.format(java.util.Locale.getDefault(), "%.1f GB", used) else "")
        rv.setTextViewText(R.id.n_gpu, if (temp > 0) "$temp °C" else "")
        rv.setTextViewText(R.id.n_bat, if (bat < 0) "" else if (st.optBoolean("chg", false)) "Cargando" else "Sin enchufar")
    }
}
