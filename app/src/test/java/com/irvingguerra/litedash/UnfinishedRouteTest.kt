package com.irvingguerra.litedash

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La guía que se quedó a medias al apagarse la pantalla: cuándo se pregunta si se sigue. */
class UnfinishedRouteTest {
    private val hour = 3_600_000L
    private val saved = SavedRoute(pointHit("Puebla", 19.0437, -98.1982), at = 100 * hour)

    @Test
    fun aStopOnTheWayAsks() = assertTrue(worthResuming(saved, 19.2, -98.5, now = 101 * hour))

    @Test
    fun theNextDayDoesNot() = assertFalse(worthResuming(saved, 19.2, -98.5, now = 107 * hour))

    /** Se estacionó a dos cuadras y apagó antes de «Llegaste». */
    @Test
    fun almostThereDoesNot() = assertFalse(worthResuming(saved, 19.0437, -98.2020, now = 100 * hour + 60_000))

    @Test
    fun aClockThatStartedBehindStillAsks() = assertTrue(worthResuming(saved, 19.2, -98.5, now = 0))

    /** El lugar se guarda y se lee igual, también sin nombre. */
    @Test
    fun thePlaceSurvivesTheRestart() {
        val back = placesFromJson(placesToJson(listOf(pointHit(null, 19.5, -99.25)))).single()
        assertTrue(back.name.isEmpty() && back.lat == 19.5 && back.lon == -99.25)
    }
}
