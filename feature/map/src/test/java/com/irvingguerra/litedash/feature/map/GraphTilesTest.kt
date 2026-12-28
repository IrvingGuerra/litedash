package com.irvingguerra.litedash.feature.map

import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * El LDM1 con dibujo (calles desde el archivo de ruta, MP2-D2): `colima-centro.ldm.gz` lo armó `armar_mapa.py --dibujo`
 * con un recorte de 3 × 3 km del centro de Colima (© OpenStreetMap, ODbL), con vías completas: varias salen del recorte
 * (tramos largos).
 */
class GraphTilesTest {
    companion object {
        private lateinit var file: File
        private lateinit var graph: RoadGraph

        @BeforeClass @JvmStatic
        fun open() {
            file = File.createTempFile("colima", ".ldm")
            GraphTilesTest::class.java.getResourceAsStream("/ldm/colima-centro.ldm.gz")!!.use { raw ->
                GZIPInputStream(raw).use { input -> file.outputStream().use { input.copyTo(it) } }
            }
            graph = RoadGraph.open(file)!!
        }

        @AfterClass @JvmStatic
        fun close() {
            graph.close()
            file.delete()
        }
    }

    /** Todos los tramos con sus puntos (lat, lon en millonésimas), desde su origen. */
    private fun allEdges(): Map<Int, PointList> {
        val out = HashMap<Int, PointList>()
        for (v in 0 until graph.vertexCount) for (h in graph.firstHalf(v) until graph.firstHalf(v + 1)) {
            if (graph.halfReversed(h)) continue
            val pts = PointList()
            pts.add(graph.latE6(v), graph.lonE6(v))
            graph.addShape(graph.halfEdge(h), v, graph.halfTarget(h), false, pts)
            out[graph.halfEdge(h)] = pts
        }
        return out
    }

    @Test
    fun readsLdm1WithDrawingSections() {
        assertTrue(graph.drawable)
        assertTrue(graph.edgeCount > 1000)
        // Lo mismo solo con la cabecera (lo que revisa un paquete del formato 2 antes de usarlo).
        assertTrue(RoadGraph.hasDrawing(file))
    }

    @Test
    fun ldm0IsNotDrawable() {
        val f = File.createTempFile("ldm0", ".ldm")
        try {
            LdmWriter.write(f, listOf(intArrayOf(19_240_000, -103_730_000), intArrayOf(19_241_000, -103_730_000)), listOf(LdmWriter.Edge(0, 1)), emptyList())
            RoadGraph.open(f)!!.use { assertFalse(it.drawable) }
            assertFalse(RoadGraph.hasDrawing(f))
        } finally {
            f.delete()
        }
    }

    @Test
    fun everyEdgeInABoxIsFoundOnce() {
        val edges = allEdges()
        // Cajas chicas (una celda y un pedazo) en varios lugares: lo que tenga un punto o medio pedazo adentro debe salir.
        val boxes = listOf(
            doubleArrayOf(19.236, 19.244, -103.735, -103.725),
            doubleArrayOf(19.2405, 19.2415, -103.7305, -103.7295),
            doubleArrayOf(19.226, 19.229, -103.744, -103.741),
        )
        for (b in boxes) {
            val found = HashMap<Int, Int>()
            GraphTiles.forEachEdge(graph, b[0], b[1], b[2], b[3]) { h, from ->
                val e = graph.halfEdge(h)
                found[e] = (found[e] ?: 0) + 1
                // El cruce de salida es de verdad el de esa mitad.
                assertEquals(from, graph.halfOrigin(h))
            }
            assertTrue(found.values.all { it == 1 })
            var expected = 0
            for ((e, pts) in edges) {
                var hit = false
                for (i in 0 until pts.size) {
                    val lat = pts.lat(i) / 1e6
                    val lon = pts.lon(i) / 1e6
                    val midLat = if (i + 1 < pts.size) (pts.lat(i) + pts.lat(i + 1)) / 2e6 else lat
                    val midLon = if (i + 1 < pts.size) (pts.lon(i) + pts.lon(i + 1)) / 2e6 else lon
                    if ((lat in b[0]..b[1] && lon in b[2]..b[3]) || (midLat in b[0]..b[1] && midLon in b[2]..b[3])) hit = true
                }
                if (hit) {
                    expected++
                    assertTrue("falta el tramo $e", e in found)
                }
            }
            assertTrue(expected > 0)
        }
    }

