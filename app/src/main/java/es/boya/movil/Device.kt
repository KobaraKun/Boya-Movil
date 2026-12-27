package es.boya.movil

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.json.JSONObject

/** Estado del móvil que se manda a Boya junto a cada mensaje (batería, carga y si está sonando). */
object Device {
    fun fill(ctx: Context, json: JSONObject) {
        try {
            val i = ctx.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                if (level >= 0 && scale > 0) json.put("bat", (level * 100 / scale).coerceIn(0, 100))
                json.put("chg", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
            }
        } catch (e: Exception) {
            // sin datos de batería
        }
        json.put("ring", Ring.active)
    }

    /** El nombre que le has puesto al móvil («Galaxy S25 Ultra»), o el modelo si no hay. */
    fun name(ctx: Context): String = try {
        android.provider.Settings.Global.getString(ctx.contentResolver, "device_name")?.trim()?.take(40)?.ifEmpty { null }
    } catch (e: Exception) { null } ?: android.os.Build.MODEL
}
