package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.map.RegionName
import java.util.concurrent.CancellationException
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

    // ---- Por ciudad (reportes 8AE99A «Villahermosa» y 6693CB «guayaquil») ----

    private val cities = mapOf(
        "mx-tabasco" to listOf("villahermosa", "cardenas", "comalcalco"),
        "ec-guayas" to listOf("guayaquil", "duran", "milagro"),
        "mx-san-luis-potosi" to listOf("san luis potosi", "ciudad valles"),
        "mx-tamaulipas" to listOf("reynosa", "ciudad victoria"),
        "au-victoria" to listOf("melbourne", "geelong"),
    )
    private val withCities = listOf(
        R("mx-tabasco", "tabasco"), R("ec-guayas", "guayas"), R("mx-san-luis-potosi", "san luis potosi"),
        R("mx-tamaulipas", "tamaulipas"), R("au-victoria", "victoria"),
    )

    private fun byCity(q: String) = packMatches(q, withCities, { cities[it.id].orEmpty() }, ::keys).map { it.id }

    @Test
    fun report8AE99A_report6693CB_aStateIsFoundByItsCity() {
        assertEquals(listOf("mx-tabasco"), byCity("villahermosa"))
        assertEquals(listOf("ec-guayas"), byCity("guayaquil"))
        // Escribiendo: desde tres letras y por el principio de cualquier palabra.
        assertEquals(listOf("mx-tabasco"), byCity("villah"))
        assertEquals(listOf("mx-san-luis-potosi", "mx-tamaulipas"), byCity("ciudad"))
        // Con dos letras las ciudades no cuentan: solo el estado que las lleva en su nombre.
        assertEquals(listOf("au-victoria"), byCity("vi"))
        assertEquals(emptyList<String>(), byCity("hermosa"))
        // Con una falta también, si nada más salió.
        assertEquals(listOf("ec-guayas"), byCity("guayaquill"))
    }

    @Test
    fun aStateNamedLikeWhatWasTypedWinsOverACity() {
        // «victoria» es el estado; Tamaulipas (Ciudad Victoria) no se cuela. Y sin ciudades todo sigue igual.
        assertEquals(listOf("au-victoria"), byCity("victoria"))
        assertEquals(listOf("mx-tabasco"), byCity("tabas"))
        assertEquals(listOf("in-kerala"), search("kerala"))
    }

    private val sameNameCities = mapOf(
        "mx-jalisco" to listOf("guadalajara", "zapopan"),
        "es-guadalajara" to listOf("guadalajara"),
        "us-alabama" to listOf("mobile"),
    )
    private val sameName = listOf(
        R("mx-jalisco", "jalisco"), R("es-guadalajara", "guadalajara"), R("us-alabama", "alabama"), R("ec-guayas", "guayas"),
    )

    private fun bySameName(q: String) = packMatches(q, sameName, { sameNameCities[it.id].orEmpty() }, ::keys).map { it.id }

    @Test
    fun audit01B1_cityTypedInFullAlsoBringsItsRegion() {
        // Primero la que se llama así (aunque en la lista vaya después) y luego la de la ciudad; España, una sola vez.
        assertEquals(listOf("es-guadalajara", "mx-jalisco"), bySameName("guadalajara"))
    }

    @Test
    fun audit01B1_partOfACityIsNotAddedToANameMatch() {
        assertEquals(listOf("es-guadalajara"), bySameName("guadalajar"))
        // Sin ningún nombre, el principio de la ciudad sigue bastando.
        assertEquals(listOf("mx-jalisco"), bySameName("zapo"))
    }

    @Test
    fun audit01B1_twoLettersNeverAddACity() {
        val items = listOf(R("xx-one", "abc"), R("xx-two", "zzz"))
        assertEquals(listOf("xx-one"), packMatches("ab", items, { listOf("ab") }, ::keys).map { it.id })
    }

    @Test
    fun audit01B4_commonWordsAreNotCitiesInARequestButTheSearchBoxFindsThem() {
        val words = listOf("mobile", "nice", "reading", "sale", "split", "young", "metro", "honda")
        for (word in words) {
            val region = RegionName("xx-region", "XX", emptyMap(), listOf(word, "Villahermosa"))
            fun named(note: String) = namedIn(note, listOf(region), { requestCityKeys(it, emptySet()) }, typos = false)
            assertTrue(word, named("albania map for my $word").isEmpty())
            assertEquals(word, listOf(region), named("$word villahermosa"))
        }
        assertEquals(listOf("us-alabama"), bySameName("mobile"))
    }

    @Test
    fun aMapRequestNamesAStateByItsCityOnlyAsWrittenAndNeverACountry() {
        val catalog = listOf(
            RegionName("mx-tabasco", "MX", emptyMap(), listOf("Villahermosa", "Cárdenas")),
            RegionName("cu-las-tunas", "CU", emptyMap(), listOf("Las Tunas", "Colombia")),
        )
        fun named(note: String, countryNames: Set<String>) =
            namedIn(note, catalog, { requestCityKeys(it, countryNames) }, typos = false).map { it.id }
        val countryNames = setOf("colombia", "mexico")
        assertEquals(listOf("mx-tabasco"), named("quiero villahermosa mexico", countryNames))
        assertEquals(emptyList<String>(), named("villahermoza", countryNames))
        // Una ciudad que se llama como un país no nombra a su estado; sin quitar los países, sí lo nombraría.
        assertEquals(emptyList<String>(), named("colombia", countryNames))
        assertEquals(listOf("cu-las-tunas"), named("colombia", emptySet()))
        // Las demás ciudades de ese estado siguen contando.
        assertEquals(listOf("cu-las-tunas"), named("las tunas", countryNames))
    }

    @Test
    fun cityKeysHaveNoAccentsOrCapitals() {
        val yucatan = RegionName("mx-yucatan", "MX", emptyMap(), listOf("Mérida", "MÉRIDA", "Tizimín"))
        assertEquals(setOf("merida", "tizimin"), regionCityKeys(yucatan))
        assertEquals(emptySet<String>(), regionCityKeys(RegionName("mx-colima", "MX", emptyMap())))
        assertEquals(listOf("mx-yucatan"), packMatches("merida", listOf(yucatan), ::regionCityKeys) { setOf(idName(it.id)) }.map { it.id })
    }

    @Test
    fun aCancelledRequestStopsWhileBuildingKeys() {
        var built = 0
        var checks = 0
        val stopped = runCatching {
            namedIn("kerala", regions, { built++; keys(it) }, check = { if (++checks > 3) throw CancellationException() })
        }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertEquals(3, built)
    }

    @Test
    fun idNameIsTheLocalName() {
        assertEquals("melaka", idName("my-melaka"))
        assertEquals("tamil nadu", idName("in-tamil-nadu"))
    }

    private fun search(q: String) = packMatches(q, regions + R("iq-karbala", "kerbala", "karbala"), keysOf = ::keys).map { it.id }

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
