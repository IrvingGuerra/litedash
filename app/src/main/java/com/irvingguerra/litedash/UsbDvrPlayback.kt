package com.irvingguerra.litedash

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.os.Environment
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale

/** El sonido de los videos de la DVR: 32 kHz, un canal, 16 bits. */
internal const val DVR_SOUND_RATE = 32_000
internal const val DVR_SOUND_BYTES_PER_SECOND = DVR_SOUND_RATE * 2

/** El mismo pedazo leído otra vez; dos silencios seguidos son iguales y sí cuentan. */
internal fun repeatedSound(pcm: ByteArray, last: ByteArray): Boolean = pcm.contentEquals(last) && pcm.any { it != 0.toByte() }

/** Lo que suena al ver un video de la cámara; la música se pausa mientras tanto. */
internal class DvrSound(context: Context) {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioManager.OnAudioFocusChangeListener { }
    private var track: AudioTrack? = null

    fun play(pcm: ByteArray) {
        val playing = track ?: open().also { track = it }
        // Sin esperar: leer la cámara a tiempo importa más que un pedacito de sonido.
        playing.write(ByteBuffer.wrap(pcm), pcm.size, AudioTrack.WRITE_NON_BLOCKING)
    }

    private fun open(): AudioTrack {
        // La forma nueva de pedir el sonido es de Android 8; esta sirve en todos.
        @Suppress("DEPRECATION")
        manager.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        return AudioTrack(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build(),
            AudioFormat.Builder().setSampleRate(DVR_SOUND_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            DVR_SOUND_BYTES_PER_SECOND, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE,
        ).also { it.play() }
    }

    fun close() {
        track?.let {
            runCatching { it.release() }
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(focus)
        }
        track = null
    }
}

/**
 * Guarda como MP4 lo que va llegando de un video de la cámara: no hay otra forma de sacarlo de su tarjeta. Queda en
 * Movies/LiteDash de esta pantalla.
 */
internal class DvrSaver(private val context: Context, video: DvrVideo) {
    val file: File = target(video)
    private val muxer: MediaMuxer
    private val picture = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val sound = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val pixels = IntArray(WIDTH * HEIGHT)
    private val info = MediaCodec.BufferInfo()

    private class Sample(val sound: Boolean, val data: ByteBuffer, val timeUs: Long, val flags: Int)

    /** Lo que sale antes de saber si el video trae sonido: el MP4 pide declarar todo al empezar. */
    private val waiting = ArrayList<Sample>()
    private var pictureTrack = -1
    private var soundTrack = -1
    private var started = false
    private var firstUs = 0L
    private var soundStartUs = 0L
    private var soundBytes = 0L
    private var images = 0

    init {
        file.parentFile?.mkdirs()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 5_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 25)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        try {
            picture.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            picture.start()
            sound.configure(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, DVR_SOUND_RATE, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            sound.start()
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Exception) {
            picture.release()
            sound.release()
            throw e
        }
    }

    fun image(bitmap: Bitmap) {
        // En memoria y no dibujando en su superficie: hay codificadores que no la aceptan.
        val index = picture.dequeueInputBuffer(CODEC_WAIT_US)
        if (index >= 0) {
            val sized = if (bitmap.width == WIDTH && bitmap.height == HEIGHT) bitmap else Bitmap.createScaledBitmap(bitmap, WIDTH, HEIGHT, true)
            sized.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
            picture.getInputImage(index)?.let { fillYuv(it, pixels) }
            picture.queueInputBuffer(index, 0, WIDTH * HEIGHT * 3 / 2, System.nanoTime() / 1000, 0)
            images++
        }
        drain(picture, false)
    }

    fun sound(pcm: ByteArray) {
        if (soundStartUs == 0L) soundStartUs = System.nanoTime() / 1000
        var at = 0
        while (at < pcm.size) {
            val index = sound.dequeueInputBuffer(CODEC_WAIT_US)
            if (index < 0) break
            val buffer = sound.getInputBuffer(index) ?: break
            val part = minOf(pcm.size - at, buffer.remaining())
            buffer.put(pcm, at, part)
            sound.queueInputBuffer(index, 0, part, soundStartUs + soundBytes * 1_000_000 / DVR_SOUND_BYTES_PER_SECOND, 0)
            soundBytes += part
            at += part
            drain(sound, true)
        }
    }

