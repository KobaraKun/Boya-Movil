package es.boya.movil

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** «Pantalla y control»: los ajustes a medida de compartir pantalla y de controlar en los dos sentidos. Se guardan al momento. */
class ScreenTuneActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val p = ScreenPrefs(this)
        setContent { Tune(p) }
    }

    private fun toSpeed(v: Float) = Math.pow(3.0, v.toDouble()).toFloat()
    private fun fromSpeed(s: Float) = (Math.log(s.toDouble()) / Math.log(3.0)).toFloat().coerceIn(-1f, 1f)

    @Composable
    private fun Tune(p: ScreenPrefs) {
        var speed by remember { mutableStateOf(fromSpeed(p.speed)) }
        var inertia by remember { mutableStateOf(p.inertia) }
        var hold by remember { mutableStateOf(p.hold) }
        var idle by remember { mutableStateOf(p.idleMin) }
        var pause by remember { mutableStateOf(p.pauseSecs) }
        var revoke by remember { mutableStateOf(PhoneControl.revokeAfter(this)) }
        var left by remember { mutableStateOf(p.tagLeft) }
        var size by remember { mutableStateOf(p.tagSize) }
        var secs by remember { mutableStateOf(p.tagSecs) }
        BoyaPage("Pantalla y control", "Se guarda solo", { finish() }) {
            item(key = "t:pc") {
                val c = MaterialTheme.colorScheme.primary
                Group("Cuando controlo el PC") {
                    BlockLine("Velocidad al desplazar", "", R.drawable.ic_s_wheel, c) {
                        Slider(value = speed, onValueChange = { speed = it }, onValueChangeFinished = { p.speed = toSpeed(speed) }, valueRange = -1f..1f, steps = 19)
                        Ends("Lenta", "Rápida")
                    }
                    Rule()
                    SwitchLine("Inercia", "La página sigue al soltar", R.drawable.ic_s_wave, c, inertia) { inertia = it; p.inertia = it }
                    Rule()
                    BlockLine("Pulsación larga", "Para clic derecho y seleccionar", R.drawable.ic_s_hold, c) {
                        Seg(listOf("Corta", "Normal", "Larga"), ScreenPrefs.HOLD.indexOf(hold)) { hold = ScreenPrefs.HOLD[it]; p.hold = hold }
                    }
                }
            }
            item(key = "t:phone") {
                val c = okColor()
                Group("Cuando el PC controla mi móvil") {
                    BlockLine("Cortar si no se usa", "", R.drawable.ic_s_clock, c) {
                        Seg(ScreenPrefs.IDLE.map { "$it min" }, ScreenPrefs.IDLE.indexOf(idle)) { idle = ScreenPrefs.IDLE[it]; p.idleMin = idle }
                    }
                    Rule()
                    BlockLine("Pausa cuando toco yo", "", R.drawable.ic_s_pause, c) {
                        Seg(ScreenPrefs.PAUSE.map { "$it s" }, ScreenPrefs.PAUSE.indexOf(pause)) { pause = ScreenPrefs.PAUSE[it]; p.pauseSecs = pause }
                    }
                    Rule()
                    SwitchLine("Quitar el permiso al terminar", "Por si la app de tu banco se queja", R.drawable.ic_s_lock, c, revoke) { revoke = it; PhoneControl.revokeAfter(this@ScreenTuneActivity, it) }
                }
            }
            item(key = "t:tag") {
                val c = MaterialTheme.colorScheme.error
                Group("Aviso lateral") {
                    BlockLine("Lado", "", R.drawable.ic_s_tab, c) { Seg(listOf("Izquierda", "Derecha"), if (left) 0 else 1) { left = it == 0; p.tagLeft = left } }
                    Rule()
                    BlockLine("Tamaño", "", R.drawable.ic_s_tab, c) { Seg(listOf("Pequeño", "Normal", "Grande"), size) { size = it; p.tagSize = it } }
                    Rule()
                    BlockLine("Se ve entero", "", R.drawable.ic_s_clock, c) { Seg(ScreenPrefs.TAG_SECS.map { "$it s" }, ScreenPrefs.TAG_SECS.indexOf(secs)) { secs = ScreenPrefs.TAG_SECS[it]; p.tagSecs = secs } }
                }
            }
            item(key = "t:end") {
                Note("Los cambios valen desde la próxima vez que se empiece a controlar.")
                AlwaysOn("Huella o PIN en cada sesión, aviso a la vista, Ajustes y pagos vetados, y corte al bloquear el móvil. No se puede quitar.")
                TextButton(onClick = {
                    p.reset()
                    PhoneControl.revokeAfter(this@ScreenTuneActivity, false)
                    speed = fromSpeed(p.speed); inertia = p.inertia; hold = p.hold; idle = p.idleMin; pause = p.pauseSecs; revoke = false; left = p.tagLeft; size = p.tagSize; secs = p.tagSecs
                }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Volver a los valores de serie") }
            }
        }
    }

    @Composable
    private fun Ends(a: String, b: String) {
        Row(Modifier.fillMaxWidth()) {
            Text(a, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(b, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
