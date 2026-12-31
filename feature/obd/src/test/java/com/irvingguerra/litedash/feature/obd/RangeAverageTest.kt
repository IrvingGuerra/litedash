package com.irvingguerra.litedash.feature.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RangeAverageTest {
    /** Maneja [seconds] a [kmh] gastando [litersPerHour], una lectura por segundo. */
    private fun RangeAverage.drive(from: Long, seconds: Int, kmh: Float, litersPerHour: Float): Long {
        var t = from
        repeat(seconds + 1) {
            add(t, kmh, 2000f, null, litersPerHour)
            t += 1000
        }
        return t
    }

    @Test
    fun noNumberUntilEnoughHasBeenDriven() {
        val a = RangeAverage()
        a.drive(0, 120, 60f, 6f) // 2 km
        assertNull(a.kmPerLiter())
        a.drive(121_000, 300, 60f, 6f) // +5 km
        assertEquals(10f, a.kmPerLiter()!!, 0.05f)
    }

    @Test
    fun whatWasSavedCarriesOverAndOldKmWeighLess() {
        val a = RangeAverage(km = 200f, liters = 20f) // 10 km/L guardados
        assertEquals(10f, a.kmPerLiter()!!, 0.001f)
        a.drive(0, 3600, 100f, 5f) // 100 km a 20 km/L
        assertEquals(RANGE_WINDOW_KM, a.km, 0.5f)
        // Ni lo viejo ni lo nuevo solos: algo en medio, más cerca de lo que ya había.
        val now = a.kmPerLiter()!!
        assert(now > 11f && now < 15f) { "km/L = $now" }
    }

    @Test
    fun aGapIsNotCountedAndBadSavedNumbersStartOver() {
        val a = RangeAverage(km = Float.NaN, liters = -3f)
        assertEquals(0f, a.km, 0f)
        assertEquals(0f, a.liters, 0f)
        a.add(0, 100f, 2000f, null, 5f)
        a.add(3_600_000, 100f, 2000f, null, 5f) // una hora sin lecturas: no son 100 km
        assertEquals(0f, a.km, 0f)
    }

    @Test
    fun audit03B1_kmWithoutFuelDataAreNotCounted() {
        val a = RangeAverage()
        val end = a.drive(0, 600, 60f, 6f) // 10 km a 10 km/L
        val km = a.km
        // Diez minutos con velocidad pero sin MAF ni 5E ("NO DATA"): ni km ni litros.
        for (s in 0..600) a.add(end + s * 1000L, 60f, 2000f, null, null)
        assertEquals(km, a.km, 0f)
        assertEquals(10f, a.kmPerLiter()!!, 0.05f)
        // Vuelve el dato: se sigue contando.
        a.drive(end + 601_000, 600, 60f, 6f)
        assertEquals(20f, a.km, 0.1f)
        assertEquals(10f, a.kmPerLiter()!!, 0.05f)
    }

    @Test
    fun rangeFromTankLevelAndEconomy() {
        assertEquals(250f, rangeKm(50f, 50f, 10f)!!, 0.001f)
        assertEquals(500f, rangeKm(130f, 50f, 10f)!!, 0.001f)
        assertNull(rangeKm(null, 50f, 10f))
        assertNull(rangeKm(50f, 0f, 10f))
        assertNull(rangeKm(50f, 50f, null))
    }
}
