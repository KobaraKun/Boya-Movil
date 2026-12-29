package es.boya.movil

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Equipo del PC en directo: procesador, memoria, cada gráfica, temperatura, batería e internet, con lo que Boya mide en el PC. */
class LiveActivity : ComponentActivity() {
    private var data by mutableStateOf<LiveData?>(null)
    private var status by mutableStateOf("Conectando con el PC…")
    private var ok by mutableStateOf(false)

    private val handler = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private var running = false
    private var again = false

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            poll()
            handler.postDelayed(this, 3000)
        }
    }

    private fun poll() {
        if (!busy.compareAndSet(false, true)) return
        val app = applicationContext
        exec.execute {
            val st: JSONObject? = try { Remote.widgetSync(app, null, true, true) } catch (e: Exception) { null }
            val d = if (st != null) LiveData.of(st) else null
            handler.post {
                busy.set(false)
                if (!running) return@post
                if (d == null) {
                    ok = false
                    status = "El PC no responde ahora mismo"
                } else {
                    ok = true
                    status = Store(app).pcName.ifEmpty { "PC" } + " · cada 3 segundos"
                    data = d
                    // el PC mide el procesador entre dos lecturas: la primera vez se vuelve a preguntar enseguida
                    if (d.cpu == -1 && !again) { again = true; handler.removeCallbacks(tick); handler.postDelayed(tick, 700) }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { LiveScreen(data, status, ok) }
    }

    override fun onResume() {
        super.onResume()
        running = true
        again = false
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        running = false
        handler.removeCallbacks(tick)
    }

    @Composable
    private fun LiveScreen(d: LiveData?, status: String, ok: Boolean) {
        val dim = if (ok) 1f else 0.5f   // datos viejos: se ven apagados
        BoyaPage("Equipo en vivo", status, { finish() }) {
            if (d == null) { item(key = "l:wait") { Note("Esperando los datos del PC…") }; return@BoyaPage }
            item(key = "l:top") {
                val v = MaterialTheme.colorScheme.primary
                Pair2 { m ->
                    Small("Procesador", R.drawable.ic_w_cpu, v, d.cpu, "%", d.ghz, m.alpha(dim))
                    Small("Memoria", R.drawable.ic_w_ram, v, d.ram, "%", d.ramNote, m.alpha(dim))
                }
            }
            for ((i, g) in d.gpus.withIndex()) item(key = "l:g$i") { Wide(g.label, R.drawable.ic_w_gpu, blueColor(), g.use, "%", g.note, Modifier.alpha(dim)) }
            if (d.temp > 0 && d.bat >= 0) item(key = "l:mid") {
                Pair2 { m ->
                    Small("Temperatura", R.drawable.ic_p_temp, warnColor(), d.temp, "°C", "La más alta", m.alpha(dim))
                    Small("Batería", R.drawable.ic_w_bat, okColor(), d.bat, "%", d.batNote, m.alpha(dim))
                }
            }
            else if (d.temp > 0) item(key = "l:temp") { Wide("Temperatura", R.drawable.ic_p_temp, warnColor(), d.temp, "°C", "La más alta", Modifier.alpha(dim)) }
            else if (d.bat >= 0) item(key = "l:bat") { Wide("Batería", R.drawable.ic_w_bat, okColor(), d.bat, "%", d.batNote, Modifier.alpha(dim)) }
            if (d.down != null || d.ping >= 0) item(key = "l:net") { NetCard(d, Modifier.alpha(dim)) }
        }
    }

    /** Dos tarjetas iguales de altas. */
    @Composable
    private fun Pair2(content: @Composable (Modifier) -> Unit) {
        Row(Modifier.fillMaxWidth().padding(top = 10.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { content(Modifier.weight(1f).fillMaxHeight()) }
    }

    @Composable
    private fun Modifier.card(): Modifier = this.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 14.dp)

    @Composable
    private fun Head(label: String, @DrawableRes icon: Int, color: Color, end: @Composable () -> Unit = {}) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            end()
        }
    }

    @Composable
    private fun Bar(value: Int, color: Color) {
        val frac by animateFloatAsState(targetValue = value.coerceIn(0, 100) / 100f, animationSpec = tween(700), label = "bar")
        Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
            Box(Modifier.fillMaxWidth(frac).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
        }
    }

    @Composable
    private fun Sub(text: String) { Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }

    @Composable
    private fun Small(label: String, @DrawableRes icon: Int, color: Color, value: Int, unit: String, note: String, modifier: Modifier) {
        Column(modifier.card()) {
            Head(label, icon, color)
            Text(if (value >= 0) "$value $unit" else "–", fontSize = 27.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            Bar(value, color)
            if (note.isNotEmpty()) Sub(note)
        }
    }

    @Composable
    private fun Wide(label: String, @DrawableRes icon: Int, color: Color, value: Int, unit: String, note: String, modifier: Modifier) {
        Column(modifier.fillMaxWidth().padding(top = 10.dp).card()) {
            Head(label, icon, color) { Text(if (value >= 0) "$value $unit" else "–", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            Bar(value, color)
            if (note.isNotEmpty()) Sub(note)
        }
    }

    @Composable
    private fun NetCard(d: LiveData, modifier: Modifier) {
        Column(modifier.fillMaxWidth().padding(top = 10.dp).card()) {
            Head("Internet", R.drawable.ic_p_net, okColor()) { if (d.ping >= 0) Text("${d.ping} ms", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (d.down != null && d.up != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.weight(1f)) { Text("↓ " + d.down.value, fontSize = 23.sp, fontWeight = FontWeight.Bold); Sub(d.down.unit + " de bajada") }
                Column(Modifier.weight(1f)) { Text("↑ " + d.up.value, fontSize = 23.sp, fontWeight = FontWeight.Bold); Sub(d.up.unit + " de subida") }
            }
        }
    }
}
