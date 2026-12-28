package com.irvingguerra.litedash

import com.irvingguerra.litedash.core.vehicle.Signal
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class GaugeSpecTest {
    private val metric = UnitChoice(miles = false, fahrenheit = false)
    private val imperial = UnitChoice(miles = true, fahrenheit = true)
    private fun spec(signal: String) = gaugeOf(signal)!!

    @Test
    fun lasRevolucionesVanEnMiles() {
        val rpm = spec(Signal.RPM)
        assertEquals((0..8).map { "$it" }, (0..rpm.ticksFor(metric)).map { rpm.label(it, metric, Locale.US) })
        assertEquals(0.8125f, rpm.redFrom(metric), 0.0001f)
    }

    @Test
    fun elTurboEmpiezaEnNegativo() {
        val boost = spec(Signal.BOOST)
        // −15…25 psi, de 5 en 5 (sin "-0").
        assertEquals(listOf("-15", "-10", "-5", "0", "5", "10", "15", "20", "25"), (0..boost.ticksFor(metric)).map { boost.label(it, metric, Locale.US) })
        assertEquals(0f, boost.fraction(-15f / 0.145f, metric), 0.0001f)
        assertEquals(1f, boost.fraction(25f / 0.145f, metric), 0.0001f)
        // Sin zona roja propia: el último 20 %.
        assertEquals(0.8f, boost.redFrom(metric), 0f)
    }

    @Test
    fun laTemperaturaEnFahrenheit() {
        val coolant = spec(Signal.COOLANT)
        assertEquals("104", coolant.label(0, imperial, Locale.US))
        assertEquals("266", coolant.label(coolant.ticksFor(imperial), imperial, Locale.US))
        assertEquals("40", coolant.label(0, metric, Locale.US))
    }

    @Test
    fun consumoYGastoEnMillasConNumerosRedondos() {
        val mpg = spec(Signal.CONSUMPTION)
        assertEquals((0..7).map { "${it * 10}" }, (0..mpg.ticksFor(imperial)).map { mpg.label(it, imperial, Locale.US) })
        assertEquals(1f, mpg.fraction(70f / 2.352f, imperial), 0.0001f)
        // En km/l sigue igual: 0–30.
        assertEquals("30", mpg.label(mpg.ticksFor(metric), metric, Locale.US))
        val rate = spec(Signal.FUEL_RATE)
        assertEquals((0..8).map { "$it" }, (0..rate.ticksFor(imperial)).map { rate.label(it, imperial, Locale.US) })
    }

    // BDDD10: consumo en km/galón y l/100 km, sin importar las unidades de velocidad.
    @Test
    fun reportBDDD10_consumptionInEveryUnit() {
        val fuel = spec(Signal.CONSUMPTION)
        fun text(v: Float, e: FuelEconomy, base: UnitChoice = metric) = gaugeText(fuel, v, base.copy(economy = e), Locale.US)
        assertEquals("12.5", text(12.5f, FuelEconomy.AUTO))
        assertEquals("29.4", text(12.5f, FuelEconomy.AUTO, imperial))
        assertEquals("47.3", text(12.5f, FuelEconomy.KM_PER_GAL))
        assertEquals("8.0", text(12.5f, FuelEconomy.L_PER_100KM, imperial))
        assertEquals("12.5", text(12.5f, FuelEconomy.KM_PER_L, imperial))
        // Parado: ni infinito ni un número de cinco cifras.
        assertEquals("99.9", text(0f, FuelEconomy.L_PER_100KM))
        assertEquals("99.9", text(0.2f, FuelEconomy.L_PER_100KM))
    }

    /** La demostración y la muestra del panel barren el arco igual en todas las unidades (en l/100 km iba al revés). */
    @Test
    fun sampleSweepsTheArcFromStartToEnd() {
        val choices = listOf(imperial) + FuelEconomy.entries.map { metric.copy(economy = it) }
        for (spec in GaugeSpecs) for (units in choices) for (part in listOf(0f, 0.18f, 0.5f, 1f)) {
            assertEquals("${spec.signal} $units", part, spec.fraction(spec.sample(part, units), units), 0.001f)
        }
        val liters = metric.copy(economy = FuelEconomy.L_PER_100KM)
        val fuel = spec(Signal.CONSUMPTION)
        assertEquals("0.0", gaugeText(fuel, fuel.sample(0f, liters), liters, Locale.US))
        assertEquals("30.0", gaugeText(fuel, fuel.sample(1f, liters), liters, Locale.US))
    }

    @Test
    fun consumptionArcFollowsWhatIsShown() {
        val fuel = spec(Signal.TRIP_CONSUMPTION)
        val liters = metric.copy(economy = FuelEconomy.L_PER_100KM)
        assertEquals(listOf("0", "5", "10", "15", "20", "25", "30"), (0..fuel.ticksFor(liters)).map { fuel.label(it, liters, Locale.US) })
        assertEquals(0.5f, fuel.fraction(100f / 15f, liters), 0.001f)
        val gallons = metric.copy(economy = FuelEconomy.KM_PER_GAL)
        assertEquals("120", fuel.label(fuel.ticksFor(gallons), gallons, Locale.US))
    }
}
