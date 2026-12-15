package es.boya.movil

import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat

/** Texto o enlace enviado desde Boya (PC → móvil): se copia al portapapeles y sale como aviso. */
object Incoming {
    private val main = Handler(Looper.getMainLooper())

    private fun asUrl(text: String): Uri? {
        val t = text.trim()
        if (t.contains(' ') || t.contains('\n')) return null
        val u = try { Uri.parse(t) } catch (e: Exception) { return null }
        return if (u.scheme == "https" || u.scheme == "http") u else null
    }

    fun show(ctx: Context, text: String) {
        val app = ctx.applicationContext
        main.post {
            try {
                (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Boya", text))
            } catch (e: Exception) {
                // algunos móviles no dejan escribir en el portapapeles desde segundo plano
            }
        }
        Notif.ensureChannels(app)
        val url = asUrl(text)
        val intent = if (url != null) Intent(Intent.ACTION_VIEW, url) else Intent(app, MainActivity::class.java)
        val tap = PendingIntent.getActivity(app, Notif.newId(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(app, Notif.CH_TEXT)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(if (url != null) "Enlace desde el PC" else "Texto desde el PC")
            .setContentText(text.take(120))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1000)))
            .setContentIntent(tap)
            .setAutoCancel(true)
        Notif.post(app, Notif.newId(), b)
    }
}
