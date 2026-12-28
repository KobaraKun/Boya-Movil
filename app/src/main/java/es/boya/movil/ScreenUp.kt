package es.boya.movil

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Conexión para enseñar la pantalla del móvil en el PC: sube vídeo y a la vez recibe avisos (dame una imagen completa, se cerró la ventana).
 * Registros [largo u32][nonce 12][AES-256-GCM]; cada sentido y cada sesión llevan su propia etiqueta y los números solo pueden crecer.
 */
class ScreenUp(key: ByteArray, sid: String, up: Char = 'u', down: Char = 'd') {
    companion object {
        const val FRAME = 1
        const val KEY = 2
        const val PING = 3
        const val END = 4
        const val NEED_KEY = 11
    }

    private val spec = SecretKeySpec(key, "AES")
    private val enc = Cipher.getInstance("AES/GCM/NoPadding")
    private val dec = Cipher.getInstance("AES/GCM/NoPadding")
    private val aadUp = "boya-v1-$up|$sid".toByteArray(Charsets.UTF_8)
    private val aadDown = "boya-v1-$down|$sid".toByteArray(Charsets.UTF_8)
    private val rnd = SecureRandom()
    private val sock = Socket()
    private var out: OutputStream? = null
    private var inp: DataInputStream? = null
    private var seqUp = 0
    private var seqDown = 0L

    /** Devuelve el código HTTP: 101 = aceptada, 403 = desactivado en Boya, 413 u otro = Boya anterior a la 0.39. */
    fun connect(host: String, port: Int, sealed: String): Int {
        sock.tcpNoDelay = true
        sock.sendBufferSize = 256 * 1024   // poco: si el Wi-Fi se atasca, mejor enterarse pronto que acumular retraso
        sock.connect(InetSocketAddress(host, port), 2500)
        sock.soTimeout = 6000
        val o = sock.getOutputStream()
        val hello = sealed.toByteArray(Charsets.US_ASCII)
        val b = ByteArrayOutputStream()
        b.write("POST /boya/v1 HTTP/1.1\r\nHost: boya\r\nConnection: Upgrade\r\nUpgrade: boya-up\r\n\r\n".toByteArray(Charsets.US_ASCII))
        b.write(ByteBuffer.allocate(4).putInt(hello.size).array())
        b.write(hello)
        o.write(b.toByteArray())
        o.flush()
        val i = DataInputStream(sock.getInputStream().buffered(4096))
        // cabecera de la respuesta, hasta la línea en blanco
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val c = i.read()
            if (c < 0) break
            head.append(c.toChar())
            if (head.length > 2000) throw IOException("respuesta no válida")
        }
        val code = Regex("^HTTP/1\\.[01] (\\d{3})").find(head)?.groupValues?.get(1)?.toInt() ?: throw IOException("respuesta no válida")
        sock.soTimeout = 0
        out = o
        inp = i
        return code
    }

    /** Manda un registro (el vídeo y los avisos del control salen de hilos distintos). */
    @Synchronized fun send(type: Int, ptsUs: Long, data: ByteArray?) {
        val o = out ?: throw IOException("sin conexión")
        val iv = ByteArray(12)
        rnd.nextBytes(iv)
        enc.init(Cipher.ENCRYPT_MODE, spec, GCMParameterSpec(128, iv))
        enc.updateAAD(aadUp)
        val n = data?.size ?: 0
        val plain = ByteBuffer.allocate(13 + n).put(type.toByte()).putInt(++seqUp).putLong(maxOf(0L, ptsUs))
        if (data != null) plain.put(data)
        val rec = ByteArray(4 + 12 + 13 + n + 16)
        ByteBuffer.wrap(rec).putInt(rec.size - 4).put(iv)
        enc.doFinal(plain.array(), 0, 13 + n, rec, 16)
        o.write(rec)
        o.flush()
    }

    class Rec(val type: Int, val data: ByteArray)

    /** Espera un aviso del PC (NEED_KEY o END). Lanza una excepción si se corta la conexión. */
    fun readControl(): Int = read().type

    /** Lo mismo, con los datos que traiga (órdenes para controlar el móvil). */
    fun read(): Rec {
        val i = inp ?: throw IOException("sin conexión")
        val len = i.readInt()
        if (len < 12 + 5 + 16 || len > 4200) throw IOException("registro no válido")
        val raw = ByteArray(len)
        i.readFully(raw)
        dec.init(Cipher.DECRYPT_MODE, spec, GCMParameterSpec(128, raw, 0, 12))
        dec.updateAAD(aadDown)
        val b = ByteBuffer.wrap(dec.doFinal(raw, 12, len - 12))
        val type = b.get().toInt()
        val seq = b.getInt().toLong() and 0xffffffffL
        if (seq <= seqDown) throw IOException("registro repetido")
        seqDown = seq
        val rest = ByteArray(b.remaining())
        b.get(rest)
        return Rec(type, rest)
    }

    fun close() { try { sock.close() } catch (e: Exception) { } }
}

/**
 * Cola entre el codificador y la red. Si el Wi-Fi no da abasto, tira lo pendiente y pide una imagen completa: el vídeo salta, pero no se retrasa.
 */
class UpQueue(private val maxBytes: Int, private val needKey: () -> Unit) {
    class Item(val type: Int, val ptsUs: Long, val data: ByteArray)
    private val q = ArrayDeque<Item>()
    private var bytes = 0
    private var waitKey = true
    private var closed = false
    var dropped = 0
        private set

    fun offer(key: Boolean, ptsUs: Long, data: ByteArray) {
        var ask = false
        synchronized(this) {
            if (closed) return
            if (bytes > maxBytes) { dropped += q.size; q.clear(); bytes = 0; waitKey = true; ask = true }
            if (waitKey && !key) dropped++
            else {
                waitKey = false
                q.addLast(Item(if (key) ScreenUp.KEY else ScreenUp.FRAME, ptsUs, data))
                bytes += data.size
                (this as Object).notifyAll()
            }
        }
        if (ask) needKey()
    }

    /** Vacía la cola y espera a la siguiente imagen completa (conexión nueva o petición del PC). */
    fun restart() { synchronized(this) { q.clear(); bytes = 0; waitKey = true }; needKey() }

    /** Siguiente imagen, o null si pasan `ms` sin ninguna o si se cerró. */
    fun take(ms: Long): Item? = synchronized(this) {
        if (q.isEmpty() && !closed) (this as Object).wait(ms)
        val i = q.removeFirstOrNull()
        if (i != null) bytes -= i.data.size
        i
    }

    fun close() { synchronized(this) { closed = true; q.clear(); (this as Object).notifyAll() } }
}
