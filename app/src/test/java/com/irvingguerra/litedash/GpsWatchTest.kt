package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reporte 6D31DC (Autochips 8227L, Android 8.1): dejaron de llegar puntos y nadie volvía a registrar el GPS. */
class GpsWatchTest {
    private fun listening(api: Int = 27) = GpsWatch(api).apply { registered(1_000L, any = true) }

    @Test fun report6D31DC_gpsThatStopsDeliveringIsRegisteredAgain() {
        val gps = listening()
        gps.fix(10_000L)
        assertEquals(45_000L, gps.retryIn(10_000L, users = 1))
        assertEquals(1L, gps.retryIn(54_999L, users = 1))
        // La espera crece: 45, 90, 180 y luego siempre 300 s.
        var now = 10_000L
        for (wait in listOf(45_000L, 90_000L, 180_000L, 300_000L, 300_000L)) {
            assertEquals(wait, gps.retryIn(now, users = 1))
            now += wait
            assertEquals(0L, gps.retryIn(now, users = 1))
            gps.retried()
            gps.registered(now, any = true)
        }
        assertEquals(5, gps.repeats)
        // Un punto la regresa a la primera.
        assertTrue(gps.fix(now))
        assertEquals(45_000L, gps.retryIn(now, users = 1))
        assertFalse(gps.fix(now + 1_000L))
    }

    @Test fun report6D31DC_newerAndroidIsLeftAlone() {
        for (api in listOf(29, 34, 37)) {
            val gps = listening(api)
            gps.fix(10_000L)
            assertNull(gps.retryIn(3_600_000L, users = 1))
        }
        val last = listening(28)
        last.fix(10_000L)
        assertEquals(0L, last.retryIn(3_600_000L, users = 1))
    }

    @Test fun report6D31DC_noProviderRegisteredIsRetried() {
        val gps = GpsWatch(34)
        gps.registered(1_000L, any = false)
        assertFalse(gps.listening) // el siguiente que lo pida lo intenta otra vez
        gps.registered(5_000L, any = true)
        assertTrue(gps.listening)
    }

    @Test fun report6D31DC_nothingIsWatchedWithoutUsersOrBeforeTheFirstFix() {
        val gps = listening()
        assertNull(gps.retryIn(3_600_000L, users = 1)) // aún buscando satélites
        gps.fix(10_000L)
        assertNull(gps.retryIn(3_600_000L, users = 0))
        // Se apagó y se volvió a pedir: el punto de antes no cuenta.
        gps.stopped()
        assertFalse(gps.listening)
        gps.registered(4_000_000L, any = true)
        assertNull(gps.retryIn(8_000_000L, users = 1))
    }
}
