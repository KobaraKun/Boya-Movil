package es.boya.movil

import android.content.Context
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Control remoto: los ajustes de Boya en el PC, con la misma pinta que esta app. La pantalla se monta con lo que manda el PC. */
class RemoteActivity : ComponentActivity() {
    private lateinit var store: Store

    // Copia de seguridad de los ajustes de Boya: se guarda y se lee un archivo que elige el usuario (sin permisos extra)
    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(Remote.exportJson().toByteArray(Charsets.UTF_8)) }
            Toast.makeText(this, "Copia guardada", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) { Toast.makeText(this, "No se pudo guardar la copia", Toast.LENGTH_LONG).show() }
    }
    private val loadBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)?.use { it.readBytes().take(300 * 1024).toByteArray().toString(Charsets.UTF_8) } ?: ""
            val n = Remote.importJson(this, text)
            Toast.makeText(this, if (n < 0) "Ese archivo no es una copia de Boya" else "Restaurados $n ajustes", Toast.LENGTH_LONG).show()
        } catch (e: Exception) { Toast.makeText(this, "No se pudo leer la copia", Toast.LENGTH_LONG).show() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) BoyaDark else BoyaLight) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { RemoteScreen(store.linked, { saveBackup.launch("boya-ajustes.json") }, { loadBackup.launch(arrayOf("application/json", "text/plain", "*/*")) }) }
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            Remote.refreshAct(this@RemoteActivity)
            handler.postDelayed(this, 4000)
        }
    }

    override fun onResume() {
        super.onResume()
        if (store.linked) {
            Remote.load(this)
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }
}

@Composable
private fun RemoteScreen(linked: Boolean, onSave: () -> Unit, onLoad: () -> Unit) {
    val bars = WindowInsets.systemBars.asPaddingValues()
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = bars.calculateTopPadding() + 12.dp, bottom = bars.calculateBottomPadding() + 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF000000), Color(0xFF1C1238))))
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF9B7BFF), Color(0xFF22D3EE)))))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Control remoto", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text("Los ajustes de Boya, desde el móvil", color = Color(0xB3FFFFFF), fontSize = 13.sp)
                    }
                }
            }
        }
        if (!linked) {
            item { Banner("Primero vincula Boya Móvil con tu PC.", Tone.WARN) }
            return@LazyColumn
        }
        if (Remote.disabled) item { Banner("En el PC está desactivado «Dejar que el móvil cambie estos ajustes» (Boya → Ajustes → Boya Móvil).", Tone.WARN) }
        if (Remote.error.isNotEmpty()) item { Banner(Remote.error, Tone.BAD) }
        if (Remote.loading && Remote.groups.isEmpty()) item { Note("Cargando los ajustes del PC…") }
        if (!Remote.disabled && Remote.groups.isEmpty() && !Remote.loading && Remote.error.isEmpty()) item { Note("No hay ajustes que mostrar.") }
        item { Soft("Recargar desde el PC", enabled = !Remote.loading) { Remote.load(ctx) } }
        item(key = "act") { Section("Controlar el PC", startOpen = true) { ActControls(ctx) } }
        if (!Remote.disabled && Remote.groups.isNotEmpty()) item(key = "backup") {
            Section("Copia de seguridad de los ajustes", startOpen = false) {
                Note("Guarda en un archivo los ajustes de Boya que se pueden cambiar desde el móvil, o restáuralos. No incluye claves, atajos ni rutas.")
                Soft("Guardar copia…") { onSave() }
                Soft("Restaurar copia…") { onLoad() }
            }
        }
        if (!Remote.disabled) {
            for (g in Remote.groups) {
                item(key = "g-" + g.id) {
                    Section("Boya · " + g.title, startOpen = false) {
                        for (ritem in g.items) Control(ctx, ritem)
                    }
                }
            }
            item { Note("Los atajos, los repositorios de actualización, las rutas de apps y la clave del enlace solo se cambian en el PC.") }
        }
    }
    StatusScrim()
    }
}

