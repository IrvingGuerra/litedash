package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/** El aviso de versión mínima: solo a quien quedó por debajo, y nunca por un archivo ilegible. */
class MinVersionTest {
    @Test
    fun anOlderVersionIsBelowTheMinimum() = assertTrue(belowMinimum(installed = 11_500_799, min = 11_500_899))

    @Test
    fun theMinimumItselfAndNewerAreFine() {
        assertFalse(belowMinimum(installed = 11_500_899, min = 11_500_899))
        assertFalse(belowMinimum(installed = 11_501_399, min = 11_500_899))
    }

    @Test
    fun withNoMinimumNobodyIsBelow() {
        assertFalse(belowMinimum(installed = 11_500_799, min = 0))
        assertFalse(belowMinimum(installed = 1, min = 0))
    }

    @Test
    fun readsTheMinimumFromTheFile() {
        assertEquals(0, parseMinVersion("""{"min": 0}"""))
        assertEquals(11_500_899, parseMinVersion("""{"min": 11500899, "later": true}"""))
    }

    @Test
    fun anythingElseIsNotAMinimum() {
        assertNull(parseMinVersion("<html>Sign in to the wifi</html>"))
        assertNull(parseMinVersion("{}"))
        assertNull(parseMinVersion("""{"min": "soon"}"""))
        assertNull(parseMinVersion(""))
    }

    @Test
    fun audit02B3_aFailedAttemptIsRetriedAfterAnHour() {
        val now = 1_800_000_000_000L
        val hour = MIN_VERSION_RETRY_MS
        assertTrue(minVersionDue(savedAt = 0, askedAt = 0, failed = false, now = now))
        assertFalse(minVersionDue(savedAt = 0, askedAt = now - hour + 1, failed = true, now = now))
        assertTrue(minVersionDue(savedAt = 0, askedAt = now - hour, failed = true, now = now))
        // El que salió bien espera el día completo, también si quedó guardado de antes de abrir la app.
        assertFalse(minVersionDue(savedAt = 0, askedAt = now - hour, failed = false, now = now))
        assertFalse(minVersionDue(savedAt = now - 23 * hour, askedAt = 0, failed = false, now = now))
        assertTrue(minVersionDue(savedAt = now - 24 * hour, askedAt = now - 24 * hour, failed = false, now = now))
        // El reloj regresó: se vuelve a preguntar.
        assertTrue(minVersionDue(savedAt = now + hour, askedAt = now + hour, failed = false, now = now))
    }

    @Test
    fun aDownloadOverTheLimitIsRejected() {
        val out = ByteArrayOutputStream()
        copyAtMost(ByteArrayInputStream(ByteArray(MIN_VERSION_MAX_BYTES)), out, MIN_VERSION_MAX_BYTES)
        assertEquals(MIN_VERSION_MAX_BYTES, out.size())
        assertThrows(IOException::class.java) {
            copyAtMost(ByteArrayInputStream(ByteArray(MIN_VERSION_MAX_BYTES + 1)), ByteArrayOutputStream(), MIN_VERSION_MAX_BYTES)
        }
    }
}
