package es.boya.movil

import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Un dedo virtual. Android solo admite trazos con principio y fin, así que un arrastre se hace con tramos cortos encadenados:
 * hasta que uno no acaba no se manda el siguiente, y lo que llegue mientras tanto se junta. Todo ocurre en un solo hilo.
 */
class Finger(private val io: Io) {
    interface Io {
        val width: Int
        val height: Int
        val density: Float
        /** Dibuja un tramo; al acabar hay que llamar a done() o a broken(). Devuelve false si Android no lo acepta. */
        fun stroke(x0: Int, y0: Int, x1: Int, y1: Int, ms: Long, first: Boolean, last: Boolean): Boolean
        fun later(ms: Long, f: () -> Unit)
    }

    private enum class K { DOWN, MOVE, HOLD, UP }
    private class Ev(val k: K, val x: Int, val y: Int, val ms: Long)

    private val q = ArrayDeque<Ev>()
    private var busy = false
    private var gen = 0
    private var x = 0
    private var y = 0
    private var mouse = false
    private var wheel = false
    private var wx = 0f
    private var wy = 0f
    private var wheelGen = 0
    /** El dedo está apoyado en la pantalla. */
    var touching = false
        private set

    // las medidas son enteras: Android exige que cada tramo empiece exactamente donde acabó el anterior
    private fun cx(v: Float) = v.toInt().coerceIn(0, maxOf(0, io.width - 1))
    private fun cy(v: Float) = v.toInt().coerceIn(0, maxOf(0, io.height - 1))

    fun down(px: Float, py: Float) {
        if (wheel) endWheel()
        if (mouse) add(K.UP, px, py, 4)
        mouse = true
        add(K.DOWN, px, py, 4)
    }

    fun move(px: Float, py: Float) { if (mouse) add(K.MOVE, px, py, 10) }

    fun up(px: Float, py: Float) { if (mouse) { mouse = false; add(K.UP, px, py, 4) } }

    /** Rueda: el dedo se apoya, sigue a la rueda y se levanta parado, para que la página no salga disparada. dx y dy, en píxeles de dedo. */
    fun scroll(px: Float, py: Float, dx: Float, dy: Float) {
        if (mouse || (dx == 0f && dy == 0f)) return
        val w = io.width.toFloat()
        val h = io.height.toFloat()
        var rx = dx.coerceIn(-w, w)
        var ry = dy.coerceIn(-h, h)
        for (n in 0 until 4) {
            if (rx == 0f && ry == 0f) break
            if (!wheel) grab(px, py, rx, ry, w, h)
            val tx = (wx + rx).coerceIn(w * 0.08f, w * 0.92f)
            val ty = (wy + ry).coerceIn(h * 0.12f, h * 0.88f)
            rx -= tx - wx
            ry -= ty - wy
            wx = tx
            wy = ty
            add(K.MOVE, wx, wy, 36)
            if (Math.abs(rx) < 1f) rx = 0f
            if (Math.abs(ry) < 1f) ry = 0f
            if (rx != 0f || ry != 0f) endWheel()   // se acabó la pantalla: se levanta y se vuelve a coger
        }
        val g = ++wheelGen
        io.later(130) { if (wheel && g == wheelGen) endWheel() }
    }

    private fun grab(px: Float, py: Float, dx: Float, dy: Float, w: Float, h: Float) {
        wheel = true
        // que quede recorrido hacia donde va el dedo, y lejos de los bordes (ahí están los gestos de Android)
        val sx = if (dx < 0) px.coerceIn(w * 0.45f, w * 0.88f) else if (dx > 0) px.coerceIn(w * 0.12f, w * 0.55f) else px.coerceIn(w * 0.08f, w * 0.92f)
        val sy = if (dy < 0) py.coerceIn(h * 0.45f, h * 0.84f) else if (dy > 0) py.coerceIn(h * 0.16f, h * 0.55f) else py.coerceIn(h * 0.12f, h * 0.88f)
        add(K.DOWN, sx, sy, 4)
        // los primeros milímetros no cuentan para Android: se gastan aparte
        val slop = 9f * io.density
        if (Math.abs(dy) >= Math.abs(dx)) { wx = sx; wy = sy + (if (dy < 0) -slop else slop) } else { wx = sx + (if (dx < 0) -slop else slop); wy = sy }
        add(K.MOVE, wx, wy, 8)
    }

    private fun endWheel() {
        wheel = false
        wheelGen++
        add(K.HOLD, wx, wy, 50)
        add(K.UP, wx, wy, 4)
    }

