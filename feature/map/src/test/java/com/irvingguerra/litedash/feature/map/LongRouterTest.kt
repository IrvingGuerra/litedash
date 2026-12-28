package com.irvingguerra.litedash.feature.map

import com.irvingguerra.litedash.feature.map.LdmWriter.Edge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * La ruta entre regiones con tres archivos chicos armados aquí. Una carretera de oeste a este por 19.40:
 *
 *     región A                  carreteras del país                       región C
 *     calle A (sur → norte)     P1 ── P2 ───── P3 ── P4                   calle C (norte → sur)
 *     a0 ─ P1 ── P2             (y un rodeo P2 ─ X ─ P3 por el norte)     P3 ── P4 ─ c1
 *
 * P1…P4 tienen la misma coordenada en los archivos que los traen: ahí se cosen.
 */
class LongRouterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ArrayList<RoadGraph>()

    @After
    fun closeAll() = opened.forEach { it.close() }

    private val p1 = intArrayOf(LAT, LON)
    private val p2 = intArrayOf(LAT, LON + 3_000)
    private val p3 = intArrayOf(LAT, LON + 40_000)
    private val p4 = intArrayOf(LAT, LON + 43_000)
    private val a0 = intArrayOf(LAT - 2_000, LON)
    private val c1 = intArrayOf(LAT - 2_000, LON + 43_000)
    private val x = intArrayOf(LAT + 30_000, LON + 21_000)

    private fun router(vertices: List<IntArray>, edges: List<Edge>): Router {
        val file = tmp.newFile()
        LdmWriter.write(file, vertices, edges, emptyList())
        val graph = RoadGraph.open(file) ?: error("no abrió el archivo de prueba")
        opened += graph
        return Router(graph)
    }

    /** La calle A sigue al norte de P1 (hay a dónde más ir). [whole] = false: la región solo trae un pedazo de la carretera (hasta Q, que no está en las carreteras del país). */
    private fun regionA(whole: Boolean = true) = router(
        listOf(a0, p1, if (whole) p2 else q, north(p1)),
        listOf(Edge(0, 1, name = "Calle A"), Edge(1, 2, cls = 2, name = "Carretera 1"), Edge(1, 3, name = "Calle A")),
    )

    private fun regionC() = router(
        listOf(p3, p4, c1, north(p4)),
        listOf(Edge(0, 1, cls = 2, name = "Carretera 1"), Edge(1, 2, name = "Calle C"), Edge(1, 3, name = "Calle C")),
    )

    private val q = intArrayOf(LAT, LON + 1_000)
    private fun north(p: IntArray) = intArrayOf(p[0] + 2_000, p[1])

    /** [direct]: sentido del tramo P2–P3 (0 = los dos, 1 = solo al este). */
    private fun roads(direct: Int = 0, detour: Boolean = true) = router(
        listOf(p1, p2, p3, p4, x),
        listOfNotNull(
            Edge(0, 1, cls = 2, name = "Carretera 1"), Edge(1, 2, cls = 0, name = "Carretera 1", oneway = direct),
            Edge(2, 3, cls = 2, name = "Carretera 1"),
            if (detour) Edge(1, 4, cls = 2, name = "Rodeo") else null, if (detour) Edge(4, 2, cls = 2, name = "Rodeo") else null,
        ),
    )

    private fun deg(p: IntArray, dLat: Int = 0, dLon: Int = 0) = doubleArrayOf((p[0] + dLat) / 1e6, (p[1] + dLon) / 1e6)

    /** Un punto a media calle A y otro a media calle C. */
    private val onA = deg(a0, dLat = 1_000)
    private val onC = deg(c1, dLat = 1_000)

    private fun Route.passes(p: IntArray) = (0 until pointCount).any { points[2 * it] == p[0] && points[2 * it + 1] == p[1] }

    private fun Route.checkWhole() {
        for (i in 1 until pointCount) {
            assertTrue("los metros no retroceden", atM[i] >= atM[i - 1])
            assertTrue("los segundos no retroceden", atS[i] >= atS[i - 1])
            assertTrue("sin brincos entre tramos", flatMeters(points, i - 1, i) < 6_000.0)
        }
        assertEquals(distanceM, atM.last(), 1.0)
        assertEquals(seconds, atS.last(), 1.0)
        assertEquals(1, maneuvers.count { it.type == ManeuverType.DEPART })
        assertEquals(1, maneuvers.count { it.type == ManeuverType.ARRIVE })
        assertEquals(ManeuverType.DEPART, maneuvers.first().type)
        assertEquals(ManeuverType.ARRIVE, maneuvers.last().type)
        for (i in 1 until maneuvers.size) assertTrue("vueltas en orden", maneuvers[i].atM >= maneuvers[i - 1].atM)
    }

    @Test
    fun crossesTheCountryWithOnlyTheTwoRegionsAndTheRoads() {
        val r = LongRouter(regionA(), roads(), regionC()).route(onA[0], onA[1], onC[0], onC[1]).getOrThrow()
        r.checkWhole()
        for (p in listOf(p1, p2, p3, p4)) assertTrue("pasa por los cruces compartidos", r.passes(p))
        assertTrue("no toma el rodeo", !r.passes(x))
        // ~111 m de calle A + 43 000 millonésimas de grado de carretera (≈ 4.5 km) + ~111 m de calle C.
        assertEquals(111.0 + 43_000 * 0.111195 * Math.cos(Math.toRadians(19.4)) + 111.0, r.distanceM, 30.0)
        // De la calle A a la carretera y de la carretera a la calle C: una vuelta a la derecha cada una.
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.RIGHT, ManeuverType.RIGHT, ManeuverType.ARRIVE), r.maneuvers.map { it.type })
    }

    @Test
    fun respectsOneWayRoadsOnTheWayBack() {
        // P2 → P3 solo al este: de regreso hay que rodear por X.
        val there = LongRouter(regionA(), roads(direct = 1), regionC()).route(onA[0], onA[1], onC[0], onC[1]).getOrThrow()
        val back = LongRouter(regionC(), roads(direct = 1), regionA()).route(onC[0], onC[1], onA[0], onA[1]).getOrThrow()
        there.checkWhole()
        back.checkWhole()
        assertTrue(!there.passes(x))
        assertTrue("de regreso rodea", back.passes(x))
        assertTrue(back.distanceM > there.distanceM + 1_000)
    }

    @Test
    fun aTurnRightAtTheSeamIsAnnounced() {
        // La región A no llega a P2: el primer tramo termina en P1 y la vuelta a la carretera cae en la costura.
        val r = LongRouter(regionA(whole = false), roads(), regionC()).route(onA[0], onA[1], onC[0], onC[1]).getOrThrow()
        r.checkWhole()
        val turn = r.maneuvers[1]
        assertEquals(ManeuverType.RIGHT, turn.type)
        assertEquals("Carretera 1", turn.road)
        assertEquals(p1[0], r.points[2 * turn.point])
        assertEquals(p1[1], r.points[2 * turn.point + 1])
        assertEquals(111.0, turn.atM, 5.0)
    }

    @Test
    fun aSeamWhereTheRoadOnlyBendsSaysNothing() {
        // Sin más salidas en P1 ni en P4, las dos costuras son la misma calle que dobla: solo salida y llegada.
        val a = router(listOf(a0, p1), listOf(Edge(0, 1, name = "Calle A")))
        val c = router(listOf(p4, c1), listOf(Edge(0, 1, name = "Calle C")))
        val r = LongRouter(a, roads(), c).route(onA[0], onA[1], onC[0], onC[1]).getOrThrow()
        r.checkWhole()
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.ARRIVE), r.maneuvers.map { it.type })
    }

    @Test
    fun aStreetThatLeavesTheRoadMidwayDoesNotGoToTheNextCrossingAndBack() {
        // La calle A sale de la carretera en M, a media recta entre P1 y P2: en las carreteras M es solo un punto de forma.
        // La región no llega a P2, así que la única puerta es P1 (al oeste) y el viaje va al este: sin recorte iría M → P1 → M.
        val m = intArrayOf(LAT, LON + 1_500)
        val start = intArrayOf(LAT - 2_000, LON + 1_500)
        val a = router(
            listOf(start, m, p1, north(m)),
            listOf(Edge(0, 1, name = "Calle A"), Edge(1, 2, cls = 2, name = "Carretera 1"), Edge(1, 3, name = "Calle A")),
        )
        val country = router(
            listOf(p1, p2, p3, p4),
            listOf(Edge(0, 1, listOf(m), cls = 2, name = "Carretera 1"), Edge(1, 2, cls = 0, name = "Carretera 1"), Edge(2, 3, cls = 2, name = "Carretera 1")),
        )
        val from = deg(start, dLat = 1_000)
        val r = LongRouter(a, country, regionC()).route(from[0], from[1], onC[0], onC[1]).getOrThrow()
        r.checkWhole()
        assertTrue("no se pasa hasta P1", !r.passes(p1))
        assertTrue(r.passes(m) && r.passes(p2) && r.passes(p4))
        assertEquals(111.0 + 41_500 * 0.111195 * Math.cos(Math.toRadians(19.4)) + 111.0, r.distanceM, 30.0)
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.RIGHT, ManeuverType.RIGHT, ManeuverType.ARRIVE), r.maneuvers.map { it.type })
        // Y de regreso: la carretera llega a P1 pasando por M, y la calle sale en M.
        val back = LongRouter(regionC(), country, a).route(onC[0], onC[1], from[0], from[1]).getOrThrow()
        back.checkWhole()
        assertTrue("de regreso tampoco", !back.passes(p1))
        assertEquals(r.distanceM, back.distanceM, 5.0)
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.LEFT, ManeuverType.LEFT, ManeuverType.ARRIVE), back.maneuvers.map { it.type })
    }

    @Test
    fun aRoadLegInsideOneStretchKeepsItsCurves() {
        // Las carreteras son un solo tramo P2–P3 con una curva grande al norte: la ruta va por la curva, no en línea recta.
        val bend = intArrayOf(LAT + 8_000, LON + 21_000)
        val country = router(listOf(p2, p3), listOf(Edge(0, 1, listOf(bend), cls = 0, name = "Carretera 1")))
        val r = LongRouter(regionA(), country, regionC()).route(onA[0], onA[1], onC[0], onC[1]).getOrThrow()
        r.checkWhole()
        assertTrue("pasa por la curva", r.passes(bend))
        assertTrue("mide la curva, no la cuerda", r.distanceM > 111.0 + 43_000 * 0.111195 * Math.cos(Math.toRadians(19.4)) + 111.0 + 200.0)
    }

    @Test
    fun aDestinationRightOnTheSharedCrossingArrivesLast() {
        // El destino es el cruce P4 mismo: el último tramo mide cero y no inventa una vuelta después de la llegada.
        val end = deg(p4)
        val r = LongRouter(regionA(), roads(), regionC()).route(onA[0], onA[1], end[0], end[1]).getOrThrow()
        r.checkWhole()
        assertEquals(111.0 + 43_000 * 0.111195 * Math.cos(Math.toRadians(19.4)), r.distanceM, 30.0)
        // Y saliendo del cruce P1 mismo.
        val start = deg(p1)
        val back = LongRouter(regionA(), roads(), regionC()).route(start[0], start[1], onC[0], onC[1]).getOrThrow()
        back.checkWhole()
        assertEquals(43_000 * 0.111195 * Math.cos(Math.toRadians(19.4)) + 111.0, back.distanceM, 30.0)
    }

    @Test
    fun neighbouringRegionsMeetAtTheSameCrossing() {
        // La región C empieza donde acaba la A (P2): no hay tramo de en medio.
        val c = router(listOf(p2, p3, c1), listOf(Edge(0, 1, cls = 2, name = "Carretera 1"), Edge(1, 2, name = "Calle C")))
        val end = doubleArrayOf((p3[0] + c1[0]) / 2 / 1e6, (p3[1] + c1[1]) / 2 / 1e6)
        val onlySeam = router(listOf(p1, p2), listOf(Edge(0, 1, cls = 2, name = "Carretera 1")))
        val r = LongRouter(regionA(), onlySeam, c).route(onA[0], onA[1], end[0], end[1]).getOrThrow()
        r.checkWhole()
        assertTrue(r.passes(p2) && r.passes(p3))
    }

    @Test
    fun withoutASharedCrossingThereIsNoRoute() {
        val far = router(listOf(x, intArrayOf(x[0], x[1] + 2_000)), listOf(Edge(0, 1, cls = 2, name = "Otra")))
        val e = LongRouter(regionA(), far, regionC()).route(onA[0], onA[1], onC[0], onC[1]).exceptionOrNull() as RouteException
        assertEquals(RouteError.NO_PATH, e.error)
        // Las carreteras no llegan de un lado al otro.
        val cut = router(listOf(p1, p2, p3, p4), listOf(Edge(0, 1, cls = 2), Edge(2, 3, cls = 2)))
        val e2 = LongRouter(regionA(), cut, regionC()).route(onA[0], onA[1], onC[0], onC[1]).exceptionOrNull() as RouteException
        assertEquals(RouteError.NO_PATH, e2.error)
    }

    @Test
    fun aPointFarFromAnyStreetSaysWhichEnd() {
        val long = LongRouter(regionA(), roads(), regionC())
        assertEquals(RouteError.FROM_OFF_ROAD, (long.route(10.0, -99.0, onC[0], onC[1]).exceptionOrNull() as RouteException).error)
        assertEquals(RouteError.TO_OFF_ROAD, (long.route(onA[0], onA[1], 10.0, -99.0).exceptionOrNull() as RouteException).error)
    }

    /** A media carretera, fuera de las regiones bajadas (al recalcular): las carreteras hacen también de región de salida. */
    @Test
    fun fromTheMiddleOfTheRoadsToTheRegion() {
        val country = roads()
        val long = LongRouter(country, country, regionC())
        // Sobre P2–P3, a un tercio del camino.
        val from = doubleArrayOf(LAT / 1e6, (LON + 15_000) / 1e6)
        val r = long.route(from[0], from[1], onC[0], onC[1]).getOrThrow()
        r.checkWhole()
        assertTrue(r.passes(p4))
        assertTrue("no regresa a P2", !r.passes(p2))
        assertEquals(28_000 / 1e6 * RoadGraph.M_PER_DEG * Math.cos(Math.toRadians(LAT / 1e6)) + 1_000 / 1e6 * RoadGraph.M_PER_DEG, r.distanceM, 60.0)
        assertTrue(long.nearRoads(from[0], from[1], 500.0))
        assertTrue(!long.nearRoads(from[0] - 0.02, from[1], 500.0))
        // Y contesta otra vez desde otro punto (cada recálculo).
        val again = long.route(from[0], (LON + 30_000) / 1e6, onC[0], onC[1]).getOrThrow()
        again.checkWhole()
        assertTrue(again.distanceM < r.distanceM)
    }

    /**
     * Vas por la calle W–E (210 m), más cerca de W, y las carreteras salen de W y de E ([east] = false: solo de W). Hay
     * otro camino de E a W por F, a [far] millonésimas de grado al sur.
     */
    private fun driving(far: Int, east: Boolean): Route {
        val w = intArrayOf(LAT, LON)
        val e = intArrayOf(LAT, LON + 2_000)
        val f = intArrayOf(LAT - far, LON + 1_000)
        val n = intArrayOf(LAT + 20_000, LON + 1_000)
        val d = intArrayOf(LAT + 40_000, LON + 1_000)
        val end = intArrayOf(LAT + 42_000, LON + 1_000)
        val region = router(listOf(w, e, f), listOf(Edge(0, 1, name = "Tu calle"), Edge(1, 2, name = "Rodeo"), Edge(2, 0, name = "Rodeo")))
        val roads = router(
            listOf(w, e, n, d),
            listOfNotNull(Edge(0, 2, cls = 2, name = "Carretera"), if (east) Edge(1, 2, cls = 2, name = "Carretera") else null, Edge(2, 3, cls = 2, name = "Carretera")),
        )
        val last = router(listOf(n, d, end), listOf(Edge(0, 1, cls = 2, name = "Carretera"), Edge(1, 2, name = "Calle D")))
        val from = deg(w, dLon = 900)
        val to = deg(d, dLat = 1_000)
        return LongRouter(region, roads, last).route(from[0], from[1], to[0], to[1], headingDeg = 90f).getOrThrow().also { it.checkWhole() }
    }

    private fun crossing(dLat: Int, dLon: Int) = intArrayOf(LAT + dLat, LON + dLon)

    @Test
    fun yourHeadingCountsWhenChoosingWhereToLeave() {
        // W queda unos metros más cerca, pero atrás: se sale por E, a donde ya vas.
        val r = driving(far = 100_000, east = true)
        assertTrue("sale por E", r.passes(crossing(0, 2_000)))
        assertTrue("no regresa a W", !r.passes(crossing(0, 0)))
    }

    @Test
    fun aGateBehindYouOnYourOwnStreetIsAUturnNotAnEndlessDetour() {
        // Solo se sale por W, atrás de ti; el único rodeo mide ~22 km.
        val r = driving(far = 100_000, east = false)
        assertTrue(r.passes(crossing(0, 0)))
        assertTrue("sin el rodeo", !r.passes(crossing(-100_000, 1_000)))
        assertTrue("${r.distanceM}", r.distanceM < 5_000)
    }

    @Test
    fun aShortDetourStillBeatsTheUturn() {
        // Dar la vuelta a la manzana tarda menos que la vuelta en U: se rodea, como siempre.
        val r = driving(far = 300, east = false)
        assertTrue("rodea por F", r.passes(crossing(-300, 1_000)))
    }

    @Test
    fun theSameRouterAnswersAgain() {
        val long = LongRouter(regionA(), roads(), regionC())
        val first = long.route(onA[0], onA[1], onC[0], onC[1]).getOrThrow()
        val second = long.route(onA[0], onA[1], onC[0], onC[1]).getOrThrow()
        assertTrue(first.points.contentEquals(second.points))
        assertEquals(first.seconds, second.seconds, 0.0)
    }

    @Test
    fun limitsAndLanesFollowOneAnother() {
        val a = SpeedLimits.of(doubleArrayOf(0.0, 100.0), intArrayOf(40, 60))
        val b = SpeedLimits.of(doubleArrayOf(0.0, 50.0), intArrayOf(60, 110))
        val both = a.then(b, 500.0)
        assertEquals(listOf(40, 60, 60, 110), listOf(50.0, 300.0, 520.0, 560.0).map { both.at(it) })
        val none = SpeedLimits.NONE.then(b, 500.0)
        assertEquals(listOf(0, 60, 110), listOf(499.0, 500.0, 600.0).map { none.at(it) })
        assertEquals(listOf(40, 0), listOf(10.0, 700.0).map { SpeedLimits.of(doubleArrayOf(0.0), intArrayOf(40)).then(SpeedLimits.NONE, 500.0).at(it) })
        val lanes = RouteLanes.of(doubleArrayOf(0.0), intArrayOf(3)).then(RouteLanes.NONE, 200.0)
        assertEquals(listOf(3, 1), listOf(100.0, 250.0).map { lanes.at(it) })
    }

    /** Como se cosía antes de 11-A6: con listas que crecen. */
    private fun joinedWithLists(legs: List<Route>): Triple<List<Int>, List<Double>, List<Double>> {
        val points = ArrayList<Int>()
        val atM = ArrayList<Double>()
        val atS = ArrayList<Double>()
        var meters = 0.0
        var seconds = 0.0
        for ((k, leg) in legs.withIndex()) {
            for (i in (if (k == 0) 0 else 1) until leg.pointCount) {
                points += leg.points[2 * i]
                points += leg.points[2 * i + 1]
                atM += meters + leg.atM[i]
                atS += seconds + leg.atS[i]
            }
            meters += leg.distanceM
            seconds += leg.seconds
        }
        return Triple(points, atM, atS)
    }

    @Test
    fun audit11A6_joiningInFixedArraysGivesTheSameRoute() {
        val random = java.util.Random(11)
        fun leg(count: Int): Route {
            val atM = DoubleArray(count)
            val atS = DoubleArray(count)
            for (i in 1 until count) {
                atM[i] = atM[i - 1] + random.nextDouble() * 900
                atS[i] = atS[i - 1] + random.nextDouble() * 60
            }
            val points = IntArray(2 * count) { random.nextInt() }
            return Route(points, atM.lastOrNull() ?: 0.0, atS.lastOrNull() ?: 0.0, "", emptyList(), atM, atS)
        }
        for (sizes in listOf(listOf(40, 25_000, 60), listOf(3, 2), listOf(2, 1, 2), listOf(1, 5), listOf(7), listOf(4, 0, 3))) {
            val legs = sizes.map(::leg)
            val (points, atM, atS) = joinedWithLists(legs)
            val line = JoinedLine(legs)
            // Exactamente iguales, sin tolerancia.
            assertEquals("$sizes", points, line.points.toList())
            assertEquals("$sizes", atM, line.atM.toList())
            assertEquals("$sizes", atS, line.atS.toList())
            assertEquals(legs.fold(0.0) { sum, l -> sum + l.seconds }, line.seconds, 0.0)
            // Cada punto de un tramo queda en su índice más el corrimiento del tramo (de ahí salen las vueltas).
            for ((k, leg) in legs.withIndex()) for (i in (if (k == 0) 0 else 1) until leg.pointCount) {
                assertEquals(leg.points[2 * i], line.points[2 * (i + line.shifts[k])])
            }
        }
    }

    private companion object {
        const val LAT = 19_400_000
        const val LON = -99_100_000
    }
}