    private fun drain(codec: MediaCodec, isSound: Boolean, last: Boolean = false) {
        val until = System.nanoTime() + LAST_WAIT_NS
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (last) CODEC_WAIT_US else 0)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (last && System.nanoTime() < until) continue
                return
            }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val track = muxer.addTrack(codec.outputFormat)
                if (isSound) soundTrack = track else pictureTrack = track
            }
            if (index < 0) continue
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0 && !config) put(isSound, buffer)
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    private fun put(isSound: Boolean, buffer: ByteBuffer) {
        if (firstUs == 0L) firstUs = info.presentationTimeUs
        if (!started) {
            buffer.position(info.offset).limit(info.offset + info.size)
            val copy = ByteBuffer.allocate(info.size).put(buffer)
            copy.flip()
            waiting += Sample(isSound, copy, info.presentationTimeUs, info.flags)
            if (pictureTrack >= 0 && (soundTrack >= 0 || info.presentationTimeUs - firstUs > SOUND_WAIT_US)) start()
            return
        }
        write(Sample(isSound, buffer, info.presentationTimeUs, info.flags), info.offset, info.size)
    }

    private fun start() {
        muxer.start()
        started = true
        for (s in waiting) write(s, 0, s.data.remaining())
        waiting.clear()
    }

    private fun write(s: Sample, offset: Int, size: Int) {
        // Sonido que empezó después de declarar el archivo: ya no cabe.
        val track = if (s.sound) soundTrack.takeIf { soundDeclared() } ?: return else pictureTrack
        val out = MediaCodec.BufferInfo()
        out.set(offset, size, (s.timeUs - firstUs).coerceAtLeast(0), s.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME)
        muxer.writeSampleData(track, s.data, out)
    }

    private fun soundDeclared() = soundTrack >= 0

    private fun end(codec: MediaCodec, isSound: Boolean, timeUs: Long) {
        val index = codec.dequeueInputBuffer(LAST_WAIT_NS / 1000)
        if (index < 0) return
        codec.queueInputBuffer(index, 0, 0, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(codec, isSound, last = true)
    }

    /** Cierra el archivo; false si no quedó nada que ver. */
    fun finish(): Boolean {
        val done = runCatching {
            if (images == 0) throw IOException("sin imagen")
            end(picture, false, System.nanoTime() / 1000)
            if (soundBytes > 0) end(sound, true, soundStartUs + soundBytes * 1_000_000 / DVR_SOUND_BYTES_PER_SECOND)
            if (!started) start()
            muxer.stop()
        }.isSuccess
        runCatching { picture.release() }
        runCatching { sound.release() }
        runCatching { muxer.release() }
        if (done) MediaScannerConnection.scanFile(context, arrayOf(file.path), null, null) else file.delete()
        return done
    }

    companion object {
        private const val WIDTH = 1280
        private const val HEIGHT = 720
        private const val CODEC_WAIT_US = 10_000L
        private const val LAST_WAIT_NS = 2_000_000_000L
        private const val SOUND_WAIT_US = 1_500_000L

        /** Un nombre libre: nunca encima de otro guardado antes. */
        private fun target(v: DvrVideo): File {
            // Con permiso de escribir archivos; la cámara solo se lee así hasta Android 10.
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "LiteDash")
            val name = String.format(Locale.US, "DVR_%04d-%02d-%02d_%02d-%02d-%02d", v.year, v.month, v.day, v.hour, v.minute, v.second)
            return generateSequence(0) { it + 1 }.map { File(folder, if (it == 0) "$name.mp4" else "${name}_$it.mp4") }.first { !it.exists() }
        }
    }
}

/** Pasa [pixels] (ARGB) a los planos de color que pide el codificador, respetando cómo los acomoda cada chip. */
private fun fillYuv(image: Image, pixels: IntArray) {
    val (y, u, v) = image.planes
    val width = image.width
    val row = ByteArray(width)
    for (line in 0 until image.height) {
        val from = line * width
        for (x in 0 until width) row[x] = luma(pixels[from + x])
        if (y.pixelStride == 1) {
            y.buffer.position(line * y.rowStride)
            y.buffer.put(row)
        } else {
            for (x in 0 until width) y.buffer.put(line * y.rowStride + x * y.pixelStride, row[x])
        }
        if (line % 2 != 0) continue
        for (x in 0 until width / 2) {
            val p = pixels[from + x * 2]
            u.buffer.put(line / 2 * u.rowStride + x * u.pixelStride, blueDifference(p))
            v.buffer.put(line / 2 * v.rowStride + x * v.pixelStride, redDifference(p))
        }
    }
}

private fun red(p: Int) = p shr 16 and 0xFF
private fun green(p: Int) = p shr 8 and 0xFF
private fun blue(p: Int) = p and 0xFF

/** BT.601, el color de video de siempre: brillo de 16 a 235 y color alrededor de 128. */
internal fun luma(p: Int): Byte = ((66 * red(p) + 129 * green(p) + 25 * blue(p) + 128 shr 8) + 16).toByte()
internal fun blueDifference(p: Int): Byte = ((-38 * red(p) - 74 * green(p) + 112 * blue(p) + 128 shr 8) + 128).toByte()
internal fun redDifference(p: Int): Byte = ((112 * red(p) - 94 * green(p) - 18 * blue(p) + 128 shr 8) + 128).toByte()
