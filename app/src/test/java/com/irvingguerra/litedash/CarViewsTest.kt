package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.dashboard.Tile
import com.irvingguerra.litedash.feature.dashboard.TileTypes
import org.junit.Assert.assertEquals
import org.junit.Test

class CarViewsTest {
    private fun tile(type: String, data: String = "") = Tile("mine", type, 1, 2, 10, 6, data)

    @Test
    fun savedWidgetsKeepTheirView() {
        assertEquals(CarView.THREE_D, tile(TileTypes.CAR).carView)
        assertEquals(CarView.TOP, tile(TileTypes.CAR, "view=top").carView)
        assertEquals(CarView.ROAD, tile(TileTypes.ROAD, "speed=hidden").carView)
    }

    @Test
    fun changingTheViewKeepsPlaceAndOptions() {
        val start = tile(TileTypes.CAR, "card=on;lights=on;tires=off;view=top")
        val road = start.seenAs(CarView.ROAD)
        assertEquals(CarView.ROAD, road.carView)
        // Cambiar algo de la carretera no pierde lo de las otras vistas, ni al revés.
        val edited = road.copy(data = RoadLook.parse(road.data).copy(speed = RoadSpeed.CENTER).encode())
        val back = edited.seenAs(CarView.TOP)
        assertEquals(CarView.TOP, back.carView)
        assertEquals(true, WidgetFlags.carLights(back.data) && WidgetFlags.carCard(back.data))
        assertEquals(false, TileTires.parse(back.data))
        assertEquals(RoadSpeed.CENTER, RoadLook.parse(back.seenAs(CarView.ROAD).data).speed)
        assertEquals(start.copy(type = back.type, data = back.data), back)
    }

    @Test
    fun goingToTheSameViewChangesNothing() {
        for (t in listOf(tile(TileTypes.CAR, "card=on"), tile(TileTypes.ROAD, "speed=gauge"))) assertEquals(t, t.seenAs(t.carView))
    }
}
