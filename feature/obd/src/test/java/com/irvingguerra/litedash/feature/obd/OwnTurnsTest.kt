package com.irvingguerra.litedash.feature.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OwnTurnsTest {
    private val a = OwnPid("A", "22F40D", "A", "")
    private val b = OwnPid("B", "22F40E", "A", "")
    private val both = listOf(a, b)

    @Test fun oneAtATimeAndInTurn() {
        val t = OwnTurns()
        assertEquals(a, t.next(both, 1_000))
        t.done(a, 1_000, answered = true)
        assertEquals(b, t.next(both, 1_000))
        t.done(b, 1_100, answered = true)
        assertNull(t.next(both, 2_999))
        assertEquals(a, t.next(both, 3_000))
        // Nadie lo muestra: no se pregunta.
        assertNull(t.next(emptyList(), 9_000))
    }

    @Test fun aSilentOneIsAskedLessAndLess() {
        val t = OwnTurns()
        var now = 1_000L
        val waits = List(6) {
            t.done(a, now, answered = false)
            val start = now
            while (t.next(listOf(a), now) == null) now += 1_000
            now - start
        }
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), waits)
        // Contestó: vuelve a su ritmo normal.
        t.done(a, now, answered = true)
        assertEquals(a, t.next(listOf(a), now + ObdTiming.SLOW_EVERY_MS))
    }

    @Test fun whenTheCarComesBackItIsAskedRightAway() {
        val t = OwnTurns()
        t.done(a, 1_000, answered = false)
        t.car(answers = true)
        assertNull(t.next(listOf(a), 2_000))
        t.car(answers = false)
        t.car(answers = true)
        assertEquals(a, t.next(listOf(a), 2_000))
    }
}
