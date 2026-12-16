package com.irvingguerra.litedash.feature.map

import com.irvingguerra.litedash.feature.map.LdmWriter.Edge
import com.irvingguerra.litedash.feature.map.LdmWriter.Lanes
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Carriles (1.14): un cruce en T+ con una avenida de ~300 m que llega del sur (vértice 0 → 1) y sigue al norte (1 → 2),
 * y dos calles: al oriente (1 → 3) y al poniente (1 → 4).
 */
class LanesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ArrayList<RoadGraph>()

    @After
    fun closeAll() = opened.forEach { it.close() }

    private val vertices = listOf(
        intArrayOf(LAT0 - ARM_LAT, LON0), intArrayOf(LAT0, LON0), intArrayOf(LAT0 + ARM_LAT, LON0),
        intArrayOf(LAT0, LON0 + ARM_LON), intArrayOf(LAT0, LON0 - ARM_LON),
    )

    private fun edges(eastClass: Int = 6) = listOf(
        Edge(0, 1, cls = 2, name = "Avenida Sur"), Edge(1, 2, cls = 2, name = "Avenida Norte"),
        Edge(1, 3, cls = eastClass, name = "Calle Oriente"), Edge(1, 4, name = "Calle Poniente"),
    )

    private fun graph(
        lanes: Map<Int, Lanes>, eastClass: Int = 6, marks: List<LdmWriter.Mark> = emptyList(), leftHand: Boolean = false,
    ): RoadGraph {
        val file = tmp.newFile()
        LdmWriter.write(file, vertices, edges(eastClass), emptyList(), marks = marks, lanes = lanes, leftHand = leftHand)
        return (RoadGraph.open(file) ?: error("no abrió el mapa de prueba")).also { opened += it }
    }

    private fun mid(v: Int, w: Int) = doubleArrayOf((vertices[v][0] + vertices[w][0]) / 2e6, (vertices[v][1] + vertices[w][1]) / 2e6)

    private fun turn(g: RoadGraph, to: Int, router: Router = Router(g)): Maneuver {
        val a = mid(0, 1)
        val b = mid(1, to)
        val r = router.route(a[0], a[1], b[0], b[1]).getOrThrow()
        return r.maneuvers.single { it.type != ManeuverType.DEPART && it.type != ManeuverType.ARRIVE }
    }

    @Test
    fun readsLaneCountsBothWays() {
        val g = graph(mapOf(0 to Lanes(total = 5, fwd = 3, bwd = 2), 1 to Lanes(total = 4)))
        assertEquals(3, g.laneCount(0, forward = true))
        assertEquals(2, g.laneCount(0, forward = false))
        // Doble sentido con solo el total: la mitad (hacia arriba) a cada lado.
        assertEquals(2, g.laneCount(1, forward = true))
        assertEquals(0, g.laneCount(2, forward = true))
    }

    @Test
    fun usesTheArrowsOfTheMap() {
        val g = graph(mapOf(0 to Lanes(total = 3, fwd = 3, turnF = "left|through|through;right")))
        val left = turn(g, 4).lanes!!
        assertEquals(LaneSource.MAP, left.source)
        assertEquals(3, left.count)
        assertTrue(left.isGood(0))
        assertFalse(left.isGood(1))
        val right = turn(g, 3).lanes!!
        assertEquals(0b100, right.good)
        assertEquals(LaneTurn.THROUGH or LaneTurn.RIGHT, right.arrows[2])
    }

    @Test
    fun guessesWithoutArrows() {
        val g = graph(mapOf(0 to Lanes(total = 3, fwd = 3)))
        val right = turn(g, 3).lanes!!
        assertEquals(LaneSource.GUESS, right.source)
        assertEquals(0b100, right.good)
        assertEquals(1, right.side)
        assertEquals(0b001, turn(g, 4).lanes!!.good)
    }

    @Test
    fun noLanesOnASingleLaneStreet() {
        // Calle sin datos de clase residencial: un carril, nada que mostrar.
        val g = graph(mapOf(0 to Lanes(total = 2)))
        assertNull(turn(g, 3).lanes)
    }

    @Test
    fun routeKnowsTheLanesAlongTheWay() {
        val g = graph(mapOf(0 to Lanes(total = 6, fwd = 3, bwd = 3)))
        val a = mid(0, 1)
        val b = mid(1, 2)
        val r = Router(g).route(a[0], a[1], b[0], b[1]).getOrThrow()
        assertEquals(3, r.lanes.at(1.0))
        // La avenida al norte no dice: primaria = 2 supuestos.
        assertEquals(2, r.lanes.at(r.distanceM - 1))
    }

    @Test
    fun exitSignFromTheJunctionAndTheRamp() {
        val g = graph(
            mapOf(0 to Lanes(total = 2, fwd = 2), 2 to Lanes(dest = "Toluca", destRef = "MEX 15D")), eastClass = 8,
            marks = listOf(LdmWriter.Mark(1, edge = false, pos = 0, type = 7, text = "12A\u001fToluca Centro")),
        )
        val sign = turn(g, 3).sign!!
        assertEquals("12A", sign.number)
        assertEquals("MEX 15D", sign.ref)
        assertEquals("Toluca", sign.to)
        // A una calle normal sin salida marcada no hay letrero.
        assertNull(turn(g, 4).sign)
    }

    @Test
    fun uturnLaneDependsOnTheDrivingSide() {
        assertEquals(1, LaneGuide.of(ManeuverType.UTURN, null, LaneSource.MAP, 3, leftHand = false)!!.good)
        assertEquals(0b100, LaneGuide.of(ManeuverType.UTURN, null, LaneSource.MAP, 3, leftHand = true)!!.good)
        assertTrue(graph(emptyMap<Int, Lanes>() + (0 to Lanes(total = 2)), leftHand = true).leftHand)
        assertTrue(leftHandRegion("gb-greater-london"))
        assertFalse(leftHandRegion("mx-colima"))
    }

    @Test
    fun parsesTurnLanes() {
        val a = LaneTurn.parse("left;through|through||slight_right;right")!!
        assertEquals(4, a.size)
        assertEquals(LaneTurn.LEFT or LaneTurn.THROUGH, a[0])
        assertEquals(0, a[2])
        assertNull(LaneTurn.parse(""))
        // Sin flecha cuenta como derecho; si nada sirve para la vuelta se deduce.
        val g = LaneGuide.of(ManeuverType.STRAIGHT, intArrayOf(LaneTurn.LEFT, 0, 0), LaneSource.MAP, 3, false)!!
        assertEquals(0b110, g.good)
        assertNull(LaneGuide.of(ManeuverType.STRAIGHT, null, LaneSource.MAP, 3, false))
        assertNull(LaneGuide.of(ManeuverType.ROUNDABOUT, intArrayOf(LaneTurn.LEFT, LaneTurn.RIGHT), LaneSource.MAP, 2, false))
    }

    @Test
    fun readsOsrmLanesAndSigns() {
        val step = JSONObject(
            """{"exits":"23","destinations":"A 100: Berlin-Zentrum","intersections":[{"lanes":[
            {"indications":["straight"],"valid":false},{"indications":["straight"],"valid":false},
            {"indications":["slight right"],"valid":true}]}]}""",
        )
        val lanes = osrmLanes(step)
        assertNotNull(lanes)
        assertEquals(0b100, lanes!!.good)
        assertEquals(LaneSource.ONLINE, lanes.source)
        val sign = osrmSign(step)!!
        assertEquals("23", sign.number)
        assertEquals("A 100", sign.ref)
        assertEquals("Berlin-Zentrum", sign.to)
        // Todos sirven: nada que decir.
        assertNull(osrmLanes(JSONObject("""{"intersections":[{"lanes":[{"indications":["straight"],"valid":true},{"indications":["straight"],"valid":true}]}]}""")))
    }

    @Test
    fun carSitsInTheMiddleLaneAndMovesToTheGoodOneNearTheTurn() {
        val lanes = RouteLanes.of(doubleArrayOf(0.0, 500.0), intArrayOf(4, 3))
        val atM = doubleArrayOf(0.0, 200.0, 499.0, 600.0)
        // Lejos: 4 carriles → el derecho de los dos de en medio (2); luego 3 → el de en medio (1).
        val far = LaneLayout(lanes, atM, 499.0, null)
        assertEquals((4 shl 8) or 2, far.pack(1))
        assertEquals((3 shl 8) or 1, far.pack(3))
        // Cerca de una vuelta a la derecha con 4 carriles: hasta la vuelta, en el de la derecha; después, igual que antes.
        val right = LaneGuide.of(ManeuverType.RIGHT, null, LaneSource.GUESS, 4, false)
        val near = LaneLayout(lanes, atM, 499.0, right)
        assertEquals((4 shl 8) or 3, near.pack(2))
        assertEquals((3 shl 8) or 1, near.pack(3))
        // Un solo carril o sin datos: sin rayas.
        assertEquals(0, LaneLayout(RouteLanes.NONE, atM, 0.0, null).pack(0))
    }

    private companion object {
        const val LAT0 = 19_432_600
        const val LON0 = -99_133_200
        const val ARM_LAT = 2_700
        const val ARM_LON = 2_860
    }
}
