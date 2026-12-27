package es.boya.movil

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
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

    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == RESULT_OK && d != null) {
            try { ScreenShareService.start(this, r.resultCode, d, q, fps) } catch (e: Exception) { status.text = "No se pudo empezar: " + (e.message ?: "") }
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
        box.addView(label("Se abrirá una ventana en $pc. Solo se ve; desde el PC no se puede tocar nada.", 14f, grey).also { it.setPadding(0, 12, 0, 0) })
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
        box.addView(label("Android te preguntará qué compartir: elige «Pantalla completa» para verlo todo o una sola app. Se verán también los avisos que lleguen. Las apps protegidas (banca, Netflix…) salen en negro.", 13f, grey).also { it.setPadding(0, 48, 0, 0) })
        val host = ScrollView(this)
        host.isFillViewport = true
        host.setBackgroundColor(Color.parseColor("#0B0B0F"))
        host.addView(box)
        setContentView(host)
        paint()
        // viene del aviso «El PC quiere ver tu pantalla»: directo a la pregunta de Android
        if (savedInstanceState == null && intent?.getBooleanExtra("ask", false) == true && !ScreenShareService.active) request()
    }

    override fun onStart() { super.onStart(); ScreenShareService.onChange = { paint() }; paint() }
    override fun onStop() { ScreenShareService.onChange = null; super.onStop() }

    private fun request() {
        status.text = ""
        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try { ask.launch(m.createScreenCaptureIntent()) } catch (e: Exception) { status.text = "Este móvil no deja compartir la pantalla." }
    }

    private fun paint() {
        val on = ScreenShareService.active
        for ((k, b) in qBtns) { b.alpha = if (k == q) 1f else 0.45f; b.isEnabled = !on }
        fpsLabel.text = "Fluidez: $fps FPS"
        go.text = if (on) "Dejar de compartir" else "Empezar a compartir"
        if (ScreenShareService.message.isNotEmpty()) status.text = ScreenShareService.message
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
