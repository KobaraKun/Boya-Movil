package es.boya.movil

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Permiso y sesión para que el PC controle el móvil. Apagado de serie; hay que aceptarlo en el móvil, con huella o PIN, cada vez,
 * y solo vale mientras dure esa conexión. El PC no puede encender nada: solo pedirlo.
 */
object PhoneControl {
    /** Lo que se le dice al PC sobre si se puede pedir. */
    const val OFF_HERE = 0
    const val READY = 1
    const val NO_PERMISSION = 2
    const val ONE_APP = 3
    const val PHONE_LOCKED = 4
    const val TOO_SOON = 5
    const val REFUSED = 6

    class Ask(val id: String, val up: ScreenUp, val pc: String)

    @Volatile var hand: BoyaHand? = null
    @Volatile var ask: Ask? = null
        private set
    /** Para actualizar el aviso fijo y la pantalla de la app. */
    @Volatile var onChange: (() -> Unit)? = null
    private val net = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val rejected = ArrayDeque<Long>()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("boya_scr", Context.MODE_PRIVATE)
    fun allowed(ctx: Context) = prefs(ctx).getBoolean("ctlphone", false)
    fun allow(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("ctlphone", on).apply()
        if (!on) { stop(PhoneGate.BY_USER); hand?.let { try { it.disableSelf() } catch (e: Exception) { } } }
        changed()
    }
    fun revokeAfter(ctx: Context) = prefs(ctx).getBoolean("ctlrevoke", false)
    fun revokeAfter(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("ctlrevoke", on).apply()

    val active: Boolean get() = hand?.busyWith != null

    fun state(ctx: Context, full: Boolean): Int = when {
        !allowed(ctx) -> OFF_HERE
        hand == null -> NO_PERMISSION
        !full -> ONE_APP
        (ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked -> PHONE_LOCKED
        else -> READY
    }

    /** Nunca desde el hilo principal: es red. */
    fun tell(up: ScreenUp, type: Int, data: ByteArray?) { net.execute { try { up.send(type, 0, data) } catch (e: Exception) { } } }

    /** Llega algo del PC por la conexión de la pantalla. */
    fun onRecord(ctx: Context, up: ScreenUp, full: Boolean, type: Int, data: ByteArray) {
        if (type != PhoneGate.ASK) { hand?.order(up, type, data); return }
        synchronized(this) {
            if (ask != null || active) return
            val now = SystemClock.elapsedRealtime()
            while (rejected.isNotEmpty() && now - rejected.first() > 10 * 60_000) rejected.removeFirst()
            var s = state(ctx, full)
            if (s == READY && (rejected.size >= 3 || (rejected.isNotEmpty() && now - rejected.last() < 10_000))) s = TOO_SOON
            if (s != READY) { tell(up, PhoneGate.DENIED, byteArrayOf(s.toByte())); return }
            val a = Ask(SecureRandom().nextLong().toString(16), up, Store(ctx).pcName.ifEmpty { "El PC" })
            ask = a
            main.post {
                try { hand!!.startActivity(Intent(hand, ControlAskActivity::class.java).putExtra("id", a.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)) }
                catch (e: Exception) { answer(a.id, false) }
            }
            main.postDelayed({ if (ask === a) answer(a.id, false) }, 60_000)
        }
    }

    fun answer(id: String, yes: Boolean) {
        val a = synchronized(this) { val x = ask; if (x == null || x.id != id) return; ask = null; x }
        val h = hand
        if (yes && h != null && allowed(h) && !h.locked()) { h.begin(a.up, a.pc); return }
        synchronized(this) { rejected.addLast(SystemClock.elapsedRealtime()) }
        tell(a.up, PhoneGate.DENIED, byteArrayOf(REFUSED.toByte()))
    }

    fun stop(why: Int) { hand?.finish(why) }

    /** Se ha cortado la conexión o se ha dejado de compartir: el permiso muere con ella. */
    fun gone(up: ScreenUp?) {
        if (up == null) return
        synchronized(this) { if (ask?.up === up) ask = null }
        val h = hand
        if (h != null && h.busyWith === up) h.finish(PhoneGate.LOST)
    }

    fun changed() { val f = onChange ?: return; main.post { f() } }
}

/** El permiso de accesibilidad de Android: solo se usa para tocar y escribir cuando el usuario ha aceptado que el PC controle el móvil. */
class BoyaHand : AccessibilityService(), PhoneGate.Phone, Finger.Io {
    companion object {
        /** Pantallas donde el PC no puede tocar ni escribir: con ellas podría darse permisos, instalar cosas o pagar. */
        private val SHUT = setOf(
            "com.android.settings", "com.samsung.accessibility", "com.android.vending", "com.sec.android.app.samsungapps",
            "com.google.android.packageinstaller", "com.android.packageinstaller", "com.samsung.android.packageinstaller",
            "com.google.android.permissioncontroller", "com.android.permissioncontroller", "com.samsung.android.permissioncontroller",
            "com.google.android.gms", "com.android.credentialmanager", "com.android.companiondevicemanager", "com.android.vpndialogs", "com.android.managedprovisioning",
            "com.samsung.android.spay", "com.samsung.android.samsungpass", "com.samsung.android.samsungpassautofill", "com.samsung.android.authfw", "com.samsung.knox.securefolder", "com.google.android.apps.walletnfcrel"
        )
        private val SHUT_PREFIX = listOf("com.samsung.android.settings", "com.android.settings.", "com.samsung.android.sm", "com.samsung.android.lool", "com.samsung.android.biometrics")
        private const val SYSTEM_UI = "com.android.systemui"
    }

    private val main = Handler(Looper.getMainLooper())
    private var tag: ControlTag? = null
    private var thread: HandlerThread? = null
    @Volatile private var h: Handler? = null
    @Volatile private var gate: PhoneGate? = null
    @Volatile var busyWith: ScreenUp? = null
        private set
    private var finger: Finger? = null
    private var shut: Set<String> = SHUT
    @Volatile private var lastPkg = ""
    @Volatile private var ownDownAt = 0L
    private val screenOff = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { finish(PhoneGate.LOCKED) } }

    override fun onServiceConnected() { PhoneControl.hand = this; PhoneControl.changed() }
    override fun onUnbind(i: Intent?): Boolean { bye(); return super.onUnbind(i) }
    override fun onDestroy() { bye(); super.onDestroy() }
    private fun bye() { finish(PhoneGate.LOST); if (PhoneControl.hand === this) PhoneControl.hand = null; PhoneControl.changed() }
    override fun onInterrupt() {}

    /** Solo se mira qué app está delante, y solo mientras el PC controla. */
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (busyWith == null || e == null || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val p = e.packageName?.toString() ?: return
        if (p != SYSTEM_UI) lastPkg = p
    }

    // ---------- sesión ----------
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun begin(up: ScreenUp, pc: String) {
        synchronized(this) {
            if (busyWith != null) return
            val token = ByteArray(PhoneGate.TOKEN)
            SecureRandom().nextBytes(token)
            val th = HandlerThread("boya-mano").also { it.start() }
            thread = th
            h = Handler(th.looper)
            val f = Finger(this)
            finger = f
            val p = ScreenPrefs(this)
            gate = PhoneGate(token, this, f, p.idleMin * 60_000L, p.pauseSecs * 1000L) { SystemClock.elapsedRealtime() }
            shut = SHUT + sensitiveApps()
            lastPkg = ""
            busyWith = up
            registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
            PhoneControl.tell(up, PhoneGate.ON, token)
        }
        main.post { if (busyWith === up) tag = ControlTag(this, pc, { finish(PhoneGate.BY_USER) }, { outside(it) }).also { it.show() } }
        tick(up)
        PhoneControl.changed()
    }

    private fun tick(up: ScreenUp) { h?.postDelayed({ if (busyWith === up) { gate?.tick(); tick(up) } }, 1000) }

    fun order(up: ScreenUp, type: Int, data: ByteArray) { if (busyWith === up) h?.post { if (busyWith === up) gate?.on(type, data) } }

    /** Termina el control. Se puede llamar desde cualquier hilo y las veces que haga falta. */
    fun finish(why: Int) {
        val up: ScreenUp
        synchronized(this) {
            up = busyWith ?: return
            busyWith = null
            val g = gate
            gate = null
            val th = thread
            thread = null
            val hh = h
            h = null
            // se levanta el dedo y se deja un momento para que Android acabe el gesto
            hh?.post { g?.kill() }
            hh?.postDelayed({ th?.quitSafely() }, 800)
            try { unregisterReceiver(screenOff) } catch (e: Exception) { }
        }
        PhoneControl.tell(up, PhoneGate.OFF, byteArrayOf(why.toByte()))
        main.post { tag?.hide(); tag = null }
        if (PhoneControl.revokeAfter(this) || !PhoneControl.allowed(this)) main.postDelayed({ if (busyWith == null) try { disableSelf() } catch (e: Exception) { } }, 1000)
        PhoneControl.changed()
    }

    override fun end(why: Int) = finish(why)
    override fun tell(type: Int, data: ByteArray?) {
        val up = busyWith ?: return
        PhoneControl.tell(up, type, data)
        if (type == PhoneGate.PAUSED || type == PhoneGate.FREE) main.post { tag?.paused(type == PhoneGate.PAUSED) }
    }

    /** Un toque fuera del aviso: si no lo acaba de dar el PC, es una persona. */
    private fun outside(device: Int) {
        val own = device <= 0 || SystemClock.uptimeMillis() - ownDownAt < 400
        if (!own) h?.post { gate?.touched() }
    }

    // ---------- dónde no se puede ----------
    private fun sensitiveApps(): Set<String> {
        val out = HashSet<String>()
        out.add(packageName)
        for (a in listOf(Settings.ACTION_SETTINGS, Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
            try { packageManager.resolveActivity(Intent(a), 0)?.activityInfo?.packageName?.let { if (it != "android") out.add(it) } } catch (e: Exception) { }
        return out
    }

    private fun isShut(pkg: String) = pkg in shut || SHUT_PREFIX.any { pkg.startsWith(it) }

    override fun locked(): Boolean = (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    override fun forbidden(x: Int, y: Int): Boolean {
        val r = Rect()
        var known = false
        var blind = false
        try {
            // basta con que una de las ventanas de ese punto esté vetada
            for (w in windows) {
                if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
                w.getBoundsInScreen(r)
                if (!r.contains(x, y)) continue
                val p = w.root?.packageName?.toString()
                if (p == null) { if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) blind = true; continue }
                known = true
                if (isShut(p)) return true
                // las preguntas de Android (compartir pantalla, depuración USB…) son ventanas de aplicación del sistema
                if (p == SYSTEM_UI && w.type == AccessibilityWindowInfo.TYPE_APPLICATION) return true
            }
        } catch (e: Exception) { blind = true }
        // si alguna ventana no dice de quién es, manda la última app conocida; y si tampoco se sabe, no se toca
        return if (known && !blind) isShut(lastPkg) && focusedPkg() == lastPkg else lastPkg.isEmpty() || isShut(lastPkg)
    }

    private fun focusedPkg(): String = try { rootInActiveWindow?.packageName?.toString() ?: "" } catch (e: Exception) { "" }

    // ---------- el dedo ----------
    private val metrics: Rect get() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= 30) return wm.maximumWindowMetrics.bounds
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        return Rect(0, 0, m.widthPixels, m.heightPixels)
    }
    override val width: Int get() = metrics.width()
    override val height: Int get() = metrics.height()
    override val density: Float get() = resources.displayMetrics.density
    override fun later(ms: Long, f: () -> Unit) { h?.postDelayed({ f() }, ms) }

    private var line: GestureDescription.StrokeDescription? = null

    override fun stroke(x0: Int, y0: Int, x1: Int, y1: Int, ms: Long, first: Boolean, last: Boolean): Boolean {
        val f = finger ?: return false
        return try {
            val p = Path()
            p.moveTo(x0.toFloat(), y0.toFloat())
            if (x1 != x0 || y1 != y0) p.lineTo(x1.toFloat(), y1.toFloat())
            val prev = line
            val s = if (first || prev == null) GestureDescription.StrokeDescription(p, 0, ms, !last) else prev.continueStroke(p, 0, ms, !last)
            line = if (last) null else s
            if (first) ownDownAt = SystemClock.uptimeMillis()
            dispatchGesture(GestureDescription.Builder().addStroke(s).build(), object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { f.done() }
                override fun onCancelled(g: GestureDescription?) { line = null; f.broken(); gate?.touched() }
            }, h)
        } catch (e: Exception) { line = null; false }
    }

