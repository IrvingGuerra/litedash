package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Las rayas de carril se quedan en la calle: no dependen de por dónde vas ni de cómo se parte la ruta. */
class LaneDashTest {
    private fun dashes(vararg cuts: Double): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        for (i in 1 until cuts.size) eachDash(cuts[i - 1], cuts[i]) { a, b ->
            if (out.isNotEmpty() && out.last().second == a) out[out.size - 1] = out.last().first to b else out += a to b
        }
        return out
    }

    @Test
    fun dashesStayOnTheRoadWhileYouMove() {
        // Se avanza de 10 en 10 cm: toda raya entera de adelante empieza siempre en el mismo metro.
        for (step in 0..200) {
            val from = 1234.0 + step * 0.1
            for ((a, b) in dashes(from, 1400.0).drop(1)) {
                assertEquals(0.0, a / LANE_PERIOD_M - Math.rint(a / LANE_PERIOD_M), 1e-9)
                assertTrue(b == 1400.0 || Math.abs(b - a - LANE_DASH_M) < 1e-9)
            }
        }
    }

    @Test
    fun splittingTheRoadDoesNotChangeTheDashes() {
        val whole = dashes(3.0, 60.0)
        val split = dashes(3.0, 9.5, 10.1, 18.2, 40.0, 60.0)
        assertEquals(whole.size, split.size)
        for (i in whole.indices) {
            assertEquals(whole[i].first, split[i].first, 1e-9)
            assertEquals(whole[i].second, split[i].second, 1e-9)
        }
    }

    @Test
    fun emptyOrBackwardsStretchHasNoDashes() {
        assertTrue(dashes(5.0, 5.0).isEmpty())
        assertTrue(dashes(9.0, 5.0).isEmpty())
    }

    /** Los tramos de una línea de puntos (x, y…) de corrido. */
    private fun segs(vararg p: Float): Pair<FloatArray, BooleanArray> {
        val n = p.size / 2 - 1
        return FloatArray(4 * n) { p[it / 4 * 2 + it % 4] } to BooleanArray(n) { it > 0 }
    }

    @Test
    fun aStraightRoadKeepsItsWholeLine() {
        val (s, j) = segs(0f, 0f, 100f, 0f, 200f, 0f)
        val out = FloatArray(2)
        for (k in 0..1) for (off in floatArrayOf(-20f, 20f)) {
            assertTrue(parallelSpan(s, j, 2, k, off, out))
            assertEquals(0f, out[0], 0f)
            assertEquals(1f, out[1], 0f)
        }
    }

    @Test
    fun aSharpTurnTrimsOnlyTheInside() {
        // Derecho hacia +x y luego hacia +y: por dentro (off > 0) sobra lo que se cruza; por fuera queda entera.
        val (s, j) = segs(0f, 0f, 100f, 0f, 100f, 100f)
        val out = FloatArray(2)
        assertTrue(parallelSpan(s, j, 2, 0, 20f, out))
        assertEquals(0f, out[0], 0f)
        assertEquals(0.8f, out[1], 0.03f)
        assertTrue(parallelSpan(s, j, 2, 1, 20f, out))
        assertEquals(0.2f, out[0], 0.03f)
        assertTrue(parallelSpan(s, j, 2, 0, -20f, out))
        assertEquals(1f, out[1], 0f)
    }

    @Test
    fun insideARoundaboutTighterThanTheLineNothingIsLeft() {
        // Un círculo de 30 de radio: a 50 hacia adentro no cabe nada; a 50 hacia afuera, todo.
        val p = FloatArray(2 * 25) { val a = it / 2 * Math.PI / 24; (30 * if (it % 2 == 0) Math.cos(a) else Math.sin(a)).toFloat() }
        val (s, j) = segs(*p)
        val out = FloatArray(2)
        for (k in 6..17) {
            assertTrue(!parallelSpan(s, j, 24, k, 50f, out))
            assertTrue(parallelSpan(s, j, 24, k, -50f, out))
        }
    }
}
