package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioReturnTest {
    private fun run(back: Boolean, opened: Opened = Opened.OVER, returns: Boolean = true): Pair<Boolean, List<String>> {
        val calls = mutableListOf<String>()
        val result = openRadioOrStay(
            back,
            openOver = { calls += "over"; returns },
            cancelReturn = { calls += "cancel" },
            stay = { calls += "stay"; opened },
            markStarted = { calls += "started" },
        )
        return result to calls
    }

    // Reporte 4B96C1 (Mi Radio de Xiaomi): con «Regresar a LiteDash al abrirla» apagado, la radio se abre y se queda;
    // nunca se arma el regreso y un regreso pendiente de antes se cancela ANTES de abrirla.
    @Test
    fun report4B96C1_withoutReturnTheRadioOpensAndStays() {
        val (back, calls) = run(back = false)
        assertFalse(back)
        assertEquals("cancel", calls.first())
        assertFalse("over" in calls)
        assertEquals(listOf("cancel", "stay", "started"), calls)
    }

    // Auditoría 1.12.1 (bloque 09, A1): apagado, la radio que quedó encima se marca sonando como en el regreso (si no,
    // el widget mostraba ▶ y #17 no sabía que sonaba); si no se abrió o quedó a un lado, no.
    @Test
    fun withoutReturnTheProfileIsMarkedOnlyIfItOpenedOver() {
        assertEquals(listOf("cancel", "stay"), run(back = false, opened = Opened.NONE).second)
        assertEquals(listOf("cancel", "stay"), run(back = false, opened = Opened.BESIDE).second)
    }

    // Prendido (de fábrica): se abre encima y regresa como siempre; nada de lo de «quedarse» corre.
    @Test
    fun report4B96C1_withReturnTheRadioOpensOverAndComesBack() {
        val (back, calls) = run(back = true)
        assertTrue(back)
        assertEquals(listOf("over"), calls)
        // Si no quedó encima (a un lado), no regresa; sigue sin tocar lo de quedarse.
        val (besideBack, besideCalls) = run(back = true, returns = false)
        assertFalse(besideBack)
        assertEquals(listOf("over"), besideCalls)
    }
}
