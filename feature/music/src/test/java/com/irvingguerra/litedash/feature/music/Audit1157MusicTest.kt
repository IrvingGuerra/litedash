package com.irvingguerra.litedash.feature.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Los cambios de comportamiento aprobados de la auditoría 1.15.7 (la prueba lleva su id). */
class Audit1157MusicTest {
    // —— 08-A2: el reintento pospuesto no le quita el sonido a la radio (el daño del 5D6B0F por otro camino) ——

    @Test
    fun audit08A2_postponedRetryWaitsWhileTheRadioPlays() {
        assertEquals(PostponedRetry.WAIT, postponedRetry(wanted = true, radioOn = true, tries = 0))
        assertEquals(PostponedRetry.TRY, postponedRetry(wanted = true, radioOn = false, tries = 0))
        // Esperar no gasta intentos: con el último disponible, sigue esperando y luego lo usa.
        assertEquals(PostponedRetry.WAIT, postponedRetry(wanted = true, radioOn = true, tries = POSTPONED_RETRIES - 1))
        assertEquals(PostponedRetry.TRY, postponedRetry(wanted = true, radioOn = false, tries = POSTPONED_RETRIES - 1))
    }

    @Test
    fun audit08A2_retryIsDroppedWhenNotWantedOrSpent() {
        for (radioOn in listOf(true, false)) {
            assertEquals(PostponedRetry.DROP, postponedRetry(wanted = false, radioOn = radioOn, tries = 0))
            assertEquals(PostponedRetry.DROP, postponedRetry(wanted = true, radioOn = radioOn, tries = POSTPONED_RETRIES))
        }
    }

    // —— 08-A5: las teclas TopWay (#68) vuelven a intentar su enlace ——

    /** El enlace de mentiras: abre a partir del intento [opensAt]; los reintentos se guardan y se sueltan a mano. */
    private class FakeKeys(private val opensAt: Int) {
        var opens = 0
        var allowed = true
        val sent = mutableListOf<Int>()
        val pending = ArrayDeque<Pair<Long, () -> Unit>>()
        val keys = TopWayBluetoothKeys(
            allowed = { allowed },
            open = { opens++; if (opens >= opensAt) { code -> sent += code } else null },
            thread = { it.run() },
            later = { ms, run -> pending.addLast(ms to run) },
            trace = {},
        )

        fun runRetry() = pending.removeFirst().second()
    }

    @Test
    fun audit08A5_linkIsRetriedAfter30Seconds() {
        val f = FakeKeys(opensAt = 2)
        assertTrue(f.keys.usable)
        f.keys.send(Command.NEXT)
        // Falló: los botones van por el camino de siempre mientras no abra.
        assertFalse(f.keys.usable)
        assertEquals(30_000L, f.pending.single().first)
        f.runRetry()
        assertTrue(f.keys.usable)
        // El reintento no manda por su cuenta la orden vieja.
        assertEquals(emptyList<Int>(), f.sent)
        f.keys.send(Command.NEXT)
        assertEquals(listOf(19), f.sent)
        assertEquals(2, f.opens)
        assertTrue(f.pending.isEmpty())
    }

    @Test
    fun audit08A5_retriesStopAtTheCap() {
        val f = FakeKeys(opensAt = Int.MAX_VALUE)
        f.keys.send(Command.PAUSE)
        var retries = 0
        while (f.pending.isNotEmpty()) {
            assertFalse(f.keys.usable)
            f.runRetry()
            retries++
        }
        assertEquals(3, retries)
        assertEquals(4, f.opens)
        assertFalse(f.keys.usable)
    }

    @Test
    fun audit08A5_twoQuickOrdersShareOneRetry() {
        val f = FakeKeys(opensAt = Int.MAX_VALUE)
        f.keys.send(Command.NEXT)
        f.keys.send(Command.NEXT)
        assertEquals(1, f.pending.size)
    }

    @Test
    fun audit08A5_blockedLinkIsNotRetried() {
        val f = FakeKeys(opensAt = 2)
        f.allowed = false
        f.keys.send(Command.PLAY)
        assertTrue(f.pending.isEmpty())
    }

    // —— 08-A8: buscar la radio de fábrica cuenta solo si Android contestó, y se repite en otra pantalla ——

    @Test
    fun audit08A8_failedQueryDoesNotCountAsDone() {
        assertFalse(sourceGuessDone(launchable = emptySet(), buttons = true))
        assertFalse(sourceGuessDone(launchable = setOf("com.android.settings"), buttons = false))
        assertTrue(sourceGuessDone(launchable = setOf("com.android.settings"), buttons = true))
    }

    private val guesses = listOf(KEY_SOURCES_GUESSED, KEY_RADIO_SCREEN_GUESSED, KEY_TOPWAY_RADIO_GUESSED) + FamilyRadio.entries.map { it.key }

    @Test
    fun audit08A8_anotherScreenSearchesAgainAndKeepsLinkedApps() {
        val store = MemoryPrefs()
        store.edit().putString("learned_on", "other|screen").putString("source_radio", "com.tw.radio").apply()
        for (key in guesses) store.edit().putBoolean(key, true).apply()
        forgetOtherScreen(store)
        for (key in guesses) assertFalse(key, store.getBoolean(key, false))
        assertEquals("com.tw.radio", store.getString("source_radio", null))
    }

    @Test
    fun audit08A8_sameScreenDoesNotSearchAgain() {
        val store = MemoryPrefs()
        forgetOtherScreen(store)
        for (key in guesses) store.edit().putBoolean(key, true).apply()
        forgetOtherScreen(store)
        for (key in guesses) assertTrue(key, store.getBoolean(key, false))
    }

    // —— 09-A1: la biblioteca de Archivos se cierra al cambiar de método ——

    @Test
    fun audit09A1_libraryShowsOnlyWithFiles() {
        assertTrue(libraryShown(MusicMode.FILES, browsing = true))
        assertFalse(libraryShown(MusicMode.FILES, browsing = false))
        for (mode in MusicMode.entries.filter { it != MusicMode.FILES }) assertFalse(mode.name, libraryShown(mode, browsing = true))
    }

    // —— 09-A2: al abrir, saber si la FM suena antes de pedir el Bluetooth (5D6B0F) ——

    @Test
    fun audit09A2_topWayWaitsUpToTwoSecondsForTheRadio() {
        fun step(on: Boolean?, waited: Long) = radioFirst(HeadUnit.TOPWAY, linked = true, radioOn = on, waitedMs = waited)
        assertEquals(RadioFirst.WAIT, step(null, 0))
        assertEquals(RadioFirst.WAIT, step(null, 1_999))
        // Nunca contestó: se pide como antes.
        assertEquals(RadioFirst.ASK, step(null, 2_000))
        // Contestó: no espera más.
        assertEquals(RadioFirst.ASK, step(false, 250))
        assertEquals(RadioFirst.HOLD, step(true, 250))
    }

    @Test
    fun audit09A2_othersAskRightAway() {
        assertEquals(RadioFirst.ASK, radioFirst(HeadUnit.TOPWAY, linked = false, radioOn = null, waitedMs = 0))
        for (family in HeadUnit.entries.filter { it != HeadUnit.TOPWAY }) {
            assertEquals(family.name, RadioFirst.ASK, radioFirst(family, linked = true, radioOn = null, waitedMs = 0))
            // La radio sonando manda en todas, como siempre.
            assertEquals(family.name, RadioFirst.HOLD, radioFirst(family, linked = true, radioOn = true, waitedMs = 0))
        }
    }
}
