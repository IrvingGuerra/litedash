package com.irvingguerra.litedash.feature.map

import com.irvingguerra.litedash.feature.map.LdmWriter.Edge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * La guía sin conexión en una glorieta (#125): un anillo de cuatro cruces (~30 m de radio) que se recorre contra el
 * reloj (se maneja por la derecha) y cuatro calles de ~300 m que llegan a él: sur, oriente, norte y poniente.
 */
class RoundaboutTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ArrayList<RoadGraph>()

    @After
    fun closeAll() = opened.forEach { it.close() }

    // Cruces del anillo: 0 sur, 1 oriente, 2 norte, 3 poniente; puntas de las calles: 4 sur, 5 oriente, 6 norte, 7 poniente.
    private val vertices = listOf(
        intArrayOf(LAT0 - R_LAT, LON0), intArrayOf(LAT0, LON0 + R_LON), intArrayOf(LAT0 + R_LAT, LON0), intArrayOf(LAT0, LON0 - R_LON),
        intArrayOf(LAT0 - ARM_LAT, LON0), intArrayOf(LAT0, LON0 + ARM_LON), intArrayOf(LAT0 + ARM_LAT, LON0), intArrayOf(LAT0, LON0 - ARM_LON),
    )

    private val edges = listOf(
        // El anillo (0–3), de un solo sentido y con nombre propio.
        Edge(0, 1, name = "Glorieta", oneway = 1), Edge(1, 2, name = "Glorieta", oneway = 1),
        Edge(2, 3, name = "Glorieta", oneway = 1), Edge(3, 0, name = "Glorieta", oneway = 1),
        // Las calles (4–7).
        Edge(4, 0, name = "Calle Sur"), Edge(1, 5, name = "Calle Oriente"),
        Edge(2, 6, name = "Calle Norte"), Edge(3, 7, name = "Calle Poniente"),
    )

    private fun graph(flagged: Boolean): RoadGraph {
        val file = tmp.newFile()
        LdmWriter.write(file, vertices, edges, emptyList(), roundabouts = if (flagged) setOf(0, 1, 2, 3) else emptySet())
        return (RoadGraph.open(file) ?: error("no abrió el mapa de prueba")).also { opened += it }
    }

    /** Un punto a media calle [v] (su punta). */
    private fun armMid(v: Int) = doubleArrayOf((vertices[v][0] * 0.5 + LAT0 * 0.5) / 1e6, (vertices[v][1] * 0.5 + LON0 * 0.5) / 1e6)

    private fun route(g: RoadGraph, to: Int): Route {
        val from = armMid(4)
        val dest = armMid(to)
        return Router(g).route(from[0], from[1], dest[0], dest[1]).getOrThrow()
    }

    private fun turns(r: Route) = r.maneuvers.filter { it.type != ManeuverType.DEPART && it.type != ManeuverType.ARRIVE }

    @Test
    fun readsTheRoundaboutFlag() {
        val g = graph(flagged = true)
        assertTrue((0 until g.edgeCount).count { g.roundabout(it) } == 4)
        assertFalse(graph(flagged = false).roundabout(0))
    }

    @Test
    fun firstExitToTheRight() {
        val m = turns(route(graph(flagged = true), to = 5)).single()
        assertEquals(ManeuverType.ROUNDABOUT, m.type)
        assertEquals(1, m.exit)
        assertEquals("Calle Oriente", m.road)
        assertTrue("gira a la derecha: ${m.angle}", m.angle in 45f..135f)
    }

    @Test
    fun secondExitStraightAhead() {
        val m = turns(route(graph(flagged = true), to = 6)).single()
        assertEquals(ManeuverType.ROUNDABOUT, m.type)
        assertEquals(2, m.exit)
        assertEquals("Calle Norte", m.road)
        assertTrue("sigue derecho: ${m.angle}", kotlin.math.abs(m.angle) < 30f)
    }

    @Test
    fun thirdExitToTheLeft() {
        val r = route(graph(flagged = true), to = 7)
        val m = turns(r).single()
        assertEquals(ManeuverType.ROUNDABOUT, m.type)
        assertEquals(3, m.exit)
        assertEquals("Calle Poniente", m.road)
        assertTrue("gira a la izquierda: ${m.angle}", m.angle in -135f..-45f)
        // Se avisa al entrar a la glorieta: en el cruce del sur.
        assertEquals(vertices[0][0], r.points[2 * m.point])
        assertEquals(vertices[0][1], r.points[2 * m.point + 1])
    }

    @Test
    fun withoutTheFlagThereIsNoRoundabout() {
        // Un mapa viejo (LDM0) no sabe de glorietas: la guía sigue como antes.
        assertTrue(turns(route(graph(flagged = false), to = 7)).none { it.type == ManeuverType.ROUNDABOUT })
    }

    private companion object {
        const val LAT0 = 19_405_000
        const val LON0 = -99_105_000
        const val R_LAT = 270
        const val R_LON = 286
        const val ARM_LAT = 2_700
        const val ARM_LON = 2_860
    }
}
