package com.irvingguerra.litedash

import java.util.Locale

/**
 * Cómo se habla con las DVR USB que se ven como una memoria (1b3f:8301 y parecidas). En su raíz hay un archivo que la
 * cámara rellena en cada lectura: un cuadro JPEG o una respuesta. Las órdenes también son lecturas: su tamaño lleva el
 * mensaje. Nunca se escribe en la cámara.
 */
internal object DvrProtocol {
    const val SECTOR = 512

    /** Lo que mide el archivo de la cámara. */
    const val FILE_SIZE = 307_200

    /** Desde aquí se leen las órdenes dentro del archivo. */
    const val COMMAND_OFFSET = 0x3E800

    /** El JPEG empieza después de este encabezado. */
    const val FRAME_HEADER = 16

    private const val REPLY_HEADER = 10
    private const val START_SECTORS = 17
    private const val END_SECTORS = 18
    private const val PAYLOAD_MAX = 32

    private val NAME = Regex("elen[e0-9]", RegexOption.IGNORE_CASE)

    fun isCameraFile(name: String): Boolean = NAME.matches(name)

    /** Los tamaños (en sectores) de las lecturas que mandan [command]: inicio, dos por byte y fin. */
    fun reads(command: DvrCommand): List<Int> = buildList {
        add(START_SECTORS)
        val bytes = byteArrayOf(
            command.code.toByte(), (command.code shr 8).toByte(), command.arg.toByte(), (command.arg shr 8).toByte(),
        ) + command.payload.copyOf(minOf(command.payload.size, PAYLOAD_MAX))
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            // Una lectura de cero no existe: el cero va como 16.
            add((v and 0xF).takeIf { it != 0 } ?: 16)
            add((v shr 4).takeIf { it != 0 } ?: 16)
        }
        add(END_SECTORS)
    }

    /** Qué trae el primer sector; null = todavía nada. */
    fun head(sector: ByteArray): DvrHead? {
        if (sector.u8(0) == 0x55 && sector.u8(1) == 0xAA) {
            val length = sector.u16(6)
            return if (length > FILE_SIZE - REPLY_HEADER) null else DvrHead.Reply(sector.u16(2), sector.u16(4), length)
        }
        val length = sector.u32(0)
        if (length <= 0 || length > FILE_SIZE - FRAME_HEADER) return null
        if (sector.u8(FRAME_HEADER) != 0xFF || sector.u8(FRAME_HEADER + 1) != 0xD8) return null
        return DvrHead.Frame(length.toInt())
    }

    /** Cuánto hay que leer en total para tener completo lo que anuncia [head], en sectores enteros. */
    fun total(head: DvrHead): Int {
        val bytes = when (head) {
            is DvrHead.Frame -> FRAME_HEADER + head.length
            is DvrHead.Reply -> REPLY_HEADER + head.length
        }
        return (bytes + SECTOR - 1) / SECTOR * SECTOR
    }

    fun payload(data: ByteArray, head: DvrHead.Reply): ByteArray = data.copyOfRange(REPLY_HEADER, REPLY_HEADER + head.length)

    /** La lista de videos de la tarjeta de la cámara (respuesta a [DvrCommand.videos]). */
    fun videos(payload: ByteArray): List<DvrVideo> = buildList {
        var at = 0
        while (at + 6 <= payload.size) {
            val id = payload.u16(at)
            if (id == 0xFFFF) break
            val t = payload.u32(at + 2)
            // El bit más bajo no es de los segundos: dice si está protegido.
            add(
                DvrVideo(
                    id, protected = t and 1L != 0L, year = 2000 + (t shr 26).toInt(), month = (t shr 22).toInt() and 0xF,
                    day = (t shr 17).toInt() and 0x1F, hour = (t shr 12).toInt() and 0x1F,
                    minute = (t shr 6).toInt() and 0x3F, second = t.toInt() and 0x3E,
                ),
            )
            at += 6
        }
    }

    private fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF
    private fun ByteArray.u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
    private fun ByteArray.u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
}

internal sealed interface DvrHead {
    data class Frame(val length: Int) : DvrHead
    data class Reply(val code: Int, val arg: Int, val length: Int) : DvrHead
}

/** Un video guardado en la tarjeta de la cámara. */
internal data class DvrVideo(
    val id: Int, val protected: Boolean, val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int, val second: Int,
)

/**
 * Las órdenes que se usan. A propósito no están parar la grabación (puede dejar a la cámara sin imagen hasta
 * desconectarla) ni borrar videos.
 */
internal class DvrCommand private constructor(val code: Int, val arg: Int = 0, val payload: ByteArray = ByteArray(0)) {
    companion object {
        const val STATUS = 9
        const val VIDEOS = 5

        /** Aviso con un pedazo de sonido; solo llega al ver un video. */
        const val SOUND = 0x21
        const val SEEK = 48

        /** Bit de la respuesta de [status] que dice que está grabando. */
        const val RECORDING_BIT = 0x02

        fun status() = DvrCommand(STATUS)
        fun record() = DvrCommand(1)
        fun clipMinutes(minutes: Int) = DvrCommand(12, minutes)
        fun clock(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int) = DvrCommand(
            19, payload = byteArrayOf((year - 2000).toByte(), month.toByte(), day.toByte(), hour.toByte(), minute.toByte(), second.toByte()),
        )
        fun videos() = DvrCommand(VIDEOS)

        /** Pide un cuadro en vivo: algunas cámaras no los mandan solas. Lleva la hora que se escribe encima. */
        fun frame(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int) = DvrCommand(
            58, payload = String.format(Locale.US, "%02d-%02d-%02d %02d:%02d:%02d.10", year % 100, month, day, hour, minute, second).toByteArray(Charsets.US_ASCII),
        )
        fun play(id: Int) = DvrCommand(6, id)

        /** Cierra el video que se está viendo; la grabación no se toca. */
        fun stopPlaying() = DvrCommand(8)
        fun seek(second: Int) = DvrCommand(SEEK, second)
        fun protect(id: Int, on: Boolean) = DvrCommand(if (on) 21 else 22, id)
    }
}

/** De dónde se lee: la cámara de verdad o una imitada en las pruebas. */
internal interface DvrPort {
    /** Lee [size] bytes desde [offset] directo de la cámara a [into] (desde [at]). Falla si la cámara ya no está. */
    fun read(offset: Int, size: Int, into: ByteArray, at: Int)
}

internal fun DvrPort.send(command: DvrCommand, scratch: ByteArray) {
    for (sectors in DvrProtocol.reads(command)) read(DvrProtocol.COMMAND_OFFSET, sectors * DvrProtocol.SECTOR, scratch, 0)
}

/** Lee lo siguiente que tenga la cámara en [data]; null = nada todavía. */
internal fun DvrPort.next(data: ByteArray): DvrHead? {
    read(0, DvrProtocol.SECTOR, data, 0)
    val head = DvrProtocol.head(data) ?: return null
    val rest = DvrProtocol.total(head) - DvrProtocol.SECTOR
    if (rest > 0) read(DvrProtocol.SECTOR, rest, data, DvrProtocol.SECTOR)
    return head
}