    /** Levanta el dedo ya (pausa, ventana cerrada, fin del control). */
    fun release() {
        q.clear()
        mouse = false
        wheel = false
        if (touching) q.addLast(Ev(K.UP, x, y, 4))
        pump()
    }

    fun done() { busy = false; pump() }

    /** Android ha cortado el gesto: casi siempre, porque alguien ha tocado la pantalla. */
    fun broken() { busy = false; touching = false; mouse = false; wheel = false; q.clear() }

    private fun add(k: K, px: Float, py: Float, ms: Long) {
        if (k == K.MOVE && q.isNotEmpty() && q.last().k == K.MOVE) q.removeLast()
        q.addLast(Ev(k, cx(px), cy(py), ms))
        pump()
    }

    private fun pump() {
        while (!busy) {
            val e = q.removeFirstOrNull() ?: return
            if (e.k == K.DOWN) {
                if (touching) { q.addFirst(e); go(x, y, 4, false, true); continue }
                x = e.x
                y = e.y
                go(x, y, e.ms, true, false)
            } else if (!touching) continue
            else if (e.k == K.UP) go(e.x, e.y, e.ms, false, true)
            else if (e.k == K.HOLD) hold(e.ms)
            else if (e.x != x || e.y != y) go(e.x, e.y, e.ms, false, false)
        }
    }

    /** El dedo, quieto. No se le manda nada a Android: un tramo sin movimiento lo da por cancelado, igual que si alguien tocara la pantalla. */
    private fun hold(ms: Long) {
        busy = true
        val g = ++gen
        io.later(ms) { if (busy && gen == g) { busy = false; pump() } }
    }

    private fun go(tx: Int, ty: Int, ms: Long, first: Boolean, last: Boolean) {
        val fx = x
        val fy = y
        x = tx
        y = ty
        touching = !last
        busy = true
        val g = ++gen
        if (!io.stroke(fx, fy, tx, ty, ms, first, last)) { broken(); return }
        io.later(ms + 1500) { if (busy && gen == g) broken() }   // por si Android no contesta
    }
}

/**
 * Lo que el PC puede hacer en el móvil, y nada más. Cada orden lleva la clave de un solo uso que se dio al aceptar: una orden grabada
 * de otra sesión no vale. Si alguien toca el móvil, el PC se queda en pausa.
 */
class PhoneGate(private val token: ByteArray, private val phone: Phone, private val finger: Finger, private val idleMs: Long = IDLE_MS, private val pauseMs: Long = PAUSE_MS, private val now: () -> Long) {
    companion object {
        // del PC al móvil
        const val ASK = 50
        const val STOP = 51
        const val DOWN = 52
        const val MOVE = 53
        const val UP = 54
        const val SCROLL = 55
        const val TEXT = 56
        const val KEY = 57
        const val GLOBAL = 58
        const val COPY = 59
        const val RELEASE = 60
        const val BEAT = 61

        // del móvil al PC
        const val CAPS = 40
        const val ON = 41
        const val OFF = 42
        const val PAUSED = 43
        const val FREE = 44
        const val BLOCKED = 45
        const val CLIP = 46
        const val DENIED = 47

        // por qué no se hace una orden
        const val OK = 0
        const val APP = 1
        const val PASSWORD = 2
        const val NO_FIELD = 3

        // por qué acaba
        const val BY_PC = 0
        const val BY_USER = 1
        const val LOCKED = 2
        const val IDLE = 3
        const val FLOOD = 4
        const val LOST = 5

        const val TOKEN = 8
        const val PAUSE_MS = 3000L
        const val IDLE_MS = 5 * 60_000L
        const val BEAT_MS = 4000L
        private const val RATE = 400.0
        private const val BURST = 1000.0
        private const val NOTCH_DP = 84f
    }

    interface Phone {
        fun locked(): Boolean
        /** true si ahí hay algo que el PC no puede tocar. */
        fun forbidden(x: Int, y: Int): Boolean
        fun text(t: String): Int
        fun key(code: Int, shift: Boolean, ctrl: Boolean): Int
        fun global(n: Int)
        /** El teclado del móvil: estorba mientras se escribe desde el PC y hace falta en cuanto alguien usa el móvil. */
        fun keyboard(show: Boolean)
        /** Copia lo seleccionado en el campo de texto; null si no hay nada o no se puede. */
        fun copy(cut: Boolean): String?
        fun tell(type: Int, data: ByteArray?)
        fun end(why: Int)
        val width: Int
        val height: Int
        val density: Float
    }

