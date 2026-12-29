package es.boya.movil

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** «Qué apps se envían»: de qué apps salen avisos hacia Boya. */
class AppsActivity : ComponentActivity() {
    private lateinit var store: Store
    private val main = Handler(Looper.getMainLooper())
    private var apps by mutableStateOf<List<AppList.App>>(emptyList())
    private val icons = mutableStateMapOf<String, ImageBitmap>()
    private var blocked by mutableStateOf<Set<String>>(emptySet())
    private var placed by mutableStateOf<Set<String>>(emptySet())
    private var query by mutableStateOf("")
    private var mode by mutableStateOf(0)
    @Volatile private var alive = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        blocked = store.blocked
        placed = blocked
        load()
        enableEdgeToEdge()
        setContent { Screen() }
    }

    override fun onDestroy() { alive = false; super.onDestroy() }

    /** Primero los nombres, que son rápidos; los iconos van apareciendo. */
    private fun load() {
        val px = (40 * resources.displayMetrics.density).toInt().coerceIn(40, 200)
        Thread {
            val order = java.text.Collator.getInstance()   // «Cámara» va con la C, no detrás de «Crunchyroll»
            val found = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .filter { it.activityInfo.packageName != packageName }
                .distinctBy { it.activityInfo.packageName }
                .map { Pair(it, AppList.App(it.activityInfo.packageName, it.loadLabel(packageManager).toString())) }
                .sortedWith { a, b -> order.compare(a.second.label, b.second.label) }
            main.post { apps = found.map { it.second } }
            for ((info, app) in found) {
                if (!alive) return@Thread
                try {
                    val d = info.loadIcon(packageManager)
                    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                    d.setBounds(0, 0, px, px)
                    d.draw(Canvas(bmp))
                    val pic = bmp.asImageBitmap()
                    main.post { icons[app.pkg] = pic }
                } catch (e: Exception) { }   // sin icono: se queda la inicial
            }
        }.start()
    }

    private fun change(v: Set<String>) { blocked = v; store.blocked = v }

    @Composable
    private fun Screen() {
        val (on, off) = AppList.split(apps, placed, query, mode)
        val no = apps.count { it.pkg in blocked }
        BoyaPage("Qué apps se envían", if (apps.isEmpty()) "Buscando tus apps…" else "${apps.size - no} sí · $no no", { finish() }) {
            item(key = "a:top") {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it; placed = blocked }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        placeholder = { Text("Buscar app") }, singleLine = true
                    )
                    Seg(listOf("Todas", "Se envían", "Bloqueadas"), mode) { mode = it; placed = blocked }
                    Row(Modifier.fillMaxWidth()) {
                        TextButton(onClick = { change(emptySet()); placed = blocked }, modifier = Modifier.weight(1f), enabled = no > 0) { Text("Enviar todas", fontSize = 13.sp) }
                        TextButton(onClick = { change(blocked + apps.map { it.pkg }); placed = blocked }, modifier = Modifier.weight(1f), enabled = no < apps.size) { Text("Bloquear todas", fontSize = 13.sp) }
                    }
                }
            }
            rows("Se envían", on)
            rows("Bloqueadas", off)
            if (apps.isNotEmpty() && on.isEmpty() && off.isEmpty()) item(key = "a:none") {
                Box(Modifier.padding(6.dp)) { Note(if (query.isNotBlank()) "Ninguna app con ese nombre." else if (mode == 1) "No se envía ninguna." else "No hay ninguna bloqueada.") }
            }
        }
    }

    private fun LazyListScope.rows(title: String, list: List<AppList.App>) {
        if (list.isEmpty()) return
        item(key = "a:t:$title") { GroupLabel(title) }
        itemsIndexed(list, key = { _, a -> a.pkg }) { i, a -> AppRow(a, i == 0, i == list.size - 1) }
        item(key = "a:e:$title") { Spacer(Modifier.height(8.dp)) }
    }

    @Composable
    private fun AppRow(a: AppList.App, first: Boolean, last: Boolean) {
        val cs = MaterialTheme.colorScheme
        val on = a.pkg !in blocked
        val flip = { change(if (a.pkg in blocked) blocked - a.pkg else blocked + a.pkg) }
        Column(Modifier.group(first, last)) {
            if (!first) Line()
            Row(Modifier.fillMaxWidth().clickable(onClick = flip).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val pic = icons[a.pkg]
                if (pic != null) Image(pic, contentDescription = null, modifier = Modifier.size(38.dp))
                else Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant), contentAlignment = Alignment.Center) {
                    Text(a.label.take(1).uppercase(), color = cs.onSurfaceVariant, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                }
                Spacer(Modifier.width(14.dp))
                Text(a.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                Switch(checked = on, onCheckedChange = { flip() })
            }
        }
    }
}
