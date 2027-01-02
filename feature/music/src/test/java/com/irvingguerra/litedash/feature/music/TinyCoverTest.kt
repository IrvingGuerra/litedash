package com.irvingguerra.litedash.feature.music

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Irving, 2027-01-01: si la carátula quedaría muy chica en su cuadro, que llene el widget. */
class TinyCoverTest {
    @Test
    fun aMediumNarrowWidgetHasATinyCover() {
        assertTrue(coverIsTiny(300.dp, 130.dp))
    }

    @Test
    fun tallWideOrVeryLowWidgetsKeepTheirs() {
        assertFalse(coverIsTiny(300.dp, 300.dp))
        assertFalse(coverIsTiny(500.dp, 130.dp))
        assertFalse(coverIsTiny(300.dp, 70.dp))
    }
}
