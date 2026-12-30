package com.irvingguerra.litedash.feature.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TripAverageTest {
    /** [seconds] lecturas, una por segundo, desde [fromS]. */
    private fun TripAverage.drive(fromS: Int, seconds: Int, kmh: Float, maf: Float? = null, fuelRate: Float? = null, rpm: Float? = null) {
        for (s in fromS until fromS + seconds) add(s * 1000L, kmh, rpm, maf, fuelRate)
    }

    @Test
    fun conElGastoDeGasolina() {
        val t = TripAverage()
        // 10 min a 60 km/h con 2 L/h: 10 km y 1/3 L = 30 km/L.
        t.drive(0, 601, 60f, fuelRate = 2f)
        assertEquals(30f, t.kmPerLiter()!!, 0.1f)
    }

    @Test
    fun conElMaf() {
        val t = TripAverage()
        t.drive(0, 601, 60f, maf = 5f)
        // 5 g/s = 18 000 g/h de aire → litros/h = 18000 / (14.7 · 737).
        val lph = 5f * 3600f * LITERS_PER_GRAM_AIR
        assertEquals(60f / lph, t.kmPerLiter()!!, 0.1f)
    }

    @Test
    fun nadaAntesDeLoMinimo() {
        val t = TripAverage()
        assertNull(t.kmPerLiter())
        // 10 s a 60 km/h: ~0.17 km y 0.0056 L, aún no.
        t.drive(0, 11, 60f, fuelRate = 2f)
        assertNull(t.kmPerLiter())
        // Parado con el motor andando: litros sin km, tampoco.
        val idle = TripAverage()
        idle.drive(0, 600, 0f, fuelRate = 1f)
        assertNull(idle.kmPerLiter())
    }

    @Test
    fun empiezaDeCeroTrasMediaHoraApagado() {
        val t = TripAverage()
        t.drive(0, 601, 60f, fuelRate = 2f)
        assertNotNull(t.kmPerLiter())
        // 30 min sin lecturas (auto apagado): el viaje que sigue es otro.
        val back = 600 + 30 * 60
        t.add(back * 1000L, 60f, null, null, 4f)
        assertNull(t.kmPerLiter())
        t.drive(back + 1, 600, 60f, fuelRate = 4f)
        // Solo cuenta el viaje nuevo: 15 km/L, no un promedio con el de antes.
        assertEquals(15f, t.kmPerLiter()!!, 0.1f)
    }

    @Test
    fun engineOffAddsNoFuel() {
        val t = TripAverage()
        t.drive(0, 601, 60f, fuelRate = 2f, rpm = 2000f)
        // 10 min con el contacto puesto y el motor parado; el escáner repite el último gasto (o el último aire).
        t.drive(601, 300, 0f, fuelRate = 2f, rpm = 0f)
        t.drive(901, 300, 0f, maf = 5f, rpm = 0f)
        assertEquals(30f, t.kmPerLiter()!!, 0.1f)
    }

    @Test
    fun withoutRpmTheFlowCountsAsBefore() {
        val t = TripAverage()
        t.drive(0, 601, 60f, fuelRate = 2f)
        t.drive(601, 600, 0f, fuelRate = 2f)
        // 10 km y 2/3 L.
        assertEquals(15f, t.kmPerLiter()!!, 0.1f)
    }

    @Test
    fun halfAnHourWithTheEngineOffStartsOverEvenWithAStaleFlow() {
        val t = TripAverage()
        t.drive(0, 601, 60f, fuelRate = 2f, rpm = 2000f)
        t.drive(601, 30 * 60, 0f, fuelRate = 2f, rpm = 0f)
        assertNull(t.kmPerLiter())
    }

    @Test
    fun unHuecoDeCuatroMinutosNoReiniciaNiCuenta() {
        val t = TripAverage()
        t.drive(0, 601, 60f, fuelRate = 2f)
        // 4 min sin lecturas a 60 km/h: esos 4 km no se cuentan, pero el viaje sigue.
        t.drive(600 + 240, 601, 60f, fuelRate = 2f)
        assertEquals(30f, t.kmPerLiter()!!, 0.1f)
        // 20 km en total (no 24) y 2/3 L.
        val km = t.kmPerLiter()!! * (2f / 3f)
        assertEquals(20f, km, 0.1f)
    }
}
