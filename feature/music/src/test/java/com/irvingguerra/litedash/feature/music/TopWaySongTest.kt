package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** La canción que cuenta `com.tw.bt` cuando se le pide (#154, reporte 1D3B89). */
class TopWaySongTest {
    private val song = TopWaySong()

    private fun notice(title: String?, progress: Any?, artist: String? = "Band") =
        mapOf("musicTitle" to title, "musicArtist" to artist, "musicProgress" to progress, "musicDuration" to 200_000)

    private fun meta(title: String, playing: Boolean, artist: String? = "Band") =
        BroadcastMeta(title, artist, playing, pkg = "com.tw.bt", bluetooth = true)

    @Test fun report1D3B89_songShowsOnceItMoves() {
        assertNull(song.read(notice("One", 1_000), 0))
        assertEquals(meta("One", true), song.read(notice("One", 2_000), 1_000))
        // Cada segundo llega otro igual: no se cuenta otra vez, salvo una vez por minuto.
        assertNull(song.read(notice("One", 3_000), 2_000))
        assertEquals(meta("One", true), song.read(notice("One", 62_000), 61_000))
    }

    /** Repite la última canción aunque el celular ya no esté: sin avanzar, no suena. */
    @Test fun oldSongThatDoesNotMoveIsNotShown() {
        for (s in 0L..10L) assertNull(song.read(notice("Old", 5_000), s * 1_000))
        assertFalse(song.moving)
        assertNull(song.stopped())
    }

    @Test fun stillMeansPausedAndMovingAgainPlays() {
        song.read(notice("One", 1_000), 0)
        song.read(notice("One", 2_000), 1_000)
        assertEquals(meta("One", false), song.stopped())
        assertNull(song.read(notice("One", 2_000), 5_000))
        assertEquals(meta("One", true), song.read(notice("One", 3_000), 6_000))
    }

    /** En pausa los avisos siguen llegando iguales: ninguno cuenta como avance (si no, la pausa nunca se notaba). */
    @Test fun repeatedNoticesWhilePausedDoNotAdvance() {
        song.read(notice("One", 1_000), 0)
        song.read(notice("One", 2_000), 1_000)
        assertTrue(song.advanced)
        for (s in 2L..4L) {
            song.read(notice("One", 2_000), s * 1_000)
            assertFalse(song.advanced)
        }
    }

    @Test fun nextSongIsToldAtOnce() {
        song.read(notice("One", 1_000), 0)
        song.read(notice("One", 2_000), 1_000)
        assertEquals(meta("Two", true, null), song.read(notice("Two", 0, artist = "Unavailable"), 2_000))
        assertTrue(song.moving)
    }

    /** Sin título (o con el de relleno) el celular se desconectó. */
    @Test fun noTitleStopsIt() {
        song.read(notice("One", 1_000), 0)
        song.read(notice("One", 2_000), 1_000)
        assertFalse(song.none)
        assertNull(song.read(notice("Desconocido", 0), 2_000))
        assertTrue(song.none)
        assertNull(song.read(notice(null, 0), 3_000))
        assertNull(song.read(notice("One", 1_000), 4_000))
    }

    @Test fun withoutProgressNothingIsClaimed() {
        assertNull(song.read(notice("One", null), 0))
        assertNull(song.read(notice("One", "2000"), 1_000))
        assertFalse(song.moving)
    }

    /** El aviso crudo se lee (para el registro del reporte), pero no dice si suena: eso lo decide [TopWaySong]. */
    @Test fun rawNoticeIsReadByItsProfile() {
        val read = BroadcastMeta.parse(TopWayBluetooth.SONG, notice("One", 1_000))
        assertEquals(BroadcastMeta("One", "Band", playing = null, pkg = "com.tw.bt", bluetooth = true), read)
        assertNull(BroadcastMeta.parse(TopWayBluetooth.SONG, notice("Unavailable", 0, "Unavailable")))
    }
}