@Composable
private fun Control(ctx: Context, item: RItem) {
    when (item.type) {
        "bool" -> SwitchRow(item.label, Remote.values[item.key] == true) { Remote.set(ctx, item.key, it) }
        "seg" -> SegControl(ctx, item)
        "num" -> NumControl(ctx, item)
        "multi" -> MultiControl(ctx, item)
        "list" -> ListControl(ctx, item)
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Text(
        text, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
        modifier = Modifier.clip(RoundedCornerShape(14.dp))
            .background(if (selected) cs.primaryContainer else cs.surfaceVariant)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegControl(ctx: Context, item: RItem) {
    val cur = Remote.values[item.key]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(item.label, fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (o in item.options) Chip(o.first, cur == o.second) { Remote.set(ctx, item.key, o.second) }
        }
    }
}

private fun fmt(x: Double): String =
    if (Math.abs(x - Math.rint(x)) < 0.05) Math.rint(x).toLong().toString() else String.format(java.util.Locale.US, "%.1f", x)

@Composable
private fun NumControl(ctx: Context, item: RItem) {
    val cs = MaterialTheme.colorScheme
    val cur = (Remote.values[item.key] as? Double) ?: item.min
    var drag by remember(item.key) { mutableStateOf<Float?>(null) }
    val shown = drag?.toDouble() ?: cur
    val steps = (((item.max - item.min) / item.step).toInt() - 1).coerceIn(0, 1000)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.label, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(fmt(shown / item.factor) + item.unit, fontSize = 13.sp, color = cs.onSurfaceVariant)
        }
        Slider(
            value = shown.toFloat().coerceIn(item.min.toFloat(), item.max.toFloat()),
            onValueChange = {
                drag = it
                val v = Math.round(it.toDouble() / item.step) * item.step
                Remote.set(ctx, item.key, Math.round(v * 10000.0) / 10000.0)
            },
            onValueChangeFinished = { drag = null },
            valueRange = item.min.toFloat()..item.max.toFloat(),
            steps = steps
        )
    }
}

