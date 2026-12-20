package com.irvingguerra.litedash.feature.obd

import com.irvingguerra.litedash.core.vehicle.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 0xFE/0xFF en las temperaturas son «no disponible», no 214–215 °C (y no deben disparar la alerta de motor caliente). */
class TemperaturePidTest {
    private val temperatures = listOf(Signal.COOLANT, Signal.INTAKE, Signal.AMBIENT, Signal.OIL)

    private fun decode(signal: String, vararg bytes: Int) = Pids.first { it.signal == signal }.decode(bytes)

    @Test fun unavailableIsNoValue() {
        for (s in temperatures) {
            assertNull(s, decode(s, 0xFF))
            assertNull(s, decode(s, 0xFE))
        }
    }

    @Test fun realValuesStillDecode() {
        for (s in temperatures) {
            assertEquals(s, 90f, decode(s, 130)!!, 0f)
            assertEquals(s, -40f, decode(s, 0)!!, 0f)
            assertEquals(s, 213f, decode(s, 0xFD)!!, 0f)
        }
    }

    @Test fun noBytesIsNoValue() = assertNull(decode(Signal.COOLANT))
}
