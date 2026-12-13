package com.irvingguerra.litedash.feature.map

import com.irvingguerra.litedash.feature.map.LdmWriter.Edge
import com.irvingguerra.litedash.feature.map.LdmWriter.Mark
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Los radares en el mapa sin ruta (D#92): las marcas del camino de una caja, sacadas del archivo de ruta por sus tramos
 * y cruces, en su punto a lo largo de la forma.
 */
class RoadMarksTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val opened = ArrayList<RoadGraph>()

    @After
    fun closeAll() = opened.forEach { it.close() }

    // 0–1: calle de oriente a poniente de ~2 km con una curva; 2–3: calle de ~1 km al norte de la caja (fuera);
    // 4 (fuera de la caja, al sur) – 5 (dentro): tramo que solo se ve desde su final (su mitad desde 5 va al revés).
    private val vertices = listOf(
        intArrayOf(LAT0, LON0), intArrayOf(LAT0, LON0 + 20_000),
        intArrayOf(LAT0 + 60_000, LON0), intArrayOf(LAT0 + 60_000, LON0 + 10_000),
        intArrayOf(LAT0 - 30_000, LON0 + 5_000), intArrayOf(LAT0 + 2_000, LON0 + 5_000),
    )

    private val edges = listOf(
        Edge(0, 1, inner = listOf(intArrayOf(LAT0 + 5_000, LON0 + 10_000))),
        Edge(2, 3),
        Edge(4, 5),
    )

    private val marks = listOf(
        // A media calle 0–1: justo en la curva.
        Mark(0, edge = true, pos = 32768, type = CAMERA, value = 60),
        // Un alto en la misma calle: no se pide.
        Mark(0, edge = true, pos = 6000, type = 2),
        // Fuera de la caja.
        Mark(1, edge = true, pos = 32768, type = CAMERA, value = 80),
        // Al 95 % del tramo 4→5: ya dentro de la caja, cerca de 5.
        Mark(2, edge = true, pos = 62258, type = CAMERA, sense = 1),
        // En el cruce 1.
        Mark(1, edge = false, pos = 0, type = CAMERA, value = 50),
    )

    private fun graph(withMarks: Boolean = true): RoadGraph {
        val file = tmp.newFile()
        LdmWriter.write(file, vertices, edges, emptyList(), marks = if (withMarks) marks else emptyList())
        return (RoadGraph.open(file) ?: error("no abrió el mapa de prueba")).also { opened += it }
    }

    private fun box(g: RoadGraph, kinds: Set<AlertKind> = setOf(AlertKind.CAMERA)): List<RoadMark> {
        val out = ArrayList<RoadMark>()
        RoadMarks.inArea(g, (LAT0 - 10_000) / 1e6, (LAT0 + 20_000) / 1e6, (LON0 - 5_000) / 1e6, (LON0 + 25_000) / 1e6, kinds, out)
        return out
    }

    @Test
    fun findsTheCamerasOfTheBoxWhereTheyAre() {
        val found = box(graph())
        assertEquals(3, found.size)
        // La de media calle cae en la curva (la mitad del largo, que es simétrico).
        val mid = found.single { it.value == 60 }
        assertEquals((LAT0 + 5_000) / 1e6, mid.lat, 2e-5)
        assertEquals((LON0 + 10_000) / 1e6, mid.lon, 2e-5)
        // La del tramo que solo se ve al revés: medida desde su origen (4), no desde donde se encontró (5).
        val rev = found.single { it.value == 0 }
        assertEquals((LAT0 - 30_000 + 32_000 * 0.95) / 1e6, rev.lat, 2e-5)
        assertEquals((LON0 + 5_000) / 1e6, rev.lon, 1e-6)
        // La del cruce, en el cruce.
        val node = found.single { it.value == 50 }
        assertEquals(LAT0 / 1e6, node.lat, 1e-6)
        assertEquals((LON0 + 20_000) / 1e6, node.lon, 1e-6)
        assertTrue(found.all { it.kind == AlertKind.CAMERA })
    }

    @Test
    fun onlyTheKindsAsked() {
        val g = graph()
        assertEquals(listOf(AlertKind.STOP), box(g, setOf(AlertKind.STOP)).map { it.kind })
        assertTrue(box(g, emptySet()).isEmpty())
    }

    @Test
    fun aMapWithoutMarksHasNone() {
        val g = graph(withMarks = false)
        assertTrue(!g.hasMarks)
        assertTrue(box(g).isEmpty())
    }

    @Test
    fun nearestFirstWithoutRepeatsAndCapped() {
        val lat = 19.0
        val lon = -103.0
        val list = listOf(
            RoadMark(lat + 0.01, lon, AlertKind.CAMERA),
            RoadMark(lat + 0.001, lon, AlertKind.CAMERA),
            // La misma de arriba (otro estado encimado o de ida y vuelta): a ~5 m.
            RoadMark(lat + 0.00105, lon, AlertKind.CAMERA),
            RoadMark(lat + 0.005, lon, AlertKind.CAMERA),
        )
        val near = RoadMarks.nearest(list, lat, lon, 10)
        assertEquals(listOf(lat + 0.001, lat + 0.005, lat + 0.01), near.map { it.lat })
        assertEquals(2, RoadMarks.nearest(list, lat, lon, 2).size)
    }

    @Test
    fun pointAlongALineWithACorner() {
        val pts = PointList()
        pts.add(0, 0)
        pts.add(0, 1_000)
        pts.add(1_000, 1_000)
        val half = RoadMarks.pointAlong(pts, 0.5)
        assertEquals(0, half[0])
        assertEquals(1_000, half[1], 1)
        val quarter3 = RoadMarks.pointAlong(pts, 0.75)
        assertEquals(500, quarter3[0], 1)
        assertEquals(1_000, quarter3[1])
        assertEquals(1_000, RoadMarks.pointAlong(pts, 1.0)[0])
    }

    @Test
    fun viewBoxGrowsAndStaysSmall() {
        val v = ViewBox(19.0, 19.02, -103.02, -103.0)
        val g = v.grown(0.5)
        assertEquals(18.99, g.south, 1e-9)
        assertEquals(19.03, g.north, 1e-9)
        assertTrue(v.inside(g))
        // Muy alejado: solo lo de alrededor del centro.
        val big = ViewBox(18.0, 20.0, -104.0, -102.0).grown(0.5)
        assertEquals(MARKS_MAX_SPAN_DEG, big.north - big.south, 1e-9)
        assertEquals(19.0, (big.north + big.south) / 2, 1e-9)
    }

    private fun assertEquals(expected: Int, actual: Int, delta: Int) = assertTrue("$actual ≠ $expected", kotlin.math.abs(expected - actual) <= delta)

    private companion object {
        const val LAT0 = 19_240_000
        const val LON0 = -103_720_000
        const val CAMERA = 5
    }
}
