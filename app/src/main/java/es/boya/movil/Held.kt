package es.boya.movil

/** Lo que el usuario acaba de tocar manda durante un momento: el PC contesta antes de que Windows haya cambiado, y su respuesta aún trae lo de antes. */
class Held(private val ms: Long) {
    private var until = 0L
    private var want = false

    fun set(v: Boolean, now: Long) { want = v; until = now + ms }
    fun pick(real: Boolean, now: Long) = if (now < until) want else real
}
