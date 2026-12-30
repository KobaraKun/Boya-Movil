package es.boya.movil

import java.nio.ByteBuffer

/** Órdenes de ratón y teclado hacia el PC, por su propia conexión cifrada. Las posiciones van de 0 a 1 sobre la pantalla del PC. */
class ControlLink(private val up: ScreenUp, private val onEvent: (Int) -> Unit) {
    companion object {
        const val ON = 20
        const val OFF = 21
        const val PAUSED = 22
        const val FREE = 23
        const val IS_BOYA = 24
        const val DENIED = 25
        private const val PING = 3
        private const val END = 4
        private const val MOVE = 30
        private const val DOWN = 31
        private const val UP = 32
        private const val WHEEL = 33
        private const val KEY = 34
        private const val TEXT = 35
        private const val RELEASE = 36

        // teclas de Windows
        const val BACK = 0x08
        const val TAB = 0x09
        const val ENTER = 0x0D
        const val SHIFT = 0x10
        const val CTRL = 0x11
        const val ALT = 0x12
        const val ESC = 0x1B
        const val LEFT = 0x25
        const val UP_ARROW = 0x26
        const val RIGHT = 0x27
        const val DOWN_ARROW = 0x28
        const val DEL = 0x2E
        const val WIN = 0x5B
    }

    private class Rec(val type: Int, val data: ByteArray?)
    private val q = ArrayDeque<Rec>()
    private val lock = Object()
    @Volatile private var closed = false

    /** Usa la conexión ya abierta (código 101): un hilo envía y otro escucha. */
    fun start() {
        Thread({
            try {
                var last = System.nanoTime()
                var winAt = last
                var sent = 0
                while (true) {
                    val r: Rec? = synchronized(lock) {
                        if (q.isEmpty() && !closed) lock.wait(1000)
                        q.removeFirstOrNull()
                    }
                    if (r != null) {
                        // sin pasarse del ritmo que admite el PC (borrar una frase larga son cientos de teclas)
                        val now = System.nanoTime()
                        if (now - winAt >= 1_000_000_000L) { winAt = now; sent = 0 }
                        if (++sent > 350 && r.type != END) { Thread.sleep(maxOf(1L, 1000L - (now - winAt) / 1_000_000L)); winAt = System.nanoTime(); sent = 1 }
                        up.send(r.type, 0, r.data); last = System.nanoTime(); if (r.type == END) break
                    }
                    else if (closed) break
                    else if (System.nanoTime() - last > 900_000_000L) { up.send(PING, 0, null); last = System.nanoTime() }
                }
            } catch (e: Exception) { }
            up.close()
        }, "boya-ordenes").start()
        Thread({
            try { while (true) { val t = up.readControl(); onEvent(t); if (t == OFF) break } } catch (e: Exception) { onEvent(OFF) }
            close()
        }, "boya-estado").start()
    }

    private fun put(type: Int, data: ByteArray?) = synchronized(lock) {
        if (closed) return@synchronized
        // de varios movimientos sin enviar solo importa el último
        if (type == MOVE && q.isNotEmpty() && q.last().type == MOVE) q.removeLast()
        // si se llena se pierden órdenes, pero nunca las de soltar
        if (q.size < 2000 || type == UP || type == END || (type == KEY && data!![2].toInt() == 0)) q.addLast(Rec(type, data))
        lock.notifyAll()
    }

