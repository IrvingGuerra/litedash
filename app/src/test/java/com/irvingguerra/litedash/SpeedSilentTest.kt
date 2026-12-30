package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