@Composable
private fun MultiControl(ctx: Context, item: RItem) {
    @Suppress("UNCHECKED_CAST")
    val cur = (Remote.values[item.key] as? List<String>) ?: emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(item.label, fontSize = 15.sp)
        for (o in item.options) {
            val id = o.second.toString()
            val inList = id in cur
            val on = if (item.inverted) !inList else inList
            SwitchRow(o.first, on) { nowOn ->
                val wantInList = if (item.inverted) !nowOn else nowOn
                val next = if (wantInList) (cur + id).distinct() else cur - id
                Remote.set(ctx, item.key, next)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListControl(ctx: Context, item: RItem) {
    @Suppress("UNCHECKED_CAST")
    val cur = (Remote.values[item.key] as? List<String>) ?: emptyList()
    var text by remember(item.key) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(item.label, fontSize = 15.sp)
        if (cur.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (w in cur) Chip("$w  ✕", false) { Remote.set(ctx, item.key, cur - w) }
            }
        }
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(40) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
            label = { Text("Añadir palabra") }, singleLine = true
        )
        Soft("Añadir", enabled = text.isNotBlank() && cur.size < 30) {
            Remote.set(ctx, item.key, (cur + text.trim()).distinct())
            text = ""
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActControls(ctx: Context) {
    val s = Remote.actState
    if (Remote.actDisabled) {
        Banner("En el PC está desactivado «Dejar que el móvil controle el PC» (Boya → Ajustes → Boya Móvil).", Tone.WARN)
        return
    }
    if (s == null) {
        Note(if (Remote.actError.isNotEmpty()) Remote.actError else "Cargando el estado del PC…")
        return
    }
    val cs = MaterialTheme.colorScheme
    val now = if (s.has) s.title + (if (s.artist.isNotEmpty()) " · " + s.artist else "") else "Nada sonando"
    Text(now, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("⏮", false) { Remote.act(ctx, "prev") }
        Chip(if (s.playing) "⏸  Pausa" else "▶  Reproducir", true) { Remote.act(ctx, "playpause") }
        Chip("⏭", false) { Remote.act(ctx, "next") }
    }
    if (s.vol >= 0) {
        var dragV by remember { mutableStateOf<Float?>(null) }
        val shown = (dragV ?: s.vol.toFloat()).coerceIn(0f, 1f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Volumen", fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text((shown * 100).toInt().toString() + " %", fontSize = 13.sp, color = cs.onSurfaceVariant)
        }
        Slider(
            value = shown,
            onValueChange = { dragV = it; Remote.act(ctx, "vol", Math.round(it * 100) / 100.0) },
            onValueChangeFinished = { dragV = null }
        )
        SwitchRow("Silenciar", s.mute) { Remote.act(ctx, "mute", it) }
    }
    if (s.bright >= 0) {
        var dragB by remember { mutableStateOf<Float?>(null) }
        val shown = (dragB ?: s.bright.toFloat()).coerceIn(0f, 100f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Brillo", fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(shown.toInt().toString() + " %", fontSize = 13.sp, color = cs.onSurfaceVariant)
        }
        Slider(
            value = shown, valueRange = 0f..100f,
            onValueChange = { dragB = it; Remote.act(ctx, "bright", Math.round(it).toDouble()) },
            onValueChangeFinished = { dragB = null }
        )
    }
    Soft("Abrir / cerrar la isla") { Remote.act(ctx, "island") }
    if (Remote.actTabs.isNotEmpty()) {
        Text("Abrir una pestaña de la isla", fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in Remote.actTabs) Chip(t.first, false) { Remote.act(ctx, "tab", t.second) }
        }
    }
    if (Remote.actPower) PowerControls(ctx)
    if (Remote.actApps.isNotEmpty()) {
        Text("Abrir una app en el PC", fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in Remote.actApps) Chip(a.first, false) { Remote.act(ctx, "launch", a.second) }
        }
        Note("Solo salen las apps que tienes fijadas en el lanzador de Boya.")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerControls(ctx: Context) {
    var confirm by remember { mutableStateOf("") }
    Text("Energía del PC", fontSize = 15.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Bloquear", false) { Remote.act(ctx, "lock") }
        Chip("Suspender", false) { confirm = "sleep" }
        Chip("Apagar…", false) { confirm = "shut" }
    }
    val at = Remote.actShutAt
    if (at > System.currentTimeMillis()) {
        val mins = ((at - System.currentTimeMillis()) / 60000L).coerceAtLeast(0L)
        Banner("Apagado programado: el PC se apagará en " + (if (mins <= 0L) "menos de 1" else mins.toString()) + " min.", Tone.WARN)
        Soft("Cancelar el apagado") { Remote.act(ctx, "shutdown-cancel") }
    }
    Note("Suspender o apagar no se puede deshacer desde aquí si el PC se duerme: tendrás que despertarlo tú. Se puede desactivar en Boya → Ajustes → Boya Móvil.")
    if (confirm == "sleep") {
        AlertDialog(
            onDismissRequest = { confirm = "" },
            title = { Text("¿Suspender el PC?") },
            text = { Text("Se dormirá y dejará de recibir avisos y órdenes hasta que lo despiertes.") },
            confirmButton = { TextButton(onClick = { Remote.act(ctx, "sleep"); confirm = "" }) { Text("Suspender") } },
            dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Cancelar") } }
        )
    }
    if (confirm == "shut") {
        AlertDialog(
            onDismissRequest = { confirm = "" },
            title = { Text("¿Apagar el PC en…?") },
            text = {
                Column {
                    for (m in listOf(1, 15, 30, 60, 120)) {
                        TextButton(onClick = { Remote.act(ctx, "shutdown", m); confirm = "" }) { Text(if (m == 1) "1 minuto" else if (m < 60) "$m minutos" else if (m == 60) "1 hora" else "2 horas") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { confirm = "" }) { Text("Cancelar") } }
        )
    }
}
