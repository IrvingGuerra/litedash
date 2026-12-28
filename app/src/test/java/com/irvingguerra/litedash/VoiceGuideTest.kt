package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.map.AlertKind
import com.irvingguerra.litedash.feature.map.GuidanceState
import com.irvingguerra.litedash.feature.map.RoadAlert
import com.irvingguerra.litedash.feature.map.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class VoiceGuideTest {
    private val route = Route(intArrayOf(0, 0, 1000, 1000), 1500.0, 120.0, "", emptyList())

    private fun state(next: Int, toNext: Double, arrived: Boolean = false, off: Boolean = false) =
        GuidanceState(0.0, 0, 0f, next, null, toNext, 1000.0, 60.0, off, arrived, 0.0, 0.0, null)

    @Test
    fun eachTurnIsSaidFarThenNearOnce() {
        val cues = VoiceCues()
        // A 50 km/h (13.9 m/s): de lejos a ≤ 347 m, encima a ≤ 97 m.
        assertNull(cues.next(route, state(1, 800.0), 13.9f, null))
        assertEquals(VoiceCue.Turn(1, 340.0), cues.next(route, state(1, 340.0), 13.9f, null))
        assertNull(cues.next(route, state(1, 300.0), 13.9f, null))
        assertEquals(VoiceCue.Turn(1, null), cues.next(route, state(1, 90.0), 13.9f, null))
        assertNull(cues.next(route, state(1, 40.0), 13.9f, null))
        // La siguiente vuelta empieza de nuevo.
        assertEquals(VoiceCue.Turn(2, 300.0), cues.next(route, state(2, 300.0), 13.9f, null))
    }

    @Test
    fun aTurnRightAfterTheLastOneIsSaidOnlyOnce() {
        val cues = VoiceCues()
        // Entra ya dentro del «de lejos» pero muy cerca del «ya»: solo se dice una vez, encima.
        assertNull(cues.next(route, state(1, 120.0), 8f, null))
        assertEquals(VoiceCue.Turn(1, null), cues.next(route, state(1, 60.0), 8f, null))
    }

    @Test
    fun report46DF96_aTurnAlreadyPassedIsNotSaidAgainWhenTheGpsStepsBack() {
        // Entrando despacio a una glorieta el GPS baila alrededor del punto de la vuelta: la guía da la glorieta (1) como
        // «la próxima», luego la que sigue (2), y otra vez la 1… Antes cada regreso la decía de nuevo («Toma la salida 2» ×4).
        val cues = VoiceCues()
        assertEquals(VoiceCue.Turn(1, null), cues.next(route, state(1, 30.0), 3f, null))
        // La que sigue queda cerca: su aviso de lejos se dice una vez, no en cada regreso.
        assertEquals(VoiceCue.Turn(2, 200.0), cues.next(route, state(2, 200.0), 3f, null))
        repeat(3) {
            assertNull(cues.next(route, state(1, 0.0), 3f, null))
            assertNull(cues.next(route, state(2, 200.0), 3f, null))
        }
        // La que sigue se dice normal, y los avisos del camino también mientras baila.
        val bump = RoadAlert(400.0, AlertKind.BUMP)
        assertEquals(VoiceCue.Alert(bump), cues.next(route, state(1, 0.0), 3f, bump))
        assertEquals(VoiceCue.Turn(2, null), cues.next(route, state(2, 50.0), 3f, null))
        // Una ruta nueva (recalculada) empieza de cero.
        val other = Route(intArrayOf(0, 0, 1000, 1000), 1500.0, 120.0, "", emptyList())
        assertEquals(VoiceCue.Turn(1, null), cues.next(other, state(1, 30.0), 3f, null))
    }

    @Test
    fun report46DF96_theGuidanceReallyStepsBackAtASlowTurn() {
        // La causa, con el seguimiento de verdad: 300 m al norte, vuelta y 300 m al este. Con lecturas que bailan ±8 m
        // junto a la vuelta, «la próxima» regresa de la llegada a la vuelta.
        val pts = intArrayOf(0, 0, 2700, 0, 2700, 2700)
        val turn = com.irvingguerra.litedash.feature.map.Maneuver(com.irvingguerra.litedash.feature.map.ManeuverType.RIGHT, 90f, "", 1, 300.0)
        val r = Route(
            pts, 600.0, 60.0, "",
            listOf(
                com.irvingguerra.litedash.feature.map.Maneuver(com.irvingguerra.litedash.feature.map.ManeuverType.DEPART, 0f, "", 0, 0.0),
                turn,
                com.irvingguerra.litedash.feature.map.Maneuver(com.irvingguerra.litedash.feature.map.ManeuverType.ARRIVE, 0f, "", 2, 600.0),
            ),
            doubleArrayOf(0.0, 300.0, 600.0), doubleArrayOf(0.0, 30.0, 60.0),
        )
        val g = com.irvingguerra.litedash.feature.map.Guidance(r)
        val cues = VoiceCues()
        val m = 1.0 / 111_195.0
        var said = 0
        val seen = ArrayList<Int>()
        // Llega, y luego baila: 8 m pasada la vuelta, 4 m antes, 8 m pasada…
        val fixes = listOf(0.0 to 250.0, 0.0 to 296.0, 8.0 to 300.0, 0.0 to 296.0, 8.0 to 300.0, 0.0 to 296.0, 8.0 to 300.0, 40.0 to 300.0)
        for ((east, north) in fixes) {
            val s = g.update(north * m, east * m, 5f, 2f)
            seen += s.next
            if (cues.next(r, s, 2f, null) is VoiceCue.Turn) said++
        }
        assertTrue("la próxima debe regresar: $seen", seen.zipWithNext().any { (a, b) -> b < a })
        // La vuelta se dice una sola vez (antes, 3).
        assertEquals(1, said)
    }

    @Test
    fun arrivalOnceAndNothingOffRoute() {
        val cues = VoiceCues()
        assertNull(cues.next(route, state(1, 50.0, off = true), 10f, null))
        assertEquals(VoiceCue.Arrive, cues.next(route, state(1, 0.0, arrived = true), 0f, null))
        assertNull(cues.next(route, state(1, 0.0, arrived = true), 0f, null))
    }

    @Test
    fun eachAlertOnce() {
        val cues = VoiceCues()
        val bump = RoadAlert(400.0, AlertKind.BUMP)
        assertEquals(VoiceCue.Alert(bump), cues.next(route, state(1, 900.0), 10f, bump))
        assertNull(cues.next(route, state(1, 880.0), 10f, bump))
    }

    @Test
    fun spokenNumbers() {
        assertEquals(10, roundMeters(4.0))
        assertEquals(80, roundMeters(83.0))
        assertEquals(350, roundMeters(340.0))
        assertEquals("2", decimal(1.96, 2, Locale.US))
        assertEquals("1.5", decimal(1.52, 2, Locale.US))
        assertEquals("1,5", decimal(1.52, 2, Locale.GERMANY))
    }

    @Test
    fun issue88_aVoiceThatDidNotStartIsTriedAgainAtMostEvery30s() {
        // Arrancó bien: nunca se rehace.
        assertFalse(voiceRetryDue(failed = false, lastTryAt = 0, now = 10 * VOICE_RETRY_MS))
        // No arrancó: se prueba de nuevo con la siguiente frase, pero no antes de 30 s del último intento.
        assertFalse(voiceRetryDue(failed = true, lastTryAt = 1_000, now = 1_000 + VOICE_RETRY_MS - 1))
        assertTrue(voiceRetryDue(failed = true, lastTryAt = 1_000, now = 1_000 + VOICE_RETRY_MS))
    }

    @Test
    fun lastLineIgnoresTheSilenceBeforeIt() {
        LastLine.state = LastLine.Never
        assertEquals("nunca", LastLine.state.label)
        // El silencio no cuenta ni suelta la música.
        assertFalse(LastLine.heard(VOICE_SILENCE, done = false))
        assertFalse(LastLine.heard(VOICE_SILENCE, done = true))
        assertFalse(LastLine.heard(VOICE_SILENCE, done = true, code = -1))
        assertEquals(LastLine.Never, LastLine.state)
        assertTrue(LastLine.heard(VOICE_UTTERANCE, done = false))
        assertEquals("empezó", LastLine.state.label)
        assertTrue(LastLine.heard(VOICE_UTTERANCE, done = true))
        assertEquals("terminó", LastLine.state.label)
        assertTrue(LastLine.heard(VOICE_UTTERANCE, done = true, code = -4))
        assertEquals("error (-4)", LastLine.state.label)
        LastLine.state = LastLine.Never
    }

    @Test
    fun audit07A1_eachRoadAlertIsSaidOncePerRouteEvenWithAnotherInBetween() {
        // Una caseta a lo lejos y dos topes antes: al pasar cada tope, la caseta vuelve a ser la próxima y se repetía.
        val cues = VoiceCues()
        val toll = RoadAlert(1_000.0, AlertKind.TOLL)
        val bumps = listOf(RoadAlert(300.0, AlertKind.BUMP), RoadAlert(600.0, AlertKind.BUMP))
        val said = listOf(toll, bumps[0], toll, bumps[1], toll, toll).mapNotNull { cues.next(route, state(1, 5_000.0), 10f, it) }
        assertEquals(listOf(toll, bumps[0], bumps[1]).map { VoiceCue.Alert(it) }, said)
        // En una ruta nueva se dice otra vez.
        val other = Route(intArrayOf(0, 0, 1000, 1000), 1500.0, 120.0, "", emptyList())
        assertEquals(VoiceCue.Alert(toll), cues.next(other, state(1, 5_000.0), 10f, toll))
    }
}
