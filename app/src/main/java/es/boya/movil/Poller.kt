package es.boya.movil

import android.content.Context
import org.json.JSONObject
import java.util.UUID

/**
 * Canal de vuelta PC → móvil. Una petición «poll» se queda esperando en Boya (hasta ~25 s) y vuelve
 * al instante cuando el PC tiene una orden (sonar, descartar, responder, texto). Después se repite.
 * Con varios PC vinculados hay una espera por cada uno. Funciona mientras el servicio de avisos esté activo.
 */
object Poller {
    private var gen = 0
    private val threads = HashMap<String, Thread>()   // id del PC → hilo

    @Synchronized
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        val ids = Store(app).pcs.map { it.id }.toSet()
        for ((id, t) in threads.toList()) if (!t.isAlive || id !in ids) { if (id !in ids) t.interrupt(); threads.remove(id) }
        for (id in ids) {
            if (threads[id]?.isAlive == true) continue
            val g = gen
            threads[id] = Thread({ loop(app, g, id) }, "boya-poll-$id").also { it.isDaemon = true; it.start() }
        }
    }

    @Synchronized
    fun stop() {
        gen++
        threads.values.forEach { it.interrupt() }
        threads.clear()
    }

    @Synchronized
    private fun current(g: Int, id: String): Boolean = g == gen && threads[id]?.let { it === Thread.currentThread() } == true

    private fun pause(ms: Long) {
        try { Thread.sleep(ms) } catch (e: InterruptedException) { /* se está parando */ }
    }

    private fun loop(ctx: Context, g: Int, id: String) {
        var rejected = 0
        var fails = 0
        while (current(g, id)) {
            val store = Store(ctx)
            val pc = store.pcs.firstOrNull { it.id == id }
            if (pc == null) return
            if (!pc.valid || !store.commands) { pause(15_000); continue }
            val key = try { Crypto.keyBytes(pc.key) } catch (e: Exception) { pause(30_000); continue }
            val json = JSONObject().put("id", UUID.randomUUID().toString()).put("type", "poll")
            Device.fill(ctx, json)
            val mine = Widgets.follows(store, id)
            if (mine) json.put("w", Widgets.any(ctx))   // con widgets puestos, el PC avisa cuando cambia la música
            val r = Net.post(key, pc.hostList, pc.port, pc.lastHost, json, 35_000)
            if (!current(g, id)) break
            when (r.code) {
                200 -> {
                    rejected = 0
                    fails = 0
                    store.updatePc(id, r.host, "")
                    if (mine && store.widgetKind == Widgets.OFFLINE) Widgets.push(ctx)   // el PC ha vuelto
                    val cmds = r.json?.optJSONArray("cmds")
                    if (cmds != null && cmds.length() > 0) {
                        try { Commands.handle(ctx, cmds, id) } catch (e: Exception) { /* una orden mala no para el canal */ }
                    }
                }
                400 -> {
                    // Un Boya antiguo (anterior a 0.8) no conoce «poll»: se deja de insistir tanto.
                    rejected++
                    pause(if (rejected >= 3) 300_000 else 5_000)
                }
                401 -> pause(60_000)
                429 -> pause(10_000)
                else -> {
                    fails++
                    if (fails == 2 && mine && store.widgetKind == Widgets.OK) Widgets.push(ctx)   // ya no contesta: que el widget no diga que sigue sonando
                    pause(minOf(5_000L * fails, 30_000L))
                }
            }
        }
    }
}
