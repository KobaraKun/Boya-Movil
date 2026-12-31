package es.boya.movil

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Widgets de la pantalla de inicio. Hay cuatro (dos de música y dos de equipo) y todos los pinta [Widgets].
 * Las clases A conservan el nombre de siempre para que los widgets ya puestos sigan funcionando al actualizar.
 */
open class PcWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        Widgets.paint(ctx)                      // al instante, con lo último que se supo
        Widgets.sync(ctx, null, false, goAsync())
    }

    /** Al cambiarlo de tamaño. */
    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, options: Bundle) = Widgets.paint(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val act = when (intent.action) {
            Widgets.ACT_PLAY -> "playpause"
            Widgets.ACT_NEXT -> "next"
            Widgets.ACT_PREV -> "prev"
            Widgets.ACT_REFRESH, Widgets.ACT_MINUS, Widgets.ACT_PLUS -> null
            else -> return
        }
        val step = when (intent.action) { Widgets.ACT_MINUS -> -0.05; Widgets.ACT_PLUS -> 0.05; else -> 0.0 }
        Widgets.sync(ctx, act, true, goAsync(), step)
    }
}

class PcWidgetB : PcWidget()
class PcStatsWidget : PcWidget()
class PcStatsWidgetB : PcWidget()
