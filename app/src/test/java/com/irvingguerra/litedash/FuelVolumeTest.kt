package com.irvingguerra.litedash

import com.irvingguerra.litedash.core.vehicle.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** D#120: la gasolina en litros (o galones) con el tamaño del tanque; de fábrica, en %. */
class FuelVolumeTest {
    private val metric = UnitChoice(miles = false, fahrenheit = false)
    private val fuel = gaugeOf(Signal.FUEL)!!

    @Test
    fun deFabricaSigueEnPorcentaje() {
        assertEquals(FuelShow.PERCENT, FuelShow.fromStored(null))
        assertEquals(0f, fuelTankFor(FuelShow.PERCENT, 50f), 0f)
        assertEquals("63", gaugeText(fuel, 63f, metric, Locale.US))
        assertEquals(R.string.unit_percent, fuel.unit(metric))
    }

    @Test
    fun enVolumenSinTamanoSigueEnPorcentaje() {
        assertEquals(0f, fuelTankFor(FuelShow.VOLUME, 0f), 0f)
        val units = metric.copy(fuelTankL = fuelTankFor(FuelShow.VOLUME, 0f))
        assertEquals("63", gaugeText(fuel, 63f, units, Locale.US))
        assertEquals(R.string.unit_percent, fuel.unit(units))
    }

    @Test
    fun issue120_litrosConElTanque() {
        val units = metric.copy(fuelTankL = fuelTankFor(FuelShow.VOLUME, 50f))
        assertEquals(R.string.unit_l, fuel.unit(units))
        // 63 % de 50 L = 31.5 → 32, redondeado a entero.
        assertEquals("32", gaugeText(fuel, 63f, units, Locale.US))
        assertEquals("50", gaugeText(fuel, 100f, units, Locale.US))
        // Las marcas del arco también van en litros; el arco y el aviso de poca gasolina siguen con el %.
        assertEquals(listOf("0", "13", "25", "38", "50"), (0..fuel.ticksFor(units)).map { fuel.label(it, units, Locale.US) })
        assertEquals(0.63f, fuel.fraction(63f, units), 0.0001f)
    }

    @Test
    fun galonesConUnidadesDeEstadosUnidos() {
        val units = UnitChoice(miles = true, fahrenheit = true, fuelTankL = 50f)
        assertEquals(R.string.unit_gal, fuel.unit(units))
        // 50 L ≈ 13.2 gal; la mitad ≈ 6.6 → 7.
        assertEquals("7", gaugeText(fuel, 50f, units, Locale.US))
    }

    @Test
    fun loEscritoEnElCampo() {
        assertEquals(50f, parseTank("50", miles = false)!!, 0f)
        assertEquals(45.5f, parseTank(" 45,5 ", miles = false)!!, 0.001f)
        // 13 galones a litros.
        assertEquals(49.2f, parseTank("13", miles = true)!!, 0.1f)
        assertNull(parseTank("", miles = false))
        assertNull(parseTank("abc", miles = false))
        assertNull(parseTank("0", miles = false))
        assertNull(parseTank("5000", miles = false))
        assertEquals("50", tankText(50f, miles = false))
        assertEquals("45.5", tankText(45.5f, miles = false))
        assertEquals("13", tankText(parseTank("13", miles = true)!!, miles = true))
        assertEquals("", tankText(0f, miles = false))
    }
}
