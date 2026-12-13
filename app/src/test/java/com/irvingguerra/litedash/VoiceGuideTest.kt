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
}
