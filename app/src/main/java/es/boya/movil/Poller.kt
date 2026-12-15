package es.boya.movil

import android.content.Context
import org.json.JSONObject
import java.util.UUID

/**
 * Canal de vuelta PC → móvil. Una petición «poll» se queda esperando en Boya (hasta ~25 s) y vuelve
 * al instante cuando el PC tiene una orden (sonar, descartar, responder, texto). Después se repite.
 * Funciona mientras el servicio de avisos esté activo; con el móvil en reposo profundo puede tardar.
 */
object Poller {
    private var gen = 0
    private var thread: Thread? = null

    @Synchronized
    fun start(ctx: Context) {
        if (thread?.isAlive == true) return
        gen++
        val g = gen
        val app = ctx.applicationContext
        thread = Thread({ loop(app, g) }, "boya-poll").also { it.isDaemon = true; it.start() }
    }

    @Synchronized
    fun stop() {
        gen++
        thread?.interrupt()
        thread = null
    }

    @Synchronized
    private fun current(g: Int): Boolean = g == gen

    private fun pause(ms: Long) {
        try { Thread.sleep(ms) } catch (e: InterruptedException) { /* se está parando */ }
    }

    private fun loop(ctx: Context, g: Int) {
        var rejected = 0
        var fails = 0
        while (current(g)) {
            val store = Store(ctx)
            if (!store.linked || !store.commands) { pause(15_000); continue }
            val key = try { Crypto.keyBytes(store.key) } catch (e: Exception) { pause(30_000); continue }
            val json = JSONObject().put("id", UUID.randomUUID().toString()).put("type", "poll")
            Device.fill(ctx, json)
            val r = Net.post(key, store.hostList, store.port, store.lastHost, json, 35_000)
            if (!current(g)) break
            when (r.code) {
                200 -> {
                    rejected = 0
                    fails = 0
                    store.lastHost = r.host
                    val cmds = r.json?.optJSONArray("cmds")
                    if (cmds != null && cmds.length() > 0) {
                        try { Commands.handle(ctx, cmds) } catch (e: Exception) { /* una orden mala no para el canal */ }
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
                    pause(minOf(5_000L * fails, 30_000L))
                }
            }
        }
    }
}
