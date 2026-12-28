package es.boya.movil

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * «Lo controla…»: siempre a la vista mientras el PC controla el móvil. Se enseña entero unos segundos y se recoge en un lateral como una
 * pestaña; al tocarla vuelve a salir, con el botón de cortar. Se puede arrastrar arriba, abajo o al otro lado.
 */
@SuppressLint("ClickableViewAccessibility")
class ControlTag(private val ctx: Context, pc: String, private val cut: () -> Unit, private val outside: (Int) -> Unit) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val sp = ctx.getSharedPreferences("boya_scr", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val d = ctx.resources.displayMetrics.density
    private val prefs = ScreenPrefs(ctx)
    private val k = when (prefs.tagSize) { 0 -> 0.8f; 2 -> 1.35f; else -> 1f }
    private fun dp(v: Int) = (v * d + 0.5f).toInt()
    private fun sz(v: Int) = (v * d * k + 0.5f).toInt()   // lo que crece con el ajuste de tamaño
    private val name = "Lo controla $pc"
    private var left = sp.getBoolean("tagleft", false)
    private var shown = false
    private var open = true
    private val fold = Runnable { set(false) }

    private val dot = View(ctx).also { it.background = round(RED, 99) }
    private val text = TextView(ctx).also {
        it.text = name
        it.textSize = 13f * k
        it.setTextColor(Color.WHITE)
        it.setPadding(dp(9), 0, dp(4), 0)
        it.maxLines = 1
    }
    private val stop = TextView(ctx).also {
        it.text = "Cortar"
        it.textSize = 13f * k
        it.setTextColor(Color.WHITE)
        it.background = round(RED, 99)
        it.gravity = Gravity.CENTER
        it.setPadding(dp(13), dp(7), dp(13), dp(7))
        it.setOnClickListener { cut() }
    }
    private val pill = LinearLayout(ctx).also {
        it.orientation = LinearLayout.HORIZONTAL
        it.gravity = Gravity.CENTER_VERTICAL
        it.background = round(DARK, 99)
        it.setPadding(dp(14), dp(6), dp(6), dp(6))
        it.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)))
        it.addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        it.addView(stop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { p -> p.setMargins(dp(6), 0, 0, 0) })
    }
    private val bar = View(ctx)
    // la zona que se toca es más ancha que la pestaña que se ve
    private val tab = FrameLayout(ctx).also { it.addView(bar, FrameLayout.LayoutParams(sz(9), sz(56))) }
    private val root = FrameLayout(ctx).also {
        it.addView(pill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        it.addView(tab, FrameLayout.LayoutParams(maxOf(dp(24), sz(24)), sz(56)))
    }

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    )

    private companion object {
        val RED = Color.parseColor("#E5394B")
        val AMBER = Color.parseColor("#F0A72E")
        val DARK = Color.parseColor("#F0101016")
    }

    private fun round(color: Int, r: Int) = GradientDrawable().also { it.setColor(color); it.cornerRadius = r * d }

    fun show() {
        lp.y = sp.getInt("tagy", dp(170))
        root.setOnTouchListener(Drag())
        set(true)
        try { wm.addView(root, lp); shown = true } catch (e: Exception) { cut(); return }   // sin aviso a la vista no hay control
    }

    fun hide() {
        main.removeCallbacks(fold)
        if (shown) try { wm.removeView(root) } catch (e: Exception) { }
        shown = false
    }

    fun paused(on: Boolean) {
        val c = if (on) AMBER else RED
        text.text = if (on) "En pausa: usas tú el móvil" else name
        dot.background = round(c, 99)
        bar.background = round(c, 6)
    }

    private fun set(o: Boolean) {
        open = o
        main.removeCallbacks(fold)
        if (o) main.postDelayed(fold, prefs.tagSecs * 1000L)
        pill.visibility = if (o) View.VISIBLE else View.GONE
        tab.visibility = if (o) View.GONE else View.VISIBLE
        bar.background = bar.background ?: round(RED, 6)
        (bar.layoutParams as FrameLayout.LayoutParams).gravity = if (left) Gravity.START else Gravity.END
        bar.requestLayout()
        lp.gravity = Gravity.TOP or (if (left) Gravity.LEFT else Gravity.RIGHT)
        lp.x = if (o) dp(10) else 0
        place()
    }

    private fun place() { if (shown) try { wm.updateViewLayout(root, lp) } catch (e: Exception) { } }

    private inner class Drag : View.OnTouchListener {
        private var x0 = 0f
        private var y0 = 0f
        private var from = 0
        private var moved = false
        override fun onTouch(v: View?, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> outside(e.deviceId)
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; from = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && Math.abs(e.rawX - x0) + Math.abs(e.rawY - y0) > dp(10)) moved = true
                    if (moved) { lp.y = (from + e.rawY - y0).toInt().coerceIn(dp(30), maxOf(dp(30), ctx.resources.displayMetrics.heightPixels - dp(90))); place() }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) { if (!open) set(true) }
                    else {
                        left = e.rawX < ctx.resources.displayMetrics.widthPixels / 2f
                        sp.edit().putInt("tagy", lp.y).putBoolean("tagleft", left).apply()
                        set(open)
                    }
                }
            }
            return true
        }
    }
}
