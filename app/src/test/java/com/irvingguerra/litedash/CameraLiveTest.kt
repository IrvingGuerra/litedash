package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraLiveTest {
    @Test
    fun turnGoesAroundInQuarters() {
        assertEquals(listOf(90, 180, 270, 0), generateSequence(0, ::nextTurn).drop(1).take(4).toList())
    }
}
