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

    @Test
    fun theRoadComesAndGoesWithTheSpeed() {
        val limit = RoadAt.V20.limitKmh(miles = false)
        assertEquals(listOf(false, false, null, true, true, null), listOf(0f, 11f, 15f, 20f, 90f, null).map { wantsRoad(it, limit) })
        // En millas se cumple lo que dice el botón: 10 mph, no 20 km/h.
        assertEquals(true, wantsRoad(16.2f, RoadAt.V20.limitKmh(miles = true)))
    }

    @Test
    fun theAutomaticRoadSurvivesEditingTheRoad() {
        val auto = tile(TileTypes.CAR, "road_at=40")
        assertEquals(RoadAt.V40, auto.autoRoad)
        // Con la carretera elegida a mano no hay cambio solo; al volver al 3D, sigue como estaba.
        val road = auto.seenAs(CarView.ROAD)
        assertEquals(null, road.autoRoad)
        val edited = road.copy(data = RoadLook.parse(road.data).copy(speed = RoadSpeed.CENTER).encode())
        assertEquals(RoadAt.V40, edited.seenAs(CarView.THREE_D).autoRoad)
        assertEquals(null, tile(TileTypes.CAR, "road_at=7").autoRoad)
    }
}
