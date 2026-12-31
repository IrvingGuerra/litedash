package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dónde quedó tu auto (PROTOCOLO_LINK.md §5p). */
class PhoneSpotTest {
    private val rule = SpotRule()
    private val start = 1_000_000L
    private val lat = 20.0
    private val lon = -105.0

    /** Un punto [meters] al norte del primero. */
    private fun fix(at: Long, meters: Double = 0.0, accuracy: Float? = 8f) = SpotFix(lat + meters / 111_195.0, lon, accuracy, at)

    private fun step(at: Long, kmh: Float?, meters: Double = 0.0) = rule.step(at, kmh, fix(at, meters))

    /** Llega manejando y se queda quieto desde [start]: guarda a los 3 s. */
    private fun park() {
        step(start - 1_000, 40f)
        assertNull(step(start, 0f))
        assertNotNull(step(start + 3_000, 0f))
    }

    @Test
    fun stopAfterDrivingSavesOnce() {
        park()
        for (s in 4L..200L) assertNull(step(start + s * 1_000, 0f))
    }

    @Test
    fun driftWhileStillIsNotAManeuver() {
        park()
        assertNull(step(start + 20_000, 1f, meters = 25.0))
    }

    @Test
    fun exactLimitsCount() {
        step(start, 10f)
        step(start + 1_000, 3f)
        assertNotNull(step(start + 4_000, 3f))
    }

    @Test
    fun neverReachingDrivingSpeedDoesNotSave() {
        step(start, 9.9f)
        step(start + 1_000, 0f)
        assertNull(step(start + 10_000, 0f))
    }

    @Test
    fun shortStopDoesNotSaveAndTheCountStartsOver() {
        step(start, 40f)
        step(start + 1_000, 0f)
        assertNull(step(start + 3_999, 0f))
        step(start + 4_000, 5f)
        step(start + 5_000, 0f)
        assertNull(step(start + 7_999, 0f))
        assertNotNull(step(start + 8_000, 0f))
    }

    @Test
    fun badFixWaitsForAGoodOne() {
        step(start, 40f)
        step(start + 1_000, 0f)
        assertNull(rule.step(start + 4_000, 0f, null))
        assertNull(rule.step(start + 5_000, 0f, fix(start + 5_000, accuracy = 50.1f)))
        assertNotNull(rule.step(start + 20_000, 0f, fix(start + 10_000, accuracy = 50f)))
    }

    @Test
    fun fixWithoutAccuracyIsGood() {
        step(start, 40f)
        step(start + 1_000, 0f)
        assertNotNull(rule.step(start + 4_000, 0f, fix(start + 4_000, accuracy = null)))
    }

    @Test
    fun invalidCoordinatesAreNeverSaved() {
        step(start, 40f)
        step(start + 1_000, 0f)
        for ((badLat, badLon) in listOf(0.0 to 0.0, 91.0 to 10.0, 10.0 to -181.0, Double.NaN to 10.0)) {
            assertNull(rule.step(start + 4_000, 0f, SpotFix(badLat, badLon, 8f, start + 4_000)))
        }
    }

    /** Tras estacionar se mueve despacio y vuelve a quedar quieto; el rato se cumple a los [doneAt] ms de guardado. */
    private fun maneuver(meters: Double, doneAt: Long): SpotFix? {
        park()
        val end = start + 3_000 + doneAt
        step(end - 5_000, 5f, meters / 2)
        assertNull(step(end - 3_000, 0f, meters))
        return step(end, 0f, meters)
    }

    @Test
    fun maneuverFartherThanTenMetersReplaces() {
        val at = start + 23_000
        assertEquals(fix(at, 15.0), maneuver(15.0, doneAt = 20_000))
        // Y abre su propio minuto.
        step(at + 40_000, 5f, 30.0)
        step(at + 45_000, 0f, 30.0)
        assertNotNull(step(at + 48_000, 0f, 30.0))
    }

