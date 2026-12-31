package es.boya.movil

import android.app.Notification
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.security.MessageDigest

/** Lee los avisos del móvil y los manda a Boya. Solo actúa si hay un PC vinculado y el envío está activado. */
class BoyaListener : NotificationListenerService() {

    private val last = HashMap<String, String>()

    // al desbloquear el móvil, los widgets se ponen al día (Android solo los actualiza cada media hora)
    private var unlock: BroadcastReceiver? = null

    override fun onListenerConnected() {
        instance = this
        Poller.start(this)
        if (unlock == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) { if (intent.action == Intent.ACTION_USER_PRESENT) Widgets.sync(ctx, null, false, woke = true) }
            }
            registerReceiver(r, IntentFilter(Intent.ACTION_USER_PRESENT))
            unlock = r
        }
    }

    private fun forget() {
        val r = unlock ?: return
        unlock = null
        try { unregisterReceiver(r) } catch (e: Exception) { }
    }

    override fun onDestroy() { forget(); super.onDestroy() }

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
        // Identificador corto para poder descartar o responder este aviso desde Boya (no se manda la clave interna).
        val nid = if (store.commands) remember(sbn.key) else ""
        Sender.enqueue(this, "notif", label, sbn.packageName, title, text, nid, nid.isNotEmpty() && replyAction(n) != null, AppIcon.of(this, sbn.packageName))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val id = idOf(sbn.key)
        val known = synchronized(ids) { ids.containsKey(id) }
        if (!known) return
        synchronized(ids) { ids.remove(id) }
        if (Store(this).linked) Sender.enqueue(this, "gone", nid = id)
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        forget()
        Poller.stop()
        // Samsung y otros pueden desconectar el servicio: pedimos que lo reconecten.
        if (Build.VERSION.SDK_INT >= 24) requestRebind(ComponentName(this, BoyaListener::class.java))
    }

    companion object {
        @Volatile private var instance: BoyaListener? = null
        private val ids = object : LinkedHashMap<String, String>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 100
        }

        private fun idOf(key: String): String {
            val d = MessageDigest.getInstance("SHA-1").digest(key.toByteArray(Charsets.UTF_8))
            return d.take(8).joinToString("") { "%02x".format(it) }
        }

        private fun remember(key: String): String {
            val id = idOf(key)
            synchronized(ids) { ids[id] = key }
            return id
        }

        private fun keyOf(nid: String): String? = synchronized(ids) { ids[nid] }

        /** Acción de respuesta rápida (campo de texto libre) de un aviso, si la tiene: WhatsApp, Telegram, SMS… */
        private fun replyAction(n: Notification): Notification.Action? {
            val acts = n.actions ?: return null
            for (a in acts) {
                val ri = a.remoteInputs ?: continue
                if (ri.any { it.allowFreeFormInput }) return a
            }
            return null
        }

        fun dismiss(nid: String) {
            val svc = instance ?: return
            val key = keyOf(nid) ?: return
            try { svc.cancelNotification(key) } catch (e: Exception) { /* nada */ }
        }

        fun reply(ctx: Context, nid: String, text: String) {
            val svc = instance ?: return
            val key = keyOf(nid) ?: return
            if (text.isBlank()) return
            try {
                val sbn = svc.activeNotifications?.firstOrNull { it.key == key } ?: return
                val action = replyAction(sbn.notification) ?: return
                val inputs = action.remoteInputs ?: return
                val input = inputs.first { it.allowFreeFormInput }
                val results = Bundle()
                results.putCharSequence(input.resultKey, text)
                val fill = Intent()
                RemoteInput.addResultsToIntent(inputs, fill, results)
                action.actionIntent.send(ctx, 0, fill)
            } catch (e: Exception) {
                // la app original ya no acepta la respuesta
            }
        }
    }
}
