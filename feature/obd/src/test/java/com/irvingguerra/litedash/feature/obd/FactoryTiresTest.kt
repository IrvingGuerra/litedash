package com.irvingguerra.litedash.feature.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Con respuestas crudas de capturas reales (OBDb) tal como las entrega el adaptador. */
class FactoryTiresTest {
    private fun profile(id: String) = TireProfiles.first { it.id == id }
    private fun bytes(request: String, vararg lines: String) = parseModuleReply(request, lines.toList())!!

    @Test fun mitsubishi_outlander_sport_2012() {
        // 61 23 00 C2 0D B9 F3 83 01 96 96 4D 0F: d[8] = 150 → 30 psi; d[9] = 77 → 27 °C.
        val d = bytes("2123", "00D", "0:612300C20DB9", "1:F3830196964D0F")
        val v = profile("Mitsubishi").decode(List(4) { d })
        assertEquals(30f * 6.89476f, v.kpa[0]!!, 0.1f)
        assertEquals(27f, v.tempC[0])
    }

    @Test fun toyota_camry_2015() {
        // 61 30 00 00 00 B1 …: la trasera derecha (d[3]) = 177/58 − 0.5 = 2.55 bar; 0 = sin dato.
        val d = bytes("2130", "007", "0:61300000 00B1".replace(" ", ""), "1:00")
        val v = profile("Toyota / Lexus").decode(listOf(d))
        assertNull(v.kpa[0])
        assertEquals(255.17f, v.kpa[3]!!, 0.1f)
    }

    @Test fun ford_escape_2015() {
        // 62 28 13 03 00 → 768/20 = 38.4 psi.
        val v = profile("Ford").decode(List(4) { bytes("222813", "6228130300") })
        assertEquals(38.4f * 6.89476f, v.kpa[0]!!, 0.1f)
    }

    @Test fun gm_equinox_2017() {
        // 62 50 05 0F 4C → 3916/16 = 244.75 kPa.
        val v = profile("GM").decode(List(4) { bytes("225005", "6250050F4C") })
        assertEquals(244.75f, v.kpa[0]!!, 0.01f)
    }

    @Test fun vin_primero() = assertEquals("Mitsubishi", ordered("JA32W8FV0AU000123", bodyNetwork = true).first().id)

    @Test fun sin_vin_el_orden_de_siempre() = assertEquals(TireProfiles.filterNot { it.otherBus }, ordered(null, bodyNetwork = true))

    @Test fun nissan_las_dos() {
        // 62 0E 26 8C → 140/4 = 35 psi; 62 02 01 80 → 128/4 = 32 psi.
        val new = profile("Nissan / Mitsubishi").decode(List(4) { bytes("220E26", "620E268C") })
        assertEquals(35f * 6.89476f, new.kpa[0]!!, 0.1f)
        val old = profile("Nissan").decode(List(4) { bytes("220201", "62020180") })
        assertEquals(32f * 6.89476f, old.kpa[3]!!, 0.1f)
    }

    @Test fun hyundai_kia_los_dos_acomodos() {
        val p = profile("Hyundai / Kia")
        // Paso 4 (Kona ≤2023): 18 bytes, presión en d[4], d[8]…; 175/5 = 35 psi y 75 − 50 = 25 °C.
        val four = IntArray(18).also { d -> for (i in 0 until 4) { d[4 + i * 4] = 175; d[5 + i * 4] = 75 } }
        val v4 = p.decode(listOf(four))
        assertEquals(35f * 6.89476f, v4.kpa[3]!!, 0.1f)
        assertEquals(25f, v4.tempC[3])
        // Paso 5 (2024+): 21 bytes, presión en d[4], d[9]…
        val five = IntArray(21).also { d -> for (i in 0 until 4) { d[4 + i * 5] = 170; d[5 + i * 5] = 70 } }
        val v5 = p.decode(listOf(five))
        assertEquals(34f * 6.89476f, v5.kpa[3]!!, 0.1f)
        assertEquals(20f, v5.tempC[3])
    }

    @Test fun mazda_presion_y_temperatura() {
        // Ocho peticiones: las cuatro presiones (150/5 = 30 psi) y luego las cuatro temperaturas (80 − 50).
        val replies = List(4) { bytes("22D922", "62D92296") } + List(4) { bytes("22D926", "62D92650") }
        val v = profile("Mazda").decode(replies)
        assertEquals(30f * 6.89476f, v.kpa[0]!!, 0.1f)
        assertEquals(30f, v.tempC[3])
    }

    @Test fun subaru_en_su_orden() {
        // Vienen trasera izq., trasera der., delantera der., delantera izq.: d = [RL, RR, FR, FL].
        val d = bytes("221022", "621022A0A5AAAF")
        val v = profile("Subaru").decode(listOf(d))
        assertEquals(listOf(0xAF, 0xAA, 0xA0, 0xA5).map { it / 5f * 6.894757f }, v.kpa)
    }

