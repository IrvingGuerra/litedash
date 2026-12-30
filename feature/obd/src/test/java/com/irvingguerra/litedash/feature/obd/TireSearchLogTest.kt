package com.irvingguerra.litedash.feature.obd

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reportes 47E1AC y 4C6E15: «las llantas por OBD no sirven», y el reporte no decía la marca ni qué contestó cada receta. */
class TireSearchLogTest {
    /** Un adaptador de mentiras: a cada orden contesta lo que diga [answer]; null = se queda callado. */
    private class Scripted(private val answer: (String) -> String?) : ElmLink {
        private var reply = ByteArrayInputStream(ByteArray(0))
        private val line = StringBuilder()
        private var clock = 0L
        val sent = mutableListOf<String>()
        override val input = object : InputStream() {
            override fun read() = reply.read()
            override fun available() = reply.available()
        }
        override val output = object : OutputStream() {
            override fun write(b: Int) {
                if (b != '\r'.code) return run { line.append(b.toChar()) }
                val cmd = line.toString().also { line.clear() }
                sent += cmd
                reply = ByteArrayInputStream(answer(cmd).orEmpty().toByteArray())
            }
        }
        override fun close() {}
        fun elm() = Elm327(this, now = { if (reply.available() == 0) clock += 1_000; clock })
    }

    private fun recipe(id: String) = TireProfiles.first { it.id == id }

    @Test
    fun report4C6E15_reportSaysWhatEachRecipeAnswered() {
        val answers = mapOf(
            // Mitsubishi: la primera sí y la segunda no.
            "2123" to "6123000102030405060708090A0B0C0D\r>", "2126" to "NO DATA\r>",
            "220E26" to "7F 22 78\r7F 22 31\r>",
            "2130" to "NO DATA\r>",
            "22C00B" to null,
            "225005" to "?\r>",
            "222813" to "62 28 13 02 80\r>", "222814" to "62 28 14 02 80\r>", "222816" to "62 28 16 02 80\r>", "222815" to "62 28 15 02 80\r>",
            "22A0F1" to "CAN ERROR\r>",
        )
        // Un clon que no conoce el direccionamiento extendido de Toyota.
        val link = Scripted { cmd -> if (cmd == "ATCEA2A" || cmd == "ATTA2A") "?\r>" else if (cmd in answers) answers[cmd] else "OK\r>" }
        val elm = link.elm()
        val log = TireSearchLog()
        log.begin(1, "JTDBR32E0", keep = null)
        for (id in listOf("Mitsubishi", "Nissan / Mitsubishi", "Toyota / Lexus", "Hyundai / Kia", "GM", "Ford", "Jeep")) {
            runCatching { askRecipe(elm, recipe(id), "A6", log) }
        }
        recipe("Jeep Renegade").skipReason("JTDBR32E0", bodyNetwork = false, wide = false)?.let { log.note("Jeep Renegade", it) }

        assertEquals(
            "marca del VIN=JTD, búsqueda=1/3, siguiente en=214 s, recetas=[" +
                "Mitsubishi: NO DATA en 2126, 612300010203040506070809; " +
                "Nissan / Mitsubishi: 7F 31, 7F22787F2231; " +
                "Toyota / Lexus: NO DATA, adaptador ? ATCEA2A ATTA2A; " +
                "Hyundai / Kia: timeout; " +
                "GM: ?; " +
                "Ford: ok, 6228130280; " +
                "Jeep: CANERROR; " +
                "Jeep Renegade: skipped (other network)]",
            log.describe(vin = null, nextMs = 214_500),
        )

        // El motor en 29 bits, y un auto que ni siquiera usa CAN.
        assertEquals("skipped (29-bit)", recipe("GM").skipReason(null, bodyNetwork = true, wide = true))
        log.skipAll("non-CAN, ATDPN=A3")
        assertTrue(log.describe(null, null).endsWith("recetas=[skipped (non-CAN, ATDPN=A3)]"))
    }

    @Test
    fun report4C6E15_theSearchItselfAsksTheSame() {
        // Anotar no cambia las órdenes que salen ni lo que se regresa.
        val answer = { cmd: String -> if (cmd == "22C00B") "62C00B0102\r>" else "OK\r>" }
        val p = recipe("Hyundai / Kia")
        val plain = Scripted(answer)
        val logged = Scripted(answer)
        val expected = plain.elm().module(p.setup, p.requests, restoreFor(p, "A6"))
        val got = askRecipe(logged.elm(), p, "A6", TireSearchLog())
        assertEquals(plain.sent, logged.sent)
        assertEquals(expected.map { it?.toList() }, got.map { it?.toList() })
    }

    @Test
    fun report4C6E15_skippedIsExactlyWhatTheSearchLeavesOut() {
        for (vin in listOf(null, "ZACCJABT0FPB00000", "JTDBR32E0")) for (body in listOf(false, true)) for (wide in listOf(false, true)) {
            assertEquals(ordered(vin, body, wide).toSet(), TireProfiles.filter { it.skipReason(vin, body, wide) == null }.toSet())
        }
    }

    @Test
    fun report4C6E15_onlyTheMakerPrefixOfTheVinIsWritten() {
        val vin = "5YFBURHE1EP123456"
        val log = TireSearchLog()
        log.begin(1, vin, keep = null)
        assertTrue("marca del VIN=5YF," in log.describe(vin, null))
        assertFalse(vin.take(4) in log.describe(vin, null))
        // Leído después de la búsqueda, igual.
        log.begin(1, null, keep = null)
        assertTrue("marca del VIN=5YF," in log.describe(vin, null))
        assertFalse(vin.take(4) in log.describe(vin, null))

        // La respuesta del VIN que llega tarde, en lugar de la de una receta: no se copia la serie.
        val hex = vin.map { "%02X".format(it.code) }.joinToString("")
        val late = listOf("014", "0:490201" + hex.take(6), "1:" + hex.substring(6, 20), "2:" + hex.substring(20))
        assertEquals("490201", rawReply("2130", late))
        assertEquals(hex.substring(20).take(6), rawReply("2130", listOf("2:" + hex.substring(20))))
        assertNull(rawReply("2130", listOf("NODATA")))
    }

    @Test
    fun report47E1AC_reportSaysTheSearchRound() {
        val log = TireSearchLog()
        assertEquals("marca del VIN=-, búsqueda=0/3, siguiente en=-, recetas=[-]", log.describe(null, null))
        log.begin(1, null, keep = null)
        log.note("GM", "NO DATA")
        log.note("Ford", "timeout")
        // La vuelta nueva empieza limpia, menos la receta conocida que se acaba de probar.
        log.begin(2, null, keep = "GM")
        assertEquals("marca del VIN=-, búsqueda=2/3, siguiente en=299 s, recetas=[GM: NO DATA]", log.describe(null, nextTireSearchMs(2, 1_000, answered = false)))

        assertNull(nextTireSearchMs(0, 0, answered = false))
        assertEquals(0L, nextTireSearchMs(1, Long.MAX_VALUE / 2, answered = false))
        assertNull(nextTireSearchMs(1, 0, answered = true))
        assertNull(nextTireSearchMs(ObdTiming.TIRE_SEARCHES, 0, answered = false))
    }
}
