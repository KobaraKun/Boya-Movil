package es.boya.movil

import android.content.Context

/** Ajustes de «Pantalla y control». Lo que se lee pasa siempre por una lista cerrada: un valor raro vuelve al de serie. */
class ScreenPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("boya_scr", Context.MODE_PRIVATE)

    companion object {
        val IDLE = listOf(2, 5, 10, 15)      // minutos; no hay «nunca»
        val PAUSE = listOf(2, 3, 5, 10)      // segundos
        val HOLD = listOf(300, 420, 650)     // milisegundos
        val TAG_SECS = listOf(2, 4, 8)
        const val MIN_SPEED = 0.33f
        const val MAX_SPEED = 3f
    }

    private fun pick(k: String, all: List<Int>, def: Int): Int { val v = sp.getInt(k, def); return if (v in all) v else def }
    private fun put(k: String, v: Int) = sp.edit().putInt(k, v).apply()

    // cuando controlo el PC
    var speed: Float
        get() { val v = sp.getFloat("cspeed", 1f); return if (v >= MIN_SPEED && v <= MAX_SPEED) v else 1f }
        set(v) = sp.edit().putFloat("cspeed", v.coerceIn(MIN_SPEED, MAX_SPEED)).apply()
    var inertia: Boolean
        get() = sp.getBoolean("cinertia", true)
        set(v) = sp.edit().putBoolean("cinertia", v).apply()
    var hold: Int
        get() = pick("chold", HOLD, 420)
        set(v) = put("chold", v)

    // cuando el PC controla el móvil
    var idleMin: Int
        get() = pick("hidle", IDLE, 5)
        set(v) = put("hidle", v)
    var pauseSecs: Int
        get() = pick("hpause", PAUSE, 3)
        set(v) = put("hpause", v)

    // aviso lateral
    var tagLeft: Boolean
        get() = sp.getBoolean("tagleft", false)
        set(v) = sp.edit().putBoolean("tagleft", v).apply()
    var tagSize: Int
        get() = pick("tagsize", listOf(0, 1, 2), 1)
        set(v) = put("tagsize", v)
    var tagSecs: Int
        get() = pick("tagsecs", TAG_SECS, 4)
        set(v) = put("tagsecs", v)

    /** Valores de serie. No toca los permisos: ni enciende ni apaga el control. */
    fun reset() {
        val e = sp.edit()
        for (k in listOf("cspeed", "cinertia", "chold", "hidle", "hpause", "tagleft", "tagsize", "tagsecs", "tagy")) e.remove(k)
        e.apply()
    }
}
