package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMathTest {
    @Test
    fun projectionKnownPoints() {
        // Zócalo de la CDMX en zoom 16: tesela 14721 × 29160.
        assertEquals(14721, tileX(-99.1332, 16).toInt())
        assertEquals(29160, tileY(19.4326, 16).toInt())
        // Greenwich y el ecuador caen justo a la mitad.
        assertEquals(0.5, tileX(0.0, 0), 1e-12)
        assertEquals(0.5, tileY(0.0, 0), 1e-12)
        assertEquals(0.0, tileY(85.05112878, 0), 1e-6)
        // Más allá del límite de Mercator no se va al infinito.
        assertEquals(0.0, tileY(90.0, 3), 1e-6)
    }

    @Test
    fun tileSpanCoversOnlyVisible() {
        // Posición en la orilla de una tesela, al centro de 512 px con teselas de 256: una a cada lado.
        assertEquals(9..10, tileSpan(10.0, -256f, 256f, 256f))
        // Una vista de 300 px con la posición a 180 px: de 9.297 a 10.47 → teselas 9 y 10.
        assertEquals(9..10, tileSpan(10.0, -180f, 120f, 256f))
    }

    @Test
    fun keysRoundTrip() {
        val k = tileKey(17, 33_000, 131_071)
        assertEquals(17, keyZ(k))
        assertEquals(33_000, keyX(k))
        assertEquals(131_071, keyY(k))
    }

    @Test
    fun cacheControl() {
        val now = 1_000_000L
        assertEquals(now + 604_800_000, expiresAt(now, "max-age=604800, stale-while-revalidate=604800", null))
        // max-age gana sobre Expires.
        assertEquals(now + 60_000, expiresAt(now, "public, max-age=60", "Wed, 21 Oct 2015 07:28:00 GMT"))
        assertEquals(now, expiresAt(now, "no-cache", null))
        assertEquals(now, expiresAt(now, "private, no-store", null))
        assertEquals(now + DEFAULT_TTL_MS, expiresAt(now, null, null))
        assertEquals(now + DEFAULT_TTL_MS, expiresAt(now, "public", null))
    }

    @Test
    fun expiresHeader() {
        val now = 1_000_000L
        // Relativo a la hora del servidor: 1 h después de su Date.
        assertEquals(now + 3_600_000, expiresAt(now, null, "Wed, 04 Nov 2026 19:00:00 GMT", "Wed, 04 Nov 2026 18:00:00 GMT"))
        // Sin Date, contra el reloj del equipo.
        val at = httpDate("Wed, 04 Nov 2026 19:00:00 GMT")!!
        assertEquals(at, expiresAt(now, null, "Wed, 04 Nov 2026 19:00:00 GMT"))
        assertEquals(1_793_818_800_000L, at)
        // Expires inválido ("0") = ya venció.
        assertEquals(now, expiresAt(now, null, "0"))
    }

    @Test
    fun tileFileRoundTrip() {
        val png = byteArrayOf(-119, 80, 78, 71, 1, 2, 3)
        val back = TileFile.decode(TileFile(42L, "\"abc\"", "Wed, 04 Nov 2026 18:00:00 GMT", png).encode())!!
        assertEquals(42L, back.expires)
        assertEquals("\"abc\"", back.etag)
        assertEquals("Wed, 04 Nov 2026 18:00:00 GMT", back.lastModified)
        assertArrayEquals(png, back.body)
        val bare = TileFile.decode(TileFile(1L, null, null, png).encode())!!
        assertNull(bare.etag)
        assertNull(bare.lastModified)
        assertNull(TileFile.decode(byteArrayOf(1, 2)))
    }

    @Test
    fun httpCodes() {
        assertEquals(TileResponse.OK, tileResponse(200))
        assertEquals(TileResponse.NOT_MODIFIED, tileResponse(304))
        // Ahí no hay nada: no se vuelve a preguntar en un día.
        assertEquals(TileResponse.EMPTY, tileResponse(204))
        assertEquals(TileResponse.EMPTY, tileResponse(404))
        assertEquals(TileResponse.SLOW_DOWN, tileResponse(429))
        assertEquals(TileResponse.SLOW_DOWN, tileResponse(503))
        // Bloqueados: la política de OSM pide parar.
        assertEquals(TileResponse.BLOCKED, tileResponse(403))
        assertEquals(TileResponse.BLOCKED, tileResponse(418))
        // La clave de HERE no sirve (o aún no se activa): calma unos minutos, no una hora.
        assertEquals(TileResponse.SLOW_DOWN, tileResponse(401))
        assertEquals(TileResponse.FAILED, tileResponse(500))
    }

    @Test
    fun memoryAlwaysFitsWhatIsVisible() {
        // Antes de la primera tesela, y con pocas, el mínimo.
        assertEquals(MEMORY_MIN_BYTES, memoryBytes(60, 0))
        assertEquals(MEMORY_MIN_BYTES, memoryBytes(4, 131_072))
        // Inclinado, 60 teselas minimalistas de 384 px (288 KB): caben todas y 8 más.
        val tile = 384 * 384 * 2
        assertEquals(68 * tile, memoryBytes(60, tile))
        // Con memoria de sobra, el doble (las del zoom anterior de respaldo); nunca más que [roomy] ni menos que lo visible.
        assertEquals(136 * tile, memoryBytes(60, tile, roomy = 200 * tile))
        assertEquals(100 * tile, memoryBytes(60, tile, roomy = 100 * tile))
        assertEquals(68 * tile, memoryBytes(60, tile, roomy = 10 * tile))
    }

    @Test
    fun memoryGrowsShrinksAndKeepsWhatItHasWithNothingVisible() {
        val tile = 512 * 512 * 2
        val roomy = 1_000 * tile
        // Crece si no cabe lo que se ve.
        assertEquals(136 * tile, memoryResize(MEMORY_MIN_BYTES, 60, tile, roomy, Int.MAX_VALUE))
        // Si cabe y no sobra más de la mitad, se queda.
        assertEquals(null, memoryResize(136 * tile, 60, tile, roomy, Int.MAX_VALUE))
        // Si sobra más de la mitad, se encoge.
        assertEquals(36 * tile, memoryResize(136 * tile, 10, tile, roomy, Int.MAX_VALUE))
        // Sin nada visible (un mapa dejó de pedir antes de que el otro pida) no se toca: no se tiran las teselas.
        assertEquals(null, memoryResize(136 * tile, 0, tile, roomy, Int.MAX_VALUE))
        // Con tope (una tesela no cupo en memoria), no pasa de él.
        assertEquals(40 * tile, memoryResize(MEMORY_MIN_BYTES, 60, tile, roomy, 40 * tile))
    }

    @Test
    fun viewsAskTogether() {
        val views = ViewRequests()
        val widget = Any()
        val big = Any()
        assertTrue(views.union().isEmpty())
        views.set(widget, setOf(1L, 2L))
        views.set(big, setOf(2L, 3L))
        assertEquals(setOf(1L, 2L, 3L), views.union())
        // Uno deja de pedir: queda lo del otro.
        assertTrue(views.remove(widget))
        assertEquals(setOf(2L, 3L), views.union())
        assertFalse(views.remove(widget))
        assertTrue(views.remove(big))
        assertTrue(views.union().isEmpty())
    }

    @Test
    fun trimOldestFirst() {
        val files = listOf(CachedTile("c", 30, 3), CachedTile("a", 30, 1), CachedTile("b", 30, 2), CachedTile("d", 30, 4))
        assertTrue(tilesToTrim(files, max = 120, target = 60).isEmpty())
        assertEquals(listOf("a", "b"), tilesToTrim(files, max = 100, target = 60))
        assertEquals(listOf("a"), tilesToTrim(files, max = 100, target = 90))
    }

    /** #75: lo lejano del mapa inclinado (un zoom menor que luego se amplía) lleva calles igual de anchas que lo cercano. */
    @Test
    fun issue75_farTilesOfTheTiltedMapKeepTheRoadWidth() {
        val k = tileKey(15, 1234, 5678, drop = 2)
        assertEquals(15, keyZ(k))
        assertEquals(1234, keyX(k))
        assertEquals(5678, keyY(k))
        assertEquals(2, keyDrop(k))
        assertEquals(tileKey(15, 1234, 5678), withoutDrop(k))
        assertEquals(tileKey(14, 617, 2839), dataOrigin(k))
        assertEquals(tileKey(13, 10, 20), dataOrigin(tileKey(13, 10, 20, drop = 1)))
        // En pantalla (bitmap × 2^drop) mide lo mismo que la tesela del zoom del mapa.
        for (zoom in 13..19) for (drop in 1..2) {
            assertEquals(mapRoadFactor(zoom), mapRoadFactor(zoom - drop, drop) * (1 shl drop), 1e-4f)
        }
    }
}
