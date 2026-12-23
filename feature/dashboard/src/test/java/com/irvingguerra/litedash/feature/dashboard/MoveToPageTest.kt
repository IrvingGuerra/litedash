package com.irvingguerra.litedash.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pasar un widget a otra página ([placedIn]): primer hueco, tamaño mínimo si no cabe, ids que no chocan. */
class MoveToPageTest {
    private val grid = Grid(8, 4)
    private val limits = SizeLimits(2, 2)
    private fun tile(id: String, col: Int, row: Int, w: Int, h: Int, type: String = TileTypes.CLOCK) = Tile(id, type, col, row, w, h)

    @Test
    fun goesToTheFirstFreeSpotWithItsSize() {
        val there = listOf(tile("a", 0, 0, 4, 4))
        val placed = placedIn(tile("m", 6, 2, 4, 2), there, grid, limits) { false }!!
        assertEquals(tile("m", 4, 0, 4, 2), placed.first { it.id == "m" })
        assertEquals(2, placed.size)
    }

    @Test
    fun shrinksToItsMinimumWhenItsSizeDoesNotFit() {
        val there = listOf(tile("a", 0, 0, 6, 4))
        val placed = placedIn(tile("m", 0, 0, 4, 4), there, grid, limits) { false }!!
        assertEquals(tile("m", 6, 0, 2, 2), placed.first { it.id == "m" })
    }

    @Test
    fun aFullPageTakesNothing() {
        assertNull(placedIn(tile("m", 0, 0, 2, 2), listOf(tile("a", 0, 0, 8, 4)), grid, limits) { false })
    }

    /** Los ids de las plantillas se repiten entre páginas ("clock-0"): el que llega toma uno nuevo y no pisa al de allá. */
    @Test
    fun takesANewIdWhenThePageAlreadyHasIt() {
        val there = listOf(tile("clock-0", 0, 0, 2, 2), tile("clock-m1", 2, 0, 2, 2))
        val placed = placedIn(tile("clock-0", 0, 0, 2, 2), there, grid, limits) { false }!!
        assertEquals(3, placed.map { it.id }.toSet().size)
        assertEquals(tile("clock-m2", 4, 0, 2, 2), placed.last { it.type == TileTypes.CLOCK && it.col == 4 })
    }

    /** Los de un módulo apagado no apartan lugar; el que queda tapado se va y el otro se queda guardado. */
    @Test
    fun hiddenWidgetsDoNotHoldTheirPlace() {
        val there = listOf(tile("off1", 0, 0, 8, 2, TileTypes.MUSIC), tile("off2", 0, 2, 8, 2, TileTypes.MUSIC))
        val placed = placedIn(tile("m", 3, 3, 2, 2), there, grid, limits) { it == TileTypes.MUSIC }!!
        assertEquals(listOf("m", "off2"), placed.map { it.id })
        assertEquals(tile("m", 0, 0, 2, 2), placed.first())
    }

    /** Si hay un hueco que no tapa a nadie, los escondidos de esa página (que el usuario no ve) se quedan todos. */
    @Test
    fun hiddenWidgetsStayWhenThereIsRoomBesideThem() {
        val there = listOf(tile("off", 0, 0, 4, 4, TileTypes.MUSIC))
        val placed = placedIn(tile("m", 0, 0, 2, 2), there, grid, limits) { it == TileTypes.MUSIC }!!
        assertEquals(tile("m", 4, 0, 2, 2), placed.first { it.id == "m" })
        assertEquals(2, placed.size)
    }
}
