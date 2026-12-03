package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeBarTest {
    @Test
    fun horizontalGrowsToTheRight() {
        assertEquals(0f, volumeFraction(0f, 100, horizontal = true), 0.001f)
        assertEquals(0.5f, volumeFraction(50f, 100, horizontal = true), 0.001f)
        assertEquals(1f, volumeFraction(100f, 100, horizontal = true), 0.001f)
    }

    @Test
    fun verticalGrowsUpward() {
        assertEquals(0f, volumeFraction(100f, 100, horizontal = false), 0.001f)
        assertEquals(0.5f, volumeFraction(50f, 100, horizontal = false), 0.001f)
        assertEquals(1f, volumeFraction(0f, 100, horizontal = false), 0.001f)
    }

    @Test
    fun staysInsideTheBar() {
        assertEquals(0f, volumeFraction(-20f, 100, horizontal = true), 0.001f)
        assertEquals(1f, volumeFraction(120f, 100, horizontal = true), 0.001f)
        assertEquals(0f, volumeFraction(20f, 0, horizontal = false), 0.001f)
    }
}
