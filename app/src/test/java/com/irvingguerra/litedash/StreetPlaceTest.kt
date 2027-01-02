package com.irvingguerra.litedash

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La calle junto a tu flecha no se encima con Casa, Trabajo ni con el estado del mapa (el mapa chico de Malecón). */
class StreetPlaceTest {
    @Test
    fun smallMapKeepsTheStreetAwayFromTheCorners() {
        // El mapa de Malecón en 11": 329 × 297 dp, con la flecha al 60 %; bajo ella no cabe la calle (30 dp).
        val clear = streetClearance(329.dp, 44.dp, places = true, status = true)
        assertEquals(116.dp, clear)
        assertTrue(297.dp * 0.6f + 20.dp + 30.dp > 297.dp - clear)
        assertEquals(209.dp, streetWidth(329.dp))
    }

    @Test
    fun streetGoesWithTheArrowWhereTheCornerWouldTouchIt() {
        assertTrue(streetHitsArrow(329.dp, 297.dp, 44.dp))
        // Clásico en una superancha: mapa bajito.
        assertTrue(streetHitsArrow(430.dp, 190.dp, 0.dp))
        assertFalse(streetHitsArrow(430.dp, 400.dp, 0.dp))
        assertFalse(streetHitsArrow(900.dp, 190.dp, 0.dp))
    }

    @Test
    fun wideMapsAndFreeCornersStayAsTheyWere() {
        assertEquals(0.dp, streetClearance(800.dp, 0.dp, places = true, status = true))
        assertEquals(0.dp, streetClearance(329.dp, 0.dp, places = false, status = false))
        assertEquals(320.dp, streetWidth(800.dp))
    }
}
