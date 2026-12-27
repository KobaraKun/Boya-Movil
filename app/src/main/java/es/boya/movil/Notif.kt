package es.boya.movil

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** Canales y avisos propios de Boya Móvil (texto recibido del PC y «sonando»). */
object Notif {
    const val CH_TEXT = "boya_text"
    const val CH_RING = "boya_ring"
    const val CH_ALERT = "boya_alert"
    const val CH_SHARE = "boya_share"
    const val ID_RING = 4001
    private var nextId = 5000

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_TEXT, "Textos desde el PC", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Avisos del PC", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_SHARE, "Compartiendo la pantalla", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_RING, "Encontrar el móvil", NotificationManager.IMPORTANCE_HIGH))
    }

    fun canPost(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun post(ctx: Context, id: Int, b: NotificationCompat.Builder) {
        if (!canPost(ctx)) return
        try { NotificationManagerCompat.from(ctx).notify(id, b.build()) } catch (e: Exception) { /* nada */ }
    }

    fun cancel(ctx: Context, id: Int) {
        try { NotificationManagerCompat.from(ctx).cancel(id) } catch (e: Exception) { /* nada */ }
    }

    @Synchronized
    fun newId(): Int { nextId++; if (nextId > 5999) nextId = 5000; return nextId }
}
