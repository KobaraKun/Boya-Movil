package es.boya.movil

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Enseñar la pantalla de este móvil en el PC: calidad, fluidez y empezar o parar. Android pide permiso cada vez. */
class ScreenShareActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var go: Button
    private lateinit var fpsLabel: TextView
    private val qBtns = HashMap<String, Button>()
    private var q = "mid"
    private var fps = 60
    private var whole = false
    private lateinit var ctl: CheckBox
    private lateinit var ctlText: TextView
    private lateinit var ctlApp: Button
    private lateinit var ctlAcc: Button
    private lateinit var ctlOff: CheckBox
    private lateinit var tip: TextView
    private var hid: TextView? = null
    private var hidGo: Button? = null

    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == RESULT_OK && d != null) {
            try { ScreenShareService.start(this, r.resultCode, d, q, fps, whole) } catch (e: Exception) { status.text = "No se pudo empezar: " + (e.message ?: "") }
        } else status.text = "No has dado permiso para compartir."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sp = getSharedPreferences("boya_scr", MODE_PRIVATE)
        q = sp.getString("upq", "mid") ?: "mid"
        if (q !in listOf("low", "mid", "high")) q = "mid"
        fps = sp.getInt("upfps", 60).coerceIn(10, 120)
        val grey = Color.parseColor("#AAAAAA")
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setPadding(56, 48, 56, 48)
        val pc = Store(this).pcName.ifEmpty { "tu PC" }
        box.addView(label("Enseñar mi móvil al PC", 22f, Color.WHITE))
        box.addView(label("Se abrirá una ventana en $pc con lo que se vea aquí.", 14f, grey).also { it.setPadding(0, 12, 0, 0) })
        box.addView(label("Calidad", 14f, grey).also { it.setPadding(0, 48, 0, 8) })
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        for ((k, t) in listOf("low" to "Baja", "mid" to "Media", "high" to "Alta")) {
            val b = Button(this)
            b.text = t
            b.isAllCaps = false
            b.setOnClickListener { q = k; sp.edit().putString("upq", k).apply(); paint() }
            qBtns[k] = b
            row.addView(b)
        }
        box.addView(row)
        fpsLabel = label("", 14f, grey)
        fpsLabel.setPadding(0, 36, 0, 8)
        box.addView(fpsLabel)
        val bar = SeekBar(this)
        bar.max = 22   // 10, 15, 20 … 120 FPS
        bar.progress = (fps - 10) / 5
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) { fps = 10 + p * 5; paint() }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) { sp.edit().putInt("upfps", fps).apply() }
        })
        box.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        go = Button(this)
        go.isAllCaps = false
        go.setOnClickListener { if (ScreenShareService.active) ScreenShareService.stop(this) else request() }
        box.addView(go, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.setMargins(0, 48, 0, 0) })
        status = label("", 14f, Color.parseColor("#FFCC66"))
        status.setPadding(0, 28, 0, 0)
        box.addView(status)
        tip = label("", 13f, grey)
        tip.setPadding(0, 48, 0, 0)
        box.addView(tip)
        // Android 15 o posterior tapa el texto de los avisos al compartir; solo se cambia en las opciones de desarrollador
        if (Build.VERSION.SDK_INT >= 35) {
            val t = label("", 13f, grey)
            t.setPadding(0, 40, 0, 0)
            box.addView(t)
            hid = t
            val go = step("") { open(Intent(if (developer()) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS)) }
            box.addView(go, gap(12))
            hidGo = go
        }
        // controlar el móvil desde el PC
        ctl = check("Dejar que el PC controle este móvil") { on -> if (on != PhoneControl.allowed(this)) { PhoneControl.allow(this, on); paint() } }
        box.addView(ctl, gap(56))
        ctlText = label("", 13f, grey)
        ctlText.setPadding(0, 8, 0, 0)
        box.addView(ctlText)
        ctlApp = step("1. Permitir ajustes restringidos") { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        ctlAcc = step("2. Activar en Accesibilidad") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        box.addView(ctlApp, gap(20))
        box.addView(ctlAcc, gap(4))
        ctlOff = check("Quitar el permiso al terminar cada vez") { on -> PhoneControl.revokeAfter(this, on) }
        box.addView(ctlOff, gap(16))
        val host = ScrollView(this)
        host.isFillViewport = true
        host.setBackgroundColor(Color.parseColor("#0B0B0F"))
        host.addView(box)
        setContentView(host)
        paint()
        // viene del aviso «El PC quiere ver tu pantalla»: directo a la pregunta de Android
        if (savedInstanceState == null && intent?.getBooleanExtra("ask", false) == true && !ScreenShareService.active) request()
    }

    private fun gap(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).also { it.setMargins(0, top, 0, 0) }

    private fun check(t: String, f: (Boolean) -> Unit): CheckBox {
        val c = CheckBox(this)
        c.text = t
        c.textSize = 15f
        c.setTextColor(Color.WHITE)
        c.buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#A48CFF"))
        c.setOnCheckedChangeListener { _, on -> f(on) }
        return c
    }

    private fun step(t: String, f: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.isAllCaps = false
        b.setOnClickListener { f() }
        return b
    }

    private fun developer() = Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0

    private fun open(i: Intent) { try { startActivity(i) } catch (e: Exception) { status.text = "No se pudo abrir esa pantalla. Búscala en Ajustes." } }

    override fun onStart() { super.onStart(); ScreenShareService.onChange = { paint() }; paint() }
    override fun onResume() { super.onResume(); paint(); window.decorView.postDelayed({ paint() }, 700) }   // al volver de Accesibilidad tarda un momento en estar listo
    override fun onStop() { ScreenShareService.onChange = null; super.onStop() }

    private fun request() {
        status.text = ""
        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // para controlar hace falta la pantalla entera: si no, el PC tocaría donde no es
        whole = PhoneControl.allowed(this)
        try { ask.launch(if (whole && Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else m.createScreenCaptureIntent()) } catch (e: Exception) { status.text = "Este móvil no deja compartir la pantalla." }
    }

    private fun paint() {
        val on = ScreenShareService.active
        for ((k, b) in qBtns) { b.alpha = if (k == q) 1f else 0.45f; b.isEnabled = !on }
        fpsLabel.text = "Fluidez: $fps FPS"
        go.text = if (on) "Dejar de compartir" else "Empezar a compartir"
        if (ScreenShareService.message.isNotEmpty()) status.text = ScreenShareService.message
        val allow = PhoneControl.allowed(this)
        val ready = PhoneControl.hand != null
        ctl.isChecked = allow
        ctlOff.isChecked = PhoneControl.revokeAfter(this)
        ctlOff.visibility = if (allow) View.VISIBLE else View.GONE
        ctlApp.visibility = if (allow && !ready && Build.VERSION.SDK_INT >= 33) View.VISIBLE else View.GONE
        ctlAcc.visibility = if (allow && !ready) View.VISIBLE else View.GONE
        ctlText.text = if (!allow) "Apagado: el PC solo puede ver. Al encenderlo podrá pedirte el control, y lo aceptarás aquí cada vez con tu huella o PIN."
            else if (!ready) "Falta el permiso de Android. El paso 1 está en los tres puntos de arriba a la derecha (si no sale, sáltalo). En el 2, busca «Boya Móvil» en las apps instaladas."
            else if (PhoneControl.active) "El PC está controlando este móvil."
            else "Listo. Comparte la pantalla y pulsa «Controlar» en la ventana del PC. No podrá tocar los Ajustes, las instalaciones ni Boya Móvil. Si la app de tu banco se queja, marca lo de abajo."
        val dev = developer()
        hid?.text = "¿Los avisos salen sin texto? Lo hace Android para que no se vean códigos ni mensajes privados. " +
            (if (dev) "Para quitarlo, enciende ahí «Desactivar protecciones de uso compartido de pantalla» (en otros móviles puede llamarse parecido) y vuelve a compartir."
            else "Para quitarlo hacen falta las opciones de desarrollador: entra en «Información de software», toca 7 veces «Número de compilación» y vuelve aquí.") +
            " Mientras esté quitado, quien vea la pantalla en el PC podrá leer también los códigos que te lleguen."
        hidGo?.text = if (dev) "Abrir las opciones de desarrollador" else "Abrir «Acerca del teléfono»"
        tip.text = (if (allow) "Se compartirá la pantalla entera. " else "Android te preguntará qué compartir: elige «Pantalla completa» para verlo todo o una sola app. ") + "Se verán también los avisos que lleguen. Las apps protegidas (banca, Netflix…) salen en negro."
    }

    private fun label(t: String, size: Float, color: Int): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = size
        v.setTextColor(color)
        v.gravity = Gravity.CENTER
        return v
    }
}
