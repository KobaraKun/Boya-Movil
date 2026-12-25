package es.boya.movil

import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manda archivos del móvil al PC (Compartir → Boya). Trozos de 1 MiB cifrados y autenticados; si se corta, reintenta
 * desde la posición que dice el PC. Hasta 5 GB por archivo. Se guardan en Descargas\Boya del PC.
 */
class UploadService : Service() {
    companion object {
        const val ACT_UPLOAD = "es.boya.movil.UPLOAD"
        const val ACT_CANCEL = "es.boya.movil.UPLOAD_CANCEL"
        private const val CHUNK = 1024 * 1024
        private const val MAX_SIZE = 5L * 1024 * 1024 * 1024
        private val running = AtomicBoolean(false)
        private val cancel = AtomicBoolean(false)

        fun start(ctx: Context, uris: List<Uri>) {
            val i = Intent(ctx, UploadService::class.java).setAction(ACT_UPLOAD)
            val list = uris.take(20)
            val clip = ClipData.newRawUri("boya", list[0])
            for (u in list.drop(1)) clip.addItem(ClipData.Item(u))
            i.clipData = clip
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startForegroundService(i)
        }

        private fun fmt(n: Long): String = when {
            n >= 1L shl 30 -> String.format("%.1f GB", n / 1073741824.0)
            n >= 1L shl 20 -> String.format("%.0f MB", n / 1048576.0)
            else -> String.format("%d KB", maxOf(1L, n / 1024))
        }
    }

