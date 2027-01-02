package com.irvingguerra.litedash.feature.music

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test

class RoundPlayerTest {
    /** La fila de tres botones siempre cabe entera en el círculo, también en el más chico. */
    @Test
    fun theThreeButtonsStayInsideTheCircle() {
        for ((size, width) in listOf(ROUND_MIN - 16.dp to 130.dp, 200.dp to 156.dp, 279.dp to 156.dp, 280.dp to 212.dp, 480.dp to 212.dp)) {
            assertTrue("$size", chord(size, roundControlsBottom(size, width)) >= width)
        }
    }
}
