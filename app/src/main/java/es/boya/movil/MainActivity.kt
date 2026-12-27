package es.boya.movil

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.io.File
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {

    private class AppItem(val pkg: String, val label: String)

    private lateinit var store: Store
    private val main = Handler(Looper.getMainLooper())

    private var linked by mutableStateOf(false)
    private var pcName by mutableStateOf("")
    private var pcList by mutableStateOf<List<PcRow>>(emptyList())
    private var enabled by mutableStateOf(true)
    private var ongoing by mutableStateOf(false)
    private var commands by mutableStateOf(true)
    private var notifOk by mutableStateOf(true)
    private var blocked by mutableStateOf<Set<String>>(emptySet())
    private var listenerOn by mutableStateOf(false)
    private var msg by mutableStateOf("")
    private var paste by mutableStateOf("")

    private var apps by mutableStateOf<List<AppItem>>(emptyList())
    private var filter by mutableStateOf("")

    private var repo by mutableStateOf("")
    private var updMsg by mutableStateOf("")
    private var updBusy by mutableStateOf(false)
    private var updReady by mutableStateOf(false)
    private var updInfo: Updater.Info? = null

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { notifOk = it }

    private fun askNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        repo = store.repo
        loadApps()
        handleIntent(intent)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) BoyaDark else BoyaLight) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screen() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        linked = store.linked
        pcName = store.pcName
        enabled = store.enabled
        ongoing = store.ongoing
        commands = store.commands
        notifOk = Notif.canPost(this)
        if (store.linked && store.commands) Poller.start(applicationContext)
        val ps = store.pcs.filter { it.valid }
        val act = ps.firstOrNull { it.id == store.activeId }?.id ?: ps.firstOrNull()?.id
        pcList = ps.map { PcRow(it.id, it.name.ifEmpty { "PC" }, it.id == act, it.notify) }
        blocked = store.blocked
        listenerOn = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    }

    private fun loadApps() {
        Thread {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = packageManager.queryIntentActivities(i, 0)
                .map { AppItem(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
                .filter { it.pkg != packageName }
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
            main.post { apps = list }
        }.start()
    }

    /** Un QR escaneado con la cámara abre la app con boya://link…: no vincula solo, pide confirmar. */
    private fun handleIntent(i: Intent) {
        val data = i.data ?: return
        if (data.scheme == "boya") {
            paste = data.toString()
            msg = "Código recibido. Pulsa «Vincular» para confirmar."
        }
    }

    private fun handleCode(raw: String) {
        val d = Pairing.parse(raw)
        if (d == null) { msg = "Ese código no es de Boya o no es de tu red local."; return }
        msg = "Conectando con el PC…"
        Sender.pingAsync(d) { err, host ->
            if (err == null) {
                store.addPc(d.key, d.hosts.joinToString(","), d.port, d.name, host)   // suma el PC (o lo actualiza) y lo deja activo
                paste = ""
                refresh()
                if (!notifOk) askNotifPermission()
                msg = "Vinculado con " + (d.name.ifEmpty { "el PC" }) + "."
            } else {
                msg = err
            }
        }
    }

    private fun scan() {
        val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(this, opts).startScan()
            .addOnSuccessListener { b -> handleCode(b.rawValue ?: "") }
            .addOnFailureListener { e -> msg = "No se pudo escanear (${e.message ?: "sin Google Play"}). Pega el código a mano." }
    }

    private fun versionName(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"

    @Suppress("DEPRECATION")
    private fun currentVersionCode(): Long {
        val pi = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    private fun checkUpdate() {
        val r = repo.trim()
        if (!Updater.REPO_RE.matches(r)) { updMsg = "Escribe el repositorio como usuario/repositorio."; return }
        store.repo = r
        updBusy = true
        updReady = false
        updMsg = "Buscando…"
        Thread {
            try {
                val info = Updater.latest(r)
                val cur = currentVersionCode()
                main.post {
                    updBusy = false
                    if (info.code > cur) { updInfo = info; updReady = true; updMsg = "Hay una versión nueva (${info.tag})." }
                    else updMsg = "Ya tienes la última versión."
                }
            } catch (e: Exception) {
                main.post { updBusy = false; updMsg = "No se pudo comprobar: ${e.message ?: "sin conexión"}" }
            }
        }.start()
    }

    private fun installUpdate() {
        val info = updInfo ?: return
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            updMsg = "Activa «Permitir de esta fuente» para Boya Móvil y vuelve a pulsar Descargar e instalar."
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        updBusy = true
        updMsg = "Descargando…"
        Thread {
            try {
                val dir = File(cacheDir, "updates")
                dir.mkdirs()
                val f = File(dir, "update.apk")
                Updater.download(info.url, f) { pct -> main.post { updMsg = "Descargando… $pct %" } }
                main.post {
                    updBusy = false
                    updMsg = "Descarga lista. Android te pedirá confirmar la instalación."
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
                    startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                }
            } catch (e: Exception) {
                main.post { updBusy = false; updMsg = "No se pudo actualizar: ${e.message ?: "error desconocido"}" }
            }
        }.start()
    }

    private fun clock(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

    @Composable
    private fun Screen() {
        val shown = apps.filter { filter.isBlank() || it.label.contains(filter.trim(), ignoreCase = true) }
        var appsOpen by rememberSaveable { mutableStateOf(false) }
        val bars = WindowInsets.systemBars.asPaddingValues()
        val pcLabel = pcName.ifEmpty { "el PC" }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = bars.calculateTopPadding() + 12.dp, bottom = bars.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Header(versionName()) }
            item {
                val tone = when {
                    !linked -> Tone.IDLE
                    Status.error.isNotEmpty() -> Tone.BAD
                    Status.lastOk > 0 -> Tone.OK
                    else -> Tone.WARN
                }
                val title = when (tone) {
                    Tone.IDLE -> "Sin vincular"
                    Tone.BAD -> "Sin conexión con $pcLabel"
                    Tone.OK -> "Conectado con $pcLabel"
                    else -> "Vinculado con $pcLabel"
                }
                val sub = when (tone) {
                    Tone.IDLE -> "Escanea el QR que te muestra Boya en el PC para empezar."
                    Tone.BAD -> Status.error
                    Tone.OK -> "Último envío a las ${clock(Status.lastOk)}"
                    else -> "Esperando el primer aviso."
                }
                HeroCard(tone, title, sub) {
                    Primary(if (linked) "Vincular otro PC" else "Escanear QR de Boya") { scan() }
                    if (msg.isNotEmpty()) Banner(msg, Tone.INFO)
                }
            }
            if (linked) item { Soft("Equipo en vivo: procesador, memoria y gráficas") { startActivity(Intent(this@MainActivity, LiveActivity::class.java)) } }
            if (linked) item { Soft("Ver la pantalla del PC") { startActivity(Intent(this@MainActivity, ScreenViewActivity::class.java)) } }
            if (linked) item { Soft("Enseñar mi móvil al PC") { startActivity(Intent(this@MainActivity, ScreenShareActivity::class.java)) } }
            if (linked) item { Primary("Control remoto: ajustes de Boya en el PC") { startActivity(Intent(this@MainActivity, RemoteActivity::class.java)) } }
            if (linked && !listenerOn) item { Banner("Falta dar acceso a las notificaciones: sin él no se puede enviar nada. Ábrelo en «Permisos».", Tone.WARN) }
            item {
                Section("Vinculación", if (linked) "Vinculado con $pcLabel" else "Sin vincular", startOpen = !linked) {
                    Note("En Boya: pestaña Móvil → Vincular… → Vincular móvil.")
                    OutlinedTextField(
                        value = paste, onValueChange = { paste = it }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        label = { Text("O pega aquí el código") }, singleLine = true
                    )
                    Soft("Vincular", enabled = paste.isNotBlank()) { handleCode(paste) }
                    if (pcList.isNotEmpty()) {
                        Note(if (pcList.size > 1) "PC vinculados. El «activo» es el que usan el control remoto y los widgets; los avisos van a todos los que tengan el envío activado." else "Puedes vincular más PC: vuelve a escanear el QR de otro Boya.")
                        for (pc in pcList) {
                            Text(pc.name + if (pc.active) " · activo" else "", fontWeight = FontWeight.SemiBold)
                            SwitchRow("Enviar avisos a " + pc.name, pc.notify) { store.setNotify(pc.id, it); refresh() }
                            if (!pc.active) Soft("Usar " + pc.name + " para control remoto y widgets") { store.activeId = pc.id; refresh() }
                            Soft("Quitar " + pc.name) { store.removePc(pc.id); refresh(); msg = "Quitado."; Status.error = "" }
                        }
                    }
                }
            }
            item {
                Section("Permisos", if (listenerOn && notifOk) "Todo listo" else "Falta algo", startOpen = !listenerOn) {
                    StatusRow("Acceso a notificaciones", listenerOn)
                    Soft("Abrir acceso a notificaciones") { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    Note("Si Android lo bloquea por venir de fuera de Google Play: Ajustes → Aplicaciones → Boya Móvil → ⋮ → «Permitir ajustes restringidos», y vuelve a intentarlo.")
                    StatusRow("Avisos de Boya Móvil", notifOk)
                    if (!notifOk) {
                        Soft("Permitir avisos de Boya Móvil") { askNotifPermission() }
                        Note("Sin este permiso no verás «sonando» ni los textos que mandes desde el PC.")
                    }
                    Soft("Sin restricciones de batería") { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    Note("Elige «Todas las apps», busca Boya Móvil y ponla en «Sin restricciones»; si no, el móvil puede dormirla y dejarán de llegar avisos.")
                }
            }
            item {
                Section("Envío", if (enabled) "Activado" else "Pausado") {
                    SwitchRow("Enviar avisos a Boya", enabled) { enabled = it; store.enabled = it }
                    SwitchRow("Incluir avisos fijos (apps con notificación permanente)", ongoing) { ongoing = it; store.ongoing = it }
                    Soft("Enviar aviso de prueba") {
                        if (!store.linked) { msg = "Primero vincula el PC." } else {
                            Sender.enqueue(this@MainActivity, "notif", "Boya Móvil", packageName, "Prueba", "Si ves esto en la isla, todo funciona.")
                            msg = "Prueba enviada."
                        }
                    }
                    Note("No se envían avisos marcados como privados ni de reproductores de música (Boya ya muestra la música).")
                }
            }
            item {
                Section("Desde tu PC y para tu PC", if (commands) "Órdenes permitidas" else "Órdenes bloqueadas") {
                    SwitchRow("Permitir órdenes de Boya (sonar, descartar, responder, recibir textos)", commands) {
                        commands = it; store.commands = it
                        if (it) Poller.start(applicationContext)
                    }
                    if (Status.ringing) Primary("Parar el sonido") { Ring.stop(applicationContext) }
                    Note("Para mandar un texto o enlace al PC: en cualquier app, Compartir → «Boya (enviar al PC)». Se copia al portapapeles del PC.")
                    Note("Las órdenes van cifradas con la clave de vinculación. Con el móvil en reposo profundo pueden tardar; pon la batería en «Sin restricciones».")
                }
            }
            item {
                Section("Qué apps se envían", if (blocked.isEmpty()) "Todas" else "${blocked.size} bloqueadas", startOpen = appsOpen, onToggle = { appsOpen = it }) {
                    Note("Activa solo las apps cuyos avisos quieres ver en la isla.")
                    OutlinedTextField(
                        value = filter, onValueChange = { filter = it }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        label = { Text("Buscar app") }, singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { blocked = emptySet(); store.blocked = blocked }, shape = RoundedCornerShape(14.dp)) { Text("Todas") }
                        OutlinedButton(onClick = { blocked = apps.map { it.pkg }.toSet(); store.blocked = blocked }, shape = RoundedCornerShape(14.dp)) { Text("Ninguna") }
                    }
                }
            }
            if (appsOpen) {
                items(shown, key = { it.pkg }) { a ->
                    AppRow(a.label, a.pkg !in blocked) { on ->
                        blocked = if (on) blocked - a.pkg else blocked + a.pkg
                        store.blocked = blocked
                    }
                }
            }
            item {
                Section("Actualizaciones", "Versión ${versionName()}") {
                    OutlinedTextField(
                        value = repo, onValueChange = { repo = it }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        label = { Text("Repositorio de GitHub (usuario/boya-movil)") }, singleLine = true
                    )
                    Soft("Buscar actualización", enabled = !updBusy) { checkUpdate() }
                    if (updReady) Primary("Descargar e instalar", enabled = !updBusy) { installUpdate() }
                    if (updMsg.isNotEmpty()) Banner(updMsg, Tone.INFO)
                }
            }
        }
    }
}

// ---------- diseño ----------

private val Violet = Color(0xFF9B7BFF)
private val Mint = Color(0xFF34D399)
private val Amber = Color(0xFFFBBF24)

internal val BoyaDark = darkColorScheme(
    primary = Violet, onPrimary = Color(0xFF1A0F3D),
    primaryContainer = Color(0xFF2B2150), onPrimaryContainer = Color(0xFFE6DEFF),
    secondary = Color(0xFF5EEAD4), onSecondary = Color(0xFF00201B),
    background = Color(0xFF0A0A0F), onBackground = Color(0xFFF2F2F7),
    surface = Color(0xFF14141C), onSurface = Color(0xFFF2F2F7),
    surfaceVariant = Color(0xFF1D1D28), onSurfaceVariant = Color(0xFFA5A5B8),
    outline = Color(0xFF3A3A4A), error = Color(0xFFFF6B6B)
)

internal val BoyaLight = lightColorScheme(
    primary = Color(0xFF6D28D9), onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE5FF), onPrimaryContainer = Color(0xFF2B0B6B),
    secondary = Color(0xFF0F766E), onSecondary = Color.White,
    background = Color(0xFFF5F4FA), onBackground = Color(0xFF15151C),
    surface = Color.White, onSurface = Color(0xFF15151C),
    surfaceVariant = Color(0xFFEDECF5), onSurfaceVariant = Color(0xFF5E5E70),
    outline = Color(0xFFD0CFDD), error = Color(0xFFC62828)
)

internal enum class Tone { OK, WARN, BAD, IDLE, INFO }

private fun toneColor(t: Tone, cs: ColorScheme): Color = when (t) {
    Tone.OK -> Mint
    Tone.WARN -> Amber
    Tone.BAD -> cs.error
    Tone.INFO -> cs.primary
    Tone.IDLE -> cs.outline
}

/** La «isla»: una pastilla negra con un destello del color de Boya. */
@Composable
private fun Header(version: String) {
    Box(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF000000), Color(0xFF1C1238))))
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Violet, Color(0xFF22D3EE)))))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Boya Móvil", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Tus avisos, en la isla de tu PC", color = Color(0xB3FFFFFF), fontSize = 13.sp)
            }
            Text(
                "v$version", color = Color(0xCCFFFFFF), fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x26FFFFFF)).padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun Dot(tone: Tone, pulse: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val a = if (pulse) {
        val t = rememberInfiniteTransition(label = "pulso")
        val v by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "alfa")
        v
    } else 1f
    Box(Modifier.size(12.dp).alpha(a).clip(CircleShape).background(toneColor(tone, cs)))
}