    private var dead = false
    private var lastOrder = now()
    private var lastBeat = now()
    private var touchedAt = Long.MIN_VALUE / 2
    private var paused = false
    private var tokens = BURST
    private var tokensAt = now()
    private var saidAt = Long.MIN_VALUE / 2
    private var said = -1
    private var quiet = false

    private fun hush(on: Boolean) { if (quiet != on) { quiet = on; phone.keyboard(!on) } }

    private fun finish(why: Int) { if (!dead) { dead = true; finger.release(); hush(false); phone.end(why) } }
    fun kill() { if (!dead) { dead = true; finger.release(); hush(false) } }

    /** Alguien ha tocado la pantalla del móvil. */
    fun touched() {
        if (dead) return
        touchedAt = now()
        finger.release()
        hush(false)
        if (!paused) { paused = true; phone.tell(PAUSED, null) }
    }

    /** Una vez por segundo. */
    fun tick() {
        if (dead) return
        val t = now()
        if (t - lastBeat > BEAT_MS) return finish(LOST)
        if (phone.locked()) return finish(LOCKED)
        if (t - lastOrder > idleMs) return finish(IDLE)
        if (paused && t - touchedAt >= pauseMs) { paused = false; phone.tell(FREE, null) }
    }

    private fun refuse(why: Int) {
        val t = now()
        if (why == said && t - saidAt < 1500) return
        said = why
        saidAt = t
        phone.tell(BLOCKED, byteArrayOf(why.toByte()))
    }

    fun on(type: Int, data: ByteArray) {
        if (dead || type < STOP || type > BEAT) return
        if (data.size < TOKEN || !MessageDigest.isEqual(data.copyOf(TOKEN), token)) return
        val t = now()
        tokens = minOf(BURST, tokens + (t - tokensAt) * RATE / 1000.0)
        tokensAt = t
        tokens -= 1.0
        if (tokens < 0) return finish(FLOOD)
        lastBeat = t
        if (type == BEAT) return
        if (type == STOP) return finish(BY_PC)
        if (type == RELEASE) { finger.release(); return }
        lastOrder = t
        if (paused) return
        if (phone.locked()) return finish(LOCKED)
        if (type != MOVE && type != SCROLL) hush(true)
        val b = ByteBuffer.wrap(data, TOKEN, data.size - TOKEN)
        val n = b.remaining()
        when (type) {
            DOWN, MOVE, UP -> {
                if (n != 4) return
                val x = pos(b.getShort(), phone.width)
                val y = pos(b.getShort(), phone.height)
                when (type) {
                    DOWN -> if (phone.forbidden(x.toInt(), y.toInt())) { finger.release(); refuse(APP) } else finger.down(x, y)
                    MOVE -> finger.move(x, y)
                    else -> finger.up(x, y)
                }
            }
            SCROLL -> {
                if (n != 8) return
                val dy = b.getShort().toInt().coerceIn(-2400, 2400)
                val dx = b.getShort().toInt().coerceIn(-2400, 2400)
                val x = pos(b.getShort(), phone.width)
                val y = pos(b.getShort(), phone.height)
                if (phone.forbidden(x.toInt(), y.toInt())) return refuse(APP)
                val k = NOTCH_DP * phone.density / 120f
                finger.scroll(x, y, -dx * k, -dy * k)
            }
            TEXT -> {
                if (n < 1 || n > 4000) return
                val s = String(data, TOKEN, n, Charsets.UTF_8).filter { it == '\n' || it == '\t' || !it.isISOControl() }
                if (s.isEmpty()) return
                val r = phone.text(s)
                if (r != OK) refuse(r)
            }
            KEY -> {
                if (n != 2) return
                val code = b.get().toInt()
                val f = b.get().toInt()
                if (code !in 1..15) return
                val r = phone.key(code, f and 1 != 0, f and 2 != 0)
                if (r != OK) refuse(r)
            }
            GLOBAL -> { if (n != 1) return; val g = b.get().toInt(); if (g in 1..4) { finger.release(); phone.global(g) } }
            COPY -> {
                if (n != 1) return
                val s = phone.copy(b.get().toInt() == 1)
                if (s.isNullOrEmpty()) refuse(NO_FIELD) else phone.tell(CLIP, s.take(30_000).toByteArray(Charsets.UTF_8))
            }
        }
    }

    private fun pos(v: Short, size: Int): Float = (v.toInt() and 0xffff) / 65535f * (size - 1)
}
