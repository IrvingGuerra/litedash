package com.irvingguerra.litedash.feature.link

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * La pantalla del celular en una superficie de la pantalla (PROTOCOLO_LINK §5n, «Decodificador»): abre la conexión de
 * video, decodifica con `MediaCodec` directo a [surface] y ajusta cuadros y tamaño según la demora ([MirrorPace]).
 *
 * Hilos: el del video mete cada cuadro al decodificador; uno propio saca y dibuja solo el último cuadro listo; lo demás
 * (estado, `projWatch`, reintentos) en el principal. [start] y [stop] en el principal.
 */
class PhoneMirror(private val link: PhoneLink, private val surface: Surface, widgetMax: Int) {
    /** El tamaño del video que llega (para acomodarlo); null hasta el primer `formato`. */
    var video by mutableStateOf<PhoneProjection?>(null)
        private set

    /** Ya se dibujó al menos un cuadro de esta conexión. */
    var showing by mutableStateOf(false)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val pace = MirrorPace(widgetMax.coerceIn(MIN_SIDE, MirrorPace.SIZES.first()))
    @Volatile private var running = false
    private var connection: PhoneVideo? = null
    private var retry = RETRY_FIRST_MS

    // Del decodificador (hilo del video, salvo lo marcado).
    private val codecLock = ReentrantLock()
    @Volatile private var codec: MediaCodec? = null
    private var width = 0
    private var height = 0
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    /** El decodificador recibe el SPS ajustado ([SpsFix]): también se ajusta el que venga dentro de un cuadro clave. */
    private var fixedSps = false
    private var needKey = true
    private var lastKeyAsk = 0L
    @Volatile private var emergency = false
    private var output: Thread? = null

    // Demora: entra (hilo del video) y sale (hilo de salida).
    private val arrivals = HashMap<Long, Long>()
    private val queued = AtomicInteger()
    @Volatile private var latency = 0f

    fun start() {
        if (running) return
        running = true
        link.watchProjection(true, pace.max, pace.fps, key = true)
        output = Thread(::drain, "phone-mirror-out").apply { isDaemon = true; start() }
        connect()
    }

    fun stop() {
        if (!running) return
        running = false
        main.removeCallbacksAndMessages(null)
        connection?.close()
        connection = null
        link.watchProjection(false)
        output?.interrupt()
        output = null
        release()
        showing = false
    }

    private fun connect() {
        if (!running) return
        connection = link.openVideo(::frame) { reason -> main.post { ended(reason) } }
        if (connection == null) report("sin sesión que proyecte")
    }

    /** La conexión de video terminó (hilo principal): si se sigue mirando, otro intento más tarde. */
    private fun ended(reason: String?) {
        connection = null
        if (!running || reason == null) return
        report(reason)
        showing = false
        main.postDelayed({
            if (running) {
                // La conexión nueva empieza con formato y config; el decodificador viejo ya no sirve.
                release()
                link.watchProjection(true, pace.max, pace.fps, key = true)
                connect()
            }
        }, retry)
        retry = (retry * 2).coerceAtMost(RETRY_MAX_MS)
    }

    // ——— Hilo del video ———

    private fun frame(f: VideoReader.Frame) {
        if (!running) return
        when (f.type) {
            VideoReader.FORMAT -> {
                val m = runCatching { JSONObject(String(f.data, Charsets.UTF_8)) }.getOrNull() ?: return
                val w = m.optInt("w")
                val h = m.optInt("h")
                if (w !in MIN_VIDEO..MAX_VIDEO || h !in MIN_VIDEO..MAX_VIDEO) return
                if (w != width || h != height) {
                    // Giró el celular: el decodificador se rehace con la config que sigue.
                    release()
                    width = w
                    height = h
                    sps = null
                    pps = null
                    main.post { video = PhoneProjection(w, h) }
                }
            }
            VideoReader.CONFIG -> {
                val units = nals(f.data)
                val nextSps = units.firstOrNull { type(it) == NAL_SPS } ?: return
                val nextPps = units.firstOrNull { type(it) == NAL_PPS } ?: return
                if (codec != null && nextSps.contentEquals(sps) && nextPps.contentEquals(pps)) return
                release()
                sps = nextSps
                pps = nextPps
                if (width > 0) configure()
            }
            VideoReader.KEY, VideoReader.DELTA -> {
                val key = f.type == VideoReader.KEY
                if (emergency) recover()
                if (codec == null || (needKey && !key)) return askKey()
                val data = if (key && fixedSps) withFixedSps(f.data) else f.data
                if (queue(data, f.pts, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0, if (key) KEY_WAIT_US else DELTA_WAIT_US)) {
                    if (key) needKey = false
                } else {
                    // No cupo: se tira y se espera el siguiente cuadro clave.
                    needKey = true
                    askKey()
                }
            }
        }
    }

