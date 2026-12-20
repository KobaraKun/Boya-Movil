package es.boya.movil

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import java.io.ByteArrayOutputStream

/** Icono pequeño (PNG 48×48, en base64) de una app, para que Boya lo muestre en sus avisos. Se calcula una vez por app. */
object AppIcon {
    private const val SIZE = 48
    private const val MAX_B64 = 9000
    private val cache = HashMap<String, String>()

    @Synchronized
    fun of(ctx: Context, pkg: String): String {
        cache[pkg]?.let { return it }
        val b64 = try {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, SIZE, SIZE)
            d.draw(Canvas(bmp))
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP).takeIf { it.length <= MAX_B64 } ?: ""
        } catch (e: Throwable) { "" }
        if (cache.size > 300) cache.clear()
        cache[pkg] = b64
        return b64
    }
}
