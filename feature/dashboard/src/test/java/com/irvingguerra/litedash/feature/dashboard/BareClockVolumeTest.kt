package com.irvingguerra.litedash.feature.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hasta la 1.10.2 el Reloj y el Volumen no dibujaban tarjeta: al actualizar se marcan sin tarjeta para verse igual. */
class BareClockVolumeTest {
    @Test
    fun onlyClockAndVolumeWithCardAreMarkedBare() {
        val layout = formatLayout(
            listOf(
                Tile("a", TileTypes.CLOCK, 0, 0, 4, 2),
                Tile("b", TileTypes.VOLUME, 4, 0, 4, 1),
                Tile("c", TileTypes.WEATHER, 0, 2, 4, 2),
                Tile("d", TileTypes.CLOCK, 4, 2, 4, 2, plain = true),
            ),
        )
        val all = mapOf("page_layout_1_37x12" to layout, "page_saved_at_1_37x12" to 1L)
        val out = rewriteTiles(all) { t -> t.copy(plain = true).takeIf { t.type in setOf(TileTypes.CLOCK, TileTypes.VOLUME) && !t.plain } }
        val tiles = parseLayout(out.getValue("page_layout_1_37x12")).associateBy { it.id }
        assertTrue(tiles.getValue("a").plain)
        assertTrue(tiles.getValue("b").plain)
        assertEquals(false, tiles.getValue("c").plain)
        assertTrue(tiles.getValue("d").plain)
    }

    @Test
    fun templatesPutClockAndVolumeWithoutCard() {
        // Con tarjeta a propósito (plain = false explícito en Model.kt): la hora de Mosaico y de Malecón (en vidrio, como
        // las demás tarjetas del Diseño) y el volumen de Aro.
        val carded = setOf(
            Template.DESIGN_MOSAIC to TileTypes.CLOCK,
            Template.DESIGN_BOARDWALK to TileTypes.CLOCK,
            Template.DESIGN_RING to TileTypes.VOLUME,
        )
        for (t in Template.entries) for (g in listOf(Grid(37, 12), Grid(20, 37))) {
            t.layout(g).filter { it.type in BARE_BY_DEFAULT && (t to it.type) !in carded }.forEach { assertTrue("$t ${it.type}", it.plain) }
        }
    }

    @Test
    fun savedDesignLayoutsKeepClockBare() {
        val layout = formatLayout(listOf(Tile("a", TileTypes.CLOCK, 0, 0, 4, 2), Tile("c", TileTypes.WEATHER, 0, 2, 4, 2)))
        val tiles = parseLayout(bareClockAndVolume(layout)).associateBy { it.id }
        assertTrue(tiles.getValue("a").plain)
        assertEquals(false, tiles.getValue("c").plain)
        val untouched = formatLayout(listOf(Tile("c", TileTypes.WEATHER, 0, 2, 4, 2)))
        assertEquals(untouched, bareClockAndVolume(untouched))
    }
}