@Composable
private fun HeroCard(tone: Tone, title: String, sub: String, actions: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = cs.surface),
        modifier = Modifier.fillMaxWidth().animateContentSize()
    ) {
        Column(
            modifier = Modifier.background(Brush.verticalGradient(listOf(toneColor(tone, cs).copy(alpha = 0.12f), Color.Transparent))).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(tone, pulse = tone == Tone.OK)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text(sub, fontSize = 13.sp, color = cs.onSurfaceVariant, lineHeight = 18.sp)
                }
            }
            actions()
        }
    }
}

/** Tarjeta desplegable: así la pantalla no es una lista enorme. */
/** Un PC vinculado, tal y como se muestra en la lista. */
private class PcRow(val id: String, val name: String, val active: Boolean, val notify: Boolean)

@Composable
internal fun Section(title: String, summary: String = "", startOpen: Boolean = false, onToggle: ((Boolean) -> Unit)? = null, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    Card(
        shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = cs.surface),
        modifier = Modifier.fillMaxWidth().animateContentSize()
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { open = !open; onToggle?.invoke(open) }.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    if (summary.isNotEmpty()) Text(summary, fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
                Text("›", fontSize = 24.sp, color = cs.onSurfaceVariant, modifier = Modifier.rotate(if (open) 90f else 0f))
            }
            if (open) {
                Column(
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) { content() }
            }
        }
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp), fontSize = 15.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(if (ok) Tone.OK else Tone.WARN)
        Spacer(Modifier.width(12.dp))
        Text(label, modifier = Modifier.weight(1f), fontSize = 15.sp)
        Text(
            if (ok) "Listo" else "Falta", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            color = if (ok) Mint else Amber,
            modifier = Modifier.clip(RoundedCornerShape(50)).background((if (ok) Mint else Amber).copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun AppRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(18.dp), color = cs.surface, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(34.dp).clip(CircleShape).background(cs.primaryContainer),
                contentAlignment = Alignment.Center
            ) { Text(label.take(1).uppercase(), color = cs.onPrimaryContainer, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            Spacer(Modifier.width(12.dp))
            Text(label, modifier = Modifier.weight(1f).padding(end = 8.dp), fontSize = 15.sp)
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}

@Composable
internal fun Banner(text: String, tone: Tone) {
    val cs = MaterialTheme.colorScheme
    val c = toneColor(tone, cs)
    Text(
        text, fontSize = 13.sp, lineHeight = 18.sp, color = cs.onSurface,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 11.dp)
    )
}

@Composable
internal fun Note(text: String) {
    Text(text, fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Primary(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(50.dp)) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun Soft(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text(text)
    }
}
