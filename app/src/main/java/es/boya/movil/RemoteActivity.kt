package es.boya.movil

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** «Ajustes del PC»: lo que suena, volumen, brillo y los ajustes de Boya. La pantalla se monta con lo que manda el PC. */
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
        setContent { RemoteScreen(store.linked, store.pcName, { finish() }, { saveBackup.launch("boya-ajustes.json") }, { loadBackup.launch(arrayOf("application/json", "text/plain", "*/*")) }) }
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

@DrawableRes
private fun groupIcon(id: String): Int = when (id) {
    "look" -> R.drawable.ic_p_look
    "pos" -> R.drawable.ic_p_pos
    "tabs" -> R.drawable.ic_p_tabs
    "compact" -> R.drawable.ic_p_compact
    "alerts" -> R.drawable.ic_h_bell
    "dock" -> R.drawable.ic_p_dock
    "apps" -> R.drawable.ic_p_vol
    "pcalerts" -> R.drawable.ic_h_show
    "clip" -> R.drawable.ic_p_clip
    "phone" -> R.drawable.ic_p_words
    "sys" -> R.drawable.ic_p_globe
    else -> R.drawable.ic_h_tune
}

@Composable
private fun RemoteScreen(linked: Boolean, pc: String, onBack: () -> Unit, onSave: () -> Unit, onLoad: () -> Unit) {
    val ctx = LocalContext.current
    BoyaPage("Ajustes del PC", pc.ifEmpty { "PC" } + " · Boya", onBack) {
        if (!linked) {
            item(key = "r:link") { Banner("Primero vincula Boya Móvil con tu PC.", Tone.WARN) }
            return@BoyaPage
        }
        val trouble = Remote.error.ifEmpty { if (Remote.actState == null) Remote.actError else "" }
        if (trouble.isNotEmpty()) item(key = "r:err") {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Banner(trouble, Tone.BAD)
                Soft(if (Remote.loading) "Buscando el PC…" else "Reintentar", enabled = !Remote.loading) { Remote.load(ctx); Remote.refreshAct(ctx) }
            }
        }
        val s = Remote.actState
        if (Remote.actDisabled) item(key = "r:noact") { Banner("En el PC está desactivado «Dejar que el móvil controle el PC» (Boya → Ajustes → Boya Móvil).", Tone.WARN) }
        else if (s != null) {
            item(key = "r:now") { Group("Ahora mismo") { NowCard(ctx, s) } }
            if (Remote.actTabs.isNotEmpty() || Remote.actApps.isNotEmpty() || Remote.actPower) item(key = "r:do") { Group("Acciones") { Actions(ctx) } }
        }
        if (Remote.disabled) item(key = "r:nocfg") { Box(Modifier.padding(top = 10.dp)) { Banner("En el PC está desactivado «Dejar que el móvil cambie estos ajustes» (Boya → Ajustes → Boya Móvil).", Tone.WARN) } }
        else if (Remote.groups.isNotEmpty()) {
            item(key = "r:cfg") {
                Group("Ajustes de Boya") {
                    for (g in Remote.groups) {
                        Fold(g.title, RemoteText.of(g, Remote.values), groupIcon(g.id)) { for (i in g.items) Control(ctx, i) }
                        Rule()
                    }
                    Fold("Copia de seguridad", "Guardar o restaurar", R.drawable.ic_p_save) {
                        Note("Guarda en un archivo los ajustes de Boya que se pueden cambiar desde el móvil, o los restaura. No incluye claves, atajos ni rutas.")
                        Soft("Guardar copia…") { onSave() }
                        Soft("Restaurar copia…") { onLoad() }
                    }
                }
            }
            item(key = "r:note") { Box(Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp)) { Note("Los atajos, los repositorios de actualización, las rutas de apps y la clave del enlace solo se cambian en el PC.") } }
        } else if (Remote.loading) item(key = "r:load") { Note("Cargando los ajustes del PC…") }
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
        text, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
        modifier = Modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) cs.primary else cs.surfaceVariant)
            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 9.dp)
    )
}

@Composable
private fun Label(text: String) { Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SegControl(ctx: Context, item: RItem) {
    val cur = Remote.values[item.key]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(item.label)
        if (RemoteText.fitsBar(item.options)) Seg(item.options.map { it.first }, item.options.indexOfFirst { it.second == cur }) { Remote.set(ctx, item.key, item.options[it].second) }
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Text(item.label, fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(fmt(shown / item.factor) + item.unit, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.primary)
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
        Label(item.label)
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
        Label(item.label)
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

@Composable
private fun MediaKey(@DrawableRes icon: Int, name: String, main: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.width(if (main) 84.dp else 52.dp).height(44.dp).clip(RoundedCornerShape(15.dp)).background(if (main) cs.primary else cs.surfaceVariant).clickable(onClickLabel = name, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(painterResource(icon), contentDescription = name, tint = if (main) cs.onPrimary else cs.onSurface, modifier = Modifier.size(24.dp)) }
}

/** Icono, nombre, valor y barra. */
@Composable
private fun Level(name: String, value: String, @DrawableRes icon: Int, iconName: String?, onIcon: (() -> Unit)?, under: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val m = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant)
        Box(if (onIcon != null) m.clickable(onClickLabel = iconName, onClick = onIcon) else m, contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = iconName, tint = cs.primary, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth()) {
                Text(name, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.primary)
            }
            under()
            content()
        }
    }
}

