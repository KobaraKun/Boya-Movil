package es.boya.movil

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.util.concurrent.atomic.AtomicInteger

/** Decodifica y pinta el vídeo: un hilo mete los datos según llegan y otro saca las imágenes y las pinta a su hora. */
class ScreenPlayer(mime: String, w: Int, h: Int, surface: Surface, fps: Int) {
    private val codec: MediaCodec
    private val pacer = FramePacer()
    private val shown = AtomicInteger()
    private val dropped = AtomicInteger()
    @Volatile private var running = true
    @Volatile var error: String? = null
        private set
    private var waitKey = true
    private val out: Thread

    init {
        val fmt = MediaFormat.createVideoFormat(mime, w, h)
        if (Build.VERSION.SDK_INT >= 30) fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
        fmt.setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
        codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(fmt, surface, null, 0)
            codec.setOnFrameRenderedListener({ _, _, _ -> shown.incrementAndGet() }, Handler(Looper.getMainLooper()))
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
        // sin tocar la pantalla, el móvil baja su frecuencia: se le dice a cuántas imágenes por segundo va el vídeo
        if (Build.VERSION.SDK_INT >= 30) try { surface.setFrameRate(fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE) } catch (e: Exception) { }
        out = Thread({ output() }, "boya-pintar").also { it.priority = Thread.MAX_PRIORITY; it.start() }
    }

    /** Mete un fotograma. Si el decodificador no puede con él, se espera al siguiente clave. */
    fun feed(r: ScreenStream.Rec) {
        val key = r.type == ScreenStream.KEY
        if (waitKey && !key) { dropped.incrementAndGet(); return }
        pacer.arrive(r.ptsUs, System.nanoTime())
        val i = codec.dequeueInputBuffer(150_000)
        val buf = if (i >= 0) codec.getInputBuffer(i) else null
        if (buf == null || r.data.remaining() > buf.capacity()) {
            if (i >= 0) codec.queueInputBuffer(i, 0, 0, 0, 0)
            waitKey = true
            dropped.incrementAndGet()
            return
        }
        waitKey = false
        val n = r.data.remaining()
        buf.clear()
        buf.put(r.data)
        codec.queueInputBuffer(i, 0, n, r.ptsUs, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
    }

    /** Tras un salto en la conexión hay que empezar por un fotograma clave. */
    fun needKey() { waitKey = true }

    private fun output() {
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                val o = codec.dequeueOutputBuffer(info, 20_000)
                if (o < 0) continue
                val now = System.nanoTime()
                val due = pacer.due(info.presentationTimeUs)
                if (due <= now || due - now > 500_000_000L) codec.releaseOutputBuffer(o, now)
                else codec.releaseOutputBuffer(o, due)
            }
        } catch (e: Exception) {
            if (running) error = e.message ?: e.javaClass.simpleName
        }
    }

    /** Imágenes pintadas desde la última vez, margen en ms y descartadas. */
    fun stats(): IntArray = intArrayOf(shown.getAndSet(0), pacer.delayMs(), dropped.getAndSet(0))

    fun release() {
        running = false
        try { out.join(500) } catch (e: Exception) { }
        try { codec.stop() } catch (e: Exception) { }
        try { codec.release() } catch (e: Exception) { }
    }
}
