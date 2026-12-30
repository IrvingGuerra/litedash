package com.irvingguerra.litedash.feature.map

import com.irvingguerra.litedash.feature.map.LdmWriter.Edge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** El límite de velocidad de la ruta ([SpeedLimits]) y de la calle donde vas ([roadMatch]). */
class SpeedLimitTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ArrayList<RoadGraph>()

    @After
    fun closeAll() = opened.forEach { it.close() }

    @Test
    fun limitsMergeEqualNeighboursAndLookUpByMeters() {
        val l = SpeedLimits.of(doubleArrayOf(0.0, 100.0, 250.0, 400.0), intArrayOf(50, 50, 0, 80))
        assertTrue(l.known)
        assertEquals(50, l.at(0.0))
        assertEquals(50, l.at(249.9))
        assertEquals(0, l.at(300.0))
        assertEquals(80, l.at(400.0))
        assertEquals(80, l.at(10_000.0))
        assertEquals(50, l.at(-5.0))
    }

    @Test
    fun noLimitAnywhereIsNone() {
        assertSame(SpeedLimits.NONE, SpeedLimits.of(doubleArrayOf(0.0, 10.0), intArrayOf(0, 0)))
        assertFalse(SpeedLimits.NONE.known)
        assertEquals(0, SpeedLimits.NONE.at(5.0))
    }

    @Test
    fun scaledFollowsTheRoundedLength() {
        val l = SpeedLimits.of(doubleArrayOf(0.0, 100.0), intArrayOf(40, 60)).scaled(1.1)
        assertEquals(40, l.at(105.0))
        assertEquals(60, l.at(111.0))
    }

    @Test
    fun alongRoadAcceptsBothWaysAndRejectsCrossStreets() {
        assertTrue(alongRoad(90f, 100f))
        assertTrue(alongRoad(90f, 265f))
        assertTrue(alongRoad(350f, 20f))
        assertFalse(alongRoad(90f, 0f))
        assertFalse(alongRoad(0f, 60f))
    }

    @Test
    fun onlySideStreetClassesAreDroppedAndOnlyAtSpeed() {
        // residential, living_street y service; ni unclassified (5) ni los enlaces ni road (13).
        assertEquals(listOf(6, 7, 14), (0..14).filter { besideTheRoad(it, 70f) })
        assertFalse(besideTheRoad(6, 69.9f))
        assertFalse(besideTheRoad(6, null))
        assertFalse(besideTheRoad(null, 100f))
    }

    /** Una avenida al este (60 km/h) y una calle al norte (30 km/h) que salen del mismo cruce. */
    private fun corner(): RoadGraph {
        val pts = listOf(intArrayOf(LAT0, LON0), intArrayOf(LAT0, LON0 + 4_000), intArrayOf(LAT0 + 4_000, LON0))
        val file = tmp.newFile()
        LdmWriter.write(file, pts, listOf(Edge(0, 1, maxKmh = 60, name = "Avenida"), Edge(0, 2, maxKmh = 30, name = "Calle")), emptyList())
        return RoadGraph.open(file)!!.also { opened += it }
    }

    @Test
    fun nearTheCornerTheHeadingPicksTheStreet() {
        val g = corner()
        // A 15 m del cruce, sobre la diagonal: las dos calles quedan igual de cerca; el rumbo decide.
        val lat = (LAT0 + 100) / 1e6
        val lon = (LON0 + 100) / 1e6
        assertEquals(60, g.maxKmh(roadMatch(g, lat, lon, 90f)!!.edge))
        assertEquals(30, g.maxKmh(roadMatch(g, lat, lon, 0f)!!.edge))
        // Sin rumbo, la más cercana (cualquiera); en diagonal ninguna va con el rumbo.
        assertNotNull(roadMatch(g, lat, lon, null))
        assertEquals(null, roadMatch(g, lat, lon, 45f))
    }

    @Test
    fun routeCarriesTheLimitOfEachStreet() {
        val pts = listOf(intArrayOf(LAT0, LON0), intArrayOf(LAT0, LON0 + 4_000), intArrayOf(LAT0, LON0 + 8_000))
        val file = tmp.newFile()
        LdmWriter.write(file, pts, listOf(Edge(0, 1, maxKmh = 50, name = "Uno"), Edge(1, 2, maxKmh = 80, name = "Dos")), emptyList())
        val g = RoadGraph.open(file)!!.also { opened += it }
        val r = Router(g).route(LAT0 / 1e6, (LON0 + 500) / 1e6, LAT0 / 1e6, (LON0 + 7_500) / 1e6).getOrThrow()
        assertEquals(50, r.limits.at(10.0))
        assertEquals(80, r.limits.at(r.distanceM - 10.0))
        // Redondear las vueltas no los pierde.
        val round = r.rounded()
        assertEquals(50, round.limits.at(10.0))
        assertEquals(80, round.limits.at(round.distanceM - 10.0))
    }

    private companion object {
        const val LAT0 = 19_400_000
        const val LON0 = -99_100_000
    }
}