    @Test
    fun shortManeuverDoesNotReplace() = assertNull(maneuver(5.0, doneAt = 20_000))

    @Test
    fun lateManeuverDoesNotReplace() = assertNull(maneuver(15.0, doneAt = 70_000))

    @Test
    fun drivingAgainSavesTheNextStop() {
        park()
        step(start + 600_000, 30f, 5.0)
        step(start + 601_000, 0f, 5.0)
        assertNotNull(step(start + 604_000, 0f, 5.0))
    }

    @Test
    fun unknownSpeedIsNeitherStillNorDriving() {
        for (s in 0L..10L) assertNull(step(start + s * 1_000, null))
        step(start + 11_000, 0f)
        assertNull(step(start + 20_000, 0f))
        // En medio de una parada, la cuenta vuelve a empezar.
        step(start + 21_000, 40f)
        step(start + 22_000, 0f)
        step(start + 24_000, null)
        assertNull(step(start + 25_000, 0f))
        assertNotNull(step(start + 28_000, 0f))
    }

    @Test
    fun slowMoveFarFromTheRestoredSpotSavesAfterARestart() {
        rule.restore(fix(0))
        step(start, 8f, 200.0)
        assertNull(step(start + 1_000, 0f, 200.0))
        assertEquals(fix(start + 4_000, 200.0), step(start + 4_000, 0f, 200.0))
    }

    @Test
    fun slowMoveNearTheRestoredSpotDoesNotSave() {
        rule.restore(fix(0))
        step(start, 8f, 30.0)
        step(start + 1_000, 0f, 30.0)
        assertNull(step(start + 4_000, 0f, 30.0))
    }

    @Test
    fun restoringDoesNotReplaceTheSpotOfThisRun() {
        park()
        rule.restore(fix(0, 200.0))
        step(start + 600_000, 8f, 5.0)
        step(start + 601_000, 0f, 5.0)
        assertNull(step(start + 604_000, 0f, 5.0))
    }

    @Test
    fun waitsOnlyWhileAStopIsPending() {
        assertNull(rule.waitMs(start))
        step(start, 0f)
        assertNull(rule.waitMs(start))
        step(start + 1_000, 40f)
        // Manejando se revisa cada tanto, por si se pierde la señal.
        assertEquals(SpotRule.LOST_CHECK_MS, rule.waitMs(start + 1_000))
        step(start + 2_000, 0f)
        assertEquals(3_000L, rule.waitMs(start + 2_000))
        assertEquals(1L, rule.waitMs(start + 4_999))
        assertNull(rule.waitMs(start + 5_000))
    }

    @Test
    fun linkCutWhileParkingKeepsTheStop() {
        step(start, 40f)
        step(start + 1_000, 0f)
        rule.pause()
        assertNull(step(start + 10_000, 0f))
        assertNotNull(step(start + 13_000, 0f))
    }

    @Test
    fun messageCarriesTheAgeInSeconds() {
        val message = SavedSpot(lat, lon, at = 1_000, accuracy = 8).message(now = 721_999)!!
        assertEquals(lat, message.getDouble("lat"), 0.0)
        assertEquals(lon, message.getDouble("lon"), 0.0)
        assertEquals(720L, message.getLong("age"))
        assertEquals(8, message.getInt("acc"))
        assertFalse(SavedSpot(lat, lon, 1_000, null).message(1_000)!!.has("acc"))
    }

    @Test
    fun negativeOrTooOldAgeIsNotSent() {
        val month = 30L * 24 * 3_600_000
        val spot = SavedSpot(lat, lon, at = 5_000, accuracy = 8)
        assertNull(spot.message(4_999))
        assertNotNull(spot.message(5_000 + month))
        assertNull(spot.message(5_001 + month))
        assertNull(SavedSpot(0.0, 0.0, 5_000, 8).message(5_000))
    }

