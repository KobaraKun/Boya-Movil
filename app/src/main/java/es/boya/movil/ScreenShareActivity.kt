package es.boya.movil

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Enseñar la pantalla del móvil en el PC: calidad, fluidez, permiso para que el PC lo controle y empezar o parar. El permiso para capturar lo pide Android cada vez. */
class ScreenShareActivity : ComponentActivity() {
    private var q by mutableStateOf("mid")
    private var fps by mutableStateOf(60)
    private var status by mutableStateOf("")
    private var sharing by mutableStateOf(false)
    private var allow by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    private var driven by mutableStateOf(false)
    private var dev by mutableStateOf(false)
    private var help by mutableStateOf(false)
    private var whole = false

    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == RESULT_OK && d != null) {
            try { ScreenShareService.start(this, r.resultCode, d, q, fps, whole) } catch (e: Exception) { status = "No se pudo empezar: " + (e.message ?: "") }
        } else status = "No has dado permiso para compartir."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val sp = getSharedPreferences("boya_scr", MODE_PRIVATE)
        q = sp.getString("upq", "mid") ?: "mid"
        if (q !in listOf("low", "mid", "high")) q = "mid"
        fps = sp.getInt("upfps", 60).coerceIn(10, 120)
        val pc = Store(this).pcName.ifEmpty { "tu PC" }
        refresh()
        setContent { Share(pc) }
        // viene del aviso «El PC quiere ver tu pantalla»: directo a la pregunta de Android
        if (savedInstanceState == null && intent?.getBooleanExtra("ask", false) == true && !ScreenShareService.active) request()
    }

    @Composable
    private fun Share(pc: String) {
        BoyaPage("Enseñar mi móvil", "Se abre una ventana en $pc", { finish() }) {
            item(key = "e:img") {
                Group("Imagen") {
                    QualityFields(q, fps, !sharing, { q = it; save { putString("upq", it) } }, { fps = it; save { putInt("upfps", it) } })
                }
            }
            item(key = "e:ctl") {
                Group("Control") {
                    SwitchLine("Dejar que el PC lo controle", ctlText(), R.drawable.ic_s_mouse, if (allow && !ready) warnColor() else okColor(), allow) { PhoneControl.allow(this@ScreenShareActivity, it); refresh() }
                    if (allow && !ready) Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (Build.VERSION.SDK_INT >= 33) Soft("1. Permitir ajustes restringidos") { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                        Soft(if (Build.VERSION.SDK_INT >= 33) "2. Activar en Accesibilidad" else "Activar en Accesibilidad") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        Note("El paso 1 está en los tres puntos de arriba a la derecha; si no sale, sáltalo. En el 2, busca «Boya Móvil» en las apps instaladas.")
                    }
                    Rule()
                    Line2("Seguridad y aviso", "Corte, pausa y pestaña lateral", R.drawable.ic_h_shield, MaterialTheme.colorScheme.primary, { startActivity(Intent(this@ScreenShareActivity, ScreenTuneActivity::class.java)) }) { Arrow() }
                    // Android 15 o posterior tapa el texto de los avisos al compartir; solo se cambia en las opciones de desarrollador
                    if (Build.VERSION.SDK_INT >= 35) {
                        Rule()
                        Line2("Avisos sin texto", "Lo hace Android. Cómo cambiarlo", R.drawable.ic_h_bell, blueColor(), { help = !help }) { Arrow(help) }
                        if (help) Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Note("Android los tapa al compartir para que no se vean códigos ni mensajes privados. " +
                                (if (dev) "Para quitarlo, enciende ahí «Desactivar protecciones de uso compartido de pantalla» (en otros móviles puede llamarse parecido) y vuelve a compartir."
                                else "Para quitarlo hacen falta las opciones de desarrollador: entra en «Información de software», toca 7 veces «Número de compilación» y vuelve aquí.") +
                                " Mientras esté quitado, quien vea la pantalla en el PC podrá leer también los códigos que te lleguen.")
                            Soft(if (dev) "Abrir las opciones de desarrollador" else "Abrir «Acerca del teléfono»") { open(Intent(if (dev) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS)) }
                        }
                    }
                }
            }
            item(key = "e:go") {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (status.isNotEmpty()) Banner(status, if (sharing) Tone.INFO else Tone.WARN)
                    Primary(if (sharing) "Dejar de compartir" else "Compartir pantalla") { if (ScreenShareService.active) ScreenShareService.stop(this@ScreenShareActivity) else request() }
                    Note((if (allow) "Se compartirá la pantalla entera. " else "Android te preguntará qué compartir: «Pantalla completa» o una sola app. ") + "Se verán también los avisos que lleguen. Las apps protegidas (Netflix, algunos bancos…) salen en negro.")
                }
            }
        }
    }

    private fun ctlText(): String = when {
        !allow -> "Apagado: el PC solo puede ver"
        !ready -> "Falta el permiso de Android"
        driven -> "Lo está controlando ahora"
        else -> "Listo · lo aceptas con tu huella"
    }

    private fun save(f: android.content.SharedPreferences.Editor.() -> Unit) { val e = getSharedPreferences("boya_scr", MODE_PRIVATE).edit(); e.f(); e.apply() }

    private fun open(i: Intent) { try { startActivity(i) } catch (e: Exception) { status = "No se pudo abrir esa pantalla. Búscala en Ajustes." } }

    override fun onStart() { super.onStart(); ScreenShareService.onChange = { refresh() }; refresh() }
    override fun onResume() { super.onResume(); refresh(); window.decorView.postDelayed({ refresh() }, 700) }   // al volver de Accesibilidad tarda un momento en estar listo
    override fun onStop() { ScreenShareService.onChange = null; super.onStop() }

    private fun request() {
        status = ""
        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        // para controlar hace falta la pantalla entera: si no, el PC tocaría donde no es
        whole = PhoneControl.allowed(this)
        try { ask.launch(if (whole && Build.VERSION.SDK_INT >= 34) m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else m.createScreenCaptureIntent()) } catch (e: Exception) { status = "Este móvil no deja compartir la pantalla." }
    }

    private fun refresh() {
        sharing = ScreenShareService.active
        if (ScreenShareService.message.isNotEmpty()) status = ScreenShareService.message
        allow = PhoneControl.allowed(this)
        ready = PhoneControl.hand != null
        driven = PhoneControl.active
        dev = Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
    }
}
