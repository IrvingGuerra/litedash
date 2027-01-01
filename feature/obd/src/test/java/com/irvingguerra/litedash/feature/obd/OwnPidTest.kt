package com.irvingguerra.litedash.feature.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnPidTest {
    @Test fun theSignalSurvivesAnyName() {
        for (name in listOf("Transmisión", "a;b=c:d", "50% más + 1", "own:x", "油温", "x")) {
            val signal = ownSignal(name)
            assertTrue(signal, signal.none { it in ";=, \t\n" })
            assertEquals(name, ownSignalName(signal))
        }
        assertNull(ownSignalName("rpm"))
        // Un acomodo dañado no truena.
        assertEquals("%ZZ", ownSignalName("own:%ZZ"))
    }

    private fun value(formula: String, vararg bytes: Int) = Formula.parse(formula)?.value(bytes)

    @Test
    fun onlyReadingServicesWithTheirExactLength() {
        assertEquals("22F40D", ownCommand("22 f4 0d"))
        assertEquals("010C", ownCommand("010c"))
        assertEquals("2101", ownCommand("2101"))
        assertEquals("0902", ownCommand("0902"))
        // Borrar códigos, escribir, mover actuadores, sesiones y órdenes del adaptador: nunca.
        for (bad in listOf("04", "0400", "2EF40D01", "2F1234", "3101FF", "1003", "1101", "ATZ", "ATSH7E0", "22F4", "22F40D00", "01", "010C0D", "", "ZZ")) {
            assertNull(bad, ownCommand(bad))
        }
    }

    @Test
    fun formulasLikeTheUsualOnes() {
        assertEquals(1000f, value("(A*256+B)/4", 0x0F, 0xA0))
        assertEquals(50f, value("A-40", 90))
        assertEquals(12.5f, value("a * 0,5", 25))
        assertEquals(-1f, value("SIGNED(A)", 0xFF))
        assertEquals(1f, value("{A:3}", 0b1000))
        assertEquals(0f, value("{A:2}", 0b1000))
        assertEquals(3f, value("(A&15)>>2", 0xFC))
        assertEquals(7f, value("ABS(A-B)", 3, 10))
        assertEquals(7f, value("1+2*3"))
        assertEquals(-4f, value("-(A)+1", 5))
        assertEquals(9f, value("AA", *IntArray(27) { if (it == 26) 9 else 0 }))
    }

    @Test
    fun whatIsNotAFormula() {
        for (bad in listOf("", "A+", "(A", "A)", "FOO(A)", "A**B", "{A:9}", "{A}", "1..2", "ABC", "A B +", "x".repeat(300))) {
            assertNull(bad, Formula.parse(bad))
        }
        assertNull(Formula.parse("(".repeat(60) + "A" + ")".repeat(60)))
    }

    @Test
    fun missingBytesOrNotANumberGiveNoValue() {
        assertNull(value("A+B", 1))
        assertNull(value("A/B", 1, 0))
    }

    @Test
    fun audit03A7_bitsOfSomethingThatIsNotANumberGiveNoValue() {
        for (bad in listOf("(A/0)&255", "255&(A/0)", "(A/0)|1", "1|(0/0)", "(A/0)<<1", "1<<(A/0)", "(A/0)>>1", "1>>(0/0)", "SIGNED(A/0)", "SIGNED(0/0)")) {
            assertNull(bad, value(bad, 5))
        }
        // Lo demás sigue igual.
        assertEquals(5f, value("A&255", 5))
        assertEquals(20f, value("A<<2", 5))
        assertEquals(-128f, value("SIGNED(A)", 0x80))
    }

    @Test
    fun audit03A6_aFormulaWithTheSavingSeparatorsIsRejected() {
        for (bad in listOf("A\n-40", "A\u001F-40")) {
            assertEquals(OwnProblem.FORMULA, ownProblem(OwnPid("x", "015C", bad, "")))
            assertFalse(ownFormulaOk(bad))
        }
        assertTrue(ownFormulaOk("A - 40"))
    }

    @Test
    fun repliesFromTheCar() {
        val p = OwnPid("Transmisión", "22F40D", "A-40", "°C")
        val ok = ownResult(p, listOf("62F40D5A"))
        assertTrue(ok is OwnResult.Value)
        assertEquals(50f, (ok as OwnResult.Value).value)
        assertTrue(ownResult(p, listOf("7F2231")) is OwnResult.Rejected)
        assertTrue(ownResult(p, listOf("NODATA")) is OwnResult.Silent)
        assertTrue(ownResult(p, listOf("62F40D")) is OwnResult.NoValue)
        // Respuesta larga en varias tramas.
        val long = ownResult(OwnPid("x", "2101", "H", ""), listOf("00A", "0:610101020304", "1:05060708"))
        assertEquals(8f, (long as OwnResult.Value).value)
        assertTrue(ownResult(OwnPid("x", "04", "A", ""), listOf("44")) is OwnResult.Unavailable)
    }

    @Test
    fun savedAndReadBack() {
        val list = listOf(OwnPid("Aceite", "015C", "A-40", "°C"), OwnPid("Turbo", "22 12 34", "(A*256+B)/100", "bar"))
        assertEquals(list, decodeOwnPids(encodeOwnPids(list)))
        assertEquals(emptyList<OwnPid>(), decodeOwnPids(null))
        // Lo guardado que ya no pasa la revisión (un respaldo tocado a mano) no regresa.
        val tampered = encodeOwnPids(list).replace("015C", "04")
        assertEquals(listOf(list[1]), decodeOwnPids(tampered))
        assertNotNull(ownProblem(OwnPid("", "015C", "A", "")))
        assertEquals(OwnProblem.FORMULA, ownProblem(OwnPid("x", "015C", "A+", "")))
        assertEquals(OwnProblem.COMMAND, ownProblem(OwnPid("x", "2E0101", "A", "")))
        assertEquals("A=5A B=01", ownBytesText(intArrayOf(0x5A, 1)))
    }
}
