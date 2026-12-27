package es.boya.movil

import java.io.DataInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Vídeo de la pantalla del PC por una sola conexión que se queda abierta. Cada registro es
 * [largo u32][nonce 12][cifrado + etiqueta], con AES-256-GCM y atado a la sesión: no se puede repetir en otra ni cambiar de orden.
 */
class ScreenStream(private val key: ByteArray, private val sid: String) {
    class Rec(val type: Int, val seq: Long, val ptsUs: Long, val data: ByteBuffer)
    companion object {
        const val FRAME = 1
        const val KEY = 2
        const val PING = 3
        const val END = 4
        private const val MAX = 3 * 1024 * 1024
    }

    @Volatile private var conn: HttpURLConnection? = null
    @Volatile private var closed = false
    private var input: DataInputStream? = null
    private val spec = SecretKeySpec(key, "AES")
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val aad = "boya-v1-s|$sid".toByteArray(Charsets.UTF_8)
    private var lastSeq = 0L

    /** Abre la conexión con una petición ya cifrada. Devuelve el código HTTP (200 = hay vídeo, 400 = el PC no sabe o ya no comparte). */
    fun open(host: String, port: Int, sealed: String): Int {
        val body = sealed.toByteArray(Charsets.US_ASCII)
        val c = URL("http://$host:$port/boya/v1").openConnection() as HttpURLConnection
        conn = c
        if (closed) throw IOException("cerrado")
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 2500
        c.readTimeout = 5000
        c.setRequestProperty("Content-Type", "text/plain")
        c.setRequestProperty("Accept-Encoding", "identity")
        c.setFixedLengthStreamingMode(body.size)
        c.outputStream.use { it.write(body) }
        val code = c.responseCode
        if (code == 200) input = DataInputStream(c.inputStream.buffered(64 * 1024))
        return code
    }

    /** Espera el siguiente registro. Lanza una excepción si se corta la conexión o si algo no cuadra. */
    fun read(): Rec {
        val inp = input ?: throw IOException("sin conexión")
        val len = inp.readInt()
        if (len < 12 + 13 + 16 || len > MAX) throw IOException("registro no válido")
        val raw = ByteArray(len)
        inp.readFully(raw)
        cipher.init(Cipher.DECRYPT_MODE, spec, GCMParameterSpec(128, raw, 0, 12))
        cipher.updateAAD(aad)
        val b = ByteBuffer.wrap(cipher.doFinal(raw, 12, len - 12))
        val type = b.get().toInt()
        val seq = b.getInt().toLong() and 0xffffffffL
        val pts = b.getLong()
        if (type == FRAME || type == KEY) {
            if (seq <= lastSeq) throw IOException("registro repetido")
            lastSeq = seq
        }
        return Rec(type, seq, pts, b.slice())
    }

    fun close() {
        closed = true
        try { conn?.disconnect() } catch (e: Exception) { }
    }
}

/**
 * Decide cuándo pintar cada imagen: al ritmo con que el PC las capturó, con un margen que se adapta a lo irregular que sea el Wi-Fi.
 * Sin esto, las imágenes que llegan juntas se pintan juntas y el vídeo va a tirones aunque lleguen todas.
 */
class FramePacer {
    private var minA = Long.MAX_VALUE
    private var minB = Long.MAX_VALUE
    private var bucketAt = 0L
    private var jitter = 0.0
    private var delay = 20e6

    /** Una imagen acaba de llegar. ptsUs: reloj del PC; nowNs: reloj del móvil. */
    @Synchronized fun arrive(ptsUs: Long, nowNs: Long) {
        val off = nowNs - ptsUs * 1000
        // el retraso mínimo se mira en los últimos 2–4 s, para seguir la deriva entre los dos relojes
        if (bucketAt == 0L || nowNs - bucketAt > 2_000_000_000L) { minB = minA; minA = off; bucketAt = nowNs }
        minA = minOf(minA, off)
        val late = (off - minOf(minA, minB)).toDouble()
        jitter = if (late > jitter) jitter + (late - jitter) * 0.35 else jitter * 0.995
        val target = (jitter + 12e6).coerceIn(14e6, 90e6)
        delay += (target - delay) * 0.05
    }

    /** Momento (reloj del móvil, ns) en que toca pintar la imagen. */
    @Synchronized fun due(ptsUs: Long): Long = ptsUs * 1000 + minOf(minA, minB) + delay.toLong()

    @Synchronized fun delayMs(): Int = (delay / 1e6).toInt()
}