    @Test
    fun longEdgesComeFromTheIndex() {
        // Una vía que sale del recorte no tiene cruce fuera: sus tramos largos viven en el índice.
        var listed = 0
        for (r in 10_920..10_930) for (c in 7_624..7_630) graph.forEachListed(RoadGraph.LONG, r * 65536 + c) { h ->
            assertFalse(graph.halfReversed(h))
            listed++
        }
        assertTrue(listed > 0)
    }

    @Test
    fun tileHasRoadsNamesAndPrivateStreets() {
        val z = 14
        val key = tileKey(z, tileX(-103.73, z).toInt(), tileY(19.24, z).toInt())
        val roads = GraphTiles.roads(graph, key, 4096)
        val parts = roads.roads.sumOf { tier -> tier.sumOf { it.parts.size } }
        assertTrue(parts > 200)
        assertEquals(roads.roads.map { it.size }, roads.oneway.map { it.size })
        assertTrue(roads.roads[RoadTier.SERVICE.ordinal].isNotEmpty())
        // Los nombres van unidos por calle: menos calles con nombre que tramos con nombre.
        assertTrue(roads.names.isNotEmpty())
        val namedEdges = roads.names.size
        assertTrue(roads.names.any { n -> n.shape.points.size > 6 })
        assertTrue(namedEdges < parts)
        // En el 13 no van las de servicio.
        val z13 = GraphTiles.roads(graph, tileKey(13, keyX(key) / 2, keyY(key) / 2), 4096)
        assertTrue(z13.roads[RoadTier.SERVICE.ordinal].isEmpty())
        assertTrue(z13.names.isEmpty())
    }

    private fun farAt(z: Int, budget: Long): GraphTiles.Roads {
        val tx = tileX(-103.73, z).toInt()
        val ty = tileY(19.24, z).toInt()
        return GraphTiles.far(graph, z, tx, ty, 4096, tileLat(ty + 1.03, z), tileLat(ty - 0.03, z), tileLon(tx - 0.03, z), tileLon(tx + 1.03, z), budget)
    }

    private fun points(r: GraphTiles.Roads) = r.roads.sumOf { tier -> tier.sumOf { it.points.size } }

    /** Con memoria de sobra, la vista lejana sale igual que siempre (el tope solo aprieta cuando no cabe). */
    @Test
    fun farViewIsTheSameWhenItFits() {
        // Figuras y números por tipo de calle en los zooms 8, 10 y 12, sacados con el código de la 1.14.32.
        val before = listOf(
            listOf(0 to 0, 3 to 100, 0 to 0, 0 to 0, 0 to 0),
            listOf(0 to 0, 3 to 154, 4 to 456, 0 to 0, 0 to 0),
            listOf(0 to 0, 11 to 184, 22 to 488, 13 to 1760, 0 to 0),
        )
        val now = listOf(8, 10, 12).map { z ->
            farAt(z, Long.MAX_VALUE / 2).let { r -> RoadTier.entries.map { t -> r.roads[t.ordinal].size to r.roads[t.ordinal].sumOf { it.points.size } } }
        }
        assertEquals(before, now)
        for (z in listOf(8, 10, 12)) {
            val whole = GraphTiles.roads(graph, tileKey(z, tileX(-103.73, z).toInt(), tileY(19.24, z).toInt()), 4096)
            val roomy = farAt(z, Long.MAX_VALUE / 2)
            assertEquals(points(whole), points(roomy))
            for (t in RoadTier.entries) assertEquals(whole.roads[t.ordinal].size, roomy.roads[t.ordinal].size)
        }
    }

