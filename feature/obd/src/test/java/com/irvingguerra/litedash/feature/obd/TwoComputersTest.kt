package com.irvingguerra.litedash.feature.obd

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** El motor y la caja contestan a la vez: los códigos de uno no se pierden ni se revuelven con los del otro. */
class TwoComputersTest {
    private val engine = listOf("P0133", "P0420", "P0171", "P0300")
    private val long = listOf("00A", "0:430401330420", "1:01710300AAAAAA")

    @Test
    fun shortAnswerNeverHidesOrInventsCodes() {
        for (at in 0..long.size) {
            val lines = long.toMutableList().apply { add(at, "4300") }
            assertEquals("4300 en el lugar $at", engine, parseTroubleCodes("03", lines))
        }
    }

    @Test
    fun shortAnswerWithItsOwnCodeIsAdded() {
        assertEquals(engine + "P0700", parseTroubleCodes("03", long + "43010700"))
        assertEquals(listOf("P0700") + engine, parseTroubleCodes("03", listOf("43010700") + long).sortedBy { it != "P0700" })
    }

    @Test
    fun oneAfterTheOtherAreBothRead() {
        val gearbox = listOf("008", "0:430307000715", "1:0720AAAAAAAAAA")
        assertEquals(engine + listOf("P0700", "P0715", "P0720"), parseTroubleCodes("03", long + gearbox))
    }

    @Test
    fun interleavedWithoutHeadersKeepsOnlyWhatIsSure() {
        val lines = listOf("00A", "0:430401330420", "00A", "0:430407000715", "1:07200730AAAAAA", "1:01710300AAAAAA")
        assertEquals(listOf("P0133", "P0420", "P0700", "P0715"), parseTroubleCodes("03", lines))
    }

    @Test
    fun withHeadersEachComputerIsReadApart() {
        val lines = listOf("7E8100A430401330420", "7E9100A430407000715", "7E92107200730AAAAAA", "7E82101710300AAAAAA", "7EA024300")
        assertEquals(engine + listOf("P0700", "P0715", "P0720", "P0730"), parseTroubleCodes("03", lines))
        val wide = lines.map { "18DAF1" + mapOf("7E8" to "10", "7E9" to "18", "7EA" to "28")[it.take(3)] + it.drop(3) }
        assertEquals(engine + listOf("P0700", "P0715", "P0720", "P0730"), parseTroubleCodes("03", wide))
    }

    @Test
    fun aLostFrameInventsNothing() {
        // Cinco códigos en tres tramas y falta la de en medio.
        val lines = listOf("00C", "0:430501330420", "2:0300AAAAAAAAAA")
        assertEquals(listOf("P0133", "P0420"), parseTroubleCodes("03", lines))
    }

    @Test
    fun aComputerThatAsksToWaitIsStillRead() {
        val lines = listOf("7E8037F0378", "7E8100A430401330420", "7E82101710300AAAAAA")
        assertEquals(engine, parseTroubleCodes("03", lines))
        assertEquals(engine, parseTroubleCodes("03", listOf("7F0378") + long))
    }

    private val mixed = "00A\r0:430401330420\r00A\r0:430407000715\r1:07200730AAAAAA\r1:01710300AAAAAA\r\r>"
    private val named = "7E8100A430401330420\r7E9100A430407000715\r7E92107200730AAAAAA\r7E82101710300AAAAAA\r\r>"

    @Test
    fun mixedAnswersAreAskedAgainWithHeadersAndRestored() {
        var headers = false
        val car = Car { c ->
            when (c) {
                "ATH1" -> { headers = true; "OK\r>" }
                "ATH0" -> { headers = false; "OK\r>" }
                else -> if (headers) named else mixed
            }
        }
        assertEquals((engine + listOf("P0700", "P0715", "P0720", "P0730")).toSet(), car.elm().troubleCodes("03").toSet())
        assertEquals(listOf("03", "ATH1", "03", "ATH0"), car.sent)
        assertFalse(headers)
    }

    @Test
    fun oneComputerIsAskedOnlyOnce() {
        val car = Car { "00A\r0:430401330420\r1:01710300AAAAAA\r\r>" }
        assertEquals(engine, car.elm().troubleCodes("03"))
        assertEquals(listOf("03"), car.sent)
    }

    @Test
    fun adapterWithoutHeadersKeepsTheSureCodes() {
        val car = Car { c -> if (c == "ATH1") "?\r>" else if (c == "ATH0") "OK\r>" else mixed }
        assertEquals(listOf("P0133", "P0420", "P0700", "P0715"), car.elm().troubleCodes("03"))
    }

    @Test
    fun silentSecondAskKeepsTheSureCodesAndRestores() {
        var asked = 0
        val car = Car { c -> if (c == "03" && ++asked == 2) null else if (c == "03") mixed else "OK\r>" }
        assertEquals(listOf("P0133", "P0420", "P0700", "P0715"), car.elm().troubleCodes("03"))
        assertEquals("ATH0", car.sent.last())
    }

    @Test
    fun serialNumberOfTwoComputers() {
        val vin = listOf("014", "0:490201314731", "1:4A433534343452", "2:37323532333637")
        assertEquals("1G1JC5444R7252367", parseVin(vin.flatMap { listOf(it, it) }))
        // Dos distintos y revueltos: mejor ninguno que uno inventado.
        val other = listOf("014", "0:490201334731", "1:4A433534343453", "2:37323532333638")
        assertNull(parseVin(vin.zip(other).flatMap { it.toList() }))
    }

    private class Car(private val answer: (String) -> String?) : ElmLink {
        val sent = mutableListOf<String>()
        private var reply = ByteArrayInputStream(ByteArray(0))
        private val line = StringBuilder()
        private var clock = 0L
        override val input = object : InputStream() {
            override fun read() = reply.read()
            override fun available() = reply.available()
        }
        override val output = object : OutputStream() {
            override fun write(b: Int) {
                if (b != '\r'.code) return run { line.append(b.toChar()) }
                val cmd = line.toString().also { line.clear() }
                sent += cmd
                reply = ByteArrayInputStream((answer(cmd) ?: "").toByteArray())
            }
        }
        override fun close() {}
        fun elm() = Elm327(this, now = { if (reply.available() == 0) clock += 1_000; clock })
    }
}
