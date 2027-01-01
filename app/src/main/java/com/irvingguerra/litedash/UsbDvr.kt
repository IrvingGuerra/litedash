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

    fun watch(context: Context) {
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
                runCatching { DvrFile(context, file).use { Session(file, it).run() } }
                    .onFailure { note = "${file.path}, ${it.javaClass.simpleName}: ${it.message}; $note" }
            }
            frame = null
            recording = null
            videos = null
            synchronized(lock) {
                if (watchers > 0) lock.wait(SEARCH_MS)
                if (watchers == 0) {
                    pending.clear()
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

    private class Session(private val file: File, private val port: DvrFile) {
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

        fun run() {
            status = DvrStatus.SEARCHING
            port.send(DvrCommand.status(), scratch)
            setClock()
            send(DvrCommand.videos())
            var last = SystemClock.elapsedRealtime()
            try {
                while (watched()) {
                    while (true) port.send(pending.poll() ?: break, scratch)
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
                note = "${file.path}, directa=${if (port.direct) "sí" else "no"}, cuadros=$frames, repetidos=$repeated, dañados=$damaged, " +
                    "respuestas=" + replies.entries.joinToString { "${it.key}:%04x".format(it.value) }.ifEmpty { "ninguna" } +
                    ", videos=${videos?.size ?: "?"}"
            }
        }

        /** Su reloj se pierde al apagarse: se le da la hora, si la pantalla ya la sabe. */
        private fun setClock() {
            val c = Calendar.getInstance()
            val year = c.get(Calendar.YEAR)
            if (year < OLDEST_YEAR) return
            port.send(
                DvrCommand.clock(year, c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND)),
                scratch,
            )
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
