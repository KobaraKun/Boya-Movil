package es.boya.movil

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.util.concurrent.Executors

/** Widget de la pantalla de inicio: batería del PC, lo que suena y anterior / pausa / siguiente. Usa el mismo enlace cifrado que la app. */
class PcWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        paint(ctx, mgr, ids, null, false)   // primero se ve algo al instante
        sync(ctx, null, goAsync())
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val act = when (intent.action) {
            ACT_PLAY -> "playpause"
            ACT_NEXT -> "next"
            ACT_PREV -> "prev"
            ACT_REFRESH -> ""
            else -> return
        }
        sync(ctx, act.ifEmpty { null }, goAsync())
    }

    companion object {
        const val ACT_PLAY = "es.boya.movil.W_PLAY"
        const val ACT_NEXT = "es.boya.movil.W_NEXT"
        const val ACT_PREV = "es.boya.movil.W_PREV"
        const val ACT_REFRESH = "es.boya.movil.W_REFRESH"
        private val exec = Executors.newSingleThreadExecutor()

        private fun ids(ctx: Context): IntArray {
            val mgr = AppWidgetManager.getInstance(ctx)
            return mgr.getAppWidgetIds(ComponentName(ctx, PcWidget::class.java))
        }

        private fun pi(ctx: Context, action: String, req: Int): PendingIntent =
            PendingIntent.getBroadcast(ctx, req, Intent(ctx, PcWidget::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** Actualiza todos los widgets. state == null → sin datos (PC no disponible o sin vincular). */
        fun paint(ctx: Context, mgr: AppWidgetManager, ids: IntArray, state: org.json.JSONObject?, tried: Boolean) {
            val linked = Store(ctx).linked
            val rv = RemoteViews(ctx.packageName, R.layout.widget_pc)
            val has = state?.optBoolean("has", false) == true
            val bat = state?.optInt("bat", -1) ?: -1
            rv.setTextViewText(R.id.w_status, when {
                !linked -> "Boya · sin vincular"
                state != null -> "Boya · PC conectado"
                tried -> "Boya · PC no disponible"
                else -> "Boya · PC"
            })
            rv.setTextViewText(R.id.w_bat, if (bat >= 0) (if (state?.optBoolean("chg", false) == true) "⚡ $bat %" else "$bat %") else "")
            rv.setTextViewText(R.id.w_title, if (has) state!!.optString("title", "").ifBlank { "Sonando" } else if (linked) "Nada sonando" else "Abre la app para vincular")
            rv.setTextViewText(R.id.w_artist, if (has) state!!.optString("artist", "") else "")
            rv.setImageViewResource(R.id.w_play, if (state?.optBoolean("playing", false) == true) R.drawable.ic_w_pause else R.drawable.ic_w_play)
            rv.setOnClickPendingIntent(R.id.w_prev, pi(ctx, ACT_PREV, 1))
            rv.setOnClickPendingIntent(R.id.w_play, pi(ctx, ACT_PLAY, 2))
            rv.setOnClickPendingIntent(R.id.w_next, pi(ctx, ACT_NEXT, 3))
            rv.setOnClickPendingIntent(R.id.w_root, pi(ctx, ACT_REFRESH, 4))
            for (id in ids) mgr.updateAppWidget(id, rv)
        }

        /** Manda la acción (si la hay), pide el estado y repinta, todo en segundo plano. */
        fun sync(ctx: Context, action: String?, pending: android.content.BroadcastReceiver.PendingResult? = null) {
            val app = ctx.applicationContext
            exec.execute {
                try {
                    val mgr = AppWidgetManager.getInstance(app)
                    val all = ids(app)
                    if (all.isEmpty()) return@execute
                    var st: org.json.JSONObject? = null
                    if (Store(app).linked) st = try { Remote.widgetSync(app, action) } catch (e: Exception) { null }
                    paint(app, mgr, all, st, true)
                } finally { try { pending?.finish() } catch (e: Exception) { } }
            }
        }

    }
}
