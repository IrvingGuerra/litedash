package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HereMapsTest {
    // Con la forma de una clave de HERE (43 letras), pero inventada.
    private val key = "abcDEF123_-abcDEF123_-abcDEF123_-abcDEF1234"

    @Test
    fun keyIsCleaned() {
        assertEquals(key, cleanHereKey(key))
        // Al pegarla suele venir con espacios o un salto de línea.
        assertEquals(key, cleanHereKey("  ${key.take(20)} ${key.drop(20)}\n"))
        assertNull(cleanHereKey(null))
        assertNull(cleanHereKey(""))
        // A medio escribir, o con algo que rompería la dirección del pedido.
        assertNull(cleanHereKey(key.take(39)))
        assertNull(cleanHereKey(key.dropLast(1) + "&"))
        assertNull(cleanHereKey(key + "/x?y=z"))
        assertNull(cleanHereKey("a".repeat(129)))
    }

    @Test
    fun routingNeedsAKey() {
        try {
            HereMaps.set(null, routes = true)
            assertNull(HereMaps.apiKey)
            assertFalse(HereMaps.routing)
            HereMaps.set("  $key ", routes = true)
            assertEquals(key, HereMaps.apiKey)
            assertTrue(HereMaps.routing)
            // Con clave pero con las rutas apagadas: solo el mapa.
            HereMaps.set(key, routes = false)
            assertFalse(HereMaps.routing)
            // Lo que no tiene forma de clave no se usa.
            HereMaps.set("mi clave", routes = true)
            assertNull(HereMaps.apiKey)
            assertFalse(HereMaps.routing)
        } finally {
            HereMaps.set(null, routes = true)
        }
    }

    @Test
    fun tileUrl() {
        val tile = tileKey(14, 3660, 7325)
        assertEquals(
            "https://maps.hereapi.com/v3/background/mc/14/3660/7325/png8?style=explore.day&size=256&ppi=100&lang=es&apiKey=$key",
            hereTileUrl(tile, key, night = false, satellite = false, large = false, language = "es"),
        )
        // De noche y en pantallas densas: 512 px con letreros al doble. Un idioma que HERE no tiene no se manda.
        assertEquals(
            "https://maps.hereapi.com/v3/background/mc/14/3660/7325/png8?style=explore.night&size=512&ppi=200&apiKey=$key",
            hereTileUrl(tile, key, night = true, satellite = false, large = true, language = "xx"),
        )
        // Satélite: en JPEG y sin versión de noche.
        assertEquals(
            "https://maps.hereapi.com/v3/base/mc/14/3660/7325/jpeg?style=satellite.day&size=256&ppi=100&apiKey=$key",
            hereTileUrl(tile, key, night = true, satellite = true, large = false, language = null),
        )
        assertEquals("© 2026 HERE", hereAttribution(2026))
    }

    @Test
    fun closeZoomsComeFromLevel18() {
        // Hasta el 18, la misma tesela (sin la marca de «lo lejano» del mapa inclinado).
        assertEquals(tileKey(16, 14640, 29300), hereOrigin(tileKey(16, 14640, 29300, drop = 2)))
        assertEquals(tileKey(18, 58560, 117200), hereOrigin(tileKey(18, 58560, 117200)))
        // Del 19 y el 20, la del 18 que las contiene, y qué pedazo de ella son.
        val near = tileKey(20, 58560 * 4 + 3, 117200 * 4 + 1)
        val origin = hereOrigin(near)
        assertEquals(tileKey(18, 58560, 117200), origin)
        assertEquals(3, pieceX(near, origin))
        assertEquals(1, pieceY(near, origin))
        assertEquals(tileKey(18, 58560, 117200), hereOrigin(tileKey(19, 58560 * 2 + 1, 117200 * 2)))
    }

    @Test
    fun sourceIsSavedWithTheLook() {
        assertEquals(MapSource.LITEDASH, MapLook().source)
        val here = MapLook(style = MapStyle.DARK, source = MapSource.HERE)
        assertEquals("style=dark;source=here", here.encode())
        assertEquals(here, MapLook.parse(here.encode()))
        assertEquals(MapSource.HERE_SATELLITE, MapLook.parse("source=here_sat").source)
        // Una fuente que esta versión no conoce: el mapa de LiteDash.
        assertEquals(MapLook(), MapLook.parse("source=otra"))
    }
}
