package com.irvingguerra.litedash

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** La DVR USB 1b3f:8301 (reporte 90C598), con una cámara imitada. */
class DvrProtocolTest {
    /** Entiende las lecturas de órdenes y contesta lo que tenga en [answer]. */
    private class FakeCamera(var answer: ByteArray = ByteArray(0)) : DvrPort {
        val commands = mutableListOf<List<Int>>()
        private var open: MutableList<Int>? = null

        override fun read(offset: Int, size: Int, into: ByteArray, at: Int) {
            assertEquals(0, offset % 512)
            assertEquals(0, size % 512)
            assertTrue(offset + size <= DvrProtocol.FILE_SIZE)
            if (offset == DvrProtocol.COMMAND_OFFSET) {
                when (val n = size / 512) {
                    17 -> open = mutableListOf()
                    18 -> commands += open!!.chunked(2).map { (low, high) -> (low % 16) or ((high % 16) shl 4) }
                    else -> open!! += n
                }
                return
            }
            for (i in 0 until size) into[at + i] = answer.getOrElse(offset + i) { 0 }
        }
    }

    private val data = ByteArray(DvrProtocol.FILE_SIZE)

    private fun le(value: Long, bytes: Int) = ByteArray(bytes) { (value shr (8 * it)).toByte() }

    private fun frame(jpeg: ByteArray) = le(jpeg.size.toLong(), 4) + ByteArray(12) + jpeg

    @Test
    fun commandsTravelAsReadSizes() {
        val camera = FakeCamera()
        camera.send(DvrCommand.clipMinutes(5), data)
        camera.send(DvrCommand.clock(2027, 1, 1, 16, 56, 0), data)
        camera.send(DvrCommand.protect(0x0123, on = true), data)
        assertEquals(listOf(listOf(12, 0, 5, 0), listOf(19, 0, 0, 0, 27, 1, 1, 16, 56, 0), listOf(21, 0, 0x23, 1)), camera.commands)
    }

    @Test
    fun readsAFrameLongerThanOneSector() {
        val jpeg = ByteArray(113_682) { it.toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
        val head = FakeCamera(frame(jpeg)).next(data) as DvrHead.Frame
        assertEquals(jpeg.size, head.length)
        assertArrayEquals(jpeg, data.copyOfRange(DvrProtocol.FRAME_HEADER, DvrProtocol.FRAME_HEADER + head.length))
    }

    @Test
    fun ignoresWhatIsNotAFrame() {
        assertNull(FakeCamera().next(data))
        assertNull(FakeCamera(frame(ByteArray(100))).next(data))
        assertNull(FakeCamera(le(0xFFFFFFFFL, 4)).next(data))
    }

    @Test
    fun readsTheVideoListAndItsProtection() {
        fun entry(id: Int, second: Int, locked: Boolean): ByteArray {
            val t = (27L shl 26) or (1L shl 22) or (2L shl 17) or (13L shl 12) or (45L shl 6) or second.toLong() or (if (locked) 1L else 0L)
            return le(id.toLong(), 2) + le(t, 4)
        }
        val list = entry(8, 30, false) + entry(7, 58, true) + ByteArray(6) { -1 }
        val reply = byteArrayOf(0x55, 0xAA.toByte()) + le(DvrCommand.VIDEOS.toLong(), 2) + le(0, 2) + le(list.size.toLong(), 2) + ByteArray(2) + list
        val head = FakeCamera(reply).next(data) as DvrHead.Reply
        assertEquals(DvrCommand.VIDEOS, head.code)
        assertEquals(
            listOf(DvrVideo(8, false, 2027, 1, 2, 13, 45, 30), DvrVideo(7, true, 2027, 1, 2, 13, 45, 58)),
            DvrProtocol.videos(DvrProtocol.payload(data, head)),
        )
    }

    @Test
    fun knowsTheCameraFileByName() {
        assertTrue(listOf("elene", "elen1", "ELEN2").all(DvrProtocol::isCameraFile))
        assertFalse(listOf("elen", "element", "zlog", "UCARDVR.APK").any(DvrProtocol::isCameraFile))
    }

    @Test
    fun asksForFramesAndPlaysVideos() {
        val camera = FakeCamera()
        camera.send(DvrCommand.frame(2027, 1, 1, 16, 56, 7), data)
        camera.send(DvrCommand.play(300), data)
        camera.send(DvrCommand.seek(75), data)
        camera.send(DvrCommand.stopPlaying(), data)
        assertEquals(listOf(58, 0, 0, 0) + "27-01-01 16:56:07.10".map { it.code }, camera.commands[0])
        assertEquals(listOf(listOf(6, 0, 44, 1), listOf(48, 0, 75, 0), listOf(8, 0, 0, 0)), camera.commands.drop(1))
    }

    @Test
    fun savedVideoKeepsItsColors() {
        fun yuv(p: Long) = listOf(luma(p.toInt()), blueDifference(p.toInt()), redDifference(p.toInt())).map { it.toInt() and 0xFF }
        assertEquals(listOf(235, 128, 128), yuv(0xFFFFFFFF))
        assertEquals(listOf(16, 128, 128), yuv(0xFF000000))
        assertEquals(listOf(82, 90, 240), yuv(0xFFFF0000))
    }

    @Test
    fun theSameSoundReadTwicePlaysOnce() {
        val sound = byteArrayOf(1, 2, 3)
        assertEquals(true, repeatedSound(sound.copyOf(), sound))
        assertEquals(false, repeatedSound(byteArrayOf(1, 2, 4), sound))
        assertEquals(false, repeatedSound(ByteArray(3), ByteArray(3)))
    }
}
