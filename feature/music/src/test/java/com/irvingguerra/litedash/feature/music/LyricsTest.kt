package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsTest {
    @Test
    fun plainLinesWithTheirTimes() {
        val l = parseLrc("[ar:Someone]\n[ti:Song]\n[00:12.50]First\n[00:17]Second\n[01:02.345]Third\n\nloose text")!!
        assertArrayEquals(longArrayOf(12_500, 17_000, 62_345), l.times)
        assertEquals(listOf("First", "Second", "Third"), l.lines)
    }

    @Test
    fun repeatedLinesOffsetAndWordTimes() {
        val l = parseLrc("[offset:500]\n[00:30.00][00:10.00] Chorus \n[00:20:50]<00:20.50>Word <00:21.00>by word\n[00:00.20]")!!
        assertArrayEquals(longArrayOf(0, 9_500, 20_000, 29_500), l.times)
        assertEquals(listOf("", "Chorus", "Word by word", "Chorus"), l.lines)
    }

    @Test
    fun whatIsNotLyrics() {
        assertNull(parseLrc(""))
        assertNull(parseLrc("Just the words\nwithout times"))
        assertNull(parseLrc("[ar:Someone]\n[length:03:20]"))
    }

    @Test
    fun aHugeRowOfTimesIsCutAtTheLimit() {
        val l = parseLrc("[00:01]a\n" + "[0:2] ".repeat(LRC_MAX_BYTES / 6) + "b\n[00:03]c")!!
        assertEquals(2000, l.times.size)
        assertEquals("a", l.lines.first())
        assertEquals(List(1999) { "b" }, l.lines.drop(1))
    }

    @Test
    fun theLineBeingSung() {
        val l = parseLrc("[00:10]a\n[00:20]b\n[00:30]c")!!
        assertEquals(-1, l.indexAt(0))
        assertEquals(0, l.indexAt(10_000))
        assertEquals(1, l.indexAt(29_999))
        assertEquals(2, l.indexAt(600_000))
        assertEquals(0..2, lyricsWindow(3, -1, 2))
        assertEquals(0..2, lyricsWindow(3, 2, 2))
        assertEquals(3..7, lyricsWindow(20, 5, 2))
    }

    @Test
    fun oldFilesInOtherEncodings() {
        assertEquals("[00:01]Canción", lrcText("\uFEFF[00:01]Canción".toByteArray(Charsets.UTF_8)))
        assertEquals("[00:01]Canción", lrcText("[00:01]Canción".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("[00:01]Canción", lrcText("[00:01]Canción".toByteArray(Charsets.UTF_16)))
    }
}
