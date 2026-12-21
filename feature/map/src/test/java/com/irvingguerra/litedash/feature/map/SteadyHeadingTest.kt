package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** La banda muerta del rumbo con el que gira el mapa (idea I5 de la revisión del 2026-12-17). */
class SteadyHeadingTest {
    private fun run(vararg readings: Float?): List<Float?> {
        val hold = HeadingHold()
        return readings.map { steadyHeading(hold, it) }
    }

    @Test
    fun firstHeadingGoesStraightIn() {
        assertEquals(listOf(90f), run(90f))
        assertEquals(listOf(null, 90f), run(Float.NaN, 90f))
    }

    @Test
    fun noHeadingMeansNoHeadingAndTheNextGoesStraightIn() {
        assertEquals(listOf(90f, null, 120f), run(90f, null, 120f))
    }

    /** Yendo derecho el GPS baila ±3°: la vista no se mueve nunca. */
    @Test
    fun straightRoadNoiseNeverTurns() {
        val seen = run(180f, 182f, 178f, 181.5f, 177.2f, 183f, 179f, 182.9f)
        assertEquals(List(8) { 180f }, seen)
    }

    @Test
    fun aRealTurnMovesTheView() {
        assertEquals(listOf(90f, 95f), run(90f, 95f))
        assertEquals(listOf(90f, 84f), run(90f, 84f))
    }

    @Test
    fun wrapsAroundNorth() {
        assertEquals(listOf(358f, 358f, 5f), run(358f, 1f, 5f))
    }

    /** Una curva larga (2° por lectura): espera la banda y luego la sigue lectura por lectura, sin tirones. */
    @Test
    fun longCurveFollowsOnceTurning() {
        val seen = run(0f, 2f, 4f, 6f, 8f, 10f)
        assertEquals(listOf(0f, 0f, 4f, 6f, 8f, 10f), seen)
    }

    /** La misma lectura repetida (otra composición sin GPS nuevo) en medio de una curva no la corta. */
    @Test
    fun repeatedReadingKeepsTheTurn() {
        val seen = run(0f, 2f, 4f, 4f, 6f, 8f)
        assertEquals(listOf(0f, 0f, 4f, 4f, 6f, 8f), seen)
    }

    /** Al terminar la curva y regresar unos grados (baile del GPS), vuelve a quedarse quieta. */
    @Test
    fun aBackStepEndsTheTurn() {
        val seen = run(0f, 5f, 7f, 6f, 7.5f, 8f)
        assertEquals(listOf(0f, 5f, 7f, 7f, 7f, 7f), seen)
    }

    /** Vuelta en U: pasa completa. */
    @Test
    fun uTurnPassesThrough() {
        assertEquals(listOf(0f, 60f, 120f, 180f), run(0f, 60f, 120f, 180f))
    }
}
