package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Z-Link sin canción (1333A1, 9119A1, #87): el reporte dice qué traen sus avisos, nunca los textos. */
class ProjectionCluesTest {
    @Test fun report1333A1_sinTextosDelUsuario() {
        val line = ProjectionClues.shape(mapOf("title" to "Mi canción", "state" to 3, "playing" to true, "art" to byteArrayOf(1, 2)))
        assertEquals("art:byte[] playing=true state=3 title:texto(10)", line)
        assertFalse(line.contains("Mi canción"))
    }

    @Test fun report9119A1_avisoVacio() {
        assertEquals("(sin datos)", ProjectionClues.shape(emptyMap()))
    }

    @Test fun reconoceZLinkDeCualquierMarca() {
        assertTrue(ProjectionClues.watches("com.zjinnova.zlink"))
        assertTrue(ProjectionClues.watches("com.nwd.nowalink"))
        assertFalse(ProjectionClues.watches("com.spotify.music"))
    }
}
