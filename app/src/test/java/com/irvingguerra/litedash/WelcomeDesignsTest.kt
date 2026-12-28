package com.irvingguerra.litedash

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WelcomeDesignsTest {
    /** Los Diseños a la vista a la vez en [w]×[h] sin deslizar. */
    private fun visible(w: Dp, h: Dp, ratio: Float): Int {
        val (columns, width) = designFit(w, h, ratio)
        val rows = (DESIGNS.size + columns - 1) / columns
        val card = (width - BRIEF_PADDING * 2) / ratio + BRIEF_PADDING * 2 + 30.dp
        val fits = width * columns + 12.dp * (columns - 1) <= w && card * rows + 12.dp * (rows - 1) <= h + 0.1.dp
        return if (fits) DESIGNS.size else 0
    }

    @Test
    fun audit04A2_theTwelveDesignsShowTogether() {
        // 1024×600 a 160 dpi: lo que queda sin los puntos, los títulos y los botones (con y sin barras de Android).
        for (h in listOf(260, 300, 340)) {
            assertEquals(6, designFit(960.dp, h.dp, 1.7f).first)
            assertEquals(DESIGNS.size, visible(960.dp, h.dp, 1.7f))
            assertTrue(designFit(960.dp, h.dp, 1.7f).second >= 120.dp)
        }
        // 1280×720 y 11" acostada, y de pie.
        assertEquals(DESIGNS.size, visible(1216.dp, 460.dp, 1.8f))
        assertEquals(DESIGNS.size, visible(1269.dp, 540.dp, 1.7f))
        assertEquals(4, designFit(656.dp, 1000.dp, 0.6f).first)
        assertEquals(DESIGNS.size, visible(656.dp, 1000.dp, 0.6f))
    }

    @Test
    fun audit04A2_aVeryShortScreenStillSlidesInOneRow() = assertEquals(DESIGNS.size, designFit(1216.dp, 160.dp, 2.6f).first)
}
