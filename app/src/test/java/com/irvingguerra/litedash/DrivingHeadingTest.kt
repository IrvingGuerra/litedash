package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingHeadingTest {
    @Test
    fun theHeadingOnlyCountsWhenFreshAndMoving() {
        // Andando y con una lectura de ahora: cuenta.
        assertEquals(90f, reliableHeading(90f, speedMps = 8f, fixAgeMs = 500)!!, 0f)
        // Detenido (el rumbo guardado es viejo): no cuenta, como en la 1.5.14.
        assertNull(reliableHeading(90f, speedMps = 0f, fixAgeMs = 500))
        assertNull(reliableHeading(90f, speedMps = 2.5f, fixAgeMs = 500))
        // Sin velocidad o con la última ubicación conocida de hace rato: tampoco.
        assertNull(reliableHeading(90f, speedMps = null, fixAgeMs = 500))
        assertNull(reliableHeading(90f, speedMps = 8f, fixAgeMs = 60_000))
        assertNull(reliableHeading(null, speedMps = 8f, fixAgeMs = 500))
    }

    /** Falla 7 de la auditoría del 2026-12-31: sin velocidad del GPS el límite se quedaba pegado y los radares callaban. */
    @Test
    fun withoutGpsSpeedTheAdvanceTellsYouAreMoving() {
        val now = 100_000L
        assertEquals(90f, headingNow(90f, null, 500, Advance(8f, now - 3_000), now)!!, 0f)
        // Estacionado: nunca avanzó, avanzó apenas o ya hace rato.
        assertNull(headingNow(90f, null, 500, null, now))
        assertNull(headingNow(90f, null, 500, Advance(1f, now), now))
        assertNull(headingNow(90f, null, 500, Advance(8f, now - 11_000), now))
        // El GPS ya no da puntos.
        assertNull(headingNow(90f, null, 6_000, Advance(8f, now - 6_000), now))
    }

    @Test
    fun theSpeedOfTheGpsWinsOverTheAdvance() {
        val now = 100_000L
        assertEquals(90f, headingNow(90f, 8f, 500, null, now)!!, 0f)
        assertNull(headingNow(90f, 0f, 500, Advance(8f, now), now))
    }

    @Test
    fun theNetworkOnlyTakesYouOffTheRouteWithoutGps() {
        assertTrue(decidesRoute(gps = true, gpsAt = 1_000L, now = 1_000L))
        // En el túnel: hace 6 s o 2 min del último del GPS.
        assertFalse(decidesRoute(gps = false, gpsAt = 1_000L, now = 7_000L))
        assertFalse(decidesRoute(gps = false, gpsAt = 1_000L, now = 121_000L))
        // Sin GPS nunca, o ya callado de verdad (antena suelta): la red es lo único que hay.
        assertTrue(decidesRoute(gps = false, gpsAt = 0L, now = 7_000L))
        assertTrue(decidesRoute(gps = false, gpsAt = 1_000L, now = 200_000L))
    }
}
