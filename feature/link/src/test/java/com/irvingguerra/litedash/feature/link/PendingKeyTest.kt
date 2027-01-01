package com.irvingguerra.litedash.feature.link

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cuánto vive la llave del QR que el celular ya pudo leer y con la que la pantalla aún no conecta. */
class PendingKeyTest {
    private val bytes = ByteArray(LinkProtocol.KEY_BYTES) { it.toByte() }

    /** 69BE11: el celular llevaba 13 horas vinculado de su lado; la pantalla ya había olvidado la llave. */
    @Test
    fun report69BE11_keyOutlivesThePanel() {
        val key = PendingKey(bytes, since = 1_000)
        assertTrue(key.alive(1_000 + 13 * HOUR))
        assertFalse(key.alive(1_000 + 24 * HOUR))
    }

    /** 8E841B: unirse al hotspot puede cerrar LiteDash o apagar la pantalla; el reloj de arranque vuelve a empezar. */
    @Test
    fun report8E841B_keySurvivesAFewRestarts() {
        var starts = 0
        repeat(PendingKey.MAX_STARTS) {
            val key = PendingKey.restored(bytes, starts, now = 5_000)!!
            assertArrayEquals(bytes, key.bytes)
            starts = key.starts
        }
        assertEquals(PendingKey.MAX_STARTS, starts)
        assertNull(PendingKey.restored(bytes, starts, now = 5_000))
    }

    @Test
    fun damagedKeyIsDropped() {
        assertNull(PendingKey.restored(null, 0, 0))
        assertNull(PendingKey.restored(ByteArray(5), 0, 0))
    }

    private companion object {
        const val HOUR = 60 * 60_000L
    }
}