    private val NID = 4300
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_CANCEL) { cancel.set(true); return START_NOT_STICKY }
        Notif.ensureChannels(this)
        val first = progress("Preparando el envío…", 0, 0, "")
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, first, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(NID, first)
        val clip = intent?.clipData
        val uris = ArrayList<Uri>()
        if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
        if (intent?.action != ACT_UPLOAD || uris.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY }
        if (!running.compareAndSet(false, true)) {
            android.widget.Toast.makeText(this, "Ya hay un envío en curso: espera a que termine.", android.widget.Toast.LENGTH_LONG).show()
            return START_NOT_STICKY   // el servicio sigue vivo con el envío actual
        }
        cancel.set(false)
        Thread({
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "boya:upload").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
            @Suppress("DEPRECATION")
            val wf = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "boya:upload").apply { setReferenceCounted(false); try { acquire() } catch (e: Exception) { } }
            var okCount = 0
            var lastName = ""
            var problem = ""
            try {
                for ((i, u) in uris.withIndex()) {
                    if (cancel.get()) { problem = "Cancelado"; break }
                    val r = sendOne(u, i + 1, uris.size)
                    if (r.first) { okCount++; lastName = r.second } else { problem = r.second; lastName = r.second; break }
                }
            } catch (e: Exception) {
                problem = "No se pudo enviar: " + (e.message ?: "error").take(80)
            } finally {
                try { wl.release() } catch (e: Exception) { }
                try { wf.release() } catch (e: Exception) { }
                running.set(false)
            }
            finish(okCount, uris.size, lastName, problem)
            stopSelf()
        }, "boya-upload").also { it.isDaemon = true; it.start() }
        return START_NOT_STICKY
    }

    private fun progress(title: String, got: Long, size: Long, sub: String): android.app.Notification {
        val cancelPi = PendingIntent.getService(this, 2, Intent(this, UploadService::class.java).setAction(ACT_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, Notif.CH_TEXT)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(title).setContentText(sub)
            .setProgress(1000, if (size > 0) (got * 1000 / size).toInt() else 0, got == 0L)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(0, "Cancelar", cancelPi)
            .build()
    }

    private fun finish(ok: Int, total: Int, name: String, problem: String) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        val tap = PendingIntent.getActivity(this, Notif.newId(), Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val good = problem.isEmpty()
        val b = NotificationCompat.Builder(this, Notif.CH_ALERT)
            .setSmallIcon(if (good) android.R.drawable.stat_sys_upload_done else android.R.drawable.stat_notify_error)
            .setContentTitle(if (good) (if (total == 1) "Enviado al PC" else "Enviados al PC: $ok de $total") else "No se pudo enviar al PC")
            .setContentText(if (good) name else problem)
            .setContentIntent(tap).setAutoCancel(true)
        Notif.post(this, Notif.newId(), b)
    }

    private fun meta(u: Uri): Pair<String, Long> {
        var name = ""
        var size = -1L
        try {
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        } catch (e: Exception) { }
        if (name.isEmpty()) name = u.lastPathSegment?.substringAfterLast('/') ?: "archivo"
        if (size <= 0) size = try { contentResolver.openFileDescriptor(u, "r")?.use { it.statSize } ?: -1L } catch (e: Exception) { -1L }
        return Pair(name.take(100), size)
    }

    private fun readFully(ins: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) { val r = ins.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return n
    }

    private fun skipTo(ins: InputStream, pos: Long) {
        var left = pos
        while (left > 0) { val s = ins.skip(left); if (s > 0) left -= s else { if (ins.read() < 0) break; left-- } }
    }

    /** (true, nombre) si salió bien; (false, motivo) si no. */
    private fun sendOne(u: Uri, idx: Int, total: Int): Pair<Boolean, String> {
        val store = Store(this)
        if (!store.linked) return Pair(false, "Primero vincula el PC")
        val key = try { Crypto.keyBytes(store.key) } catch (e: Exception) { return Pair(false, "Clave de enlace no válida") }
        val (name, size) = meta(u)
        if (size <= 0) return Pair(false, "No se pudo leer «$name»")
        if (size > MAX_SIZE) return Pair(false, "«$name» pasa de 5 GB")
        val nm = androidx.core.app.NotificationManagerCompat.from(this)
        val title = if (total > 1) "$name ($idx de $total)" else name
        fun post(j: JSONObject, timeout: Int) = Net.post(key, store.hostList, store.port, store.lastHost, j.put("id", UUID.randomUUID().toString()), timeout, big = true)
        fun why(e: String) = when (e) {
            "ext" -> "El PC no acepta archivos de ese tipo (programas y scripts)"
            "big" -> "Pasa de 5 GB"
            "disk" -> "No hay espacio en el PC"
            "off" -> "El PC no acepta archivos del móvil (Boya → Ajustes)"
            "write" -> "El PC no pudo guardarlo"
            else -> "El PC lo rechazó"
        }
        val st = post(JSONObject().put("type", "fput-start").put("name", name).put("size", size), 10_000)
        if (st.code != 200 || st.json == null) return Pair(false, if (st.code == -1) "No encuentro el PC en la red" else "Boya del PC no entiende el envío: actualízalo (0.30 o superior)")
        val tid = st.json.optString("tid")
        if (tid.isEmpty()) return Pair(false, why(st.json.optString("err")))
        store.lastHost = st.host.ifEmpty { store.lastHost }

        var ins: InputStream = contentResolver.openInputStream(u) ?: return Pair(false, "No se pudo leer «$name»")
        val buf = ByteArray(CHUNK)
        var cur = 0L
        var lastProgress = System.currentTimeMillis()
        var lastNote = 0L
        val t0 = System.currentTimeMillis()
        var fails = 0
        fun abort() { post(JSONObject().put("type", "fput-abort").put("tid", tid), 5_000) }
        try {
            while (cur < size) {
                if (cancel.get()) { abort(); return Pair(false, "Cancelado") }
                val n = readFully(ins, buf)
                if (n <= 0) { abort(); return Pair(false, "«$name» cambió mientras se enviaba") }
                val data = Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)
                var sent = false
                var moved = false
                while (!sent && !moved) {
                    if (cancel.get()) { abort(); return Pair(false, "Cancelado") }
                    val r = post(JSONObject().put("type", "fput").put("tid", tid).put("off", cur).put("data", data), 40_000)
                    val j = r.json
                    if (r.code == 200 && j != null) {
                        val err = j.optString("err")
                        if (err == "gone") return Pair(false, "El PC canceló la recepción")
                        if (err.isNotEmpty()) return Pair(false, why(err))
                        val got = j.optLong("got", -1)
                        if (got == cur + n) { cur = got; sent = true; fails = 0; lastProgress = System.currentTimeMillis() }
                        else if (got in 0 until size) {
                            // el PC va por otro sitio: se reabre el archivo y se sigue desde ahí
                            try { ins.close() } catch (e: Exception) { }
                            ins = contentResolver.openInputStream(u) ?: return Pair(false, "No se pudo leer «$name»")
                            skipTo(ins, got)
                            cur = got
                            moved = true
                        } else return Pair(false, "El PC mandó una respuesta que no cuadra")
                    } else if (r.code == 400 || r.code == 401) {
                        return Pair(false, "El PC rechazó el envío")
                    } else {
                        fails++
                        if (System.currentTimeMillis() - lastProgress > 5 * 60_000L) return Pair(false, "Se perdió la conexión con el PC")
                        try { Thread.sleep(minOf(1000L * fails, 10_000L)) } catch (e: InterruptedException) { return Pair(false, "Cancelado") }
                    }
                }
                if (moved) continue
                val now = System.currentTimeMillis()
                if (now - lastNote > 700) {
                    lastNote = now
                    val mbs = cur / 1048576.0 / maxOf(1.0, (now - t0) / 1000.0)
                    try { nm.notify(NID, progress(title, cur, size, String.format("%s de %s · %.1f MB/s", fmt(cur), fmt(size), mbs))) } catch (e: SecurityException) { }
                }
            }
        } finally {
            try { ins.close() } catch (e: Exception) { }
        }
        val end = post(JSONObject().put("type", "fput-end").put("tid", tid), 30_000)
        val ej = end.json
        if (end.code == 200 && ej != null && ej.optString("err").isEmpty()) return Pair(true, ej.optString("name").ifEmpty { name })
        return Pair(false, if (end.code == -1) "Se perdió la conexión con el PC" else "El PC no pudo guardar el archivo completo")
    }
}
