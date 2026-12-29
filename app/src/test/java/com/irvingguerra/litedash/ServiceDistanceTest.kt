package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** El servicio por kilometraje (D#143): qué cuenta como recorrido y cuándo toca. */
class ServiceDistanceTest {
    @Test
    fun speedCountsOnlyWhileMoving() {
        assertEquals(25.0, speedStepM(1_000, 90f), 0.001)
        // Parado (el GPS da velocidades sueltas), sin dato, con un dato absurdo o tras un hueco largo: nada.
        assertEquals(0.0, speedStepM(1_000, 2f), 0.0)
        assertEquals(0.0, speedStepM(1_000, null), 0.0)
        assertEquals(0.0, speedStepM(1_000, 400f), 0.0)
        assertEquals(0.0, speedStepM(60_000, 90f), 0.0)
        assertEquals(0.0, speedStepM(0, 90f), 0.0)
    }

    @Test
    fun theCarCounterAddsWhatItAdvanced_evenWithLiteDashClosed() {
        // La primera lectura de todas solo marca dónde empieza.
        assertEquals(0, carStepKm(null, 1_234, first = true))
        assertEquals(350, carStepKm(1_234, 1_584, first = true))
        // Se borraron los códigos: el contador empezó de cero y lleva 40 km.
        assertEquals(40, carStepKm(1_234, 40, first = true))
        // Otro auto (o un dato malo): no se cree.
        assertEquals(0, carStepKm(1_234, 30_000, first = true))
        assertEquals(0, carStepKm(30_000, 20_000, first = true))
    }

    @Test
    fun whileConnectedOnlySmallStepsCount() {
        assertEquals(1, carStepKm(1_234, 1_235, first = false))
        // Dos computadoras contestando con contadores distintos (como el RAV4 del reporte E48743): ni la subida ni la bajada suman.
        assertEquals(0, carStepKm(300, 500, first = false))
        assertEquals(0, carStepKm(500, 300, first = false))
        assertEquals(0, carStepKm(500, 40, first = false))
    }

    @Test
    fun itIsDueAfterTheInterval_andLaterHidesItForAWhile() {
        assertFalse(serviceDistanceDue(4_999_000.0, 5_000, 0.0))
        assertTrue(serviceDistanceDue(5_000_000.0, 5_000, 0.0))
        // «Recordarme después» a los 5 000 km: regresa a los 5 200.
        assertFalse(serviceDistanceDue(5_100_000.0, 5_000, 5_200_000.0))
        assertTrue(serviceDistanceDue(5_200_000.0, 5_000, 5_200_000.0))
        // Sin intervalo elegido nunca avisa.
        assertFalse(serviceDistanceDue(9_000_000.0, 0, 0.0))
        assertEquals(1_500_000.0, serviceDistanceLeftM(3_500_000.0, 5_000), 0.0)
        assertEquals(0.0, serviceDistanceLeftM(6_000_000.0, 5_000), 0.0)
    }

    @Test
    fun audit01A3_theWidgetIsDueByRealMeters_notByTheRoundedNumber() {
        // A 499 m se ve 0 km, pero todavía no toca: igual que el aviso del inicio y Ajustes.
        assertEquals(RoundedServiceLeft(0, due = false), roundedServiceLeft(4_999_501.0, 5_000, 1_000.0))
        assertEquals(RoundedServiceLeft(1, due = false), roundedServiceLeft(4_999_400.0, 5_000, 1_000.0))
        assertEquals(RoundedServiceLeft(0, due = true), roundedServiceLeft(5_000_000.0, 5_000, 1_000.0))
        assertEquals(RoundedServiceLeft(0, due = true), roundedServiceLeft(6_000_000.0, 5_000, 1_000.0))
        // En millas, a 800 m (media milla).
        assertEquals(RoundedServiceLeft(0, due = false), roundedServiceLeft(4_999_200.0, 5_000, 1_000.0 * KM_PER_MILE))
    }

    @Test
    fun theTypedDistanceIsInTheUsersUnit() {
        assertEquals(3_200_000.0, parseDistanceM("3200", miles = false)!!, 0.0)
        assertEquals(1_609_344.0, parseDistanceM("1000", miles = true)!!, 1.0)
        assertNull(parseDistanceM("", miles = false))
        assertNull(parseDistanceM("12a", miles = false))
        // Las opciones para millas son millas redondas.
        assertEquals(listOf(3_000, 5_000, 7_500, 10_000), SERVICE_KM_FOR_MILES.drop(1).map { Math.round(it / KM_PER_MILE) })
    }

    /** Lo que suma una serie de lecturas seguidas ya conectado, empezando en [start]. */
    private fun liveKm(start: Int, vararg reads: Int): Int {
        var kept = start
        return reads.sumOf { km -> carStepKm(kept, km, first = false).also { kept = keptCarKm(kept, km, first = false) } }
    }

    @Test
    fun audit12A2_twoComputersTakingTurnsDoNotAddKm() {
        assertEquals(1, liveKm(300, 301, 300, 301, 300, 301))
        // Lo andado de verdad se sigue contando, una vez.
        assertEquals(3, liveKm(300, 301, 300, 302, 301, 303, 302))
        assertEquals(3, liveKm(300, 301, 302, 303))
        // Al conectar, o con una bajada grande, manda lo leído.
        assertEquals(299, keptCarKm(300, 299, first = true))
        assertEquals(40, keptCarKm(300, 40, first = false))
        assertEquals(1_234, keptCarKm(null, 1_234, first = true))
    }

    @Test
    fun audit06A1_engineOffKeepsTheCarCounter() {
        val wait = CarCounterWait(0)
        // Motor apagado diez minutos: calla todo y no se olvida.
        for (s in 1L..600L) assertFalse(wait.lost(s * 1_000, given = true, answers = false))
        // Al encenderlo, otro dato puede contestar un poco antes que el contador.
        assertFalse(wait.lost(601_000, given = true, answers = true))
    }

    @Test
    fun aCarThatAnswersWithoutItsCounterLosesIt() {
        val wait = CarCounterWait(0)
        wait.seen(10_000)
        assertFalse(wait.lost(40_000, given = true, answers = true))
        assertTrue(wait.lost(40_001, given = true, answers = true))
        // Otro auto que no da ese dato: se olvida aunque no se le pida nada más.
        assertTrue(CarCounterWait(0).lost(30_001, given = false, answers = false))
    }
}
