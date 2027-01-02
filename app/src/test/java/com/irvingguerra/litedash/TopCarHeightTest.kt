package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.car.CAR_TOP_ASPECT
import com.irvingguerra.litedash.feature.dashboard.CAR_FROM_ABOVE_SPEED
import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopCarHeightTest {
    /** El auto desde arriba se mide por el alto de su widget; solo en uno muy angosto, por el ancho. */
    @Test
    fun theHeightLimitsUnlessTheWidgetIsNarrow() {
        assertEquals(476f, topCarHeight(290f, 500f, share = topCarShare(lights = false, speed = false), air = 12f), 0.01f)
        assertEquals(336f, topCarHeight(290f, 500f, share = topCarShare(lights = true, speed = false), air = 12f), 0.01f)
        assertEquals(100f / CAR_TOP_ASPECT, topCarHeight(100f, 500f, share = topCarShare(lights = false, speed = false), air = 12f), 0.01f)
    }

    /** Con la velocidad adelante (Cenit) el auto cede algo de alto, menos que con el haz de los faros. */
    @Test
    fun theSpeedLeavesMoreRoomForTheCarThanTheLights() {
        val tile = CAR_FROM_ABOVE_SPEED
        assertEquals(CarView.TOP, Tile("car-0", TileTypes.CAR, 0, 0, 4, 7, tile).carView)
        assertTrue(WidgetFlags.carSpeed(tile) && !WidgetFlags.carLights(tile))
        val speed = topCarShare(lights = false, speed = true)
        assertTrue(speed < 1f && speed > topCarShare(lights = true, speed = true))
    }
}
