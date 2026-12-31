package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dónde viven los mapas bajados (D#139). */
class MapPlaceTest {
    private val card = "/storage/1A2B-3C4D/Android/data/com.irvingguerra.litedash/files"

    @Test
    fun aNotedCardOnlyCountsWhileAndroidOffersIt() {
        assertEquals(card, chosenPlace(card, listOf(card)))
        assertEquals(card, chosenPlace("$card\n", listOf(card)))
        // Se sacó la tarjeta, o la nota viene de otra pantalla: no se usa a ciegas.
        assertNull(chosenPlace(card, emptyList()))
        assertNull(chosenPlace(card, listOf("/storage/FFFF-0000/Android/data/com.irvingguerra.litedash/files")))
    }

    @Test
    fun noNoteMeansInternal() {
        assertNull(chosenPlace(null, listOf(card)))
        assertNull(chosenPlace("  ", listOf(card)))
    }

    @Test
    fun onlyFinishedFilesTravel() {
        for (name in listOf("mx-nay.pmtiles", "mx-nay.srch", "mx-nay.ldm", "installed.json", "roads.json", "countries.json", "index.json"))
            assertTrue(name, travels(name))
        for (name in listOf("place", "pending.json", "mx-nay.pmtiles.part", "mx-nay.ldm.gz.dl.part", "installed.json.tmp", "mx-nay.pmtiles.moving"))
            assertFalse(name, travels(name))
    }
}
