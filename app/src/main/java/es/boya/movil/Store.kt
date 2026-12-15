package es.boya.movil

import android.content.Context
import android.content.SharedPreferences

/** Ajustes guardados en el almacenamiento privado de la app (sin copia de seguridad: allowBackup=false). */
class Store(ctx: Context) {
    private val p: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("boya", Context.MODE_PRIVATE)

    var key: String
        get() = p.getString("key", "") ?: ""
        set(v) { p.edit().putString("key", v).apply() }

    var hosts: String
        get() = p.getString("hosts", "") ?: ""
        set(v) { p.edit().putString("hosts", v).apply() }

    var port: Int
        get() = p.getInt("port", 47625)
        set(v) { p.edit().putInt("port", v).apply() }

    var pcName: String
        get() = p.getString("pcName", "") ?: ""
        set(v) { p.edit().putString("pcName", v).apply() }

    var lastHost: String
        get() = p.getString("lastHost", "") ?: ""
        set(v) { p.edit().putString("lastHost", v).apply() }

    var enabled: Boolean
        get() = p.getBoolean("enabled", true)
        set(v) { p.edit().putBoolean("enabled", v).apply() }

    /** Avisos «fijos» (de apps que mantienen una notificación permanente). Por defecto no se envían. */
    var ongoing: Boolean
        get() = p.getBoolean("ongoing", false)
        set(v) { p.edit().putBoolean("ongoing", v).apply() }

    /** Permite que Boya mande órdenes a este móvil (sonar, descartar, responder, enviar textos). */
    var commands: Boolean
        get() = p.getBoolean("commands", true)
        set(v) { p.edit().putBoolean("commands", v).apply() }

    var repo: String
        get() = p.getString("repo", "") ?: ""
        set(v) { p.edit().putString("repo", v).apply() }

    var blocked: Set<String>
        get() = p.getStringSet("blocked", emptySet())?.toSet() ?: emptySet()
        set(v) { p.edit().putStringSet("blocked", HashSet(v)).apply() }

    val hostList: List<String>
        get() = hosts.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val linked: Boolean
        get() = Crypto.validKey(key) && hostList.isNotEmpty()

    fun unlink() {
        p.edit().remove("key").remove("hosts").remove("lastHost").remove("pcName").apply()
    }
}