    private fun u(v: Float): Short = (v.coerceIn(0f, 1f) * 65535f + 0.5f).toInt().toShort()
    fun move(x: Float, y: Float) = put(MOVE, ByteBuffer.allocate(4).putShort(u(x)).putShort(u(y)).array())
    fun down(b: Int, x: Float, y: Float) = put(DOWN, ByteBuffer.allocate(5).put(b.toByte()).putShort(u(x)).putShort(u(y)).array())
    fun up(b: Int, x: Float, y: Float) = put(UP, ByteBuffer.allocate(5).put(b.toByte()).putShort(u(x)).putShort(u(y)).array())
    fun wheel(dy: Int, dx: Int, x: Float, y: Float) = put(WHEEL, ByteBuffer.allocate(8).putShort(dy.coerceIn(-2400, 2400).toShort()).putShort(dx.coerceIn(-2400, 2400).toShort()).putShort(u(x)).putShort(u(y)).array())
    fun key(vk: Int, down: Boolean) = put(KEY, ByteBuffer.allocate(3).putShort(vk.toShort()).put(if (down) 1 else 0).array())
    fun tap(vk: Int) { key(vk, true); key(vk, false) }
    fun combo(mods: List<Int>, vk: Int) { mods.forEach { key(it, true) }; tap(vk); mods.reversed().forEach { key(it, false) } }

    /** Texto tal cual, en trozos: lo escribe el PC letra a letra, sin depender de su idioma de teclado. */
    fun text(t: String) {
        var i = 0
        while (i < t.length) {
            var j = minOf(i + 200, t.length)
            if (j < t.length && Character.isHighSurrogate(t[j - 1])) j--
            put(TEXT, t.substring(i, j).toByteArray(Charsets.UTF_8))
            i = j
        }
    }

    fun release() = put(RELEASE, null)

    /** Termina el control desde el móvil. */
    fun stop() { synchronized(lock) { q.clear() }; put(END, null); close() }
    private fun close() = synchronized(lock) { closed = true; lock.notifyAll() }
}

/** Lo que escribe el teclado del móvil, convertido en borrados y letras nuevas (el teclado corrige palabras enteras mientras escribes). */
object Typing {
    /** Para pasar de `old` a `new`: cuántas veces borrar y qué escribir después. */
    fun diff(old: String, new: String): Pair<Int, String> {
        var i = 0
        while (i < old.length && i < new.length && old[i] == new[i]) i++
        if (i > 0 && i < maxOf(old.length, new.length) && Character.isHighSurrogate(old[i - 1])) i--   // no partir un emoji
        return old.codePointCount(i, old.length) to new.substring(i)
    }

    /** Tecla de Windows para combinarla con Ctrl, Alt o Win; null si no tiene. */
    fun vk(c: Char): Int? = when (c) {
        in 'a'..'z' -> c.uppercaseChar().code
        in 'A'..'Z', in '0'..'9' -> c.code
        ' ' -> 0x20
        else -> null
    }
}

/**
 * Convierte los toques en ratón. Dedo: tocar = clic, mantener = clic derecho, mantener y arrastrar = seleccionar, deslizar = rueda (con inercia al soltar), dos dedos = ampliar.
 * Lápiz: igual que el dedo y, además, acercarlo mueve el ratón. Con su botón pulsado, tocar = clic derecho y arrastrar = seleccionar sin esperar.
 * Las coordenadas son las de la vista; quien recibe las pasa a la pantalla del PC. Los tiempos, en ms.
 */
class TouchMouse(private val out: Out, private val slop: Float, private val wheelPx: Float) {
    interface Out {
        fun move(x: Float, y: Float)
        fun down(b: Int, x: Float, y: Float)
        fun up(b: Int, x: Float, y: Float)
        fun wheel(dy: Int, dx: Int, x: Float, y: Float)
        fun hold()
        fun zoom(factor: Float, cx: Float, cy: Float, dx: Float, dy: Float)
        fun timer(ms: Long)      // 0 = quitarlo
        fun fling()              // hay inercia: llamar a tick() en cada fotograma mientras devuelva true
    }
    private enum class S { IDLE, PRESSED, SCROLL, HELD, DRAG, ZOOM, BUTTON }

    companion object {
        const val HOLD_MS = 420L
        const val DOUBLE_MS = 350L
        const val WHEEL_MS = 14L        // entre dos avisos de rueda: con muchos pequeños seguidos, Chrome se come parte
        const val FLING_TAU = 325f      // cuánto dura la inercia
    }

