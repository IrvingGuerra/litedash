package com.irvingguerra.litedash

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.irvingguerra.litedash.feature.music.Drives
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Calendar
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.zip.CRC32
import kotlin.concurrent.thread

/** La cámara de verdad: su archivo, leído sin la memoria de Android (si no, cada lectura daría el mismo cuadro). */
private class DvrFile(context: Context, file: File) : DvrPort, Closeable {
    private val fd: FileDescriptor
    private val buffer: ByteBuffer

    /** false = este Android no dejó leer directo; puede repetir el mismo cuadro. */
    val direct: Boolean

    init {
        // La lectura directa pide una dirección alineada: un archivo mapeado siempre lo está.
        val scratch = File.createTempFile("dvr", null, context.cacheDir)
        buffer = try {
            RandomAccessFile(scratch, "rw").use {
                it.setLength(DvrProtocol.FILE_SIZE.toLong())
                it.channel.map(FileChannel.MapMode.PRIVATE, 0, DvrProtocol.FILE_SIZE.toLong())
            }
        } finally {
            scratch.delete()
        }
        val straight = runCatching { Os.open(file.path, OsConstants.O_RDONLY or O_DIRECT, 0) }.getOrNull()
        direct = straight != null
        fd = straight ?: Os.open(file.path, OsConstants.O_RDONLY, 0)
    }

    override fun read(offset: Int, size: Int, into: ByteArray, at: Int) {
        var done = 0
        while (done < size) {
            val part = minOf(size - done, CHUNK)
            buffer.clear()
            buffer.limit(part)
            val n = Os.pread(fd, buffer, (offset + done).toLong())
            if (n <= 0 || n % DvrProtocol.SECTOR != 0) throw IOException("leyó $n de $part")
            buffer.position(0)
            buffer.limit(n)
            buffer.get(into, at + done, n)
            done += n
        }
    }

    override fun close() {
        runCatching { Os.close(fd) }
    }

    private companion object {
        /** No es público en Android, y cambia con el procesador. */
        val O_DIRECT = if (Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86") == true) 0x4000 else 0x10000
        const val CHUNK = 0x19000
    }
}

internal enum class DvrStatus { SEARCHING, NOT_FOUND, LIVE, NO_IMAGE }

/** Cómo terminó ver o guardar un video de la cámara. */
internal enum class DvrOutcome { SAVED, NOT_SAVED, NOT_PLAYED }

/** Un cuadro listo para dibujarse; cada uno es un objeto nuevo aunque la imagen se reutilice. */
internal class DvrFrame(val image: Bitmap)

/**
 * La DVR USB. Solo se lee mientras alguien la ve ([watch] y [unwatch]): al quedarse sola se suelta. Las órdenes van en
 * el mismo hilo, entre cuadro y cuadro.
 */
internal object UsbDvr {
    /** Las que usan este mismo trato, según la app de fábrica; probada por otros solo la primera. */
    private val KNOWN = setOf(
        0x1b3f to 0x8301, 0x1a3f to 0x1235, 0x1908 to 0x2311, 0x3322 to 0x6655, 0x0219 to 0x3280, 0x2298 to 0x6698,
        0x0098 to 0x1198, 0x0198 to 0x1298, 0x0eff to 0x0001, 0x1902 to 0x3241, 0x325d to 0x6310,
    )

    private const val SEARCH_MS = 3_000L
    private const val NO_IMAGE_MS = 4_000L
    private const val IDLE_MS = 10L
    private const val OLDEST_YEAR = 2026

    /** Lo que se espera a que mande imagen sola antes de empezar a pedírsela. */
    private const val ASK_MS = 1_000L

    /** Cada cuánto se le pregunta si sigue grabando, mientras se ve. */
    private const val STATUS_MS = 30_000L

    /** Sin nada nuevo este rato, el video se acabó; recién pedido se le espera más. */
    private const val PLAY_END_MS = 2_500L
    private const val PLAY_START_MS = 12_000L
    private const val PLAY_FPS = 25
    private const val SETTLE_MS = 250L
    private const val SETTLE_MAX_MS = 1_000L

    var status by mutableStateOf(DvrStatus.SEARCHING)
        private set
    var frame by mutableStateOf<DvrFrame?>(null)
        private set

