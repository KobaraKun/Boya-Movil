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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Todo lo que se ve y se toca al controlar el PC: gestos sobre la imagen, barra lateral y teclas de PC encima del teclado. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ControlOverlay(private val act: Activity, private val root: FrameLayout, private val surface: View, private val onEnd: () -> Unit) {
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
    private var shift = 0f             // lo que sube la imagen para que el teclado no tape lo que se escribe
    private var lastY = 0f
    private var dim = false            // barra casi transparente, para no tapar la imagen
    private val dimRun: Runnable = Runnable { fade(true) }
    private val settleRun: Runnable = object : Runnable { override fun run() { if (settling) { settling = settle(); if (settling) pad.postOnAnimation(this) } } }
    private var settling = false

    private val pad = Pad(act)
    private val catcher = Catcher(act)
    private val bar = LinearLayout(act)
    private val keys = LinearLayout(act)
    private val dot = View(act)
    private val mods = LinkedHashMap<Int, TextView>()
    private val on = HashSet<Int>()
    private lateinit var modeBtn: ImageView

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
        buildBar()
        buildKeys()
        place()
        show(false)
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
    }

    // ---------- empezar y terminar ----------
    fun start(l: ControlLink, extended: Boolean) {
        link = l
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
        bar.visibility = View.VISIBLE
        wake()
        keys.visibility = View.GONE
    }

    fun stop() {
        val l = link ?: return
        link = null
        mouse.cancel()
        settling = false
        main.removeCallbacks(dimRun)
        l.stop()
        hideKeyboard()
        clearMods()
        zoom = 1f; tx = 0f; ty = 0f; shift = 0f
        apply()
        show(false)
        onEnd()
    }

    val running: Boolean get() = link != null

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
        keys.visibility = if (open) View.VISIBLE else View.GONE
        if (!open) clearMods()
        (keys.layoutParams as FrameLayout.LayoutParams).let { it.bottomMargin = ime; keys.layoutParams = it }
        val free = root.height - ime - 44 * dp
        shift = if (open) maxOf(0f, lastY - free * 0.6f) else 0f
        bar.visibility = if (open) View.GONE else View.VISIBLE
        if (!open) wake()
        apply()
    }

    private fun show(v: Boolean) {
        val s = if (v) View.VISIBLE else View.GONE
        pad.visibility = s
        bar.visibility = s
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
                    MotionEvent.ACTION_DOWN, 211 -> if (e.actionMasked == 211 || e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0) mouse.penButton(e.x, e.y) else mouse.down(e.x, e.y, e.eventTime)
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
                MotionEvent.ACTION_DOWN -> { two = false; mouse.down(e.x, e.y, e.eventTime) }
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

    private fun paintMode() { modeBtn.background = circle(Color.parseColor(if (active) "#7C5CFF" else "#2A2A36")) }

    /** La barra se enseña entera y, si no se toca en unos segundos, se queda casi transparente. El botón rojo no cambia nunca. */
    private fun wake() {
        fade(false)
        main.removeCallbacks(dimRun)
        main.postDelayed(dimRun, 4000)
    }

    private fun fade(v: Boolean) {
        dim = v
        bar.background?.alpha = if (v) 32 else 255
        for (i in 0 until bar.childCount - 1) bar.getChildAt(i).alpha = if (v) 0.3f else 1f
    }

    private fun buildBar() {
        bar.orientation = LinearLayout.VERTICAL
        bar.background = round(Color.parseColor("#ED121218"), 26f)
        val p = (6 * dp).toInt()
        bar.setPadding(p, p, p, p)
        fun add(icon: Int, name: String, color: String, always: Boolean = false, f: () -> Unit): ImageView {
            val v = ImageView(act)
            v.setImageResource(icon)
            v.contentDescription = name
            v.background = circle(Color.parseColor(color))
            val i = (10 * dp).toInt()
            v.setPadding(i, i, i, i)
            // casi transparente: el primer toque solo la enseña, para no pegar ni deshacer sin querer
            v.setOnClickListener { if (dim && !always) wake() else { wake(); f() } }
            val lp = LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt())
            lp.setMargins(0, (3 * dp).toInt(), 0, (3 * dp).toInt())
            bar.addView(v, lp)
            return v
        }
        modeBtn = add(R.drawable.ic_ctl_mouse, "Controlar o solo mirar", "#7C5CFF") { active = !active; mouse.cancel(); paintMode(); toast(if (active) "Los toques van al PC." else "Solo mirar: los toques mueven la imagen.", true) }
        add(R.drawable.ic_ctl_keyboard, "Teclado", "#2A2A36") { showKeyboard() }
        add(R.drawable.ic_ctl_copy, "Copiar", "#2A2A36") { link?.combo(listOf(ControlLink.CTRL), 'C'.code) }
        add(R.drawable.ic_ctl_paste, "Pegar", "#2A2A36") { link?.combo(listOf(ControlLink.CTRL), 'V'.code) }
        add(R.drawable.ic_ctl_undo, "Deshacer", "#2A2A36") { link?.combo(listOf(ControlLink.CTRL), 'Z'.code) }
        add(R.drawable.ic_ctl_close, "Dejar de controlar", "#D92F42", true) { stop() }
        val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        lp.setMargins(0, 0, (12 * dp).toInt(), 0)
        root.addView(bar, lp)
        // tocar el punto rojo esconde o enseña la barra
        dot.setOnClickListener { bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE; wake() }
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
