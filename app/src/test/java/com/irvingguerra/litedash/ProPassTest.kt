package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Qué hace la pantalla con el pase de la cuenta y qué dice de él en el reporte. */
class ProPassTest {
    private val until = 1_800_000_000_000L

    @Test
    fun aGoodPassIsKept_aBadOneDoesNotReplaceIt_andEmptyRemovesIt() {
        assertEquals("new" to "a", ProPass.kept("old", "a", valid = true, arrived = "new", account = "a", good = true))
        assertEquals("new" to null, ProPass.kept("old", "a", valid = true, arrived = "new", account = "", good = true))
        assertEquals("old" to "a", ProPass.kept("old", "a", valid = true, arrived = "bad", account = "b", good = false))
        assertEquals(null to null, ProPass.kept(null, null, valid = false, arrived = "bad", account = "a", good = false))
        assertEquals(null to null, ProPass.kept("old", "a", valid = true, arrived = "", account = "a", good = false))
        // Un pase que trajo un Connect que aún no dice su cuenta se quita como siempre.
        assertEquals(null to null, ProPass.kept("old", null, valid = true, arrived = "", account = "", good = false))
        assertEquals(null to null, ProPass.kept("old", null, valid = true, arrived = "", account = "b", good = false))
    }

    /** Auditoría 1.15.7 (13, duda 2): el celular de otra cuenta, sin Pro, no le apaga el Pro a quien lo compró. */
    @Test
    fun audit13_anotherAccountWithoutProDoesNotRemoveAValidPass() {
        assertEquals("old" to "a", ProPass.kept("old", "a", valid = true, arrived = "", account = "b", good = false))
        assertEquals("old" to "a", ProPass.kept("old", "a", valid = true, arrived = "", account = "", good = false))
        // Ya vencido no hay nada que cuidar.
        assertEquals(null to null, ProPass.kept("old", "a", valid = false, arrived = "", account = "b", good = false))
        // Y el pase bueno de la otra cuenta sí entra.
        assertEquals("new" to "b", ProPass.kept("old", "a", valid = true, arrived = "new", account = "b", good = true))
    }

    @Test
    fun itExpiresAtItsDate() {
        assertTrue(ProPass.valid(until, until - 1))
        assertFalse(ProPass.valid(until, until))
        assertFalse(ProPass.valid(null, 0))
    }

    @Test
    fun audit05A4_theReportSaysWhereProComesFrom() {
        val day = "2027-01-1[45]"
        assertTrue(ProPass.describe(until, valid = true, rejected = false, code = false).matches(Regex("Pro: cuenta=sí \\(hasta $day\\); código=no")))
        assertTrue(ProPass.describe(until, valid = false, rejected = false, code = true).matches(Regex("Pro: cuenta=vencido \\($day\\); código=sí")))
        assertEquals("Pro: cuenta=no; código=no", ProPass.describe(null, valid = false, rejected = false, code = false))
        assertEquals("Pro: cuenta=no, el último pase que llegó no era bueno; código=no", ProPass.describe(null, valid = false, rejected = true, code = false))
    }
}
