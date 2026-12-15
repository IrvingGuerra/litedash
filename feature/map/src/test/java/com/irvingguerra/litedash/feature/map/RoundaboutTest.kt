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

    private fun graph(
        flagged: Boolean, vertices: List<IntArray> = this.vertices, edges: List<Edge> = this.edges, wide: Boolean = false,
    ): RoadGraph {
        val file = tmp.newFile()
        LdmWriter.write(
            file, vertices, edges, emptyList(), roundabouts = if (flagged) setOf(0, 1, 2, 3) else emptySet(), wideProfiles = wide,
        )
        return (RoadGraph.open(file) ?: error("no abrió el mapa de prueba")).also { opened += it }
    }

    /** Un punto a media cuerda del anillo, entre sus cruces [a] y [b]. */
    private fun ringMid(a: Int, b: Int) =
        doubleArrayOf((vertices[a][0] + vertices[b][0]) / 2e6, (vertices[a][1] + vertices[b][1]) / 2e6)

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

    @Test
    fun aOneWayStreetThatOnlyEntersIsNotAnExit() {
        // Auditoría 1.12.1 (11-A3): si la Calle Oriente solo ENTRA al anillo, por ella no se sale: no cuenta como salida.
        fun exitTo6(oneway: Int): Int {
            val g = graph(flagged = true, edges = edges.mapIndexed { i, e -> if (i == 5) e.copy(oneway = oneway) else e })
            val m = turns(route(g, to = 6)).single()
            assertEquals(ManeuverType.ROUNDABOUT, m.type)
            assertEquals("Calle Norte", m.road)
            return m.exit
        }
        // Edge(1, 5) con -1 = solo 5 → 1 (entra).
        assertEquals(1, exitTo6(oneway = -1))
        // De doble sentido sí se puede salir por ella: cuenta.
        assertEquals(2, exitTo6(oneway = 0))
    }

    @Test
    fun aRouteThatStartsInsideTheRingGivesTheNormalTurnOnLeaving() {
        // Auditoría 1.12.1 (11-A3): recalcular dentro de la glorieta (te pasaste la salida) da la vuelta normal al salir,
        // sin «toma la salida N» (Dudas 1 del informe: se queda así).
        val from = ringMid(1, 2)
        val dest = armMid(7)
        val r = Router(graph(flagged = true)).route(from[0], from[1], dest[0], dest[1]).getOrThrow()
        val t = turns(r)
        assertTrue("sin glorieta: $t", t.none { it.type == ManeuverType.ROUNDABOUT })
        val m = t.single()
        assertEquals("Calle Poniente", m.road)
        assertEquals(vertices[3][0], r.points[2 * m.point])
        assertEquals(vertices[3][1], r.points[2 * m.point + 1])
    }

    @Test
    fun aDestinationInsideTheRingIsAnnouncedOnEntering() {
        // Auditoría 1.12.1 (11-A1): el destino está en la glorieta (una tienda en el anillo). Antes no se decía nada
        // entre la salida y «Llegaste»; ahora se avisa al entrar, en el cruce del sur, y nada más dentro.
        val from = armMid(4)
        val dest = ringMid(1, 2)
        val r = Router(graph(flagged = true)).route(from[0], from[1], dest[0], dest[1]).getOrThrow()
        val m = turns(r).single()
        assertEquals(ManeuverType.ROUNDABOUT, m.type)
        assertEquals(Maneuver.EXIT_INSIDE, m.exit)
        assertEquals(vertices[0][0], r.points[2 * m.point])
        assertEquals(vertices[0][1], r.points[2 * m.point + 1])
    }

    @Test
    fun readsWideProfiles() {
        // Auditoría 1.12.1 (11-A3): índice de perfil de 4 bytes (estados con más de 65 535 perfiles).
        val g = graph(flagged = true, wide = true)
        assertEquals(4, (0 until g.edgeCount).count { g.roundabout(it) })
        val m = turns(route(g, to = 5)).single()
        assertEquals(ManeuverType.ROUNDABOUT, m.type)
        assertEquals(1, m.exit)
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
