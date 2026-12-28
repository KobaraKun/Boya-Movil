package es.boya.movil

import android.app.KeyguardManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** «El PC quiere controlar este móvil»: se pregunta cada vez, lo destacado es decir que no y hay que confirmar con la huella o el PIN. */
class ControlAskActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var yes: TextView
    private lateinit var note: TextView
    private var id = ""
    private var wait = 3
    private var checking = false
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> checking = false; if (r.resultCode == RESULT_OK) done(true) else failed() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun round(c: Int, r: Int) = GradientDrawable().also { it.setColor(c); it.cornerRadius = r * resources.displayMetrics.density }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val a = PhoneControl.ask
        id = intent?.getStringExtra("id") ?: ""
        if (a == null || a.id != id) { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ink = Color.parseColor("#1B1B22")
        val grey = Color.parseColor("#4C4C58")
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.background = round(Color.WHITE, 28)
        box.setPadding(dp(20), dp(24), dp(20), dp(18))
        box.addView(text("«${a.pc}» quiere controlar este móvil", 19f, ink, true))
        box.addView(text("Podrá tocar, deslizar y escribir como si lo tuviera en la mano. Si tocas tú la pantalla, mandas tú. Para cortarlo, bloquea el móvil o usa el aviso del lateral.", 14.5f, grey, false).also { it.setPadding(0, dp(10), 0, dp(18)) })
        box.addView(button("Solo ver", Color.parseColor("#7C5CFF"), Color.WHITE).also { it.setOnClickListener { done(false) } }, row(0))
        yes = button("", Color.parseColor("#E8E8EE"), ink)
        yes.setOnClickListener { if (wait <= 0) confirm() }
        box.addView(yes, row(9))
        note = text("Después te pedirá la huella o el PIN.", 12.5f, grey, false)
        note.gravity = Gravity.CENTER
        box.addView(note, row(12))
        val host = FrameLayout(this)
        host.setBackgroundColor(Color.parseColor("#99000000"))
        val p = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        p.setMargins(dp(12), 0, dp(12), dp(34))
        host.addView(box, p)
        setContentView(host)
        count()
    }

    private fun row(top: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(0, dp(top), 0, 0) }

    private fun text(t: String, size: Float, c: Int, bold: Boolean): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = size
        v.setTextColor(c)
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD)
        return v
    }

    private fun button(t: String, bg: Int, c: Int): TextView {
        val v = text(t, 15.5f, c, true)
        v.gravity = Gravity.CENTER
        v.background = round(bg, 26)
        v.setPadding(dp(10), dp(15), dp(10), dp(15))
        v.isClickable = true
        v.isFocusable = true
        // si otra app dibuja algo encima, el toque no cuenta
        v.filterTouchesWhenObscured = true
        return v
    }

    private fun count() {
        if (isFinishing) return
        val a = PhoneControl.ask
        if (a == null || a.id != id) { finish(); return }   // se ha cortado o ha caducado
        yes.text = if (wait > 0) "Ver y controlar ($wait)" else "Ver y controlar"
        yes.alpha = if (wait > 0) 0.5f else 1f
        if (wait > 0) wait--
        main.postDelayed({ count() }, 1000)
    }

    private fun confirm() {
        if (checking) return
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isDeviceSecure) { note.text = "Pon un bloqueo de pantalla (PIN o huella) en el móvil para poder usar esto."; return }
        checking = true
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt.Builder(this)
                .setTitle("Dejar que el PC controle el móvil")
                .setSubtitle("Confirma que eres tú")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
                .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) { checking = false; done(true) }
                    override fun onAuthenticationError(code: Int, msg: CharSequence?) { checking = false; failed() }
                })
        } else {
            @Suppress("DEPRECATION") val i = km.createConfirmDeviceCredentialIntent("Dejar que el PC controle el móvil", "Confirma que eres tú")
            if (i != null) unlock.launch(i) else { checking = false; failed() }
        }
    }

    private fun failed() { note.text = "Sin confirmar que eres tú, el PC solo puede ver." }

    private fun done(ok: Boolean) {
        val i = id
        id = ""
        finish()
        // primero se cierra esta ventana: el PC no puede tocar las de Boya Móvil
        if (i.isNotEmpty()) main.postDelayed({ PhoneControl.answer(i, ok) }, 250)
    }

    override fun onDestroy() {
        val i = id
        id = ""
        if (isFinishing && i.isNotEmpty()) PhoneControl.answer(i, false)
        super.onDestroy()
    }
}
