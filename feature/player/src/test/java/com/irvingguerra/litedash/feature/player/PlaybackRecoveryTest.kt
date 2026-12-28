package com.irvingguerra.litedash.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Lo que el reproductor retoma solo: la radio que se corta y lo que una llamada interrumpe. */
class PlaybackRecoveryTest {
    @Test
    fun aCutRadioIsRetriedTwice() {
        assertEquals(1, retryAfterCut(retry = 0, soundedMs = 5_000))
        assertEquals(2, retryAfterCut(retry = 1, soundedMs = null))
        assertNull(retryAfterCut(retry = 2, soundedMs = null))
    }

    @Test
    fun aStationThatNeverSoundedIsNotRetried() = assertNull(retryAfterCut(retry = 0, soundedMs = null))

    /** Tres túneles en un viaje: cada corte tras sonar bien empieza la cuenta de cero. */
    @Test
    fun soundingWellStartsTheCountAgain() {
        assertEquals(1, retryAfterCut(retry = 2, soundedMs = 30_000))
        assertEquals(1, retryAfterCut(retry = 1, soundedMs = 3_600_000))
    }

    /** Una que suena un momento y se corta no se reintenta sin fin. */
    @Test
    fun aStationThatKeepsDroppingGivesUp() = assertNull(retryAfterCut(retry = 2, soundedMs = 1_000))

    @Test
    fun aCallResumesWhatWasSoundingOrLoading() {
        val idle = PlayerState.IDLE
        assertEquals(true, resumesAfterFocus(idle.copy(playing = true)))
        assertEquals(true, resumesAfterFocus(idle.copy(buffering = true)))
        assertEquals(false, resumesAfterFocus(idle))
    }
}
