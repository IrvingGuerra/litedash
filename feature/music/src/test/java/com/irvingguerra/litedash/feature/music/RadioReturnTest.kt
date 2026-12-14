package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioReturnTest {
    // Reporte 4B96C1 (Mi Radio de Xiaomi): con «Regresar a LiteDash al abrirla» apagado, la radio se abre y se queda;
    // nunca se arma el regreso.
    @Test
    fun report4B96C1_withoutReturnTheRadioOpensAndStays() {
        val calls = mutableListOf<String>()
        val back = openRadioOrStay(false, openOver = { calls += "over"; true }, stay = { calls += "stay" })
        assertFalse(back)
        assertEquals(listOf("stay"), calls)
    }

    // Prendido (de fábrica): se abre encima y regresa como siempre.
    @Test
    fun report4B96C1_withReturnTheRadioOpensOverAndComesBack() {
        val calls = mutableListOf<String>()
        val back = openRadioOrStay(true, openOver = { calls += "over"; true }, stay = { calls += "stay" })
        assertTrue(back)
        assertEquals(listOf("over"), calls)
    }
}
