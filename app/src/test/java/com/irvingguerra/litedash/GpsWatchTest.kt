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
        gps.fix(10_000L, gps = true)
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
        assertTrue(gps.fix(now, gps = true))
        assertEquals(45_000L, gps.retryIn(now, users = 1))
        assertFalse(gps.fix(now + 1_000L, gps = true))
    }

    @Test fun report6D31DC_newerAndroidIsLeftAlone() {
        for (api in listOf(29, 34, 37)) {
            val gps = listening(api)
            gps.fix(10_000L, gps = true)
            assertNull(gps.retryIn(3_600_000L, users = 1))
        }
        val last = listening(28)
        last.fix(10_000L, gps = true)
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
        gps.fix(10_000L, gps = true)
        assertNull(gps.retryIn(3_600_000L, users = 0))
        // Se apagó y se volvió a pedir: el punto de antes no cuenta.
        gps.stopped()
        assertFalse(gps.listening)
        gps.registered(4_000_000L, any = true)
        assertNull(gps.retryIn(8_000_000L, users = 1))
    }

    @Test fun report6D31DC_networkPointsDoNotHideAFrozenGps() {
        val gps = listening()
        gps.fix(10_000L, gps = true)
        // El GPS calla y la red sigue cada 10 s: a los 45 s del último de GPS se vuelve a pedir.
        for (t in 20_000L..50_000L step 10_000L) assertFalse(gps.fix(t, gps = false))
        assertEquals(0L, gps.retryIn(55_000L, users = 1))
        gps.retried()
        gps.registered(55_000L, any = true)
        // La red tampoco regresa la espera a la primera.
        assertFalse(gps.fix(60_000L, gps = false))
        assertEquals(90_000L, gps.retryIn(55_000L, users = 1))
        assertTrue(gps.fix(70_000L, gps = true))
        assertEquals(45_000L, gps.retryIn(70_000L, users = 1))
    }

    @Test fun report6D31DC_aScreenWithOnlyNetworkIsStillWatched() {
        val network = listening()
        network.fix(10_000L, gps = false)
        assertEquals(45_000L, network.retryIn(10_000L, users = 1))
        // Tras apagarse se empieza otra vez: la red cuenta hasta que el GPS dé el primero.
        network.fix(20_000L, gps = true)
        network.stopped()
        network.registered(100_000L, any = true)
        network.fix(110_000L, gps = false)
        assertEquals(45_000L, network.retryIn(110_000L, users = 1))
    }
}
