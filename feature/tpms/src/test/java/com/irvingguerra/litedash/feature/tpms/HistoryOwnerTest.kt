package com.irvingguerra.litedash.feature.tpms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reporte 280B82: con el receptor USB, si el sensor de una llanta cambió con la app cerrada, su historial empieza de
 * nuevo (comparar promedios de dos sensores distintos podía dar una fuga lenta falsa). Solo USB.
 */
class HistoryOwnerTest {
    private val hour = 3_600_000L
    private val now = 10 * 24 * hour

    /** Tres días cada 10 min en cada llanta de [wheels] (a la par, como llegan): dos días a [before] kPa y el último a [after] (20 °C). */
    private fun TireHistory.fill(before: Float, after: Float, vararg wheels: Wheel) {
        var t = now - 3 * 24 * hour + 10 * 60_000L
        while (t <= now) {
            for (w in wheels) add(w, t, if (t < now - 24 * hour) before else after, 20f)
            t += 10 * 60_000L
        }
    }

    @Test
    fun report280B82_sameSensorDoesNotCut() {
        val c = checkHistoryOwner(TpmsSource.USB, "A1B2C3", "A1B2C3")
        assertFalse(c.cut)
        assertNull(c.remember)
    }

    @Test
    fun report280B82_otherSensorCutsOnlyThatWheel() {
        val h = TireHistory().apply { fill(260f, 234f, Wheel.REAR_LEFT, Wheel.REAR_RIGHT) }
        // Dos sensores distintos comparados: sale la fuga lenta falsa que se quiere evitar.
        assertTrue(h.slowLeak(Wheel.REAR_LEFT, now))

        val c = checkHistoryOwner(TpmsSource.USB, "OLD111", "NEW222")
        assertTrue(c.cut)
        assertEquals("NEW222", c.remember)
        if (c.cut) h.cut(Wheel.REAR_LEFT)

        assertTrue(h.samples(Wheel.REAR_LEFT).isEmpty())
        assertFalse(h.slowLeak(Wheel.REAR_LEFT, now))
        // La otra llanta no se toca.
        assertFalse(h.samples(Wheel.REAR_RIGHT).isEmpty())
        assertTrue(h.slowLeak(Wheel.REAR_RIGHT, now))
    }

    @Test
    fun report280B82_noSavedSensorDoesNotCutButRemembers() {
        // Quien actualiza: aún no hay sensor anotado; la primera vez solo se anota.
        val c = checkHistoryOwner(TpmsSource.USB, null, "A1B2C3")
        assertFalse(c.cut)
        assertEquals("A1B2C3", c.remember)
    }

    @Test
    fun report280B82_nonUsbSourcesNeverCut() {
        for (s in listOf(TpmsSource.BLE, TpmsSource.OBD, TpmsSource.DEMO, null)) {
            val c = checkHistoryOwner(s, "OLD111", "NEW222")
            assertFalse("$s", c.cut)
            assertNull("$s", c.remember)
        }
    }

    @Test
    fun report280B82_emptyPositionDoesNotTouchSavedSensor() {
        // Sin sensor en esa posición no hay id que comparar (ese corte ya lo hace el camino en vivo).
        val c = checkHistoryOwner(TpmsSource.USB, "A1B2C3", null)
        assertFalse(c.cut)
        assertNull(c.remember)
    }
}
