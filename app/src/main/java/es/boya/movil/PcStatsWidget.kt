package es.boya.movil

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONObject
import java.util.concurrent.Executors

/** Widget «Equipo»: procesador, memoria, batería y gráfica del PC (con la temperatura si Windows la da). Se actualiza al tocarlo. */
class PcStatsWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        paint(ctx, mgr, ids, null, false)
        sync(ctx, goAsync())
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACT_REFRESH) sync(ctx, goAsync())
    }

    companion object {
        const val ACT_REFRESH = "es.boya.movil.WS_REFRESH"
        private val exec = Executors.newSingleThreadExecutor()

        private fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, PcStatsWidget::class.java))

        private fun cell(rv: RemoteViews, v: Int, valId: Int, barId: Int, noteId: Int, value: Int, note: String) {
            rv.setTextViewText(valId, if (value >= 0) "$value %" else "–")
            rv.setProgressBar(barId, 100, value.coerceIn(0, 100), false)
            rv.setTextViewText(noteId, note)
        }

        fun paint(ctx: Context, mgr: AppWidgetManager, ids: IntArray, state: JSONObject?, tried: Boolean) {
            val linked = Store(ctx).linked
            val rv = RemoteViews(ctx.packageName, R.layout.widget_stats)
            rv.setTextViewText(R.id.s_status, when {
                !linked -> "Boya · sin vincular"
                state != null -> "Boya · Equipo (toca para actualizar)"
                tried -> "Boya · PC no disponible"
                else -> "Boya · Equipo"
            })
            val sys = state?.optJSONObject("sys")
            val bat = state?.optInt("bat", -1) ?: -1
            val chg = state?.optBoolean("chg", false) == true
            val temp = sys?.optInt("temp", -1) ?: -1
            cell(rv, 0, R.id.s_cpu, R.id.p_cpu, R.id.n_cpu, sys?.optInt("cpu", -1) ?: -1, "")
            cell(rv, 0, R.id.s_ram, R.id.p_ram, R.id.n_ram, sys?.optInt("ram", -1) ?: -1, "")
            cell(rv, 0, R.id.s_bat, R.id.p_bat, R.id.n_bat, bat, if (bat >= 0) (if (chg) "Cargando" else "En batería") else "")
            cell(rv, 0, R.id.s_gpu, R.id.p_gpu, R.id.n_gpu, sys?.optInt("gpu", -1) ?: -1, if (temp > 0) "$temp °C" else "")
            val pi = PendingIntent.getBroadcast(ctx, 7, Intent(ctx, PcStatsWidget::class.java).setAction(ACT_REFRESH), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            rv.setOnClickPendingIntent(R.id.s_root, pi)
            for (id in ids) mgr.updateAppWidget(id, rv)
        }

        fun sync(ctx: Context, pending: BroadcastReceiver.PendingResult?) {
            val app = ctx.applicationContext
            exec.execute {
                try {
                    val all = ids(app)
                    if (all.isEmpty()) return@execute
                    var st: JSONObject? = null
                    if (Store(app).linked) st = try { Remote.widgetSync(app, null, true) } catch (e: Exception) { null }
                    paint(app, AppWidgetManager.getInstance(app), all, st, true)
                } finally { try { pending?.finish() } catch (e: Exception) { } }
            }
        }
    }
}
