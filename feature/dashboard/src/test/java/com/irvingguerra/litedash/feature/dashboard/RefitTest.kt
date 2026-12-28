package com.irvingguerra.litedash.feature.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefitTest {
    private val second = 1_000_000_000L

    /** Un Diseño puesto desde el celular con Ajustes abierto: el plazo empieza cuando el inicio se vuelve a ver. */
    @Test
    fun theWaitStartsWhenTheHomeIsMeasured() {
        val refit = Refit(0, Template.DESIGN_ZENITH)
        assertTrue(refit.waits(600 * second))
        assertTrue(refit.waits(602 * second))
        // Con el inicio a la vista, un cambio de cuadrícula de después ya no es por el Diseño.
        assertFalse(refit.waits(604 * second))
    }
}
