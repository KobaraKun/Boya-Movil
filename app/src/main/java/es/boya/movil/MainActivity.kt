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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
        setContent {
            val scheme = if (isSystemInDarkTheme()) darkColorScheme(primary = Color(0xFF8B5CF6)) else lightColorScheme(primary = Color(0xFF6D28D9))
            MaterialTheme(colorScheme = scheme) {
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
                store.key = d.key
                store.hosts = d.hosts.joinToString(",")
                store.port = d.port
                store.pcName = d.name
                store.lastHost = host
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
    private fun Section(title: String, content: @Composable () -> Unit) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                content()
            }
        }
    }

    @Composable
    private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }

    @Composable
    private fun Screen() {
        val shown = apps.filter { filter.isBlank() || it.label.contains(filter.trim(), ignoreCase = true) }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Spacer(Modifier.height(24.dp))
                Text("Boya Móvil", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("Manda los avisos de este móvil a la isla de Boya en tu PC, por tu Wi-Fi y cifrados.", fontSize = 14.sp)
            }
            item {
                Section("Vinculación") {
                    val state = when {
                        !linked -> "Sin vincular."
                        Status.error.isNotEmpty() -> Status.error
                        Status.lastOk > 0 -> "Vinculado con ${pcName.ifEmpty { "el PC" }}. Último envío a las ${clock(Status.lastOk)}."
                        else -> "Vinculado con ${pcName.ifEmpty { "el PC" }}."
                    }
                    Text(state)
                    Button(onClick = { scan() }, modifier = Modifier.fillMaxWidth()) { Text(if (linked) "Vincular otro PC (escanear QR)" else "Escanear QR de Boya") }
                    Text("En Boya: pestaña Móvil → Vincular… → Vincular móvil.", fontSize = 12.sp)
                    OutlinedTextField(
                        value = paste, onValueChange = { paste = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("O pega aquí el código") }, singleLine = true
                    )
                    OutlinedButton(onClick = { handleCode(paste) }, enabled = paste.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Vincular") }
                    if (msg.isNotEmpty()) Text(msg, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    if (linked) {
                        OutlinedButton(onClick = { store.unlink(); refresh(); msg = "Desvinculado."; Status.error = "" }, modifier = Modifier.fillMaxWidth()) { Text("Desvincular") }
                    }
                }
            }
            item {
                Section("Permisos") {
                    Text(if (listenerOn) "Acceso a notificaciones: concedido." else "Acceso a notificaciones: falta concederlo.")
                    Button(onClick = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Abrir acceso a notificaciones")
                    }
                    Text(
                        "Si Android lo bloquea por venir de fuera de Google Play: Ajustes → Aplicaciones → Boya Móvil → ⋮ → «Permitir ajustes restringidos», y vuelve a intentarlo.",
                        fontSize = 12.sp
                    )
                    OutlinedButton(onClick = { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Sin restricciones de batería")
                    }
                    Text("Elige «Todas las apps», busca Boya Móvil y ponla en «Sin restricciones»; si no, el móvil puede dormirla y dejarán de llegar avisos.", fontSize = 12.sp)
                }
            }
            item {
                Section("Envío") {
                    SwitchRow("Enviar avisos a Boya", enabled) { enabled = it; store.enabled = it }
                    SwitchRow("Incluir avisos fijos (apps con notificación permanente)", ongoing) { ongoing = it; store.ongoing = it }
                    OutlinedButton(
                        onClick = {
                            if (!store.linked) { msg = "Primero vincula el PC." } else {
                                Sender.enqueue(this@MainActivity, "notif", "Boya Móvil", packageName, "Prueba", "Si ves esto en la isla, todo funciona.")
                                msg = "Prueba enviada."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Enviar aviso de prueba") }
                    Text("No se envían avisos marcados como privados ni de reproductores de música (Boya ya muestra la música).", fontSize = 12.sp)
                }
            }
            item {
                Section("Desde tu PC y para tu PC") {
                    SwitchRow("Permitir órdenes de Boya (sonar, descartar, responder, recibir textos)", commands) {
                        commands = it; store.commands = it
                        if (it) Poller.start(applicationContext)
                    }
                    if (Status.ringing) {
                        Button(onClick = { Ring.stop(applicationContext) }, modifier = Modifier.fillMaxWidth()) { Text("Parar el sonido") }
                    }
                    if (!notifOk) {
                        OutlinedButton(onClick = { askNotifPermission() }, modifier = Modifier.fillMaxWidth()) { Text("Permitir avisos de Boya Móvil") }
                        Text("Sin este permiso no verás «sonando» ni los textos que mandes desde el PC.", fontSize = 12.sp)
                    }
                    Text(
                        "Para mandar un texto o enlace al PC: en cualquier app, Compartir → «Boya (enviar al PC)». Se copia al portapapeles del PC.",
                        fontSize = 12.sp
                    )
                    Text(
                        "Las órdenes van cifradas con la clave de vinculación. Con el móvil en reposo profundo pueden tardar; pon la batería en «Sin restricciones».",
                        fontSize = 12.sp
                    )
                }
            }
            item {
                Section("Actualizaciones") {
                    OutlinedTextField(
                        value = repo, onValueChange = { repo = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Repositorio de GitHub (usuario/boya-movil)") }, singleLine = true
                    )
                    OutlinedButton(onClick = { checkUpdate() }, enabled = !updBusy, modifier = Modifier.fillMaxWidth()) { Text("Buscar actualización") }
                    if (updReady) Button(onClick = { installUpdate() }, enabled = !updBusy, modifier = Modifier.fillMaxWidth()) { Text("Descargar e instalar") }
                    if (updMsg.isNotEmpty()) Text(updMsg, fontSize = 13.sp)
                    Text("Versión instalada: ${versionName()}", fontSize = 12.sp)
                }
            }
            item {
                Section("Qué apps se envían") {
                    Text("Activa solo las apps cuyos avisos quieres ver en la isla.", fontSize = 12.sp)
                    OutlinedTextField(
                        value = filter, onValueChange = { filter = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Buscar app") }, singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { blocked = emptySet(); store.blocked = blocked }) { Text("Todas") }
                        OutlinedButton(onClick = { blocked = apps.map { it.pkg }.toSet(); store.blocked = blocked }) { Text("Ninguna") }
                    }
                }
            }
            items(shown, key = { it.pkg }) { a ->
                SwitchRow(a.label, a.pkg !in blocked) { on ->
                    blocked = if (on) blocked - a.pkg else blocked + a.pkg
                    store.blocked = blocked
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}
