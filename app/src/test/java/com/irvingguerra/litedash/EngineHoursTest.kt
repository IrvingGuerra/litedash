package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineHoursTest {
    private val hour = 3_600_000L

    @Test
    fun soloCuentaConElMotorAndando() {
        assertEquals(1_000L, engineStep(1_000, 800f))
        assertEquals(0L, engineStep(1_000, 0f))
        assertEquals(0L, engineStep(1_000, null))
        // Un número suelto con la llave puesta no es motor encendido.
        assertEquals(0L, engineStep(1_000, 120f))
    }

    @Test
    fun unHuecoLargoNoSeCuenta() {
        assertEquals(0L, engineStep(60_000, 900f))
        assertEquals(0L, engineStep(0, 900f))
        assertEquals(5_000L, engineStep(5_000, 900f))
    }

    @Test
    fun servicioPorHoras() {
        assertFalse(engineServiceDue(99 * hour, 0, 100, 0))
        assertTrue(engineServiceDue(100 * hour, 0, 100, 0))
        // Sin aviso elegido nunca toca.
        assertFalse(engineServiceDue(500 * hour, 0, 0, 0))
        // Tras «Hecho» cuenta desde ahí.
        assertFalse(engineServiceDue(150 * hour, 100 * hour, 100, 0))
        assertTrue(engineServiceDue(200 * hour, 100 * hour, 100, 0))
        // «Recordarme después» lo esconde hasta esas horas de motor.
        assertFalse(engineServiceDue(105 * hour, 0, 100, 110 * hour))
        assertTrue(engineServiceDue(110 * hour, 0, 100, 110 * hour))
    }

    @Test
    fun horasQueFaltan() {
        assertEquals(40 * hour, engineServiceLeftMs(60 * hour, 0, 100))
        assertEquals(0L, engineServiceLeftMs(130 * hour, 0, 100))
    }

    @Test
    fun audit06A1_avisoSoloConElModuloObdPrendido() {
        assertTrue(engineServiceBannerAllowed(obdModule = true, hoursOn = true, every = 100))
        // Módulo apagado: el aviso se va; al prenderlo vuelve (los datos no se tocan).
        assertFalse(engineServiceBannerAllowed(obdModule = false, hoursOn = true, every = 100))
        assertFalse(engineServiceBannerAllowed(obdModule = true, hoursOn = false, every = 100))
        assertFalse(engineServiceBannerAllowed(obdModule = true, hoursOn = true, every = 0))
    }
}
