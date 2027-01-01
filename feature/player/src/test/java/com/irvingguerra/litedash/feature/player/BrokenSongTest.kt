package com.irvingguerra.litedash.feature.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Falla 5 de la auditoría del 2026-12-31: una canción dañada detenía la lista. */
class BrokenSongTest {
    @Test
    fun aBrokenSongIsSkipped() {
        assertTrue(skipsBroken(broken = 1, songs = 300))
        assertTrue(skipsBroken(broken = 4, songs = 300))
    }

    @Test
    fun aFailingDriveStopsInsteadOfWalkingTheList() {
        assertFalse(skipsBroken(broken = 5, songs = 300))
    }

    @Test
    fun aShortListIsNotRepeated() {
        assertFalse(skipsBroken(broken = 1, songs = 1))
        assertTrue(skipsBroken(broken = 1, songs = 2))
        assertFalse(skipsBroken(broken = 2, songs = 2))
    }
}
