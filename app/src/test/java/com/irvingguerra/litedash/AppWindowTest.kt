package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
