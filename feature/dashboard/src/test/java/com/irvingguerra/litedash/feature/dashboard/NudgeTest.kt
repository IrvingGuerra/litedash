package com.irvingguerra.litedash.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NudgeTest {
    private val grid = Grid(8, 4)
    private val min = SizeLimits(2, 2)
    private val a = Tile("a", "music", 0, 0, 2, 2)
    private val b = Tile("b", "clock", 2, 0, 2, 2)

    private fun List<Tile>.at(id: String) = first { it.id == id }.let { it.col to it.row }

    @Test
    fun movesOneCellAndStopsAtTheEdge() {
        assertEquals(0 to 1, listOf(a).nudged(a, Nudge.DOWN, min, grid)!!.at("a"))
        assertNull(listOf(a).nudged(a, Nudge.LEFT, min, grid))
        assertNull(listOf(a).nudged(a, Nudge.UP, min, grid))
    }

    @Test
    fun neighboursReturnOnceItHasPassed() {
        // Como en el tablero: cada paso parte del acomodo de antes, así la vecina regresa a su lugar al terminar de pasar.
        val base = listOf(a, b)
        var now = base
        repeat(4) { now = base.nudged(now.first { it.id == "a" }, Nudge.RIGHT, min, grid)!! }
        assertEquals(4 to 0, now.at("a"))
        assertEquals(2 to 0, now.at("b"))
    }

    @Test
    fun jumpsOverOneThatCannotMove() {
        // La de en medio llena el alto y no cabe en otro lado: se cambian de lugar o brinca, nunca se atora ni se encima.
        val tall = Grid(6, 2)
        val wall = Tile("w", "map", 2, 0, 3, 2)
        val moved = listOf(a, wall).nudged(a, Nudge.RIGHT, min, tall)
        assertNotNull(moved)
        assertEquals(false, moved!![0].overlaps(moved[1]))
    }

    @Test
    fun resizesWithinItsLimits() {
        assertNull(listOf(a).nudged(a, Nudge.NARROWER, min, grid))
        assertEquals(3, listOf(a).nudged(a, Nudge.WIDER, min, grid)!!.first().width)
        val full = Tile("f", "map", 0, 0, 8, 4)
        assertNull(listOf(full).nudged(full, Nudge.WIDER, min, grid))
        assertEquals(3, listOf(full).nudged(full, Nudge.SHORTER, min, grid)!!.first().height)
    }
}