    /** Si la cámara dice que está grabando; null = no lo ha dicho. */
    var recording by mutableStateOf<Boolean?>(null)
        private set

    /** Los videos de su tarjeta, del más nuevo al más viejo; null = no los ha dado. */
    var videos by mutableStateOf<List<DvrVideo>?>(null)
        private set

    /** El video de su tarjeta que se está viendo; null = en vivo. */
    var playing by mutableStateOf<DvrVideo?>(null)
        private set

    /** En qué segundo va ese video. */
    var second by mutableStateOf(0)
        private set

    var saving by mutableStateOf(false)
        private set

    /** Cómo terminó lo último que se pidió con un video; null = nada que decir. */
    var outcome by mutableStateOf<DvrOutcome?>(null)
        private set

    /** Lo que la pantalla pide ver; el hilo de la cámara lo cumple. */
    private class Request(val video: DvrVideo?, val save: Boolean = false)

    @Volatile
    private var clipMinutes = 0

    @Volatile
    private var request: Request? = null

    private val lock = Object()
    private var watchers = 0
    private var worker: Thread? = null
    private val pending = ConcurrentLinkedQueue<DvrCommand>()

    @Volatile
    private var note: String? = null

    /** Si hay conectada una DVR de estas. No pide ningún permiso. */
    fun connected(context: Context): Boolean = runCatching {
        context.getSystemService(UsbManager::class.java)?.deviceList?.values.orEmpty().any { (it.vendorId to it.productId) in KNOWN }
    }.getOrDefault(false) || (canRead(context) && find(context) != null)

