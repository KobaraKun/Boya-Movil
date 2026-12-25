package es.boya.movil

import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Descarga de un archivo que ofrece el PC (hasta 5 GB). Se pide en trozos de 2 MiB, cada uno cifrado y autenticado;
 * si se corta, se reintenta desde la misma posición. Se guarda en Descargas/Boya.
 */
class FileService : Service() {
    companion object {
        const val ACT_OFFER = "es.boya.movil.FILE_OFFER"
        const val ACT_GET = "es.boya.movil.FILE_GET"
        const val ACT_CANCEL = "es.boya.movil.FILE_CANCEL"
        private const val CHUNK = 2 * 1024 * 1024
        private const val MAX_SIZE = 5L * 1024 * 1024 * 1024
        private val FID_RE = Regex("^[a-f0-9]{24}$")
        private val running = AtomicBoolean(false)
        private val cancel = AtomicBoolean(false)

        /** Llega la oferta del PC: se avisa y el usuario decide. No se descarga nada sin tocar «Descargar». */
        fun offer(ctx: Context, pcId: String, fid: String, name: String, size: Long) {
            if (!FID_RE.matches(fid) || size <= 0 || size > MAX_SIZE) return
            val app = ctx.applicationContext
            Notif.ensureChannels(app)
            val id = Notif.newId()
            val get = Intent(app, FileService::class.java).setAction(ACT_GET)
                .putExtra("pc", pcId).putExtra("fid", fid).putExtra("name", name.take(100)).putExtra("size", size)
            val pi = PendingIntent.getForegroundService(app, id, get, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val b = NotificationCompat.Builder(app, Notif.CH_ALERT)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("El PC quiere enviarte un archivo")
                .setContentText(name.take(100) + " · " + fmt(size))
                .setContentIntent(pi)
                .addAction(0, "Descargar", pi)
                .setAutoCancel(true)
                .setTimeoutAfter(30 * 60 * 1000L)
            Notif.post(app, id, b)
        }

        fun fmt(n: Long): String = when {
            n >= 1L shl 30 -> String.format("%.1f GB", n / 1073741824.0)
            n >= 1L shl 20 -> String.format("%.0f MB", n / 1048576.0)
            else -> String.format("%d KB", maxOf(1L, n / 1024))
        }
    }

    private val NID = 4200
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_CANCEL) { cancel.set(true); return START_NOT_STICKY }
        if (intent?.action != ACT_GET) { stopSelf(startId); return START_NOT_STICKY }
        val pcId = intent.getStringExtra("pc") ?: ""
        val fid = intent.getStringExtra("fid") ?: ""
        val name = intent.getStringExtra("name") ?: "archivo"
        val size = intent.getLongExtra("size", 0)
        Notif.ensureChannels(this)
        val first = progressNotif(name, 0, size, "Conectando…")
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, first, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NID, first)
        if (!FID_RE.matches(fid) || size <= 0 || size > MAX_SIZE) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY }
        if (!running.compareAndSet(false, true)) return START_NOT_STICKY   // ya hay una descarga en curso: no se toca (y el servicio sigue vivo)
        cancel.set(false)
        Thread({
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "boya:file").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
            @Suppress("DEPRECATION")
            val wf = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "boya:file").apply { setReferenceCounted(false); try { acquire() } catch (e: Exception) { } }
            var result = "Se interrumpió la descarga"
            var okUri: Uri? = null
            try {
                val r = download(pcId, fid, name, size)
                result = r.first; okUri = r.second
            } catch (e: Exception) {
                result = "No se pudo descargar: " + (e.message ?: "error").take(80)
            } finally {
                try { wl.release() } catch (e: Exception) { }
                try { wf.release() } catch (e: Exception) { }
                running.set(false)
            }
            finish(name, result, okUri)
            stopSelf()
        }, "boya-file").also { it.isDaemon = true; it.start() }
        return START_NOT_STICKY
    }

    private fun progressNotif(name: String, got: Long, size: Long, sub: String): android.app.Notification {
        val cancelPi = PendingIntent.getService(this, 1, Intent(this, FileService::class.java).setAction(ACT_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, Notif.CH_TEXT)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(name)
            .setContentText(sub)
            .setProgress(1000, if (size > 0) (got * 1000 / size).toInt() else 0, got == 0L)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(0, "Cancelar", cancelPi)
            .build()
    }

    private fun finish(name: String, text: String, uri: Uri?) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        val tap = if (uri != null && Build.VERSION.SDK_INT >= 29)
            PendingIntent.getActivity(this, Notif.newId(), Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getActivity(this, Notif.newId(), Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, Notif.CH_ALERT)
            .setSmallIcon(if (uri != null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(name).setContentText(text).setContentIntent(tap).setAutoCancel(true)
        Notif.post(this, Notif.newId(), b)
    }

    private fun mime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun safeName(n: String): String {
        val s = n.replace(Regex("[\\\\/:*?\"<>|\u0000-\u001f]"), "_").trim().trimStart('.')
        return if (s.isEmpty()) "archivo" else s.take(100)
    }

    /** Devuelve (texto para la notificación final, uri si salió bien). */
    private fun download(pcId: String, fid: String, rawName: String, size: Long): Pair<String, Uri?> {
        val store = Store(this)
        val pc = store.pcs.firstOrNull { it.id == pcId && it.valid } ?: return Pair("El PC ya no está vinculado", null)
        val key = Crypto.keyBytes(pc.key)
        val name = safeName(rawName)
        val nm = androidx.core.app.NotificationManagerCompat.from(this)

        var uri: Uri? = null
        var file: File? = null
        val out: OutputStream
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime(name))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Boya")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return Pair("No se pudo crear el archivo", null)
            out = contentResolver.openOutputStream(uri) ?: return Pair("No se pudo crear el archivo", null)
        } else {
            val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Boya").apply { mkdirs() }
            var f = File(dir, name); var i = 1
            while (f.exists()) { f = File(dir, name.substringBeforeLast('.', name) + " ($i)" + (if (name.contains('.')) "." + name.substringAfterLast('.') else "")); i++ }
            file = f
            out = FileOutputStream(f)
        }
        var cur = 0L
        var ok = false
        var why = "Se interrumpió la descarga"
        try {
            out.use { o ->
                var fails = 0
                var lastNote = 0L
                val t0 = System.currentTimeMillis()
                var lastProgress = System.currentTimeMillis()
                while (cur < size) {
                    if (cancel.get()) { why = "Cancelada"; return@use }
                    val json = JSONObject().put("id", UUID.randomUUID().toString()).put("type", "fget")
                        .put("fid", fid).put("off", cur).put("len", CHUNK)
                    val r = Net.post(key, pc.hostList, pc.port, store.pcs.firstOrNull { it.id == pcId }?.lastHost ?: pc.lastHost, json, 60_000)
                    val j = r.json
                    if (r.code == 200 && j != null) {
                        val off = j.optLong("off", -1); val n = j.optInt("n", 0)
                        val data = try { Base64.decode(j.optString("data"), Base64.DEFAULT) } catch (e: Exception) { ByteArray(0) }
                        if (off != cur || n <= 0 || n > CHUNK || data.size != n || cur + n > size) { why = "El PC mandó datos que no cuadran"; return@use }
                        o.write(data)
                        cur += n; fails = 0; lastProgress = System.currentTimeMillis()
                        if (r.host.isNotEmpty()) store.updatePc(pcId, r.host, "")
                        val now = System.currentTimeMillis()
                        if (now - lastNote > 700) {
                            lastNote = now
                            val mbs = cur / 1048576.0 / maxOf(1.0, (now - t0) / 1000.0)
                            try { nm.notify(NID, progressNotif(name, cur, size, String.format("%s de %s · %.1f MB/s", fmt(cur), fmt(size), mbs))) } catch (e: SecurityException) { }
                        }
                    } else if (r.code == 400 || r.code == 401) {
                        why = "El PC ya no ofrece este archivo"; return@use
                    } else {
                        // sin respuesta (Wi-Fi caído, PC dormido…) o 429: se reintenta el mismo trozo, hasta 5 min sin avanzar
                        fails++
                        if (System.currentTimeMillis() - lastProgress > 5 * 60_000L) { why = "Se perdió la conexión con el PC"; return@use }
                        try { Thread.sleep(minOf(1000L * fails, 10_000L)) } catch (e: InterruptedException) { why = "Cancelada"; return@use }
                    }
                }
                o.flush()
                ok = cur == size
            }
        } catch (e: Exception) {
            why = "Error al guardar: " + (e.message ?: "").take(60)
        }
        // avisa al PC (best effort)
        try {
            val done = JSONObject().put("id", UUID.randomUUID().toString()).put("type", "fdone").put("fid", fid).put("ok", ok)
            Net.post(key, pc.hostList, pc.port, store.pcs.firstOrNull { it.id == pcId }?.lastHost ?: pc.lastHost, done, 8_000)
        } catch (e: Exception) { }
        if (ok) {
            if (uri != null) {
                val v = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                contentResolver.update(uri, v, null, null)
            }
            return Pair("Recibido (" + fmt(size) + ") · Descargas/Boya", uri ?: Uri.fromFile(file!!))
        }
        try { if (uri != null) contentResolver.delete(uri, null, null) else file?.delete() } catch (e: Exception) { }
        return Pair(why, null)
    }
}
