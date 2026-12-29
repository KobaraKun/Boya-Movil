package es.boya.movil

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Equipo del PC en directo: procesador, memoria, batería y cada gráfica (integrada y dedicada) con lo que Boya mide en el PC. */
class LiveActivity : ComponentActivity() {
    private class Cell(val label: String, val value: Int, val note: String, val tag: String = "", val unit: String = "%", val bar: Int = value, val big: String = "")

    private var cells by mutableStateOf<List<Cell>>(emptyList())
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
            val list = if (st != null) build(st) else null
            handler.post {
                busy.set(false)
                if (!running) return@post
                if (st == null || list == null) {
                    ok = false
                    status = "El PC no responde ahora mismo"
                } else {
                    ok = true
                    status = Store(app).pcName.ifEmpty { "PC" } + " · se actualiza cada 3 s"
                    cells = list
                    // el PC mide el procesador entre dos lecturas: la primera vez se vuelve a preguntar enseguida
                    if (list.firstOrNull()?.value == -1 && !again) { again = true; handler.removeCallbacks(tick); handler.postDelayed(tick, 700) }
                }
            }
        }
    }

    private fun build(st: JSONObject): List<Cell> {
        val sys = st.optJSONObject("sys")
        val out = ArrayList<Cell>()
        val cpu = sys?.optInt("cpu", -1) ?: -1
        val ram = sys?.optInt("ram", -1) ?: -1
        val ramUsed = sys?.optDouble("ramUsed", -1.0) ?: -1.0
        val ramTotal = sys?.optDouble("ramTotal", -1.0) ?: -1.0
        out.add(Cell("PROCESADOR", cpu, ""))
        out.add(Cell("MEMORIA", ram, if (ramTotal > 0 && ramUsed >= 0) String.format("%.1f de %.1f GB", ramUsed, ramTotal) else ""))
        val bat = st.optInt("bat", -1)
        if (bat >= 0) out.add(Cell("BATERÍA", bat, if (st.optBoolean("chg", false)) "Cargando" else "En batería"))
        val temp = sys?.optInt("temp", -1) ?: -1
        if (temp > 0) out.add(Cell("TEMPERATURA", temp, "Máximo del equipo", "", "°C", temp.coerceAtMost(100)))
        val gpus = sys?.optJSONArray("gpus")
        val n = gpus?.length() ?: 0
        if (gpus != null && n > 0) {
            // primero la integrada, luego la dedicada (como en el PC)
            val items = (0 until n).mapNotNull { gpus.optJSONObject(it) }.sortedBy { if (it.optString("k") == "d") 1 else 0 }
            for ((i, g) in items.withIndex()) {
                val dedicated = g.optString("k") == "d"
                val label = if (items.size == 1) "GRÁFICA" else if (dedicated) "GRÁFICA DEDICADA" else "GRÁFICA INTEGRADA"
                val notes = ArrayList<String>()
                notes.add(g.optString("n"))
                val mu = g.optInt("mu", -1); val mt = g.optInt("mt", -1)
                if (mt > 0 && mu >= 0) notes.add(String.format("Memoria %.1f / %.1f GB", mu / 1024.0, mt / 1024.0))
                val t = g.optInt("t", -1)
                if (t > 0) notes.add("$t °C")
                out.add(Cell(label, g.optInt("u", -1), notes.filter { it.isNotBlank() }.joinToString("\n"), if (items.size > 1) "${i + 1}" else ""))
            }
        } else {
            val g = sys?.optInt("gpu", -1) ?: -1
            if (g >= 0) out.add(Cell("GRÁFICA", g, ""))
        }
        val net = sys?.optJSONObject("net")
        if (net != null) {
            val dn = net.optDouble("dn", -1.0); val up = net.optDouble("up", -1.0); val ping = net.optInt("ping", -1)
            fun mbps(b: Double): String { val m = b * 8 / 1e6; return (if (m >= 100) String.format("%.0f", m) else String.format("%.1f", m)) + " Mb/s" }
            if (dn >= 0) out.add(Cell("INTERNET", -1, "↑ " + mbps(up.coerceAtLeast(0.0)) + (if (ping >= 0) "\nLatencia $ping ms" else ""), "", "", -1, "↓ " + mbps(dn)))
            else if (ping >= 0) out.add(Cell("INTERNET", -1, "Latencia", "", "", -1, "$ping ms"))
        }
        return out
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) BoyaDark else BoyaLight) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { LiveScreen(cells, status, ok) }
            }
        }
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
    private fun LiveScreen(cells: List<Cell>, status: String, ok: Boolean) {
        val bars = WindowInsets.systemBars.asPaddingValues()
        Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = bars.calculateTopPadding() + 12.dp, bottom = bars.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF000000), Color(0xFF1C1238))))
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(14.dp).clip(CircleShape).background(if (ok) Color(0xFF34D399) else Color(0xFFF59E0B)))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Equipo en vivo", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text(status, color = Color(0xB3FFFFFF), fontSize = 13.sp)
                        }
                    }
                }
            }
            items(cells.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    for (c in pair) Box(Modifier.weight(1f)) { CellCard(c) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (cells.isEmpty()) item { Text("Esperando los datos del PC…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp) }
        }
        StatusScrim()
        }
    }

    @Composable
    private fun CellCard(c: Cell) {
        val frac by animateFloatAsState(targetValue = if (c.bar >= 0) c.bar.coerceIn(0, 100) / 100f else 0f, animationSpec = tween(700), label = "bar")
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, letterSpacing = 0.8.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (c.tag.isNotEmpty()) Text(c.tag, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }
            Text(if (c.big.isNotEmpty()) c.big else if (c.value >= 0) "${c.value} ${c.unit}" else "–", color = MaterialTheme.colorScheme.onSurface, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            if (c.bar >= 0) Box(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
                Box(Modifier.fillMaxWidth(frac).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Brush.horizontalGradient(listOf(Color(0xFF7C6CF0), Color(0xFFA99CFF)))))
            }
            Text(c.note.ifEmpty { " " }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}
