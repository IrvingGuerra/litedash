package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopCarDataTest {
    private val gauges = TOP_CAR_DATA_ORDER.filter { it != TOP_ENGINE_HOURS }
    private val a = gauges[0]
    private val b = gauges[1]
    private val c = gauges[2]

    @Test
    fun audit02A2_elTercerDatoQuitaLasHorasEscondidas() {
        val chosen = listOf(a, b, TOP_ENGINE_HOURS)
        assertTrue(topHoursHidden(chosen, hoursOn = false))
        val next = toggleTopCarData(chosen, c, hoursOn = false)
        assertEquals(listOf(a, b, c), next)
        assertFalse(topHoursHidden(next, hoursOn = false))
    }

    @Test
    fun audit02A2_conLugarLasHorasEscondidasSeQuedan() {
        assertEquals(listOf(a, b, TOP_ENGINE_HOURS), toggleTopCarData(listOf(a, TOP_ENGINE_HOURS), b, hoursOn = false))
        // Quitar un dato no las toca.
        assertEquals(listOf(a, TOP_ENGINE_HOURS), toggleTopCarData(listOf(a, b, TOP_ENGINE_HOURS), b, hoursOn = false))
    }

    @Test
    fun audit02A2_conElHorometroPrendidoNadaCambia() {
        assertFalse(topHoursHidden(listOf(a, TOP_ENGINE_HOURS), hoursOn = true))
        // En el orden de los medidores, no en el de los toques.
        assertEquals(listOf(a, b, TOP_ENGINE_HOURS), toggleTopCarData(listOf(b, TOP_ENGINE_HOURS), a, hoursOn = true))
        assertEquals(listOf(a), toggleTopCarData(listOf(a, TOP_ENGINE_HOURS), TOP_ENGINE_HOURS, hoursOn = true))
    }
}
