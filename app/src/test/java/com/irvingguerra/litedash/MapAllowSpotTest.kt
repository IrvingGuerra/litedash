package com.irvingguerra.litedash

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** «Permitir ubicación» en el widget Mapa: nunca encima de Casa y Trabajo. */
class MapAllowSpotTest {
    @Test
    fun audit03A2_theButtonLeavesHomeAndWorkFree() {
        // Ancho y alto con los atajos abajo a la derecha, y angosto con ellos bajo el título.
        assertEquals(AllowSpot.TOP, allowSpot(520.dp, 300.dp, places = true))
        assertEquals(AllowSpot.TOP, allowSpot(340.dp, 300.dp, places = true))
        // De 120 a 180 dp de alto van a media altura: no cabe arriba ni abajo.
        assertEquals(AllowSpot.TOP, allowSpot(520.dp, 180.dp, places = true))
        assertEquals(AllowSpot.ICON, allowSpot(520.dp, 179.dp, places = true))
    }

    @Test
    fun withoutPlacesItStaysAsItWas() {
        assertEquals(AllowSpot.BOTTOM, allowSpot(260.dp, 120.dp, places = false))
        assertEquals(AllowSpot.BOTTOM, allowSpot(520.dp, 300.dp, places = false))
        assertEquals(AllowSpot.ICON, allowSpot(259.dp, 300.dp, places = false))
        assertEquals(AllowSpot.ICON, allowSpot(520.dp, 119.dp, places = false))
    }
}
