package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TopWayLightsTest {
    /** 983D56 (TopWay A133): sin ningún ajuste de faros, pero su MCU contestó «0x204 0 2570» = apagados. */
    @Test
    fun report983D56_theMcuTellsTheLights() {
        assertEquals(false, topWayLightsFrom(0x204, 0))
        assertEquals(true, topWayLightsFrom(0x204, 1))
    }

    /** Sin el cable de los faros dice siempre «apagados»: manda la hora del sol hasta verlos prendidos una vez. */
    @Test
    fun offIsNotBelievedUntilTheyWereSeenOn() {
        assertNull(trustedLights(state = false, seen = false))
        assertEquals(true, trustedLights(state = true, seen = false))
        assertEquals(false, trustedLights(state = false, seen = true))
    }

    /** El latido (0x202) y los valores que no se conocen no cambian nada. */
    @Test
    fun anythingElseSaysNothing() {
        assertNull(topWayLightsFrom(0x202, 1))
        assertNull(topWayLightsFrom(0x204, 6))
    }
}
