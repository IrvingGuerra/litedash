package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.car.CAR_TOP_ASPECT
import org.junit.Assert.assertEquals
import org.junit.Test

class TopCarHeightTest {
    /** El auto desde arriba se mide por el alto de su widget; solo en uno muy angosto, por el ancho. */
    @Test
    fun theHeightLimitsUnlessTheWidgetIsNarrow() {
        assertEquals(476f, topCarHeight(290f, 500f, lights = false, air = 12f), 0.01f)
        assertEquals(336f, topCarHeight(290f, 500f, lights = true, air = 12f), 0.01f)
        assertEquals(100f / CAR_TOP_ASPECT, topCarHeight(100f, 500f, lights = false, air = 12f), 0.01f)
    }
}
