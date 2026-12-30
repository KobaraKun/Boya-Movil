package es.boya.movil

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Todo lo que se ve y se toca al controlar el PC: gestos sobre la imagen, isla de botones y teclas de PC encima del teclado. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ControlOverlay(private val act: Activity, private val root: FrameLayout, private val surface: View, private val onEnd: () -> Unit, private val onAgain: () -> Unit, private val onExit: () -> Unit) {
    private val dp = act.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private var link: ControlLink? = null
    private var paused = false
    private var ext = false            // el móvil es otra pantalla del PC: lo normal es usar los dos a la vez
    private var strip = 0              // ancho de la franja negra de la cámara donde está el punto; 0 si está sobre la imagen
    private var active = true          // false: los toques solo mueven y amplían la imagen
    private var lastToast = 0L

    // ampliación de la imagen
    private var zoom = 1f
    private var tx = 0f
    private var ty = 0f
    private var ime = 0                // lo que ocupa el teclado del móvil
    private var shift = 0f             // lo que sube la imagen para que el teclado no tape lo que se escribe
    private var lastY = 0f
    private val settleRun: Runnable = object : Runnable { override fun run() { if (settling) { settling = settle(); if (settling) pad.postOnAnimation(this) } } }
    private var settling = false

    private val pad = Pad(act)
    private val catcher = Catcher(act)
    private val pill = FrameLayout(act)
    private val shape = LinearLayout(act)
    private val line = View(act)
    private var side = false           // la pastillita está de pie en la franja negra del lado
    private val scrim = View(act)
    private val row = HorizontalScrollView(act)
    private val keys = LinearLayout(act)
    private val dot = View(act)
    private val mods = LinkedHashMap<Int, TextView>()
    private val on = HashSet<Int>()
    private lateinit var modeBtn: ImageView
    private lateinit var otherBtn: View
    private lateinit var exitBtn: View
    private var watching = false       // se ve el PC sin controlarlo: solo está la pastillita, con «Controlar» y «Salir»
    private var canAsk = false         // viendo, se puede pedir el control
    private var many = false           // el PC tiene otra pantalla a la que mandar la ventana

    private val holdRun: Runnable = Runnable { mouse.timer() }
    private val flingRun: Runnable = object : Runnable { override fun run() { if (link != null && mouse.tick(SystemClock.uptimeMillis())) pad.postOnAnimation(this) } }
    private val mouse: TouchMouse = TouchMouse(object : TouchMouse.Out {
        override fun move(x: Float, y: Float) { link?.move(px(x), py(y)) }
        override fun down(b: Int, x: Float, y: Float) { lastY = y; val m = on.toList(); m.forEach { link?.key(it, true) }; link?.down(b, px(x), py(y)) }
        override fun up(b: Int, x: Float, y: Float) { link?.up(b, px(x), py(y)); on.toList().reversed().forEach { link?.key(it, false) }; clearMods() }
        override fun wheel(dy: Int, dx: Int, x: Float, y: Float) { link?.wheel(dy, dx, px(x), py(y)) }
        override fun hold() { pad.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
        override fun zoom(factor: Float, cx: Float, cy: Float, dx: Float, dy: Float) = zoomBy(factor, cx, cy, dx, dy)
        override fun timer(ms: Long) { main.removeCallbacks(holdRun); if (ms > 0) main.postDelayed(holdRun, ms) }
        override fun fling() { pad.postOnAnimation(flingRun) }
    }, 9 * dp, 55 * dp)

    init {
        val full = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        root.addView(catcher, FrameLayout.LayoutParams(1, 1))
        root.addView(pad, full)
        buildIsland()
        buildKeys()
        place()
        show(false)
        // la imagen puede encajar en su sitio después de empezar
        surface.addOnLayoutChangeListener { _, l, _, _, _, was, _, _, _ -> if (l != was) root.post { if (visible) place() } }
    }

    /** El punto de estado: rojo si el móvil manda, naranja si alguien usa el PC. */
    private fun paintDot() {
        val c = circle(Color.parseColor(if (paused) "#FFB547" else "#FF4D5E"))
        dot.background = if (strip > 0) InsetDrawable(c, ((strip - 14 * dp) / 2).toInt().coerceAtLeast(0)) else c
    }

    /** Pone el punto en su sitio. Al ampliar, la imagen llega hasta el borde y lo taparía: va en la franja negra de la cámara, si la hay. Se repite al girar el móvil. */
    fun place() {
        val i = if (ext) ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.displayCutout()) else null
        val left = i?.left ?: 0
        val right = i?.right ?: 0
        val s = maxOf(left, right).let { if (it >= 14 * dp) it else 0 }
        val lp = if (s > 0) FrameLayout.LayoutParams(s, s) else FrameLayout.LayoutParams((14 * dp).toInt(), (14 * dp).toInt())
        lp.gravity = Gravity.TOP or (if (s > 0 && right > left) Gravity.RIGHT else Gravity.LEFT)
        if (s > 0) lp.setMargins(0, (23 * dp - s / 2f).toInt().coerceAtLeast(0), 0, 0) else lp.setMargins((16 * dp).toInt(), (16 * dp).toInt(), 0, 0)
        val home = if (s > 0) act.window.decorView as FrameLayout else root   // la franja queda fuera de root, pero dentro de la ventana
        if (dot.parent !== home) { (dot.parent as? ViewGroup)?.removeView(dot); home.addView(dot, lp) } else dot.layoutParams = lp
        strip = s
        paintDot()
        placePill()
    }

    /** Al duplicar, arriba en el centro está la isla del PC y la pastillita la taparía: va de pie en la franja negra del lado, debajo del punto. Si no hay franja, arriba. */
    private fun placePill() {
        side = !ext && surface.left >= 46 * dp
        val long = (92 * dp).toInt()
        val thin = (15 * dp).toInt()
        line.layoutParams = if (side) LinearLayout.LayoutParams((4 * dp).toInt(), (36 * dp).toInt()) else LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt())
        val sp = if (side) FrameLayout.LayoutParams(thin, long) else FrameLayout.LayoutParams(long, thin)
        sp.gravity = if (side) Gravity.CENTER else Gravity.TOP or Gravity.CENTER_HORIZONTAL
        if (!side) sp.setMargins(0, (4 * dp).toInt(), 0, 0)
        shape.layoutParams = sp
        // de pie, 46 dp de ancho para el dedo: el centro queda a 23 dp, como el del punto
        val pp = if (side) FrameLayout.LayoutParams((46 * dp).toInt(), (104 * dp).toInt()) else FrameLayout.LayoutParams((104 * dp).toInt(), (25 * dp).toInt())
        pp.gravity = if (side) Gravity.LEFT or Gravity.CENTER_VERTICAL else Gravity.TOP or Gravity.CENTER_HORIZONTAL
        pill.layoutParams = pp
        liftPill()
    }

    /** De pie y con el teclado abierto, sube lo justo para que no la tape, sin llegar al punto. */
    private fun liftPill() {
        val h = 104 * dp
        val top = (root.height - h) / 2
        val free = root.height - ime - 44 * dp
        pill.translationY = if (side && ime > 0) (minOf(top, maxOf(34 * dp, free - h)) - top) else 0f
    }

    // ---------- empezar y terminar ----------
    fun start(l: ControlLink, extended: Boolean, screens: Int) {
        link = l
        watching = false
        many = extended || screens > 1
        ext = extended
        val p = ScreenPrefs(act)
        mouse.speed = p.speed
        mouse.inertia = p.inertia
        mouse.holdMs = p.hold.toLong()
        paused = false
        place()
        active = true
        zoom = 1f; tx = 0f; ty = 0f; shift = 0f
        apply()
        paintMode()
        show(true)
        keys.visibility = View.GONE
    }

    fun stop() {
        val l = link ?: return
        link = null
        ime = 0
        mouse.cancel()
        settling = false
        l.stop()
        hideKeyboard()
        clearMods()
        zoom = 1f; tx = 0f; ty = 0f; shift = 0f
        apply()
        show(false)
        onEnd()
    }

    /** Viendo el PC sin controlarlo: la misma pastillita, con una fila de dos botones. */
    fun watch(extended: Boolean, ask: Boolean) {
        if (link != null) return
        ext = extended
        canAsk = ask
        watching = true
        place()
        show(false)
        pill.visibility = View.VISIBLE
        modeBtn.background = round(Color.parseColor("#7C5CFF"), 14f)
    }

    fun hide() { watching = false; if (link == null) show(false) }

    val running: Boolean get() = link != null
    val visible: Boolean get() = link != null || watching

    fun event(t: Int) {
        when (t) {
            ControlLink.OFF -> if (link != null) { stop(); toast("El control ha terminado.", true) }
            ControlLink.PAUSED -> { mouse.stopFling(); paused = true; paintDot(); if (!ext) toast("Alguien está usando el PC: en pausa.") }
            ControlLink.FREE -> { paused = false; paintDot() }
            ControlLink.IS_BOYA -> toast("Boya no se puede manejar desde el móvil.")
            ControlLink.DENIED -> toast("Windows no deja tocar esa ventana (es de administrador).")
        }
    }

    /** El teclado del móvil ocupa `ime` píxeles por abajo. */
    fun keyboard(ime: Int) {
        if (link == null) return
        val open = ime > 0
        this.ime = ime
        liftPill()
        keys.visibility = if (open) View.VISIBLE else View.GONE
        if (!open) clearMods()
        (keys.layoutParams as FrameLayout.LayoutParams).let { it.bottomMargin = ime; keys.layoutParams = it }
        val free = root.height - ime - 44 * dp
        shift = if (open) maxOf(0f, lastY - free * 0.6f) else 0f
        apply()
    }

    private fun show(v: Boolean) {
        val s = if (v) View.VISIBLE else View.GONE
        pad.visibility = s
        pill.visibility = s
        scrim.visibility = View.GONE
        row.animate().cancel()
        row.visibility = View.GONE
        dot.visibility = s
        catcher.visibility = s
        if (!v) keys.visibility = View.GONE
    }

    private fun toast(t: String, always: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!always && now - lastToast < 2500) return
        lastToast = now
        Toast.makeText(act, t, Toast.LENGTH_SHORT).show()
    }

    // ---------- de la vista a la pantalla del PC ----------
    private fun px(x: Float) = (x - surface.left - surface.translationX) / (surface.width * zoom).coerceAtLeast(1f)
    private fun py(y: Float) = (y - surface.top - surface.translationY) / (surface.height * zoom).coerceAtLeast(1f)

    private fun zoomBy(f: Float, cx: Float, cy: Float, dx: Float, dy: Float) {
        val z = (zoom * f).coerceIn(1f, 5f)
        val k = z / zoom
        val ox = cx - surface.left
        val oy = cy - surface.top + shift
        tx = ox - (ox - tx) * k + dx
        ty = oy - (oy - ty) * k + dy
        zoom = z
        apply()
    }

    /** Al soltar los dedos casi a tamaño real, la imagen acaba de encajar sola. Un paso; false cuando ya está. */
    private fun settle(): Boolean {
        val z = Snap.step(zoom)
        val k = z / zoom
        tx *= k
        ty *= k
        zoom = z
        apply()
        return z > 1f
    }

    private fun released() { if (!settling && Snap.near(zoom)) { settling = true; pad.postOnAnimation(settleRun) } }

    private fun apply() {
        tx = tx.coerceIn(surface.width * (1 - zoom), 0f)
        ty = ty.coerceIn(surface.height * (1 - zoom), 0f)
        surface.pivotX = 0f
        surface.pivotY = 0f
        surface.scaleX = zoom
        surface.scaleY = zoom
        surface.translationX = tx
        surface.translationY = ty - shift
    }

    /** Recoge dedos y lápiz sobre toda la pantalla. */
    private inner class Pad(c: Context) : View(c) {
        private var penAt = 0L
        private var two = false
        private var panX = 0f
        private var panY = 0f

        /** La parte de arriba de la pantalla del PC, donde está la barra de título de una ventana maximizada. El borde mismo no: ahí se saca la barra de Android. */
        private fun title(e: MotionEvent) = e.y > 5 * dp && py(e.y) in 0f..0.05f

        private fun pen(e: MotionEvent) = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS

        override fun onHoverEvent(e: MotionEvent): Boolean {
            if (!active || !pen(e)) return false
            penAt = e.eventTime
            if (e.actionMasked == MotionEvent.ACTION_HOVER_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_ENTER) mouse.penHover(e.x, e.y)
            return true
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (pen(e) && active) {
                penAt = e.eventTime
                // con el botón del lápiz pulsado, algunos Samsung mandan 211, 213 y 212 en vez de tocar, mover y levantar
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN, 211 -> if (e.actionMasked == 211 || e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0) mouse.penButton(e.x, e.y) else mouse.down(e.x, e.y, e.eventTime, title(e))
                    MotionEvent.ACTION_MOVE, 213 -> mouse.move(e.x, e.y, e.eventTime)
                    MotionEvent.ACTION_UP, 212 -> mouse.up(e.x, e.y, e.eventTime)
                    MotionEvent.ACTION_CANCEL -> mouse.cancel()
                }
                return true
            }
            // la palma apoyada mientras se usa el lápiz no cuenta
            if (e.eventTime - penAt < 600) { if (e.actionMasked == MotionEvent.ACTION_DOWN) return false }
            if (!active) return look(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { two = false; mouse.down(e.x, e.y, e.eventTime, title(e)) }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) { two = true; pinch(e) }
                MotionEvent.ACTION_MOVE -> if (two) { if (e.pointerCount >= 2) pinch(e) } else mouse.move(e.x, e.y, e.eventTime)
                MotionEvent.ACTION_UP -> { mouse.up(e.x, e.y, e.eventTime); if (two) released() }
                MotionEvent.ACTION_CANCEL -> { mouse.cancel(); if (two) released() }
            }
            return true
        }

        private fun pinch(e: MotionEvent) {
            settling = false
            val dx = e.getX(1) - e.getX(0)
            val dy = e.getY(1) - e.getY(0)
            mouse.two((e.getX(0) + e.getX(1)) / 2, (e.getY(0) + e.getY(1)) / 2, Math.hypot(dx.toDouble(), dy.toDouble()).toFloat())
        }

        /** Solo mirar: un dedo mueve la imagen ampliada y dos la amplían. */
        private fun look(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { two = false; panX = e.x; panY = e.y }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) { two = true; pinch(e) }
                MotionEvent.ACTION_MOVE -> if (two) { if (e.pointerCount >= 2) pinch(e) } else { zoomBy(1f, e.x, e.y, e.x - panX, e.y - panY); panX = e.x; panY = e.y }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { mouse.cancel(); if (two) released() }
            }
            return true
        }
    }

    // ---------- teclado ----------
    private inner class Catcher(c: Context) : View(c) {
        init { isFocusable = true; isFocusableInTouchMode = true }
        override fun onCheckIsTextEditor() = true
        override fun onCreateInputConnection(o: EditorInfo): InputConnection {
            o.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // sin pantalla de escritura aparte, y que el teclado no aprenda lo que se escribe (puede haber contraseñas)
            o.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NONE
            return Conn(this)
        }
    }

    private inner class Conn(v: View) : BaseInputConnection(v, false) {
        private var comp = ""

        private fun write(t: String) {
            val (back, add) = Typing.diff(comp, t)
            comp = t
            repeat(back.coerceAtMost(200)) { link?.tap(ControlLink.BACK) }
            if (add.isNotEmpty()) type(add)
        }

        override fun setComposingText(t: CharSequence, p: Int): Boolean { write(t.toString()); return true }
        override fun commitText(t: CharSequence, p: Int): Boolean { write(t.toString()); comp = ""; return true }
        override fun finishComposingText(): Boolean { comp = ""; return true }
        override fun setComposingRegion(a: Int, b: Int) = true
        override fun getTextBeforeCursor(n: Int, f: Int): CharSequence = comp.takeLast(n)
        override fun getTextAfterCursor(n: Int, f: Int): CharSequence = ""
        override fun deleteSurroundingText(b: Int, a: Int): Boolean {
            repeat(b.coerceIn(0, 200)) { link?.tap(ControlLink.BACK) }
            repeat(a.coerceIn(0, 200)) { link?.tap(ControlLink.DEL) }
            comp = comp.dropLast(b.coerceAtLeast(0))
            return true
        }
        override fun deleteSurroundingTextInCodePoints(b: Int, a: Int) = deleteSurroundingText(b, a)
        override fun performEditorAction(a: Int): Boolean { press(ControlLink.ENTER); return true }
        override fun sendKeyEvent(e: KeyEvent): Boolean {
            if (e.action != KeyEvent.ACTION_DOWN) return true
            val vk = when (e.keyCode) {
                KeyEvent.KEYCODE_DEL -> ControlLink.BACK
                KeyEvent.KEYCODE_FORWARD_DEL -> ControlLink.DEL
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> ControlLink.ENTER
                KeyEvent.KEYCODE_TAB -> ControlLink.TAB
                KeyEvent.KEYCODE_ESCAPE -> ControlLink.ESC
                KeyEvent.KEYCODE_DPAD_LEFT -> ControlLink.LEFT
                KeyEvent.KEYCODE_DPAD_RIGHT -> ControlLink.RIGHT
                KeyEvent.KEYCODE_DPAD_UP -> ControlLink.UP_ARROW
                KeyEvent.KEYCODE_DPAD_DOWN -> ControlLink.DOWN_ARROW
                else -> 0
            }
            comp = ""
            if (vk != 0) press(vk) else if (e.unicodeChar > 0) type(String(Character.toChars(e.unicodeChar)))
            return true
        }
    }

    /** Escribe texto; con Ctrl, Alt o Win marcados, la letra es una combinación (Ctrl + C). */
    private fun type(t: String) {
        val vk = if (on.any { it != ControlLink.SHIFT } && t.length == 1) Typing.vk(t[0]) else null
        if (vk != null) press(vk) else { link?.text(t); clearMods() }
    }

    private fun press(vk: Int) { link?.combo(on.toList(), vk); clearMods() }

    private fun showKeyboard() {
        catcher.requestFocus()
        (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(catcher, 0)
    }

    private fun hideKeyboard() { (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0) }

    private fun clearMods() { on.clear(); for (v in mods.values) v.background = round(Color.parseColor("#2F2F3C"), 9f) }

    // ---------- barra y teclas ----------
    private fun round(c: Int, r: Float) = GradientDrawable().also { it.setColor(c); it.cornerRadius = r * dp }
    private fun circle(c: Int) = GradientDrawable().also { it.shape = GradientDrawable.OVAL; it.setColor(c) }

    private fun paintMode() { modeBtn.background = round(Color.parseColor(if (active) "#7C5CFF" else "#2F2F3C"), 14f) }

    // ---------- isla: cerrada es una pastillita arriba en el centro; al tocarla se estira en una fila de botones ----------
    private val isOpen: Boolean get() = scrim.visibility == View.VISIBLE

    private fun openRow() {
        scrim.visibility = View.VISIBLE
        pill.visibility = View.INVISIBLE
        val all = row.getChildAt(0) as ViewGroup
        for (i in 0 until all.childCount) {
            val b = all.getChildAt(i)
            b.visibility = if (if (watching) b === exitBtn || (canAsk && b === modeBtn.parent) else b !== otherBtn || many) View.VISIBLE else View.GONE
        }
        row.animate().cancel()
        row.visibility = View.VISIBLE
        row.post { row.pivotX = row.width / 2f; row.pivotY = 0f }
        row.alpha = 0f
        row.scaleX = 0.5f
        row.scaleY = 0.4f
        row.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).withEndAction(null).start()
    }

    private fun closeRow() {
        scrim.visibility = View.GONE
        if (visible) pill.visibility = View.VISIBLE
        row.animate().cancel()
        row.animate().alpha(0f).scaleX(0.5f).scaleY(0.4f).setDuration(130).withEndAction { row.visibility = View.GONE }.start()
    }

    /** Un toque corto en la pastillita la abre. Si se arrastra desde ella, el arrastre es para lo que hay debajo (la barra de título de una ventana). */
    private fun pillTouch(e: MotionEvent): Boolean {
        // de pie está fuera de la imagen, y sin control no hay nada que arrastrar: solo se toca
        if (side || watching) {
            if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == 212) && e.x >= 0 && e.y >= 0 && e.x < pill.width && e.y < pill.height) pill.performClick()
            return true
        }
        val x = pill.left + e.x
        val y = pill.top + e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, 211 -> mouse.penButton(x, y)
            MotionEvent.ACTION_MOVE, 213 -> if (active) mouse.move(x, y, e.eventTime)
            MotionEvent.ACTION_UP, 212 -> if (mouse.dragging) mouse.up(x, y, e.eventTime) else { mouse.cancel(); pill.performClick() }
            MotionEvent.ACTION_CANCEL -> mouse.cancel()
        }
        return true
    }

    private fun buildIsland() {
        // cerrada: se ve de 92 x 15 dp, y se puede tocar un poco alrededor
        shape.gravity = Gravity.CENTER
        shape.background = round(Color.parseColor("#E60C0C11"), 8f).also { it.setStroke(1, Color.parseColor("#3A3A48")) }
        line.background = round(Color.parseColor("#8F7BFF"), 2f)
        shape.addView(line)
        pill.addView(shape)
        pill.contentDescription = "Botones"
        pill.setOnClickListener { openRow() }
        pill.setOnTouchListener { _, e -> pillTouch(e) }
        root.addView(pill)

        // abierta: tocar fuera la cierra, y ese toque no llega al PC
        scrim.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL || e.actionMasked == 212) closeRow()
            true
        }
        root.addView(scrim, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val list = LinearLayout(act)
        list.orientation = LinearLayout.HORIZONTAL
        list.setPadding((8 * dp).toInt(), (9 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
        fun add(icon: Int, name: String, color: String, f: () -> Unit): LinearLayout {
            val v = LinearLayout(act)
            v.orientation = LinearLayout.VERTICAL
            v.gravity = Gravity.CENTER_HORIZONTAL
            val im = ImageView(act)
            im.setImageResource(icon)
            im.background = round(Color.parseColor(color), 14f)
            val i = (10 * dp).toInt()
            im.setPadding(i, i, i, i)
            v.addView(im, LinearLayout.LayoutParams((42 * dp).toInt(), (42 * dp).toInt()))
            val t = TextView(act)
            t.text = name
            t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f)
            t.setTextColor(Color.parseColor("#D6D6E0"))
            t.gravity = Gravity.CENTER
            t.maxLines = 1
            val tp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            tp.setMargins(0, (4 * dp).toInt(), 0, 0)
            v.addView(t, tp)
            v.contentDescription = name
            // se cierra sola al usarla
            v.setOnClickListener { closeRow(); f() }
            list.addView(v, LinearLayout.LayoutParams((66 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
            return v
        }
        val gray = "#2F2F3C"
        modeBtn = add(R.drawable.ic_ctl_mouse, "Controlar", "#7C5CFF") {
            if (watching) onAgain()
            else { active = !active; mouse.cancel(); paintMode(); toast(if (active) "Los toques van al PC." else "Solo mirar: los toques mueven la imagen.", true) }
        }.getChildAt(0) as ImageView
        add(R.drawable.ic_ctl_keyboard, "Teclado", gray) { showKeyboard() }
        add(R.drawable.ic_ctl_copy, "Copiar", gray) { link?.combo(listOf(ControlLink.CTRL), 'C'.code) }
        add(R.drawable.ic_ctl_paste, "Pegar", gray) { link?.combo(listOf(ControlLink.CTRL), 'V'.code) }
        add(R.drawable.ic_ctl_undo, "Deshacer", gray) { link?.combo(listOf(ControlLink.CTRL), 'Z'.code) }
        add(R.drawable.ic_ctl_all, "Todo", gray) { link?.combo(listOf(ControlLink.CTRL), 'A'.code) }
        add(R.drawable.ic_ctl_start, "Inicio", gray) { link?.tap(ControlLink.WIN) }
        add(R.drawable.ic_ctl_windows, "Ventanas", gray) { link?.combo(listOf(ControlLink.WIN), ControlLink.TAB) }
        add(R.drawable.ic_ctl_desktop, "Escritorio", gray) { link?.combo(listOf(ControlLink.WIN), 'D'.code) }
        otherBtn = add(R.drawable.ic_ctl_screen, "Otra pantalla", gray) { link?.combo(listOf(ControlLink.WIN, ControlLink.SHIFT), ControlLink.RIGHT) }
        exitBtn = add(R.drawable.ic_ctl_close, "Salir", "#D92F42") { onExit() }
        // si no caben (letra muy grande, móvil estrecho), la fila se desliza
        row.isHorizontalScrollBarEnabled = false
        row.background = round(Color.parseColor("#F2181821"), 24f).also { it.setStroke(1, Color.parseColor("#3A3A48")) }
        row.addView(list)
        val rp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        rp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        rp.setMargins((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), 0)
        root.addView(row, rp)
        // el punto de estado también la abre y la cierra
        dot.setOnClickListener { if (isOpen) closeRow() else openRow() }
    }

    private fun buildKeys() {
        keys.orientation = LinearLayout.HORIZONTAL
        keys.setBackgroundColor(Color.parseColor("#1B1B24"))
        val p = (5 * dp).toInt()
        keys.setPadding(p * 2, p, p * 2, p)
        fun add(t: String, w: Float, f: () -> Unit): TextView {
            val v = TextView(act)
            v.text = t
            v.textSize = 13f
            v.setTextColor(Color.WHITE)
            v.gravity = Gravity.CENTER
            v.maxLines = 1
            v.background = round(Color.parseColor("#2F2F3C"), 9f)
            v.setOnClickListener { f() }
            val lp = LinearLayout.LayoutParams(0, (34 * dp).toInt(), w)
            lp.setMargins(p / 2, 0, p / 2, 0)
            keys.addView(v, lp)
            return v
        }
        fun mod(t: String, vk: Int) {
            mods[vk] = add(t, 1f) {
                if (!on.remove(vk)) on.add(vk)
                mods[vk]?.background = round(Color.parseColor(if (vk in on) "#7C5CFF" else "#2F2F3C"), 9f)
            }
        }
        add("Esc", 1f) { press(ControlLink.ESC) }
        add("Tab", 1f) { press(ControlLink.TAB) }
        mod("Ctrl", ControlLink.CTRL)
        mod("Alt", ControlLink.ALT)
        mod("Mayús", ControlLink.SHIFT)
        mod("Win", ControlLink.WIN)
        add("Supr", 1.2f) { press(ControlLink.DEL) }
        add("←", 1f) { press(ControlLink.LEFT) }
        add("↑", 1f) { press(ControlLink.UP_ARROW) }
        add("↓", 1f) { press(ControlLink.DOWN_ARROW) }
        add("→", 1f) { press(ControlLink.RIGHT) }
        add("Ocultar", 1.5f) { hideKeyboard() }
        val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.BOTTOM
        root.addView(keys, lp)
    }
}