    fun canRead(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun watch(context: Context, minutes: Int) {
        clipMinutes = minutes
        val app = context.applicationContext
        synchronized(lock) {
            watchers++
            if (worker == null) worker = thread(name = "usb-dvr", isDaemon = true) { run(app) }
        }
    }

    fun unwatch() {
        synchronized(lock) {
            watchers--
            lock.notifyAll()
        }
    }

    fun send(vararg commands: DvrCommand) {
        pending.addAll(commands)
    }

    /** Protege o suelta un video y vuelve a pedir la lista, que es la que dice si la cámara hizo caso. */
    fun protect(video: DvrVideo, on: Boolean) = send(DvrCommand.protect(video.id, on), DvrCommand.videos())

    fun play(video: DvrVideo, save: Boolean = false) {
        outcome = null
        request = Request(video, save)
    }

    fun backToLive() {
        request = Request(null)
    }

    /** Adelanta o regresa [seconds] en el video que se ve. */
    fun skip(seconds: Int) {
        if (playing == null) return
        second = (second + seconds).coerceAtLeast(0)
        send(DvrCommand.seek(second))
    }

    /** Renglón del reporte; null si nunca se usó. */
    fun describe(): String? = note?.let { "DVR USB: $it" }

    private fun watched() = synchronized(lock) { watchers > 0 }

    private fun run(context: Context) {
        while (true) {
            val file = runCatching { find(context) }.getOrNull()
            if (file == null) {
                status = DvrStatus.NOT_FOUND
                if (note == null) note = "sin archivo de cámara"
            } else {
                runCatching { DvrFile(context, file).use { Session(context, file, it).run() } }
                    .onFailure { note = "${file.path}, ${it.javaClass.simpleName}: ${it.message}; $note" }
            }
            frame = null
            recording = null
            videos = null
            synchronized(lock) {
                if (watchers > 0) lock.wait(SEARCH_MS)
                if (watchers == 0) {
                    pending.clear()
                    request = null
                    status = DvrStatus.SEARCHING
                    worker = null
                    return
                }
            }
        }
    }

    /** El archivo de la cámara en la raíz de alguna memoria. */
    private fun find(context: Context): File? {
        val roots = Drives.list(context).mapNotNull { it.path }.map(::File) + listOf("/storage", "/mnt/media_rw").flatMap { File(it).listFiles().orEmpty().toList() }
        return roots.distinct().firstNotNullOfOrNull { root ->
            root.listFiles()?.firstOrNull { DvrProtocol.isCameraFile(it.name) && it.length() >= DvrProtocol.FILE_SIZE && it.canRead() }
        }
    }

    private class Session(private val context: Context, private val file: File, private val port: DvrFile) {
        private val data = ByteArray(DvrProtocol.FILE_SIZE)
        private val scratch = ByteArray(DvrProtocol.FILE_SIZE)
        private val crc = CRC32()

        // Tres que se turnan: la que se dibuja, la que sigue y la que se llena.
        private val images = arrayOfNulls<Bitmap>(3)
        private var turn = 0
        private var frames = 0
        private var repeated = 0
        private var damaged = 0
        private var lastCrc = 0L
        private val replies = LinkedHashMap<Int, Int>()

        /** La cámara no mandó nada sola: hay que pedirle cada cuadro. */
        private var asks = false
        private var sound: DvrSound? = null
        private var saver: DvrSaver? = null
        private var playNote = ""

        fun run() {
            status = DvrStatus.SEARCHING
            port.send(DvrCommand.status(), scratch)
            setClock()
            // La duración se le olvida al apagarse; vale al decirle que grabe, igual que hace su app.
            if (clipMinutes > 0) send(DvrCommand.clipMinutes(clipMinutes), DvrCommand.record())
            send(DvrCommand.videos())
            var last = SystemClock.elapsedRealtime()
            var asked = last
            try {
                while (watched()) {
                    request?.let {
                        request = null
                        pending.clear()
                        if (it.video != null) play(it.video, it.save)
                        last = SystemClock.elapsedRealtime()
                    }
                    // Una tarjeta llena o dañada deja de grabar sin avisar.
                    if (SystemClock.elapsedRealtime() - asked > STATUS_MS) {
                        asked = SystemClock.elapsedRealtime()
                        port.send(DvrCommand.status(), scratch)
                    }
                    while (true) port.send(pending.poll() ?: break, scratch)
                    if (!asks && frames == 0 && SystemClock.elapsedRealtime() - last > ASK_MS) asks = true
                    if (asks) port.send(now(DvrCommand::frame), scratch)
                    val head = port.next(data)
                    if (head is DvrHead.Frame && show(head)) {
                        last = SystemClock.elapsedRealtime()
                        status = DvrStatus.LIVE
                        continue
                    }
                    if (head is DvrHead.Reply) hear(head)
                    if (SystemClock.elapsedRealtime() - last > NO_IMAGE_MS) {
                        status = DvrStatus.NO_IMAGE
                        // Sin grabar no manda imagen: se le pide que grabe, como hace su app.
                        if (recording == false) port.send(DvrCommand.record(), scratch)
                        port.send(DvrCommand.status(), scratch)
                        last = SystemClock.elapsedRealtime()
                    }
                    Thread.sleep(IDLE_MS)
                }
            } finally {
                note = "${file.path}, directa=${if (port.direct) "sí" else "no"}, pedidos=${if (asks) "sí" else "no"}, cuadros=$frames, repetidos=$repeated, dañados=$damaged, " +
                    "respuestas=" + replies.entries.joinToString { "${it.key}:%04x".format(it.value) }.ifEmpty { "ninguna" } +
                    ", videos=${videos?.size ?: "?"}$playNote"
            }
        }

        /** Su reloj se pierde al apagarse: se le da la hora, si la pantalla ya la sabe. */
        private fun setClock() {
            if (Calendar.getInstance().get(Calendar.YEAR) >= OLDEST_YEAR) port.send(now(DvrCommand::clock), scratch)
        }

        private fun now(command: (Int, Int, Int, Int, Int, Int) -> DvrCommand): DvrCommand {
            val c = Calendar.getInstance()
            return command(
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND),
            )
        }

        /** Enseña [video] hasta que se acabe o se pida otra cosa, y deja a la cámara grabando como estaba. */
        private fun play(video: DvrVideo, save: Boolean) {
            playing = video
            second = 0
            frame = null
            var seen = 0
            var heard = 0L
            var lastSound = ByteArray(0)
            var failure: String? = null
            // Lo contado antes del último salto.
            var from = 0
            try {
                // Recién cerrado uno, la cámara puede no oír que se abra otro.
                port.send(DvrCommand.stopPlaying(), scratch)
                settle()
                if (save) saver = DvrSaver(context, video)
                saving = save
                port.send(DvrCommand.play(video.id), scratch)
                var last = SystemClock.elapsedRealtime()
                while (watched() && request == null) {
                    while (true) {
                        val command = pending.poll() ?: break
                        port.send(command, scratch)
                        if (command.code != DvrCommand.SEEK) continue
                        from = command.arg
                        seen = 0
                        heard = 0
                        sound?.close()
                    }
                    val head = port.next(data)
                    if (head is DvrHead.Frame && show(head)) {
                        seen++
                        frame?.let { saver?.image(it.image) }
                        last = SystemClock.elapsedRealtime()
                    } else if (head is DvrHead.Reply && head.code == DvrCommand.SOUND) {
                        val pcm = DvrProtocol.payload(data, head)
                        if (repeatedSound(pcm, lastSound)) continue
                        lastSound = pcm
                        heard += pcm.size
                        (sound ?: DvrSound(context).also { sound = it }).play(pcm)
                        saver?.sound(pcm)
                        last = SystemClock.elapsedRealtime()
                    } else {
                        val started = seen > 0 || heard > 0 || from > 0
                        if (SystemClock.elapsedRealtime() - last > if (started) PLAY_END_MS else PLAY_START_MS) {
                            if (!started) failure = "no empezó"
                            break
                        }
                        Thread.sleep(IDLE_MS)
                    }
                    if (pending.isEmpty()) second = from + if (heard > 0) (heard / DVR_SOUND_BYTES_PER_SECOND).toInt() else seen / PLAY_FPS
                }
            } catch (e: Exception) {
                failure = "${e.javaClass.simpleName}: ${e.message}"
                if (e is IOException && !file.exists()) throw e
            } finally {
                sound?.close()
                sound = null
                val saved = saver?.finish()
                saver = null
                outcome = when {
                    saved == true -> DvrOutcome.SAVED
                    save -> DvrOutcome.NOT_SAVED
                    failure != null -> DvrOutcome.NOT_PLAYED
                    else -> null
                }
                playNote = ", video ${video.id}: ${failure ?: "$second s"}" + if (save) ", guardado=${if (saved == true) "sí" else "no"}" else ""
                saving = false
                playing = null
                frame = null
                status = DvrStatus.SEARCHING
                runCatching {
                    port.send(DvrCommand.stopPlaying(), scratch)
                    settle()
                    port.send(DvrCommand.record(), scratch)
                    port.send(DvrCommand.status(), scratch)
                }
            }
        }

        /** Lee y tira lo que quedaba en camino, hasta que la cámara calle un momento. */
        private fun settle() {
            val limit = SystemClock.elapsedRealtime() + SETTLE_MAX_MS
            var quiet = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() < limit && SystemClock.elapsedRealtime() - quiet < SETTLE_MS) {
                if (port.next(data) != null) quiet = SystemClock.elapsedRealtime()
                Thread.sleep(IDLE_MS)
            }
        }

        private fun hear(reply: DvrHead.Reply) {
            replies[reply.code] = reply.arg
            when (reply.code) {
                DvrCommand.STATUS -> recording = reply.arg and DvrCommand.RECORDING_BIT != 0
                DvrCommand.VIDEOS -> videos = DvrProtocol.videos(DvrProtocol.payload(data, reply))
            }
        }

        /** Dibuja el cuadro; false si es el mismo de antes o llegó dañado. */
        private fun show(head: DvrHead.Frame): Boolean {
            crc.reset()
            crc.update(data, DvrProtocol.FRAME_HEADER, head.length)
            if (crc.value == lastCrc) {
                repeated++
                return false
            }
            lastCrc = crc.value
            val options = BitmapFactory.Options().apply {
                inMutable = true
                inSampleSize = 1
                inBitmap = images[turn]
            }
            val image = runCatching { BitmapFactory.decodeByteArray(data, DvrProtocol.FRAME_HEADER, head.length, options) }.getOrNull()
            if (image == null) {
                images[turn] = null
                damaged++
                return false
            }
            images[turn] = image
            turn = (turn + 1) % images.size
            frames++
            frame = DvrFrame(image)
            return true
        }
    }
}
