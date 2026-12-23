package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppWindowTest {
    @Test
    fun theAppTaskIsBetweenTheTwoMarks() {
        assertEquals(41..41, AppWindow.taskRange(40, 42))
    }

    @Test
    fun noTaskBornMeansTheAppWasAlreadyOpen() {
        assertNull(AppWindow.taskRange(40, 41))
    }

    @Test
    fun aFailedMarkOrMoreThanOneTaskIsUnknown() {
        // Con dos no se sabe cuál es, y mover la ajena la traería al frente.
        assertNull(AppWindow.taskRange(40, 43))
        assertNull(AppWindow.taskRange(-1, 42))
        assertNull(AppWindow.taskRange(40, -1))
        assertNull(AppWindow.taskRange(40, 60))
    }

    @Test
    fun reportAF3C06_hidingDoesNotCutAMoveThatWaitsForItsVerdict() {
        // XTRONS con «ventanas libres» prendidas que abre la app completa: LiteDash deja de verse, el widget pide esconder
        // y la orden en curso debe terminar para saber que falló (si no, se abría completa en cada regreso al inicio).
        assertFalse(AppWindow.cutsPlacing(AppWindow.State.IDLE, placing = true))
        assertFalse(AppWindow.cutsPlacing(AppWindow.State.HIDDEN, placing = true))
        assertFalse(AppWindow.cutsPlacing(AppWindow.State.OPENING, placing = false))
        // Sin orden esperando, esconder corta como siempre.
        assertTrue(AppWindow.cutsPlacing(AppWindow.State.SHOWN, placing = false))
        assertTrue(AppWindow.cutsPlacing(AppWindow.State.IDLE, placing = false))
    }

    @Test
    fun reportAF3C06_anAppThatCoversLiteDashFailedUnlessTheScreenIsOff() {
        assertEquals(AppWindow.State.FAILED, AppWindow.verdict(anyVisible = false, topResumed = false, interactive = true))
        // Con la pantalla apagada LiteDash tampoco se ve: no se sabe, no es un fallo.
        assertEquals(AppWindow.State.IDLE, AppWindow.verdict(anyVisible = false, topResumed = false, interactive = false))
        assertEquals(AppWindow.State.SHOWN, AppWindow.verdict(anyVisible = true, topResumed = false, interactive = true))
        // Nada quedó encima: ese número de tarea ya no existe.
        assertNull(AppWindow.verdict(anyVisible = true, topResumed = true, interactive = true))
    }
}