    @Test
    fun reportLineNeverCarriesThePlace() {
        assertNull(spotLine(wanted = false, permitted = true, spot = null, now = 0))
        assertEquals("Dónde quedó: pedido=sí, sin permiso, sin punto guardado", spotLine(true, permitted = false, spot = null, now = 0))
        val line = spotLine(true, permitted = true, SavedSpot(lat, lon, 0, 8), now = 12 * 60_000)!!
        assertEquals("Dónde quedó: pedido=sí, punto guardado hace 12 min, precisión 8 m", line)
        assertTrue(lat.toInt().toString() !in line && "105" !in line)
        assertEquals("$line, última conocida", spotLine(true, permitted = true, SavedSpot(lat, lon, 0, 8, moved = true), now = 12 * 60_000))
    }

    @Test fun aScannerStuckAtZeroDoesNotHideThatTheCarMoves() {
        assertEquals(55f, spotSpeed(0f, 55f))
        assertEquals(40f, spotSpeed(40f, 0f))
        assertEquals(12f, spotSpeed(null, 12f))
        assertEquals(0f, spotSpeed(0f, null))
        assertEquals(null, spotSpeed(null, null))
    }

    @Test
    fun losingTheSignalWhileDrivingKeepsTheLastPlaceWithSignal() {
        // Sin escáner: entra al sótano a 15 km/h y ya no llega nada; la velocidad deja de saberse.
        step(start, 15f)
        val entrance = fix(start)
        assertNull(rule.step(start + 10_000, null, entrance))
        assertEquals(entrance, rule.step(start + 10_001, null, entrance))
        // Una sola vez.
        assertNull(rule.step(start + 20_000, null, entrance))
        assertNull(rule.waitMs(start + 20_000))
    }

    @Test
    fun audit02A1_networkPointsDoNotReplaceTheLastGpsPlace() {
        // Entra a 15 km/h, el GPS calla y la red sigue dando puntos a 40 m: la velocidad deja de saberse.
        step(start, 15f)
        val entrance = fix(start)
        val network = fix(start + 9_000, meters = 40.0, accuracy = 40f)
        fun keep(now: Long) = rule.step(now, null, spotToKeep(scanner = false, entrance, network, now))
        assertNull(keep(start + 10_000))
        assertEquals(entrance, keep(start + 11_000))
    }

    @Test
    fun audit02A1_theNewestPlaceCountsWithAScannerOrAnOldGps() {
        val gps = fix(start)
        val network = fix(start + 50_000, meters = 900.0, accuracy = 30f)
        assertEquals(network, spotToKeep(scanner = true, gps, network, start + 51_000))
        assertEquals(gps, spotToKeep(scanner = false, gps, network, start + 60_000))
        assertEquals(network, spotToKeep(scanner = false, gps, network, start + 60_001))
        assertEquals(network, spotToKeep(scanner = false, null, network, start + 51_000))
    }

    @Test
    fun withAScannerTheStopInTheBasementUsesTheLastPlaceWithSignal() {
        step(start, 15f)
        val entrance = fix(start)
        // El escáner sigue dando la velocidad: no se guarda hasta que el auto para de verdad.
        assertNull(rule.step(start + 60_000, 8f, entrance))
        assertNull(rule.step(start + 61_000, 0f, entrance))
        assertEquals(entrance, rule.step(start + 64_000, 0f, entrance))
    }

    @Test
    fun aTunnelOnlyAddsAPointAndTheRealStopStillCounts() {
        step(start, 80f)
        assertNotNull(rule.step(start + 11_000, null, fix(start)))
        step(start + 30_000, 80f, meters = 600.0)
        step(start + 31_000, 0f, meters = 620.0)
        assertNotNull(step(start + 34_000, 0f, meters = 620.0))
    }