    /**
     * Sin memoria para todo (un viaje largo visto entero: California en el zoom 5 pedía 145 MB y la app se cerraba en
     * pantallas de 1 GB), la tesela lejana sale con menos calles en vez de tronar: primero se van las menos importantes.
     */
    @Test
    fun farViewShrinksInsteadOfRunningOutOfMemory() {
        val whole = farAt(12, Long.MAX_VALUE / 2)
        val tight = farAt(12, 20_000)
        val none = farAt(12, 0)
        assertTrue(points(whole) > 0)
        assertTrue(points(tight) < points(whole))
        assertTrue(points(none) <= points(tight))
        // Apretada ya no trae la trama de calles chicas.
        assertTrue(tight.roads[RoadTier.MINOR.ordinal].sumOf { it.points.size } < whole.roads[RoadTier.MINOR.ordinal].sumOf { it.points.size })
    }

    @Test
    fun tighterLevelsKeepOnlyBiggerRoads() {
        // Clases: 0 autopista, 1 troncal, 2 primaria, 3 secundaria, 8–10 sus enlaces.
        assertTrue((0..14).all { GraphTiles.farKeeps(0, it) })
        assertEquals(listOf(0, 1, 2, 8, 9, 10), (0..14).filter { GraphTiles.farKeeps(1, it) })
        assertEquals(listOf(0, 1, 8, 9), (0..14).filter { GraphTiles.farKeeps(2, it) })
        assertEquals(listOf(0, 1), (0..14).filter { GraphTiles.farKeeps(3, it) })
        assertEquals(listOf(0), (0..14).filter { GraphTiles.farKeeps(4, it) })
        // Nunca menos de medio MB para armar; con poca memoria, una sexta parte de lo libre; con más, la mitad de lo que sobra tras la reserva.
        assertEquals(512L * 1024, GraphTiles.farBudget(1_000_000))
        assertEquals(5L * 1024 * 1024, GraphTiles.farBudget(30L * 1024 * 1024))
        assertEquals(63L * 1024 * 1024, GraphTiles.farBudget(150L * 1024 * 1024))
    }

    @Test
    fun farViewHasMinorStreetsOnlyAtZoom12() {
        val z = 12
        val far = GraphTiles.roads(graph, tileKey(z, tileX(-103.73, z).toInt(), tileY(19.24, z).toInt()), 4096)
        // En el 12 la trama de calles chicas (sección minor) junto a las principales.
        assertTrue(far.roads[RoadTier.MINOR.ordinal].isNotEmpty())
        assertTrue(far.roads.take(3).sumOf { it.size } > 0)
        val z11 = GraphTiles.roads(graph, tileKey(11, tileX(-103.73, 11).toInt(), tileY(19.24, 11).toInt()), 4096)
        assertTrue(z11.roads[RoadTier.MINOR.ordinal].isEmpty())
        assertTrue(z11.roads.take(3).sumOf { it.size } > 0)
        val z9 = GraphTiles.roads(graph, tileKey(9, tileX(-103.73, 9).toInt(), tileY(19.24, 9).toInt()), 4096)
        assertTrue(z9.roads[RoadTier.SECONDARY.ordinal].isEmpty())
    }

    @Test
    fun extraLinesDecode() {
        val pts = PointList()
        val line = DrawLine()
        var seen = 0
        for (r in 10_920..10_930) for (c in 7_624..7_630) graph.forEachListed(RoadGraph.EXTRA, r * 65536 + c) { off ->
            pts.clear()
            graph.readLine(RoadGraph.EXTRA, off, pts, line)
            assertTrue(pts.size >= 2)
            assertTrue(pts.lat(0) in 19_200_000..19_300_000 && pts.lon(0) in -103_800_000..-103_700_000)
            seen++
        }
        assertTrue(seen > 0)
    }

    @Test
    fun routerStillWorksOnLdm1() {
        val r = Router(graph).route(19.2435, -103.7310, 19.2330, -103.7220, null).getOrThrow()
        assertTrue(r.distanceM > 500)
    }
}
