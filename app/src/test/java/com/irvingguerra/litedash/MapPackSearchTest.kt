package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** El buscador de mapas por estado y el aviso «ya está» del pedido de mapa (docs internos: MAPAS_PEDIDOS_2026-12-10). */
class MapPackSearchTest {

    private class R(val id: String, vararg val names: String)

    private val regions = listOf(
        R("my-melaka", "malaca", "malacca"),
        R("my-sarawak", "sarawak"),
        R("in-kerala", "kerala"),
        R("in-uttarakhand", "uttarakhand"),
        R("in-chhattisgarh", "chhattisgarh"),
        R("in-goa", "goa"),
        R("in-tamil-nadu", "tamil nadu"),
        R("in-maharashtra", "maharashtra"),
        R("us-california", "california"),
        R("br-para", "para"),
        R("cm-south", "south"),
        R("tr-konya", "konya"),
        R("ch-st-gallen", "st. gallen"),
    )

    private fun keys(r: R) = (r.names.toList() + idName(r.id)).toSet()

    @Test
    fun idNameIsTheLocalName() {
        assertEquals("melaka", idName("my-melaka"))
        assertEquals("tamil nadu", idName("in-tamil-nadu"))
    }

    private fun search(q: String) = packMatches(q, regions + R("iq-karbala", "kerbala", "karbala"), ::keys).map { it.id }

    @Test
    fun report41CCF6_melakaIsFoundByItsId() {
        assertEquals(listOf("my-melaka"), search("melaka"))
    }

    @Test
    fun report7C22D5_aTypoStillFindsTheState() {
        assertEquals(listOf("in-uttarakhand"), search("uttrakhand"))
        assertEquals(listOf("in-chhattisgarh"), search("chatisgarh"))
    }

    @Test
    fun report4300DC_anExactNameHidesTypoLookalikes() {
        // «kerbala» (Irak) está a una letra de «kerala»: con Kerala tal cual, Karbala no sale.
        assertEquals(listOf("in-kerala"), search("kerala"))
    }

    @Test
    fun shortOrFarQueriesDoNotMatchByTypo() {
        assertFalse(typoMatch("kera", setOf("kenya")))
        assertTrue(search("samarahan").isEmpty())
    }

    @Test
    fun closeCountsSwappedLetters() {
        assertTrue(close("kearla", "kerala", 1))
        assertFalse(close("abcdef", "badcfe", 2))
    }

    @Test
    fun report4300DC_keralaIndiaNamesKerala() {
        assertEquals(listOf("in-kerala"), namedIn("kerala india", regions, ::keys).map { it.id })
    }

    @Test
    fun report41CCF6_melakaNamesMalacca() {
        assertEquals(listOf("my-melaka"), namedIn("melaka", regions, ::keys).map { it.id })
    }

    @Test
    fun longNotesFindEveryNamedState() {
        val found = namedIn("country - india,  state- jaipur, maharashtra", regions, ::keys).map { it.id }
        assertEquals(listOf("in-maharashtra"), found)
        assertEquals(listOf("in-tamil-nadu"), namedIn("india tamilnadu", regions, ::keys).map { it.id })
    }

    @Test
    fun shortKeysDoNotMatchInsideWords() {
        assertTrue(namedIn("goal", regions, ::keys).isEmpty())
        assertTrue(namedIn("india", regions, ::keys).isEmpty())
    }

    @Test
    fun commonWordsAreNotStates() {
        // Revisión 2026-12-10: «para» encontraba Pará (Brasil) en casi cualquier pedido en español.
        assertTrue(namedIn("quiero el mapa para cuba", regions, ::keys).isEmpty())
        assertTrue(namedIn("i need the map of south africa please", regions, ::keys).isEmpty())
    }

    @Test
    fun countryNamesAreNotTypoStates() {
        // «Kenya» está a una letra de Konya (Turquía): un nombre de país no busca estados con faltas.
        assertTrue(namedIn("kenya", regions, ::keys, skip = setOf("kenya")).isEmpty())
    }

    @Test
    fun keysWithPunctuationStillMatch() {
        assertEquals(listOf("ch-st-gallen"), namedIn("st gallen switzerland", regions, ::keys).map { it.id })
    }
}