    @Test
    fun crawlingFarFromTheSavedSpotCountsAsDriving() {
        // Paró por el boleto, avanza a 8 km/h más de un minuto y se estaciona a 120 m.
        park()
        step(start + 80_000, 8f, meters = 120.0)
        step(start + 81_000, 0f, meters = 120.0)
        assertNotNull(step(start + 84_000, 0f, meters = 120.0))
    }

    @Test
    fun crawlingNearTheSavedSpotAfterAMinuteDoesNotReplace() {
        park()
        step(start + 80_000, 8f, meters = 30.0)
        step(start + 81_000, 0f, meters = 30.0)
        assertNull(step(start + 84_000, 0f, meters = 30.0))
    }

    // «Última parada conocida»: el auto ya no está en el punto guardado.

    private val parked = SavedSpot(lat, lon, at = 1_000, accuracy = 8)

    @Test
    fun drivingMeansTheCarLeftTheSpot() {
        assertTrue(leftSpot(parked, start, 10f, null))
        assertFalse(leftSpot(parked, start, 9.9f, null))
        assertFalse(leftSpot(parked, start, null, null))
        // Acomodarlo despacio ahí mismo no es irse.
        assertFalse(leftSpot(parked, start, 6f, fix(start, 30.0)))
    }

    @Test
    fun aFreshGoodFixFarAwayMeansTheCarWasMovedWithoutThePhone() {
        // 50 m más lo que pueden errar los dos puntos (8 + 8).
        assertTrue(leftSpot(parked, start, 0f, fix(start, 67.0)))
        assertFalse(leftSpot(parked, start, 0f, fix(start, 65.0)))
        assertFalse(leftSpot(parked, start, 0f, fix(start, 90.0, accuracy = 45f)))
        assertFalse(leftSpot(parked, start, 0f, fix(start, 900.0, accuracy = 51f)))
        assertFalse(leftSpot(parked, start + 10_001, 0f, fix(start, 900.0)))
        assertTrue(leftSpot(parked, start + 10_000, 0f, fix(start, 900.0)))
    }

    @Test
    fun messageSaysTheCarMovedAndKeepsThePlace() {
        assertFalse(parked.message(2_000)!!.has("moved"))
        val moved = parked.copy(moved = true).message(61_000)!!
        assertTrue(moved.getBoolean("moved"))
        assertEquals(lat, moved.getDouble("lat"), 0.0)
        assertEquals(60L, moved.getLong("age"))
        // Con el reloj cambiado el punto no se manda, pero que se movió sí.
        val bare = parked.copy(moved = true).message(0)!!
        assertEquals(listOf("moved"), bare.keys().asSequence().toList())
        assertNull(parked.message(0))
    }

    // Soltar el GPS tras 10 minutos quieto.

    private val rest = SpotRest()

    @Test
    fun withoutAScannerTheGpsIsNeverReleased() {
        val blind = SpotRest()
        assertTrue(blind.step(0, 0f, 0, false))
        assertNull(blind.waitMs(0))
        assertTrue(blind.step(SpotRest.REST_MS * 3, 0f, 0, false))
        // Con escáner sí se suelta, y si el escáner se va se vuelve a pedir.
        assertTrue(blind.step(SpotRest.REST_MS * 3, 0f, 0, true))
        assertFalse(blind.step(SpotRest.REST_MS * 4, 0f, 0, true))
        assertTrue(blind.step(SpotRest.REST_MS * 4 + 1, 0f, 0, false))
    }
    private val tenMinutes = 10 * 60_000L

    /** Quieto desde [start]: a los 10 minutos lo suelta. */
    private fun restNow() {
        assertTrue(rest.step(start, 0f, 0, true))
        assertEquals(tenMinutes, rest.waitMs(start))
        assertTrue(rest.step(start + tenMinutes - 1, 3f, 0, true))
        assertEquals(1L, rest.waitMs(start + tenMinutes - 1))
        assertFalse(rest.step(start + tenMinutes, 0f, 0, true))
        assertNull(rest.waitMs(start + tenMinutes))
    }

