package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reporte 6D31DC: el GPS dejó de dar puntos y el velocímetro siguió enseñando la última velocidad. */
class SpeedSilentTest {
    @Test
    fun report6D31DC_silentGpsSpeedIsNotShown() {
        assertNull(heardKmh(60f, fromGps = true, silent = true))
    }

    @Test
    fun gpsSpeedStaysWhilePointsKeepComing() {
        assertEquals(60f, heardKmh(60f, fromGps = true, silent = false))
    }

    @Test
    fun scannerSpeedStaysEvenIfGpsIsSilent() {
        assertEquals(60f, heardKmh(60f, fromGps = false, silent = true))
    }

    @Test
    fun shortTunnelsFit() {
        assertEquals(10_000L, SPEED_SILENT_MS)
    }

    /** El GPS calla en el segundo 100 y la red sigue dando un punto cada 5 s hasta el 160. */
    private fun silentGpsWithNetwork() = FixClocks().apply {
        for (t in 90_000L..100_000L step 1_000L) assertEquals(FixUse.FULL, take(gps = true, now = t))
        for (t in 105_000L..160_000L step 5_000L) assertEquals(FixUse.MAP, take(gps = false, now = t))
    }

    @Test
    fun report6D31DC_networkPointsDoNotMakeTheGpsSpeedRecent() {
        val clocks = silentGpsWithNetwork()
        assertEquals(100_000L, clocks.gpsAt)
        assertEquals(160_000L, clocks.at)
        val now = 161_000L
        // Encuentra tu auto (10 s) y el contador de servicio (5 s).
        assertFalse(recentFix(clocks.gpsAt, now, SpotRule.FIX_FRESH_MS))
        assertFalse(recentFix(clocks.gpsAt, now, 5_000L))
        assertTrue(recentFix(clocks.gpsAt, 105_000L, 5_000L))
        assertFalse(recentFix(0L, 1_000L, 5_000L))
    }

    @Test
    fun audit02A3_networkPointsOnlyPlaceTheBeepWithAScanner() {
        val clocks = silentGpsWithNetwork()
        assertFalse(placedToBeep(fromGps = true, clocks.gpsAt, clocks.at, 161_000L))
        assertTrue(placedToBeep(fromGps = false, clocks.gpsAt, clocks.at, 161_000L))
    }
}
