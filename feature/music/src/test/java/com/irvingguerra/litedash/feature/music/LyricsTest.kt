package com.irvingguerra.litedash.feature.music

import java.nio.charset.Charset
import java.util.Locale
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
    fun audit01A2_theLineBeingSungAlwaysHasRoom() {
        // Todos miden 40 y van a 10: cinco renglones son 240, tres son 140.
        fun around(room: Int, at: Int = 5) = lyricsAround(count = 20, at = at, room = room, gap = 10) { 40 }
        assertEquals(2, around(1000))
        assertEquals(2, around(240))
        assertEquals(1, around(239))
        assertEquals(1, around(140))
        assertEquals(0, around(139))
        assertEquals(0, around(10))
        // En las orillas de la letra hay menos renglones: caben con menos lugar.
        assertEquals(2, around(140, at = 0))
        assertEquals(2, around(140, at = -1))
        assertEquals(2, around(140, at = 19))
    }

    @Test
    fun audit01A2_longLinesAroundLeaveRoomForTheOneBeingSung() {
        // Carátula de 140 dp de pie: 116 de alto y los de alrededor partidos en dos renglones.
        val heights = listOf(48, 48, 64, 48, 48)
        assertEquals(0, lyricsAround(count = 5, at = 2, room = 116, gap = 10) { heights[it] })
        assertEquals(1, lyricsAround(count = 5, at = 2, room = 180, gap = 10) { heights[it] })
        assertEquals(2, lyricsAround(count = 5, at = 2, room = 296, gap = 10) { heights[it] })
    }

    private val spanish = Locale.forLanguageTag("es-MX")

    @Test
    fun oldFilesInOtherEncodings() {
        assertEquals("[00:01]Canción", lrcText("\uFEFF[00:01]Canción".toByteArray(Charsets.UTF_8), spanish))
        assertEquals("[00:01]Canción", lrcText("[00:01]Canción".toByteArray(Charsets.ISO_8859_1), spanish))
        assertEquals("[00:01]Canción", lrcText("[00:01]Canción".toByteArray(Charsets.UTF_16), spanish))
    }

    @Test
    fun audit01B5_oldFilesUseTheEncodingOfTheAppLanguage() {
        for ((tag, charset, words) in listOf(
            Triple("zh-CN", "GBK", "月亮代表我的心"),
            Triple("zh", "GBK", "月亮代表我的心"),
            Triple("zh-TW", "Big5", "愛情轉移"),
            Triple("zh-HK", "Big5", "愛情轉移"),
            Triple("zh-Hant", "Big5", "愛情轉移"),
            Triple("ja-JP", "Shift_JIS", "さくらの歌"),
            Triple("ko-KR", "EUC-KR", "사랑 노래"),
            Triple("ru-RU", "windows-1251", "Катюша"),
            Triple("uk-UA", "windows-1251", "Червона рута"),
            Triple("bg-BG", "windows-1251", "Моя страна"),
            Triple("el-GR", "windows-1253", "Τραγούδι"),
            Triple("tr-TR", "windows-1254", "Şarkı"),
            Triple("he-IL", "windows-1255", "שיר"),
            Triple("ar-EG", "windows-1256", "أغنية"),
            Triple("th-TH", "windows-874", "เพลง"),
        )) {
            val text = "[00:01]$words"
            val locale = Locale.forLanguageTag(tag)
            assertEquals(tag, text, lrcText(text.toByteArray(Charset.forName(charset)), locale))
            // Los de hoy, en UTF-8, se leen igual en cualquier idioma.
            assertEquals(tag, text, lrcText(text.toByteArray(Charsets.UTF_8), locale))
        }
    }

    @Test
    fun audit01B5_whatIsNotThatEncodingStaysAsLatin1() {
        // «é» seguida de «]» no es un carácter EUC-KR.
        val latin = "[00:01][Café]"
        assertEquals(latin, lrcText(latin.toByteArray(Charsets.ISO_8859_1), Locale.KOREA))
    }

    @Test
    fun audit01B5_latinLanguagesReadAsBefore() {
        val everyByte = ByteArray(256) { it.toByte() }
        for (tag in listOf("es-MX", "en-US", "pt-BR", "fr-FR", "de-DE", "it-IT", "pl-PL", "vi-VN", "id-ID")) {
            val locale = Locale.forLanguageTag(tag)
            assertNull(tag, oldCharset(locale))
            assertEquals(tag, String(everyByte, Charsets.ISO_8859_1), lrcText(everyByte, locale))
        }
    }
}
