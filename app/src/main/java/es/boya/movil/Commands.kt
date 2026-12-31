package es.boya.movil

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray

/** Órdenes que manda Boya. Solo se ejecutan si el usuario las ha permitido en la app (y vienen cifradas con la clave vinculada). */
object Commands {
    fun handle(ctx: Context, cmds: JSONArray, pcId: String = "") {
        if (!Store(ctx).commands) return
        for (i in 0 until minOf(cmds.length(), 10)) {
            val o = cmds.optJSONObject(i) ?: continue
            when (o.optString("c")) {
                "ring" -> Ring.set(ctx, o.optBoolean("on", false))
                "screen" -> {
                    // el PC pide ver la pantalla: solo es un aviso; hay que tocarlo y dar el permiso de Android
                    // con varios PC, solo vale el que está activo: es el que la recibiría
                    val st = Store(ctx)
                    if (pcId.isNotEmpty() && st.pcs.size > 1 && st.activeId != pcId) continue
                    val app = ctx.applicationContext
                    Notif.ensureChannels(app)
                    val tap = android.app.PendingIntent.getActivity(app, 4301, android.content.Intent(app, ScreenShareActivity::class.java).putExtra("ask", true).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
                    Notif.post(app, 4301, androidx.core.app.NotificationCompat.Builder(app, Notif.CH_ALERT)
                        .setSmallIcon(R.drawable.ic_stat_screen)
                        .setContentTitle("El PC quiere ver tu pantalla")
                        .setContentText("Toca para elegir qué compartir.")
                        .setContentIntent(tap)
                        .setAutoCancel(true)
                        .setTimeoutAfter(2 * 60 * 1000L))
                }
                "media" -> if (Widgets.follows(Store(ctx), pcId)) Widgets.push(ctx)
                "dismiss" -> BoyaListener.dismiss(o.optString("nid"))
                "reply" -> BoyaListener.reply(ctx, o.optString("nid"), o.optString("text").take(500))
                "alert" -> {
                    if (o.optString("kind") == "power" && Widgets.follows(Store(ctx), pcId)) Widgets.gone(ctx)
                    val title = o.optString("title").take(60)
                    if (title.isNotBlank()) {
                        val app = ctx.applicationContext
                        Notif.ensureChannels(app)
                        val tap = android.app.PendingIntent.getActivity(app, Notif.newId(), android.content.Intent(app, MainActivity::class.java),
                            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
                        val b = androidx.core.app.NotificationCompat.Builder(app, Notif.CH_ALERT)
                            .setSmallIcon(when (o.optString("kind")) { "bat" -> R.drawable.ic_stat_battery; "temp" -> R.drawable.ic_stat_temp; "power" -> R.drawable.ic_stat_power; else -> R.drawable.ic_stat_dl })
                            .setContentTitle(title)
                            .setContentText(o.optString("text").take(200))
                            .setContentIntent(tap)
                            .setAutoCancel(true)
                        // un aviso de cada tipo sustituye al anterior
                        Notif.post(app, 4100 + (when (o.optString("kind")) { "bat" -> 1; "temp" -> 2; "power" -> 4; else -> 3 }), b)
                    }
                }
                "clip" -> {
                    val t = o.optString("text").take(4000)
                    if (t.isNotBlank()) {
                        // el portapapeles compartido copia en silencio, sin aviso
                        val app = ctx.applicationContext
                        Handler(Looper.getMainLooper()).post {
                            try { (app.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Boya", t)) } catch (e: Exception) { }
                        }
                    }
                }
                "file" -> if (pcId.isNotEmpty()) FileService.offer(ctx, pcId, o.optString("fid"), o.optString("name"), o.optLong("size", 0))
                "text" -> {
                    val t = o.optString("text").take(4000)
                    if (t.isNotBlank()) Incoming.show(ctx, t)
                }
            }
        }
    }
}
