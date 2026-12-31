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
        for (name in listOf("mx-nay.pmtiles", "mx-nay.srch", "mx-nay.ldm", "installed.json", "roads.json"))
            assertTrue(name, travels(name))
        // La lista de mapas se queda en la interna: se lee aunque la tarjeta no esté.
        for (name in listOf("place", "place.tmp", "countries.json", "countries.json.tmp", "index.json", "pending.json", "mx-nay.pmtiles.part", "mx-nay.ldm.gz.dl.part", "installed.json.tmp", "mx-nay.pmtiles.moving"))
            assertFalse(name, travels(name))
    }

    /** Visto en el emulador: elegir una tarjeta que ya traía mapas les quitaba la búsqueda y las calles. */
    @Test
    fun mapsAlreadyOnTheCardKeepTheirSearchAndStreets() {
        fun pack(id: String, search: String) = InstalledPack(id, "sha-$id", 1, 1, DoubleArray(4), emptyList(), searchSha = search, routesSha = search)
        val there = listOf(pack("mx-pue", "old"), pack("mx-nay", "kept"))
        // Nada llega (la interna estaba vacía): la lista de la tarjeta queda como estaba.
        assertEquals(there, mergedPacks(emptyList(), there))
        // Llega Puebla: vale el que llega; Nayarit, que solo estaba allá, se conserva con lo suyo.
        val merged = mergedPacks(listOf(pack("mx-pue", "new")), there)
        assertEquals(listOf("mx-pue", "mx-nay"), merged.map { it.id })
        assertEquals(listOf("new", "kept"), merged.map { it.searchSha })
    }
}