    /** Escalera de §5n: SPS ajustado ± claves de baja demora, luego el original ± claves. */
    private fun configure() {
        val original = sps ?: return
        val params = pps ?: return
        val failures = ArrayList<String>()
        for (fixed in listOf(true, false)) {
            val use = if (fixed) SpsFix.rewrite(original) ?: continue else original
            for (lowLatency in listOf(true, false)) {
                val next = try {
                    MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                } catch (e: Exception) {
                    report("sin decodificador H.264: ${e.message}")
                    return
                }
                try {
                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
                    format.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(START + use))
                    format.setByteBuffer("csd-1", java.nio.ByteBuffer.wrap(START + params))
                    format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(MIN_INPUT, width * height))
                    if (lowLatency) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                        format.setInteger(MediaFormat.KEY_PRIORITY, 0)
                    }
                    next.configure(format, surface, null, 0)
                    next.start()
                    val kept = codecLock.withLock {
                        // Se dejó de mirar mientras arrancaba: nadie más lo soltaría.
                        if (!running) return@withLock false
                        codec = next
                        fixedSps = fixed
                        needKey = true
                        arrivals.clear()
                        queued.set(0)
                        latency = 0f
                        true
                    }
                    if (!kept) {
                        runCatching { next.stop() }
                        runCatching { next.release() }
                        return
                    }
                    if (failures.isNotEmpty()) report("decodificador: ${failures.joinToString()}")
                    decoderName = "${next.name} (${if (fixed) "SPS ajustado" else "SPS original"}${if (lowLatency) ", baja demora" else ""})"
                    return
                } catch (e: Exception) {
                    failures += "${if (fixed) "ajustado" else "original"}${if (lowLatency) "+claves" else ""}: ${e.javaClass.simpleName}"
                    runCatching { next.release() }
                }
            }
        }
        report("el decodificador no arrancó: ${failures.joinToString()}")
    }

    /** Mete un cuadro; falso si el decodificador no tuvo lugar a tiempo. */
    private fun queue(data: ByteArray, pts: Long, flags: Int, waitUs: Long): Boolean {
        val current = codec ?: return false
        return try {
            val index = current.dequeueInputBuffer(waitUs)
            if (index < 0) return false
            val buffer = current.getInputBuffer(index) ?: return false
            if (data.size > buffer.capacity()) {
                current.queueInputBuffer(index, 0, 0, pts, 0)
                return false
            }
            buffer.clear()
            buffer.put(data)
            synchronized(arrivals) {
                if (arrivals.size > ARRIVALS_MAX) arrivals.clear()
                arrivals[pts] = SystemClock.elapsedRealtime()
            }
            queued.incrementAndGet()
            current.queueInputBuffer(index, 0, data.size, pts, flags)
            true
        } catch (e: Exception) {
            // Se detuvo mientras entraba el cuadro: stop() ya lo soltó, no es un problema.
            if (!running) return false
            // Decodificador roto (se liberó o truena): uno nuevo con la siguiente config.
            report("al meter un cuadro: ${e.javaClass.simpleName}")
            release()
            false
        }
    }

    /** Emergencia: vaciar, otra vez la config y esperar un cuadro clave (si vaciar falla, decodificador nuevo). */
    private fun recover() {
        emergency = false
        val ok = codecLock.withLock {
            val current = codec ?: return@withLock true
            runCatching { current.flush() }.isSuccess.also {
                synchronized(arrivals) { arrivals.clear() }
                queued.set(0)
                // La demora del atasco ya no cuenta: si se quedara, el siguiente muestreo volvería a dar emergencia.
                latency = 0f
            }
        }
        if (!ok) {
            release()
            configure()
        } else {
            val original = sps
            val params = pps
            if (original != null && params != null) {
                val use = if (fixedSps) SpsFix.rewrite(original) ?: original else original
                queue(START + use + START + params, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG, KEY_WAIT_US)
                queued.set(0)
            }
        }
        needKey = true
        askKey()
    }

    private fun askKey() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastKeyAsk < KEY_ASK_MS) return
        lastKeyAsk = now
        main.post { if (running) link.watchProjection(true, pace.max, pace.fps, key = true) }
    }

    private fun release() {
        codecLock.withLock {
            val current = codec ?: return
            codec = null
            runCatching { current.stop() }
            runCatching { current.release() }
        }
    }

    // ——— Hilo de salida ———

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        var lastSample = 0L
        while (running) {
            var drew = false
            codecLock.withLock {
                val current = codec ?: return@withLock
                try {
                    var last = -1
                    var lastPts = 0L
                    while (true) {
                        val index = current.dequeueOutputBuffer(info, if (last < 0) OUTPUT_WAIT_US else 0)
                        if (index < 0) break
                        // Varios listos: los viejos se sueltan sin dibujar, solo el último se ve.
                        if (last >= 0) current.releaseOutputBuffer(last, false)
                        last = index
                        lastPts = info.presentationTimeUs
                        out(info.presentationTimeUs)
                    }
                    if (last >= 0) {
                        current.releaseOutputBuffer(last, true)
                        drew = true
                    }
                } catch (_: Exception) {
                    // Se liberó desde el otro hilo o truena: el hilo del video arma uno nuevo.
                }
            }
            if (drew && !showing) main.post {
                if (running) showing = true
                retry = RETRY_FIRST_MS
            }
            if (codec == null) {
                try {
                    Thread.sleep(IDLE_SLEEP_MS)
                } catch (_: InterruptedException) {
                    return
                }
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastSample >= SAMPLE_MS && codec != null) {
                lastSample = now
                lastQueue = queued.get()
                when (pace.sample(now, lastQueue, latency)) {
                    MirrorPace.Step.CHANGED -> {
                        val max = pace.max
                        val fps = pace.fps
                        main.post { if (running) link.watchProjection(true, max, fps) }
                    }
                    MirrorPace.Step.EMERGENCY -> emergency = true
                    MirrorPace.Step.NONE -> Unit
                }
            }
        }
    }

    /** Salió un cuadro: demora desde que llegó (promedio exponencial) y uno menos en la cola. */
    private fun out(pts: Long) {
        // Sin updateAndGet (Android 7+).
        while (true) {
            val now = queued.get()
            if (now <= 0 || queued.compareAndSet(now, now - 1)) break
        }
        val arrived = synchronized(arrivals) { arrivals.remove(pts) } ?: return
        val took = (SystemClock.elapsedRealtime() - arrived).toFloat()
        latency = if (latency == 0f) took else latency * 0.85f + took * 0.15f
    }

    private fun report(what: String) {
        lastProblem = what
    }

    companion object {
        /** Para el reporte: el último problema, el decodificador que arrancó y lo último medido. */
        @Volatile var lastProblem: String? = null
            private set
        @Volatile var decoderName: String? = null
            private set
        @Volatile private var lastQueue = 0

        private val START = byteArrayOf(0, 0, 0, 1)
        private const val NAL_SPS = 7
        private const val NAL_PPS = 8
        private const val MIN_SIDE = 320
        private const val MIN_VIDEO = 16
        private const val MAX_VIDEO = 4096
        private const val MIN_INPUT = 256 * 1024
        private const val KEY_WAIT_US = 400_000L
        private const val DELTA_WAIT_US = 120_000L
        private const val OUTPUT_WAIT_US = 20_000L
        private const val KEY_ASK_MS = 400L
        private const val SAMPLE_MS = 250L
        private const val IDLE_SLEEP_MS = 20L
        private const val ARRIVALS_MAX = 120
        private const val RETRY_FIRST_MS = 1_000L
        private const val RETRY_MAX_MS = 5_000L

        private fun type(nal: ByteArray) = if (nal.isEmpty()) -1 else nal[0].toInt() and 0x1F

        /** Las unidades NAL de un tramo en Anexo B (sin sus códigos de inicio). */
        internal fun nals(data: ByteArray): List<ByteArray> {
            val starts = ArrayList<Pair<Int, Int>>() // (inicio del código, inicio de la NAL)
            var i = 0
            while (i + 2 < data.size) {
                if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                    if (data[i + 2].toInt() == 1) {
                        starts += i to i + 3
                        i += 3
                        continue
                    }
                    if (i + 3 < data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) {
                        starts += i to i + 4
                        i += 4
                        continue
                    }
                }
                i++
            }
            return starts.mapIndexed { n, (_, from) ->
                val to = if (n + 1 < starts.size) starts[n + 1].first else data.size
                data.copyOfRange(from, to)
            }.filter { it.isNotEmpty() }
        }

        /** Un cuadro clave con su SPS adentro: el SPS se cambia por el ajustado; lo demás igual. */
        internal fun withFixedSps(data: ByteArray): ByteArray {
            val units = nals(data)
            if (units.none { type(it) == NAL_SPS }) return data
            val out = ByteArrayOutputStream(data.size + 16)
            for (unit in units) {
                out.write(START)
                out.write(if (type(unit) == NAL_SPS) SpsFix.rewrite(unit) ?: unit else unit)
            }
            return out.toByteArray()
        }

        /** Para el reporte. */
        fun summary(): String = "decodificador=${decoderName ?: "ninguno"}, cola=$lastQueue, problema=${lastProblem ?: "ninguno"}"
    }
}
