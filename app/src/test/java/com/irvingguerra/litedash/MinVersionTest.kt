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
    fun aDownloadOverTheLimitIsRejected() {
        val out = ByteArrayOutputStream()
        copyAtMost(ByteArrayInputStream(ByteArray(MIN_VERSION_MAX_BYTES)), out, MIN_VERSION_MAX_BYTES)
        assertEquals(MIN_VERSION_MAX_BYTES, out.size())
        assertThrows(IOException::class.java) {
            copyAtMost(ByteArrayInputStream(ByteArray(MIN_VERSION_MAX_BYTES + 1)), ByteArrayOutputStream(), MIN_VERSION_MAX_BYTES)
        }
    }
}
