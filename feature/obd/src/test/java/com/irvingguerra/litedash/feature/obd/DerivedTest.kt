package com.irvingguerra.litedash.feature.obd

import com.irvingguerra.litedash.core.vehicle.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DerivedTest {
    @Test
    fun consumoConMafYVelocidad() {
        // 5 g/s a 100 km/h ≈ 1.66 L/h → ~60 km/l (en carretera, motor chico).
        val kml = consumption(5f, 100f)!!
        assertEquals(60.2f, kml, 0.5f)
        // Más aire a la misma velocidad = más gasolina = menos km/l.
        assert(consumption(15f, 100f)!! < kml)
    }

    @Test
    fun consumoParadoNoSeCalcula() {
        assertNull(consumption(3f, 0f))
        assertNull(consumption(0f, 80f))
    }

    @Test
    fun consumoPrefiereElGastoDeGasolina() {
        val consumo = DerivedSignals.first { it.signal == Signal.CONSUMPTION }
        // 100 km/h gastando 5 L/h = 20 km/l, aunque el MAF diga otra cosa.
        assertEquals(20f, consumo.compute(mapOf(Signal.SPEED to 100f, Signal.FUEL_RATE to 5f, Signal.MAF to 5f))!!, 0.01f)
        // Sin gasto de gasolina, la cuenta con el MAF.
        assertEquals(60.2f, consumo.compute(mapOf(Signal.SPEED to 100f, Signal.MAF to 5f))!!, 0.5f)
        // Parado no hay km/l.
        assertNull(consumo.compute(mapOf(Signal.SPEED to 0f, Signal.FUEL_RATE to 1f)))
    }

    @Test
    fun consumoSinMafNiGastoNoSeCalcula() {
        val consumo = DerivedSignals.first { it.signal == Signal.CONSUMPTION }
        assertNull(consumo.compute(mapOf(Signal.SPEED to 100f)))
    }

    @Test
    fun turboUsaLaPresionDelAireSiLaHay() {
        val boost = DerivedSignals.first { it.signal == Signal.BOOST }
        assertEquals(60f, boost.compute(mapOf(Signal.MAP to 138f, Signal.BARO to 78f))!!, 0.01f)
        // Sin presión del aire se usa la del nivel del mar.
        assertEquals(36.7f, boost.compute(mapOf(Signal.MAP to 138f))!!, 0.01f)
        assertNull(boost.compute(mapOf(Signal.BARO to 78f)))
    }

    @Test
    fun alertas() {
        assertEquals(EngineAlert.HOT, engineAlert(112f, 14f, 800f))
        // Sin rpm solo cuenta el calor.
        assertNull(engineAlert(95f, 11f, null))
        assertEquals(EngineAlert.NOT_CHARGING, engineAlert(90f, 12.2f, 850f))
        assertEquals(EngineAlert.OVERCHARGING, engineAlert(90f, 15.8f, 2000f))
        assertEquals(EngineAlert.LOW_BATTERY, engineAlert(null, 11.5f, 0f))
        assertNull(engineAlert(90f, 14.1f, 800f))
        assertNull(engineAlert(null, 12.5f, 0f))
    }

    @Test fun reportE48743_flujo_de_aire_estimado_sin_maf() {
        // 2.0 L a 2000 rpm, 50 kPa y 27 °C: unos 16 g/s (lo que mediría un MAF en crucero).
        assertEquals(16.4f, estimatedAirFlow(2000f, 50f, 26.85f, 2.0f)!!, 0.3f)
        // Sin temperatura del aire se toman 25 °C; el doble de motor, el doble de aire.
        assertEquals(estimatedAirFlow(2000f, 50f, 25f, 2.0f)!!, estimatedAirFlow(2000f, 50f, null, 2.0f)!!, 0.001f)
        assertEquals(2 * estimatedAirFlow(2000f, 50f, 25f, 2.0f)!!, estimatedAirFlow(2000f, 50f, 25f, 4.0f)!!, 0.001f)
        // Motor parado = sin aire; sin rpm, sin presión o sin tamaño no hay estimado.
        assertEquals(0f, estimatedAirFlow(0f, 100f, 25f, 2.0f)!!, 0f)
        assertNull(estimatedAirFlow(null, 50f, 25f, 2.0f))
        assertNull(estimatedAirFlow(2000f, null, 25f, 2.0f))
        assertNull(estimatedAirFlow(2000f, 50f, 25f, 0f))
    }
}