    // ajustes del usuario (Pantalla y control)
    var speed = 1f
    var inertia = true
    var holdMs = HOLD_MS

    private var s = S.IDLE
    private var x0 = 0f
    private var y0 = 0f
    private var lx = 0f
    private var ly = 0f
    private var restX = 0f
    private var restY = 0f
    private var tapT = -10_000L
    private var tapX = 0f
    private var tapY = 0f
    private var span = 0f
    private var wheelT = 0L

    // inercia: últimas posiciones del dedo, y velocidad (px/ms) mientras la página sigue sola
    private val trace = ArrayDeque<FloatArray>()
    private var traceT = 0L
    private var vx = 0f
    private var vy = 0f
    private var flingT = 0L
    private var title = false
    private var stopped = false         // este toque ha servido para frenar la página: no es un clic

    /** grab: se ha tocado una barra de título, donde no hay nada que desplazar: deslizar arrastra la ventana. */
    fun down(x: Float, y: Float, now: Long, grab: Boolean = false) {
        title = grab
        stopped = flinging
        stopFling()
        x0 = x; y0 = y; lx = x; ly = y
        trace.clear(); traceT = now; trace.addLast(floatArrayOf(0f, x, y))
        s = S.PRESSED
        out.timer(holdMs)
    }

    fun move(x: Float, y: Float, now: Long) {
        if (s == S.PRESSED || s == S.SCROLL) { trace.addLast(floatArrayOf((now - traceT).toFloat(), x, y)); while (trace.size > 40) trace.removeFirst() }
        when (s) {
            // lo recorrido hasta aquí también cuenta: lx, ly siguen donde se apoyó el dedo
            S.PRESSED -> if (title && far(x, y, 1f)) { out.timer(0); s = S.DRAG; lx = x; ly = y; out.down(0, x0, y0); out.move(x, y) } else if (far(x, y, 1f)) { out.timer(0); s = S.SCROLL; restX = 0f; restY = 0f; wheelT = 0; scroll(x, y, now, false) }
            S.HELD -> if (far(x, y, 1.6f)) { s = S.DRAG; lx = x; ly = y; out.down(0, x0, y0); out.move(x, y) }
            S.BUTTON -> if (far(x, y, 0.5f)) { s = S.DRAG; lx = x; ly = y; out.down(0, x0, y0); out.move(x, y) }
            S.DRAG -> { lx = x; ly = y; out.move(x, y) }
            S.SCROLL -> scroll(x, y, now, false)
            else -> {}
        }
    }

    private fun scroll(x: Float, y: Float, now: Long, all: Boolean) {
        restX -= (x - lx) * speed * 120f / wheelPx
        restY += (y - ly) * speed * 120f / wheelPx
        lx = x
        ly = y
        wheel(now, all)
    }

    private fun wheel(now: Long, all: Boolean) {
        if (!all && now - wheelT < WHEEL_MS) return
        val min = if (all) 1f else 12f
        val dx = if (Math.abs(restX) >= min) restX.toInt() else 0
        val dy = if (Math.abs(restY) >= min) restY.toInt() else 0
        if (dx != 0 || dy != 0) { restX -= dx; restY -= dy; wheelT = now; out.wheel(dy, dx, x0, y0) }
    }

    fun up(x: Float, y: Float, now: Long) {
        out.timer(0)
        when (s) {
            S.PRESSED -> if (!stopped) click(now)
            S.HELD, S.BUTTON -> right()
            S.DRAG -> out.up(0, x, y)
            S.SCROLL -> {
                move(x, y, now)
                if (!startFling(now)) wheel(now, true)
            }
            else -> {}
        }
        s = S.IDLE
    }

    private fun click(now: Long) {
        // el segundo toque va exactamente donde el primero: Windows exige casi el mismo punto para el doble clic
        val again = now - tapT < DOUBLE_MS && Math.hypot((x0 - tapX).toDouble(), (y0 - tapY).toDouble()) < slop * 3
        if (!again) { tapX = x0; tapY = y0 }
        out.down(0, tapX, tapY)
        out.up(0, tapX, tapY)
        tapT = if (again) -10_000L else now
    }

