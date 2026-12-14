package es.boya.movil

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Lee los avisos del móvil y los manda a Boya. Solo actúa si hay un PC vinculado y el envío está activado. */
class BoyaListener : NotificationListenerService() {

    private val last = HashMap<String, String>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val store = Store(this)
        if (!store.linked || !store.enabled) return
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (!store.ongoing && (n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if (n.visibility == Notification.VISIBILITY_SECRET) return   // avisos marcados como privados (códigos, banco…)
        val cat = n.category
        if (cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_PROGRESS ||
            cat == Notification.CATEGORY_SERVICE || cat == Notification.CATEGORY_SYSTEM) return
        if (sbn.packageName in store.blocked) return

        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        // Muchas apps actualizan el mismo aviso varias veces con el mismo texto.
        val sig = "$title|$text"
        if (last[sbn.key] == sig) return
        last[sbn.key] = sig
        if (last.size > 200) last.clear()

        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: Exception) {
            sbn.packageName
        }
        Sender.enqueue(this, "notif", label, sbn.packageName, title, text)
    }

    override fun onListenerDisconnected() {
        // Samsung y otros pueden desconectar el servicio: pedimos que lo reconecten.
        if (Build.VERSION.SDK_INT >= 24) requestRebind(ComponentName(this, BoyaListener::class.java))
    }
}