    @Test
    fun tenMinutesStillReleasesTheGpsAndMovementTakesItAgain() {
        restNow()
        // Al apagarse el GPS la velocidad deja de saberse: sigue suelto.
        assertFalse(rest.step(start + tenMinutes + 1, null, 0, true))
        assertNull(rest.waitMs(start + tenMinutes + 1))
        assertFalse(rest.step(start + tenMinutes + 5_000, 0f, 0, true))
        assertTrue(rest.step(start + tenMinutes + 6_000, 3.1f, 0, true))
        // Y vuelve a contar desde que se detiene.
        assertTrue(rest.step(start + tenMinutes + 7_000, 0f, 0, true))
        assertTrue(rest.step(start + 2 * tenMinutes, 0f, 0, true))
        assertFalse(rest.step(start + 2 * tenMinutes + 7_000, 0f, 0, true))
    }

    @Test
    fun someoneElseUsingTheLocationTakesTheGpsAgainForAnotherTenMinutes() {
        restNow()
        val at = start + tenMinutes + 60_000
        assertTrue(rest.step(at, null, 1, true))
        assertTrue(rest.step(at + 1_000, 0f, 1, true))
        assertFalse(rest.step(at + 1_000 + tenMinutes, 0f, 1, true))
    }

    @Test
    fun ownRequestIsNotSomeoneElse() {
        restNow()
        rest.seen(1)
        assertFalse(rest.step(start + tenMinutes + 1, 0f, 1, true))
    }

    @Test
    fun movingOrUnknownSpeedStartsTheCountOver() {
        for (other in listOf(20f, null)) {
            val rest = SpotRest()
            rest.step(start, 0f, 0, true)
            assertTrue(rest.step(start + tenMinutes - 1_000, other, 0, true))
            assertNull(rest.waitMs(start + tenMinutes - 1_000))
            assertTrue(rest.step(start + tenMinutes, 0f, 0, true))
            assertFalse(rest.step(start + 2 * tenMinutes, 0f, 0, true))
        }
        // Sin saber nunca la velocidad no se suelta.
        val blind = SpotRest()
        for (m in 0L..60L) assertTrue(blind.step(start + m * 60_000, null, 0, true))
    }

    @Test
    fun ignitionOffSavesThePendingStopAtOnceAndOnlyOnce() {
        step(start - 1_000, 40f)
        assertNull(step(start, 0f))
        assertEquals(fix(start), rule.ignitionOff(start + 500, fix(start)))
        assertNull(rule.ignitionOff(start + 600, fix(start + 600)))
        for (s in 1L..60L) assertNull(step(start + s * 1_000, 0f))
    }

    @Test
    fun ignitionOffWithNothingPendingKeepsTheSavedSpot() {
        assertNull(rule.ignitionOff(start, fix(start)))
        park()
        assertNull(rule.ignitionOff(start + 90_000, fix(start + 90_000, meters = 25.0)))
    }

    @Test
    fun ignitionOffNeedsAGoodPoint() {
        step(start, 40f)
        assertNull(rule.ignitionOff(start + 1_000, null))
        assertNull(rule.ignitionOff(start + 1_000, fix(start, accuracy = 80f)))
        // Sigue pendiente: el primer punto bueno al parar todavía se guarda.
        step(start + 2_000, 0f)
        assertNotNull(step(start + 5_000, 0f))
    }

    @Test
    fun aFalseIgnitionOffIsCorrectedByTheNextStop() {
        step(start, 40f)
        assertNotNull(rule.ignitionOff(start + 1_000, fix(start)))
        step(start + 2_000, 40f, meters = 300.0)
        step(start + 3_000, 0f, meters = 310.0)
        assertEquals(fix(start + 6_000, 310.0), step(start + 6_000, 0f, meters = 310.0))
    }
}
