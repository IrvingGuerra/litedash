package com.irvingguerra.litedash.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fallas 3 y 4 de la auditoría del 2026-12-31: la radio MP3/HLS que se corta y el plazo de 25 s. */
class StationCutTest {
    @Test
    fun aStationThatNeverSoundedIsNotRetried() {
        val clock = SoundClock()
        // El relleno de antes de empezar es la carga de siempre: no abre otro plazo.
        assertFalse(clock.stalled(1_000))
        assertFalse(clock.resumed(2_000))
        assertNull(clock.ms(25_000))
        assertNull(retryAfterCut(retry = 0, soundedMs = clock.ms(25_000)))
    }

    @Test
    fun silenceDoesNotCountAsSound() {
        val clock = SoundClock().apply { started(1_000) }
        assertTrue(clock.stalled(9_000))
        assertEquals(8_000L, clock.ms(34_000))
        // Con 25 s callada no llega a los 30 s que empiezan la cuenta de cero.
        assertNull(retryAfterCut(retry = 2, soundedMs = clock.ms(34_000)))
    }

    @Test
    fun soundAfterAShortStallKeepsAdding() {
        val clock = SoundClock().apply { started(0) }
        clock.stalled(10_000)
        assertTrue(clock.resumed(15_000))
        // Un aviso repetido no suma dos veces.
        clock.resumed(16_000)
        assertEquals(30_000L, clock.ms(35_000))
        assertEquals(1, retryAfterCut(retry = 2, soundedMs = clock.ms(35_000)))
    }
}
