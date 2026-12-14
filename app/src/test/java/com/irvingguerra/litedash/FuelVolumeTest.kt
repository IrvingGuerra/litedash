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

    /** Auditoría 1.12.1 (06-A5): con 1000 L o más las marcas no se dividen entre mil como las rpm. */
    @Test
    fun auditoria1121_tanqueGrandeSinMiles() {
        val units = metric.copy(fuelTankL = fuelTankFor(FuelShow.VOLUME, 1200f))
        assertEquals(listOf("0", "300", "600", "900", "1200"), (0..fuel.ticksFor(units)).map { fuel.label(it, units, Locale.US) })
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
        assertEquals("50", tankText(50f, miles = false, Locale.US))
        assertEquals("45.5", tankText(45.5f, miles = false, Locale.US))
        assertEquals("13", tankText(parseTank("13", miles = true)!!, miles = true, Locale.US))
        assertEquals("", tankText(0f, miles = false, Locale.US))
    }

    /** Auditoría 1.12.1 (06-A3, A4): el separador del idioma al mostrarlo; coma, punto y espacios al leerlo. */
    @Test
    fun auditoria1121_tanqueConElSeparadorDelIdioma() {
        assertEquals("45,5", tankText(45.5f, miles = false, Locale.GERMANY))
        assertEquals("45.5", tankText(45.5f, miles = false, Locale("es", "MX")))
        assertEquals("1234,5", tankText(1234.5f, miles = false, Locale.FRANCE))
        assertEquals("50", tankText(50f, miles = false, Locale.GERMANY))
        // Lo que se escribe en alemán vuelve a leerse igual (el valor guardado sigue en litros).
        assertEquals(45.5f, parseTank(tankText(45.5f, miles = false, Locale.GERMANY), miles = false)!!, 0.001f)
        assertEquals(1234.5f, parseTank(" 1 234,5 ", miles = false)!!, 0.001f)
        assertEquals(45.5f, parseTank("\t45,5\u00A0", miles = false)!!, 0.001f)
        // El campo guarda lo recortado a 6 caracteres: «1234.5678» → «1234.5».
        assertEquals(1234.5f, parseTank("1234.5678".take(6), miles = false)!!, 0.001f)
    }

    /** Auditoría 1.12.1 (segunda revisión): lo que se muestra en persa o árabe («45٫5») se vuelve a leer igual. */
    @Test fun auditoria1121_tanqueConSeparadorArabe() {
        val locale = java.util.Locale.forLanguageTag("fa")
        val shown = tankText(45.5f, miles = false, locale)
        assertEquals(45.5f, parseTank(shown, miles = false)!!, 0.01f)
        assertEquals(45.5f, parseTank("45\u066B5", miles = false)!!, 0.01f)
    }
}