    override fun keyboard(show: Boolean) { try { softKeyboardController.showMode = if (show) SHOW_MODE_AUTO else SHOW_MODE_HIDDEN } catch (e: Exception) { } }

    override fun global(n: Int) {
        performGlobalAction(when (n) { 1 -> GLOBAL_ACTION_BACK; 2 -> GLOBAL_ACTION_HOME; 3 -> GLOBAL_ACTION_RECENTS; else -> GLOBAL_ACTION_NOTIFICATIONS })
    }

    // ---------- escribir ----------
    private fun secret(type: Int): Boolean {
        val v = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> v == InputType.TYPE_TEXT_VARIATION_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> v == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** El campo donde está el cursor, si se puede escribir en él. */
    @RequiresApi(33)
    private fun field(): Pair<Int, EditorInfo?> {
        val im = inputMethod ?: return PhoneGate.NO_FIELD to null
        val e = im.currentInputEditorInfo
        if (!im.currentInputStarted || e == null || im.currentInputConnection == null || e.inputType == InputType.TYPE_NULL) return PhoneGate.NO_FIELD to null
        if (isShut(e.packageName ?: "")) return PhoneGate.APP to null
        if (secret(e.inputType)) return PhoneGate.PASSWORD to null
        return PhoneGate.OK to e
    }

    private fun node(): Pair<Int, AccessibilityNodeInfo?> {
        val n = try { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (e: Exception) { null }
        if (n == null || !n.isEditable) return PhoneGate.NO_FIELD to null
        if (isShut(n.packageName?.toString() ?: "")) return PhoneGate.APP to null
        if (n.isPassword) return PhoneGate.PASSWORD to null
        return PhoneGate.OK to n
    }

    /** Antes de Android 13 no se puede escribir como un teclado: se cambia el texto del campo entero. */
    private fun edit(f: (String, Int, Int) -> Pair<String, Int>): Int {
        val (r, n) = node()
        if (n == null) return r
        val old = if (n.isShowingHintText) "" else n.text?.toString() ?: ""
        val a = n.textSelectionStart
        val b = n.textSelectionEnd
        val s = if (a in 0..old.length) minOf(a, if (b in 0..old.length) b else a) else old.length
        val e = if (b in 0..old.length) maxOf(b, s) else s
        val (t, c) = f(old, s, e)
        n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t) })
        n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply { putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, c); putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, c) })
        return PhoneGate.OK
    }

    override fun text(t: String): Int {
        if (Build.VERSION.SDK_INT < 33) return edit { o, s, e -> o.substring(0, s) + t + o.substring(e) to s + t.length }
        val (r, _) = field()
        if (r != PhoneGate.OK) return r
        inputMethod?.currentInputConnection?.commitText(t, 1, null)
        return PhoneGate.OK
    }

    override fun key(code: Int, shift: Boolean, ctrl: Boolean): Int {
        if (Build.VERSION.SDK_INT < 33) return when (code) {
            1 -> edit { o, s, e -> val from = if (e > s) s else if (s > 0) o.offsetByCodePoints(s, -1) else 0; o.substring(0, from) + o.substring(e) to from }
            2 -> { val (r, n) = node(); if (n != null && Build.VERSION.SDK_INT >= 30) n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id); r }
            else -> PhoneGate.OK
        }
        val (r, e) = field()
        if (e == null) return r
        val ic = inputMethod?.currentInputConnection ?: return PhoneGate.NO_FIELD
        when (code) {
            2 -> {
                val a = e.imeOptions and EditorInfo.IME_MASK_ACTION
                val sends = a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED && e.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0
                if (sends && !shift) { ic.performEditorAction(a); return PhoneGate.OK }
                if (e.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) { ic.commitText("\n", 1, null); return PhoneGate.OK }
            }
            13 -> { ic.performContextMenuAction(android.R.id.selectAll); return PhoneGate.OK }
            14 -> { ic.performContextMenuAction(android.R.id.undo); return PhoneGate.OK }
            15 -> { ic.performContextMenuAction(android.R.id.redo); return PhoneGate.OK }
        }
        val k = when (code) {
            1 -> KeyEvent.KEYCODE_DEL
            2 -> KeyEvent.KEYCODE_ENTER
            3 -> KeyEvent.KEYCODE_FORWARD_DEL
            4 -> KeyEvent.KEYCODE_DPAD_LEFT
            5 -> KeyEvent.KEYCODE_DPAD_UP
            6 -> KeyEvent.KEYCODE_DPAD_RIGHT
            7 -> KeyEvent.KEYCODE_DPAD_DOWN
            8 -> KeyEvent.KEYCODE_MOVE_HOME
            9 -> KeyEvent.KEYCODE_MOVE_END
            10 -> KeyEvent.KEYCODE_TAB
            11 -> KeyEvent.KEYCODE_PAGE_UP
            else -> KeyEvent.KEYCODE_PAGE_DOWN
        }
        val meta = (if (shift) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0) or (if (ctrl) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0)
        val t = SystemClock.uptimeMillis()
        ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, k, 0, meta))
        ic.sendKeyEvent(KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, k, 0, meta))
        return PhoneGate.OK
    }

    override fun copy(cut: Boolean): String? {
        if (Build.VERSION.SDK_INT < 33) {
            val (_, n) = node()
            val t = n?.text?.toString() ?: return null
            val a = minOf(n.textSelectionStart, n.textSelectionEnd)
            val b = maxOf(n.textSelectionStart, n.textSelectionEnd)
            return if (a in 0 until b && b <= t.length) t.substring(a, b) else null
        }
        val (r, _) = field()
        if (r != PhoneGate.OK) return null
        val ic = inputMethod?.currentInputConnection ?: return null
        val s = ic.getSurroundingText(0, 0, 0) ?: return null
        val a = minOf(s.selectionStart, s.selectionEnd)
        val b = maxOf(s.selectionStart, s.selectionEnd)
        val t = s.text?.toString() ?: return null
        if (a < 0 || a >= b || b > t.length) return null
        ic.performContextMenuAction(if (cut) android.R.id.cut else android.R.id.copy)
        return t.substring(a, b)
    }
}
