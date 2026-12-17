package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #132: el modo estacionado sale solo tras estar quieto todo el rato y se quita al avanzar. */
class ParkedModeTest {
    private val wait = 300_000L

    @Test
    fun issue132_stillTheWholeTimeParks() {
        val t = ParkedTimer(wait)
        t.restart(0)
        t.speed(0f, 0)
        assertFalse(t.parked(wait - 1))
        assertTrue(t.parked(wait))
    }

    @Test
    fun issue132_aStopAtALightDoesNotPark() {
        val t = ParkedTimer(wait)
        t.restart(0)
        t.speed(60f, 1_000)
        assertFalse(t.parked(10_000))
        // Se detiene en el semáforo a los 5 min sin tocar: la cuenta empieza de cero ahí.
        t.speed(0f, wait)
        assertFalse(t.parked(wait + 60_000))
        assertEquals(wait - 60_000, t.next(wait + 60_000))
    }

    @Test
    fun issue132_movingAgainUnparks() {
        val t = ParkedTimer(wait)
        t.restart(0)
        t.speed(0f, 0)
        assertTrue(t.parked(wait))
        t.speed(30f, wait + 5_000)
        assertTrue(t.parked(wait + 6_000)) // todavía sin confirmar
        assertFalse(t.parked(wait + 8_000))
        assertNull(t.next(wait + 8_000))
    }

    @Test
    fun issue132_noSpeedKeepsWhatWasKnown() {
        val t = ParkedTimer(wait)
        t.restart(0)
        t.speed(50f, 0)
        t.speed(null, 10_000) // el GPS se soltó: sigue andando, no «0 km/h»
        assertNull(t.next(10_000))
        assertFalse(t.parked(wait * 2))
        val still = ParkedTimer(wait)
        still.restart(0)
        still.speed(null, 0) // nunca se supo: cuenta como quieto, como siempre
        assertTrue(still.parked(wait))
    }

    @Test
    fun issue132_slowCrawlIsStillAndTouchRestarts() {
        val t = ParkedTimer(wait)
        t.restart(0)
        t.speed(5f, 0)
        t.restart(100_000)
        assertFalse(t.parked(wait))
        assertTrue(t.parked(100_000 + wait))
    }

    @Test
    fun issue132_aGpsJumpWhileParkedIsIgnored() {
        val t = ParkedTimer(wait)
        t.restart(0)
        t.speed(0f, 0)
        assertTrue(t.parked(wait))
        t.speed(25f, wait + 1_000) // brinco del GPS en el garaje
        t.speed(0f, wait + 2_000)
        assertTrue(t.parked(wait + 10_000))
        assertNull(t.next(wait + 10_000))
    }
}
