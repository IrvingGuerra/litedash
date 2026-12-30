package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeoutException

/** Issue #81 (Junsun V1 Pro, firmware TS): la línea del reporte sobre la radio de `com.ts.MainUI`. */
class TsRadioReportTest {
    private val main = TsRadioReport.MAIN_UI
    private val radio = TsRadioReport.SPEECH_RADIO

    @Test
    fun issue81_tsRadioLineSaysModeBandAndFrequency() {
        val values = mapOf(10 to 1, 33 to "FM1", 34 to "98,70\n")
        val line = TsRadioReport.line(
            listOf(
                main.name to TsRadioReport.answer(main, "com.ts.main.common.ITsCommon") { values[it.code] },
                radio.name to TsRadioReport.answer(radio, "com.ts.tsspeechlib.radio.ITsSpeechRadio") { if (it.code == 8) 1 else null },
            ),
        )
        assertEquals(
            "Radio TS: MainUI=com.ts.main.common.ITsCommon modo=1 banda=FM1 frecuencia=98,70 · " +
                "TsRadioService=com.ts.tsspeechlib.radio.ITsSpeechRadio estado=1",
            line,
        )
    }

    @Test
    fun issue81_onlyTheReadingCodesAreAsked() {
        assertEquals(listOf(10 to false, 33 to true, 34 to true), main.fields.map { it.code to it.text })
        assertEquals(listOf(8 to false), radio.fields.map { it.code to it.text })
    }

    @Test
    fun issue81_otherInterfaceIsNotCalled() {
        val asked = mutableListOf<Int>()
        for (service in listOf(main, radio)) {
            assertEquals("otra interfaz: com.other.IRadio", TsRadioReport.answer(service, "com.other.IRadio") { asked += it.code })
            assertEquals("otra interfaz: -", TsRadioReport.answer(service, null) { asked += it.code })
        }
        assertEquals("otra interfaz: " + "x".repeat(40), TsRadioReport.answer(main, "x".repeat(90)) { asked += it.code })
        assertEquals(emptyList<Int>(), asked)
    }

    @Test
    fun issue81_missingServiceIsSaidInOneWord() {
        assertEquals(
            "Radio TS: MainUI=sin servicio · TsRadioService=sin permiso",
            TsRadioReport.line(listOf(main.name to "sin servicio", radio.name to TsRadioReport.word(SecurityException("not exported")))),
        )
        // Una llamada que falla no se lleva a las demás.
        val said = TsRadioReport.answer(main, main.descriptor) {
            when (it.code) { 10 -> throw TimeoutException(); 33 -> throw IllegalStateException(); else -> "" }
        }
        assertEquals("com.ts.main.common.ITsCommon modo=no contestó banda=falló (IllegalStateException) frecuencia=-", said)
    }
}