    @Test fun jeep_481_capturas_reales_de_obdb() {
        // Grand Cherokee (presión en d[0] × 0.398 psi) y Wrangler JL / Gladiator (d[1] ÷ 4 psi): cada captura en las cuatro.
        val p = profile("Jeep")
        val rows = java.io.File("src/test/resources/jeep-tpms-obdb.tsv").readLines().filterNot { it.startsWith("#") }
        assertEquals(481, rows.size)
        for (row in rows) {
            val (car, lines, psi, temp) = row.split("\t")
            val d = parseModuleReply("22" + car.takeLast(4), lines.split("|"))!!
            val v = p.decode(List(4) { d })
            val want = psi.toFloat()
            if (want == 0f) assertNull(car, v.kpa[0]) else assertEquals(car, want * 6.89476f, v.kpa[0]!!, 0.5f)
            val t = temp.toFloat()
            if (t == -50f) assertNull(car, v.tempC[0]) else assertEquals(car, t, v.tempC[0])
        }
    }

    @Test fun jeep_primero_con_su_vin() = assertEquals("Jeep", ordered("1C4HJXDG5JW000123", bodyNetwork = true).first().id)

    @Test fun renegade_2016_contra_el_tablero() {
        // Captura real (vLinker, ATSPB/ATCP18, RFHUB 18DAC7F1): tablero 2.3/2.3/2.1/2.3 bar con −1 °C afuera.
        val raw = listOf(
            "2240B1" to listOf("00B", "0:6240B1090200", "1:003A0183DC0200"),
            "2240B2" to listOf("00B", "0:6240B2090200", "1:00390183DC0200"),
            "2240B3" to listOf("00B", "0:6240B3082600", "1:00370183DC2600"),
            "2240B4" to listOf("00B", "0:6240B408CB00", "1:00360182DCCB00"),
        )
        val v = profile("Jeep Renegade").decode(raw.map { (r, l) -> parseModuleReply(r, l)!! })
        assertEquals(listOf(230.6f, 230.6f, 208.6f, 225.1f), v.kpa.map { Math.round(it!! * 10) / 10f })
        assertEquals(listOf(-2f, -3f, -5f, -6f), v.tempC)
    }

    // D#93: con un ELM327 común la receta de la red de carrocería preguntaría por la red del motor: sin el interruptor
    // nunca se prueba, ni con el VIN del Renegade.
    @Test fun d93_renegade_solo_con_el_interruptor() {
        assertEquals(false, ordered("1C4BU0000GP000123", bodyNetwork = false).any { it.otherBus })
        assertEquals(false, ordered("ZACCJABT0GP000123", bodyNetwork = false).any { it.otherBus })
        assertEquals(true, bodyNetworkCar("1C4BU0000GP000123"))
        assertEquals(false, bodyNetworkCar("1C4HJXDG5JW000123"))
        assertEquals(false, bodyNetworkCar(null))
    }

    // D#93 (reporte A1A386): el motor del Renegade habla CAN de 29 bits ("A7"); la 1.12.0 lo daba por «sin llantas» antes
    // de probar su receta. Ahí solo se prueba la de otra red y al terminar se regresa al motor con su encabezado de 29.
    @Test fun d93_renegade_con_el_motor_en_29_bits() {
        assertEquals(true, canEngine("A7"))
        assertEquals(true, wideEngine("A7"))
        assertEquals(false, wideEngine("A6"))
        assertEquals(false, canEngine("A3"))
        assertEquals(listOf("Jeep Renegade"), ordered("1C4BU0000GP000123", bodyNetwork = true, wide = true).map { it.id })
        assertEquals(emptyList<TireProfile>(), ordered("1C4BU0000GP000123", bodyNetwork = false, wide = true))
        assertEquals(emptyList<TireProfile>(), ordered("JA32W8FV0AU000123", bodyNetwork = true, wide = true))
        assertEquals(
            listOf("ATSP7", "ATCP18", "ATSHDB33F1") + RESTORE_ENGINE.drop(1),
            restoreFor(profile("Jeep Renegade"), "A7"),
        )
    }

    @Test fun renegade_rechazo_del_modulo_no_cuenta() = assertNull(parseModuleReply("2240B1", listOf("7F2231")))

    @Test fun renegade_solo_con_su_vin() {
        assertEquals(false, ordered(null, bodyNetwork = true).any { it.id == "Jeep Renegade" })
        assertEquals(false, ordered("1C4HJXDG5JW000123", bodyNetwork = true).any { it.id == "Jeep Renegade" })
        assertEquals(false, ordered("JA32W8FV0AU000123", bodyNetwork = true).any { it.id == "Jeep Renegade" })
        assertEquals(true, ordered("1C4BU0000GP000123", bodyNetwork = true).take(2).any { it.id == "Jeep Renegade" })
        assertEquals(true, ordered("ZACCJABT0GP000123", bodyNetwork = true).first().id == "Jeep Renegade")
    }

    @Test fun renegade_regresa_al_protocolo_del_motor() {
        val r = profile("Jeep Renegade")
        assertEquals(listOf("ATSP6", "ATCP18") + RESTORE_ENGINE, restoreFor(r, "A6"))
        assertEquals(listOf("ATSP8", "ATCP18") + RESTORE_ENGINE, restoreFor(r, "8"))
        assertEquals("ATSP0", restoreFor(r, null).first())
        assertEquals(RESTORE_ENGINE, restoreFor(profile("Jeep"), "A6"))
    }
}
