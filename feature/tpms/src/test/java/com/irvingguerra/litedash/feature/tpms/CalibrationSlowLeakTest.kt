package com.irvingguerra.litedash.feature.tpms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reporte 280B82: llanta trasera izquierda con «fuga lenta», lectura cruda 233.9 kPa y calibración +35. La fuga lenta se
 * mide con la presión SIN calibrar: calibrar nunca la crea ni la quita. Prueba el historial ([TireHistory]); que el
 * repositorio le pase la lectura cruda no se recorre aquí (necesita un Context).
 */
class CalibrationSlowLeakTest {
    private val hour = 3_600_000L
    private val now = 10 * 24 * hour
    private val w = Wheel.REAR_LEFT
    private val raw = 233.9f
    private val offset = 35f

    /** Tres días de muestras cada 10 min, a 20 °C; [kpaAt] da la presión según la hora. */
    private fun history(kpaAt: (Long) -> Float) = TireHistory().also { h ->
        var t = now - 3 * 24 * hour + 10 * 60_000L
        while (t <= now) {
            h.add(w, t, kpaAt(t), 20f)
            t += 10 * 60_000L
        }
    }

    @Test
    fun report280B82_historyKeepsRawPressure() {
        val h = history { raw }
        // Lo guardado es la lectura tal cual llega (el ajuste se suma solo al mostrar).
        h.samples(w).forEach { assertEquals(raw, it.kpa, 0.05f) }
        assertFalse(h.slowLeak(w, now))
        assertEquals("antes 233.9 kPa (n=37), última hora 233.9 kPa (n=7)", h.slowLeakDetail(w, now))
    }

    @Test
    fun report280B82_calibrationNeverTriggersSlowLeak() {
        // Calibrar a media ventana no toca lo guardado: el historial crudo es el mismo y la fuga lenta también.
        val calibratedAt = now - 30 * hour
        assertFalse(history { raw }.slowLeak(w, now))
        // Por eso se guarda crudo: si se guardara ya calibrado, quitar los +35 a media ventana parecería una fuga de 35 kPa.
        assertTrue(history { t -> if (t < calibratedAt) raw + offset else raw }.slowLeak(w, now))
    }
}