@DrawableRes
private fun outputIcon(kind: Int): Int = when (kind) {
    Output.HEADPHONES -> R.drawable.ic_p_head
    Output.SCREEN -> R.drawable.ic_h_pc
    else -> R.drawable.ic_p_speaker
}

/** Por dónde suena el PC. Al tocarlo se elige otra salida. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OutputPill(ctx: Context) {
    val outs = Remote.actOuts
    val cur = outs.firstOrNull { it.id == Remote.actOut } ?: return
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(top = 5.dp).clip(RoundedCornerShape(10.dp)).background(cs.primaryContainer).clickable(onClickLabel = "Elegir la salida de sonido") { open = true }.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(outputIcon(cur.kind)), contentDescription = null, tint = cs.primary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(cur.title, fontSize = 12.5.sp, color = cs.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(7.dp))
        Text("›", fontSize = 15.sp, color = cs.onSurfaceVariant)
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }, containerColor = cs.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Text("¿Por dónde suena el PC?", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp))
            for ((i, o) in outs.withIndex()) {
                if (i > 0) Rule()
                Line2(o.title, o.sub, outputIcon(o.kind), cs.primary, { if (o.id != Remote.actOut) Remote.act(ctx, "output", o.id); open = false }) {
                    if (o.id == Remote.actOut) Icon(painterResource(R.drawable.ic_p_check), contentDescription = "En uso", tint = cs.primary, modifier = Modifier.size(22.dp))
                }
            }
            Box(Modifier.padding(top = 10.dp)) { Note("Es lo mismo que la pestaña «Salida» de la isla. Cada salida guarda su propio volumen.") }
        }
    }
}

@Composable
private fun NowCard(ctx: Context, s: AState) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val art = if (s.has) Remote.actArt else null
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(13.dp)).background(Brush.linearGradient(listOf(cs.primaryContainer, cs.surfaceVariant))), contentAlignment = Alignment.Center) {
                if (art != null) Image(art.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(if (s.has) s.title.ifEmpty { "Sin título" } else "Nada sonando", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = if (s.has) s.artist else "Dale a reproducir para seguir"
                if (sub.isNotEmpty()) Text(sub, fontSize = 12.5.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            MediaKey(R.drawable.ic_w_prev, "Anterior", false) { Remote.act(ctx, "prev") }
            Spacer(Modifier.width(10.dp))
            MediaKey(if (s.playing) R.drawable.ic_w_pause else R.drawable.ic_w_play, if (s.playing) "Pausa" else "Reproducir", true) { Remote.act(ctx, "playpause") }
            Spacer(Modifier.width(10.dp))
            MediaKey(R.drawable.ic_w_next, "Siguiente", false) { Remote.act(ctx, "next") }
        }
        if (s.vol >= 0) {
            var drag by remember { mutableStateOf<Float?>(null) }
            val shown = (drag ?: s.vol.toFloat()).coerceIn(0f, 1f)
            Level("Volumen", if (s.mute) "Silenciado" else Math.round(shown * 100).toString() + " %", if (s.mute) R.drawable.ic_p_mute else R.drawable.ic_p_vol, if (s.mute) "Quitar el silencio" else "Silenciar", { Remote.act(ctx, "mute", !s.mute) }, { OutputPill(ctx) }) {
                Slider(value = shown, onValueChange = { drag = it; Remote.act(ctx, "vol", Math.round(it * 100) / 100.0) }, onValueChangeFinished = { drag = null })
            }
        }
        if (s.bright >= 0) {
            var drag by remember { mutableStateOf<Float?>(null) }
            val shown = (drag ?: s.bright.toFloat()).coerceIn(0f, 100f)
            Level("Brillo", Math.round(shown).toString() + " %", R.drawable.ic_p_sun, null, null) {
                Slider(value = shown, valueRange = 0f..100f, onValueChange = { drag = it; Remote.act(ctx, "bright", Math.round(it).toDouble()) }, onValueChangeFinished = { drag = null })
            }
        }
        Soft("Abrir o cerrar la isla") { Remote.act(ctx, "island") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(ctx: Context) {
    val tabs = Remote.actTabs
    val apps = Remote.actApps
    if (tabs.isNotEmpty()) Fold("Abrir una pestaña", "En la isla del PC", R.drawable.ic_p_tabs) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in tabs) Chip(t.first, false) { Remote.act(ctx, "tab", t.second) }
        }
    }
    if (apps.isNotEmpty()) {
        if (tabs.isNotEmpty()) Rule()
        Fold("Abrir una app", if (apps.size == 1) "1 fijada en el lanzador" else "${apps.size} fijadas en el lanzador", R.drawable.ic_h_apps) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (a in apps) Chip(a.first, false) { Remote.act(ctx, "launch", a.second) }
            }
        }
    }
    if (Remote.actPower) {
        if (tabs.isNotEmpty() || apps.isNotEmpty()) Rule()
        Fold("Energía del PC", if (Remote.actShutAt > System.currentTimeMillis()) "Apagado programado" else "Bloquear, suspender o apagar", R.drawable.ic_p_power) { PowerControls(ctx) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerControls(ctx: Context) {
    var confirm by remember { mutableStateOf("") }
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
