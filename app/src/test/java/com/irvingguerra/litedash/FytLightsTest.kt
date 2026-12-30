package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Los faros de las FYT por `car_mode` (docs/REVISION_2026-12-29.md §3.3; sin confirmar en una pantalla nuestra). */
class FytLightsTest {
    private fun believed(value: String?, seen: Boolean) = fytLightsFrom(value)?.let { trustedLights(it, seen) }

    @Test
    fun oneMeansOnAndIsBelievedAtOnce() {
        assertEquals(true, believed("1", seen = false))
        assertEquals(true, believed("1", seen = true))
    }

    /** Sin el cable de los faros se queda en 0: manda la hora del sol hasta verlos prendidos una vez. */
    @Test
    fun offIsNotBelievedUntilTheyWereSeenOn() {
        assertNull(believed("0", seen = false))
        assertEquals(false, believed("0", seen = true))
    }

    @Test
    fun anythingElseSaysNothing() {
        for (value in listOf(null, "", "2", "-1", "true", "day")) assertNull(believed(value, seen = true))
    }
}
