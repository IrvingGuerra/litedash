package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicWavesTest {
    @Test
    fun levelsStayInsideTheCard() {
        for (n in listOf(10, 24, 56)) for (i in 0..n + 10) for (ms in 0..20_000 step 37) {
            val v = waveLevel(i, n, ms / 1000f)
            assertTrue("$i/$n @$ms = $v", v in 0.06f..1f)
        }
    }

    @Test
    fun levelsMoveWithTime() {
        assertTrue(List(24) { waveLevel(it, 24, 1.0f) } != List(24) { waveLevel(it, 24, 1.3f) })
    }

    @Test
    fun noWavesUnlessChosen() {
        assertNull(WaveStyle.of(null))
        assertNull(WaveStyle.of(""))
        assertNull(WaveStyle.of("other"))
        assertEquals(WaveStyle.entries, WaveStyle.entries.map { WaveStyle.of(it.stored) })
    }
}
