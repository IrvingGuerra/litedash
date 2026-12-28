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
        assertEquals("new", ProPass.kept("old", "new", good = true))
        assertEquals("old", ProPass.kept("old", "bad", good = false))
        assertNull(ProPass.kept(null, "bad", good = false))
        assertNull(ProPass.kept("old", "", good = false))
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
