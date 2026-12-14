package es.boya.movil

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Busca la última versión publicada en GitHub Releases.
 * La etiqueta (tag) de cada release debe ser "v" seguida del versionCode de la app: v2, v3, v4...
 * El archivo adjunto debe llamarse BoyaMovil.apk (así también funciona el QR de descarga de Boya).
 */
object Updater {

    class Info(val code: Long, val tag: String, val url: String)

    val REPO_RE = Regex("^[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}$")

    fun latest(repo: String): Info {
        require(REPO_RE.matches(repo)) { "Repositorio no válido." }
        val c = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        val status = c.responseCode
        if (status == 404) throw IllegalStateException("No encuentro ese repositorio o todavía no tiene ninguna versión publicada.")
        if (status != 200) throw IllegalStateException("GitHub respondió con el código $status.")
        val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val tag = o.getString("tag_name")
        val code = Regex("\\d+").find(tag)?.value?.toLongOrNull()
            ?: throw IllegalStateException("La etiqueta \"$tag\" no tiene número de versión (usa v2, v3...).")
        val assets = o.getJSONArray("assets")
        var url: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) { url = a.getString("browser_download_url"); break }
        }
        if (url == null) throw IllegalStateException("La versión $tag no tiene ningún archivo .apk adjunto.")
        // Solo se descarga desde el propio repositorio, por https.
        if (!url.startsWith("https://github.com/$repo/releases/download/")) {
            throw IllegalStateException("La descarga no está en el repositorio indicado.")
        }
        return Info(code, tag, url)
    }

    fun download(url: String, dest: File, progress: (Int) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        if (c.responseCode != 200) throw IllegalStateException("No se pudo descargar (código ${c.responseCode}).")
        val total = c.contentLengthLong
        var done = 0L
        var lastPct = -1
        c.inputStream.use { input ->
            dest.outputStream().use { out ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct != lastPct) { lastPct = pct; progress(pct) }
                    }
                }
            }
        }
        if (dest.length() < 1000) throw IllegalStateException("El archivo descargado está incompleto.")
        val head = dest.inputStream().use { val b = ByteArray(2); it.read(b); b }
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) throw IllegalStateException("El archivo descargado no es un APK.")
    }
}