    private fun right() { out.down(1, x0, y0); out.up(1, x0, y0) }

    // ---------- inercia ----------
    val flinging: Boolean get() = vx != 0f || vy != 0f

    fun stopFling() { vx = 0f; vy = 0f }

    /** Velocidad de los últimos 90 ms. Si el dedo se paró antes de levantarlo, no hay inercia. */
    private fun startFling(now: Long): Boolean {
        if (!inertia) return false
        val t = (now - traceT).toFloat()
        val b = trace.last()
        val a = trace.firstOrNull { t - it[0] <= 90f } ?: return false
        val dt = b[0] - a[0]
        if (dt < 8f || a === b) return false
        var x = (b[1] - a[1]) / dt
        var y = (b[2] - a[2]) / dt
        // solo la dirección principal: nadie desliza perfectamente recto
        if (Math.abs(x) > Math.abs(y)) y = 0f else x = 0f
        val max = slop * 0.7f       // unos 6300 dp/s
        val v = Math.abs(x + y)
        if (v < slop * 0.035f) return false
        vx = x.coerceIn(-max, max)
        vy = y.coerceIn(-max, max)
        flingT = now
        out.fling()
        return true
    }

    /** Un paso de inercia; false cuando ya se ha parado. */
    fun tick(now: Long): Boolean {
        if (!flinging) return false
        val dt = (now - flingT).coerceIn(0L, 100L).toFloat()
        flingT = now
        val k = Math.exp((-dt / FLING_TAU).toDouble()).toFloat()
        restX -= vx * FLING_TAU * (1 - k) * speed * 120f / wheelPx
        restY += vy * FLING_TAU * (1 - k) * speed * 120f / wheelPx
        vx *= k
        vy *= k
        if (Math.abs(vx + vy) < slop * 0.006f) { stopFling(); wheel(now, true); return false }
        wheel(now, false)
        return true
    }

    /** Ha pasado el tiempo de mantener pulsado. */
    fun timer() {
        if (s == S.PRESSED) { s = S.HELD; out.move(x0, y0); out.hold() }
    }

    fun two(x: Float, y: Float, newSpan: Float) {
        if (s == S.DRAG) return   // un segundo dedo sin querer no estropea una selección
        if (s != S.ZOOM) { out.timer(0); s = S.ZOOM; lx = x; ly = y; span = newSpan; return }
        out.zoom(if (span > 1f && newSpan > 1f) newSpan / span else 1f, x, y, x - lx, y - ly)
        lx = x
        ly = y
        span = newSpan
    }

    fun cancel() {
        out.timer(0)
        stopFling()
        if (s == S.DRAG) out.up(0, lx, ly)
        s = S.IDLE
    }

    // ---------- lápiz ----------
    /** El lápiz cerca de la pantalla. Al levantarlo sigue cerca: no debe estorbar a la inercia. */
    fun penHover(x: Float, y: Float) { if (s == S.IDLE && !flinging) out.move(x, y) }

    /** Tocar con el botón del lápiz pulsado. Sin él, el lápiz usa down(), como el dedo. */
    fun penButton(x: Float, y: Float) { cancel(); x0 = x; y0 = y; lx = x; ly = y; s = S.BUTTON }

    val dragging: Boolean get() = s == S.DRAG

    private fun far(x: Float, y: Float, k: Float) = Math.hypot((x - x0).toDouble(), (y - y0).toDouble()) > slop * k
}

/** Encaje del zoom: por debajo de un 12 % de ampliación se entiende que se quería volver al tamaño entero. */
object Snap {
    fun near(z: Float) = z > 1f && z < 1.12f

    /** Siguiente zoom camino de 1 (unos 150 ms a 60 Hz). */
    fun step(z: Float): Float { val n = 1f + (z - 1f) * 0.65f; return if (n < 1.002f) 1f else n }
}
