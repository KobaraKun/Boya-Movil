package es.boya.movil

import android.content.Context
import org.json.JSONArray

/** Órdenes que manda Boya. Solo se ejecutan si el usuario las ha permitido en la app (y vienen cifradas con la clave vinculada). */
object Commands {
    fun handle(ctx: Context, cmds: JSONArray) {
        if (!Store(ctx).commands) return
        for (i in 0 until minOf(cmds.length(), 10)) {
            val o = cmds.optJSONObject(i) ?: continue
            when (o.optString("c")) {
                "ring" -> Ring.set(ctx, o.optBoolean("on", false))
                "dismiss" -> BoyaListener.dismiss(o.optString("nid"))
                "reply" -> BoyaListener.reply(ctx, o.optString("nid"), o.optString("text").take(500))
                "text" -> {
                    val t = o.optString("text").take(4000)
                    if (t.isNotBlank()) Incoming.show(ctx, t)
                }
            }
        }
    }
}
