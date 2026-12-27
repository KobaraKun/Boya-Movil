package es.boya.movil

import android.content.Context
import android.content.SharedPreferences

/** Ajustes guardados en el almacenamiento privado de la app (sin copia de seguridad: allowBackup=false). */
class Store(ctx: Context) {
    private val p: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("boya", Context.MODE_PRIVATE)

    // ---- Varios PC: cada PC vinculado tiene su clave, sus direcciones y si recibe los avisos. Los campos de abajo
    //      (key, hosts, port, pcName, lastHost) siempre son los del PC «activo», el que usan el control remoto y los widgets. ----
    class Pc(val id: String, var key: String, var hosts: String, var port: Int, var name: String, var lastHost: String, var notify: Boolean) {
        val hostList: List<String> get() = hosts.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val valid: Boolean get() = Crypto.validKey(key) && hostList.isNotEmpty()
    }

    private fun readPcs(): MutableList<Pc> {
        val out = ArrayList<Pc>()
        val raw = p.getString("pcs", null)
        if (raw != null) {
            try {
                val a = org.json.JSONArray(raw)
                for (i in 0 until minOf(a.length(), 8)) {
                    val o = a.optJSONObject(i) ?: continue
                    out.add(Pc(o.optString("id"), o.optString("key"), o.optString("hosts"), o.optInt("port", 47625), o.optString("name"), o.optString("lastHost"), o.optBoolean("notify", true)))
                }
            } catch (e: Exception) { }
            return out
        }
        // migración: un solo PC guardado con la versión anterior
        val k = p.getString("key", "") ?: ""
        if (k.isNotEmpty()) out.add(Pc("pc1", k, p.getString("hosts", "") ?: "", p.getInt("port", 47625), p.getString("pcName", "") ?: "", p.getString("lastHost", "") ?: "", true))
        return out
    }

    private fun writePcs(l: List<Pc>) {
        val a = org.json.JSONArray()
        for (c in l) a.put(org.json.JSONObject().put("id", c.id).put("key", c.key).put("hosts", c.hosts).put("port", c.port).put("name", c.name).put("lastHost", c.lastHost).put("notify", c.notify))
        p.edit().putString("pcs", a.toString()).remove("key").remove("hosts").remove("pcName").remove("lastHost").apply()
    }

    val pcs: List<Pc> get() = readPcs()

    var activeId: String
        get() = p.getString("activePc", "") ?: ""
        set(v) { if (v != activeId) clearWidget(); p.edit().putString("activePc", v).apply() }

    private fun activePc(l: List<Pc> = readPcs()): Pc? = l.firstOrNull { it.id == activeId } ?: l.firstOrNull()

    companion object { private val LOCK = Any() }

    private fun editActive(f: (Pc) -> Unit) = synchronized(LOCK) {
        val l = readPcs()
        val c = activePc(l)
        if (c != null) { f(c); writePcs(l) }
    }

    /** Vincula un PC (o actualiza uno ya vinculado con la misma clave) y lo deja como activo. */
    fun addPc(key: String, hosts: String, port: Int, name: String, lastHost: String) = synchronized(LOCK) {
        val l = readPcs()
        val old = l.firstOrNull { it.key == key }
        val c = old ?: Pc("pc" + System.currentTimeMillis().toString(36), key, hosts, port, name, lastHost, true).also { l.add(it) }
        c.hosts = hosts; c.port = port; c.name = name; c.lastHost = lastHost
        while (l.size > 5) l.removeAt(0)
        writePcs(l)
        activeId = c.id
    }

    fun removePc(id: String) = synchronized(LOCK) {
        val l = readPcs(); l.removeAll { it.id == id }
        writePcs(l)
        if (activeId == id) activeId = l.firstOrNull()?.id ?: ""
    }

    fun setNotify(id: String, v: Boolean) = synchronized(LOCK) {
        val l = readPcs(); l.firstOrNull { it.id == id }?.notify = v; writePcs(l)
    }

    fun updatePc(id: String, host: String, name: String) = synchronized(LOCK) {
        val l = readPcs(); val c = l.firstOrNull { it.id == id }
        if (c != null) {
            if (host.isNotEmpty()) c.lastHost = host
            if (name.isNotEmpty()) c.name = name
            writePcs(l)
        }
    }

    var key: String
        get() = activePc()?.key ?: ""
        set(v) { editActive { it.key = v } }

    var hosts: String
        get() = activePc()?.hosts ?: ""
        set(v) { editActive { it.hosts = v } }

    var port: Int
        get() = activePc()?.port ?: 47625
        set(v) { editActive { it.port = v } }

    var pcName: String
        get() = activePc()?.name ?: ""
        set(v) { editActive { it.name = v } }

    var lastHost: String
        get() = activePc()?.lastHost ?: ""
        set(v) { editActive { it.lastHost = v } }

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

    // ---- widgets: lo último que se supo del PC activo ----
    val widgetKind: Int get() = p.getInt("wKind", 0)
    val widgetAt: Long get() = p.getLong("wAt", 0L)
    val widgetJson: String get() = p.getString("wJson", "") ?: ""
    /** Última vez que el PC contestó a un widget. */
    val seen: Long get() = p.getLong("seen", 0L)
    var artKey: String
        get() = p.getString("wArt", "") ?: ""
        set(v) { p.edit().putString("wArt", v).apply() }

    fun setWidget(kind: Int, json: String) {
        val now = System.currentTimeMillis()
        val e = p.edit().putInt("wKind", kind).putString("wJson", json).putLong("wAt", now)
        if (kind != Widgets.OFFLINE) e.putLong("seen", now)
        e.apply()
    }

    /** Al cambiar de PC activo, lo guardado era del otro. */
    fun clearWidget() { p.edit().remove("wKind").remove("wJson").remove("wAt").remove("seen").remove("wArt").apply() }

    var repo: String
        get() = p.getString("repo", "") ?: ""
        set(v) { p.edit().putString("repo", v).apply() }

    var blocked: Set<String>
        get() = p.getStringSet("blocked", emptySet())?.toSet() ?: emptySet()
        set(v) { p.edit().putStringSet("blocked", HashSet(v)).apply() }

    val hostList: List<String>
        get() = hosts.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val linked: Boolean
        get() = activePc()?.valid == true

    /** Desvincula el PC activo. */
    fun unlink() { activePc()?.let { removePc(it.id) } }
}
