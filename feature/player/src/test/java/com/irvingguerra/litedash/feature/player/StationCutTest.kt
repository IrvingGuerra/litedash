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
        assertNull(retryAfterCut(null, clock.ms(25_000), now = 25_000))
    }

    @Test
    fun silenceDoesNotCountAsSound() {
        val clock = SoundClock().apply { started(1_000) }
        assertTrue(clock.stalled(9_000))
        assertEquals(8_000L, clock.ms(34_000))
        // Con 25 s callada no llega a los 30 s que empiezan la cuenta de cero.
        assertNull(retryAfterCut(RadioCut(since = 0, tries = 2, brief = 2), clock.ms(34_000), now = 34_000))
    }

    @Test
    fun soundAfterAShortStallKeepsAdding() {
        val clock = SoundClock().apply { started(0) }
        clock.stalled(10_000)
        assertTrue(clock.resumed(15_000))
        // Un aviso repetido no suma dos veces.
        clock.resumed(16_000)
        assertEquals(30_000L, clock.ms(35_000))
        assertEquals(1, retryAfterCut(RadioCut(since = 0, tries = 2, brief = 2), clock.ms(35_000), now = 35_000)?.tries)
    }

    /** Sin señal: se insiste unos cinco minutos, con esperas de hasta 10 s, y luego se avisa. */
    @Test
    fun noSignalKeepsTryingForFiveMinutes() {
        var now = 0L
        var cut = retryAfterCut(null, soundedMs = 60_000, now = now)
        val waits = mutableListOf<Long>()
        while (cut != null) {
            waits += cut.waitMs
            now += cut.waitMs + 1_000 // lo que tarda en fallar sin red
            cut = retryAfterCut(cut, soundedMs = null, now = now)
        }
        assertEquals(listOf(2_000L, 2_000L, 5_000L, 10_000L, 10_000L), waits.take(5))
        assertTrue("$now", now in 300_000..315_000)
    }

    /** Señal a ratos: un intento sin red entre dos cortes no la da por descompuesta. */
    @Test
    fun patchySignalIsNotABrokenStation() {
        var cut = retryAfterCut(null, soundedMs = 60_000, now = 0)
        for (i in 1L..5L) {
            cut = retryAfterCut(cut, soundedMs = null, now = i * 20_000)
            cut = retryAfterCut(cut, soundedMs = 8_000, now = i * 20_000 + 10_000)
        }
        assertEquals(1, cut?.brief)
    }
}
