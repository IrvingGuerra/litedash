package com.irvingguerra.litedash.feature.map

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HereLabelsTest {
    @Test
    fun readsRoadsPlacesShopsAndHouseNumbers() {
        val tile = message {
            bytes(3, layer(
                "roads", keys = listOf("kind", "name", "kind_detail"), values = listOf("minor_road", "Church Lane", "highway", "M1", "path", "Footpath", "major_road", "primary", "High Street"),
                features = listOf(
                    feature(2, listOf(0, 0, 1, 1), line()),
                    feature(2, listOf(0, 2, 1, 3), line()),
                    // Un sendero no lleva nombre; una calle sin nombre, tampoco.
                    feature(2, listOf(0, 4, 1, 5), line()),
                    feature(2, listOf(0, 0), line()),
                    feature(2, listOf(0, 6, 2, 7, 1, 8), line()),
                ),
            ))
            bytes(3, rawLayer(
                "pois", keys = listOf("kind", "name", "min_zoom"),
                values = listOf(text("cafe"), text("The Copper Kettle"), message { varint(4, 16) }, text("traffic_signals"), text("Lights")),
                features = listOf(
                    feature(1, listOf(0, 0, 1, 1, 2, 2), point(100, 200)),
                    feature(1, listOf(0, 3, 1, 4), point(10, 10)),
                    // Fuera de la tesela (en el margen): sale en la vecina.
                    feature(1, listOf(0, 0, 1, 1), point(-5, 200)),
                ),
            ))
            bytes(3, layer(
                "buildings", keys = listOf("kind", "addr_housenumber", "name"), values = listOf("address", "12A", "building", "Town Hall"),
                features = listOf(
                    feature(1, listOf(0, 0, 1, 1), point(300, 400)),
                    feature(1, listOf(0, 2, 2, 3), point(500, 600)),
                    // La forma del edificio no es un letrero.
                    feature(3, listOf(0, 2, 2, 3), line()),
                ),
            ))
            bytes(3, layer("places", keys = listOf("kind", "name"), values = listOf("neighbourhood", "Old Town"), features = listOf(feature(1, listOf(0, 0, 1, 1), point(7, 8)))))
            // Lo que no se usa ni se lee.
            bytes(3, layer("water", keys = listOf("name"), values = listOf("Lake"), features = listOf(feature(1, listOf(0, 0), point(1, 1)))))
        }
        val t = parseHereLabels(tile)!!
        assertEquals(4096, t.names.extent)
        assertEquals(listOf("Church Lane", "M1", "High Street"), t.names.roads.map { it.name })
        assertEquals(listOf(RoadTier.MINOR, RoadTier.MOTORWAY, RoadTier.PRIMARY), t.names.roads.map { it.tier })
        assertEquals(listOf("The Copper Kettle", "12A", "Town Hall", "Old Town"), t.points.points.map { it.text })
        assertEquals(listOf(PointKind.POI, PointKind.HOUSE, PointKind.POI, PointKind.PLACE), t.points.points.map { it.kind })
        val cafe = t.points.points[0]
        assertEquals(100f, cafe.x, 0f)
        assertEquals(200f, cafe.y, 0f)
        assertEquals(16f, cafe.rank, 0f)
    }

    @Test
    fun notATileIsNull() {
        assertNull(parseHereLabels("<html>sign in</html>".toByteArray()))
        assertTrue(parseHereLabels(ByteArray(0))!!.points.points.isEmpty())
    }

    @Test
    fun roadKinds() {
        assertEquals(RoadTier.MOTORWAY, hereRoadTier("highway", "motorway"))
        assertEquals(RoadTier.PRIMARY, hereRoadTier("major_road", "trunk"))
        assertEquals(RoadTier.SECONDARY, hereRoadTier("major_road", "tertiary"))
        assertEquals(RoadTier.SERVICE, hereRoadTier("minor_road", "service"))
        assertEquals(RoadTier.MINOR, hereRoadTier("minor_road", "residential"))
        assertNull(hereRoadTier("rail", null))
        assertNull(hereRoadTier(null, null))
    }

    @Test
    fun labelTilesStopAtZoom17() {
        assertEquals(tileKey(17, 65000, 43000), hereLabelOrigin(tileKey(17, 65000, 43000)))
        assertEquals(tileKey(17, 65000, 43000), hereLabelOrigin(tileKey(19, 65000 * 4 + 3, 43000 * 4 + 1)))
        assertEquals(tileKey(12, 2000, 1300), hereLabelOrigin(tileKey(12, 2000, 1300)))
        assertEquals("https://vector.hereapi.com/v2/vectortiles/base/mc/17/65000/43000/omv?apikey=K", hereLabelUrl(tileKey(17, 65000, 43000), "K"))
    }

    @Test
    fun pointsGoInOrderOfImportance() {
        val tiles = mapOf(tileKey(17, 10, 20) to TilePoints(4096, listOf(
            MapPoint(2048f, 2048f, "7", PointKind.HOUSE, 18f),
            MapPoint(0f, 4096f, "Bakery", PointKind.POI, 17f),
            MapPoint(1024f, 0f, "Museum", PointKind.POI, 14f),
            MapPoint(10f, 10f, "Old Town", PointKind.PLACE, 13f),
        )))
        val runs = pointRuns(tiles, 18) { text, _ -> text.length * 10f }
        assertEquals(listOf("Old Town", "Museum", "Bakery", "7"), runs.map { it.text })
        // De unidades de la tesela del 17 a teselas del 18: el doble.
        val house = runs.last()
        assertEquals(21.0, house.x, 1e-9)
        assertEquals(41.0, house.y, 1e-9)
        assertEquals(10f, house.width, 0f)
    }

    @Test
    fun pointsStayUprightAndApart() {
        val heights = floatArrayOf(14f, 12f, 10f)
        val roads = LabelLayout(8)
        val flat = ScreenPoint { x, y, out -> out[0] = x.toFloat(); out[1] = y.toFloat(); true }
        val runs = listOf(
            PointRun("Museum", PointKind.POI, 14f, 200.0, 200.0, 60f),
            // Encima del anterior: no cabe.
            PointRun("Gift shop", PointKind.POI, 17f, 210.0, 204.0, 80f),
            PointRun("Bakery", PointKind.POI, 17f, 400.0, 300.0, 60f),
            // Todavía no toca verlo (zoom 15) y este se sale de la vista.
            PointRun("Kiosk", PointKind.POI, 18f, 600.0, 300.0, 50f),
            PointRun("Edge", PointKind.POI, 14f, 5.0, 300.0, 50f),
            PointRun("12", PointKind.HOUSE, 18f, 500.0, 500.0, 20f),
        )
        val layout = PointLayout(16)
        layout.place(runs, roads, 17f, 800f, 600f, 0f, heights, 1f, flat)
        assertEquals(listOf("Museum", "Bakery"), layout.placed.map { it.text })
        val museum = layout.placed[0]
        // El punto en su lugar y el nombre arriba, centrado.
        assertEquals(200f, museum.dotX, 0f)
        assertEquals(200f, museum.dotY, 0f)
        assertEquals(200f, museum.x, 0f)
        assertTrue(museum.y < museum.dotY)
        // De cerca ya salen los números de casa (y el quiosco).
        layout.place(runs, roads, 18f, 800f, 600f, 0f, heights, 1f, flat)
        assertEquals(listOf("Museum", "Bakery", "Kiosk", "12"), layout.placed.map { it.text })
        assertEquals(500f, layout.placed[3].y, 0f)
        // Nada arriba del borde del mapa inclinado.
        layout.place(runs, roads, 18f, 800f, 600f, 250f, heights, 1f, flat)
        assertFalse(layout.placed.any { it.text == "Museum" })
    }

    @Test
    fun pointsKeepClearOfStreetNames() {
        val flat = ScreenPoint { x, y, out -> out[0] = x.toFloat(); out[1] = y.toFloat(); true }
        val roads = LabelLayout(8)
        roads.place(listOf(LabelRun("High Street", RoadTier.PRIMARY, 100.0, 200.0, 400.0, 200.0, 90f)), 800f, 600f, 0f, 12f, 1f, flat)
        assertEquals(1, roads.placed.size)
        val layout = PointLayout(8)
        layout.place(
            listOf(PointRun("Cafe", PointKind.POI, 14f, 250.0, 205.0, 40f), PointRun("Bank", PointKind.POI, 14f, 250.0, 400.0, 40f)),
            roads, 17f, 800f, 600f, 0f, floatArrayOf(14f, 12f, 10f), 1f, flat,
        )
        assertEquals(listOf("Bank"), layout.placed.map { it.text })
    }

    private fun line() = listOf(command(1, 1), zz(0), zz(0), command(2, 1), zz(2000), zz(0))
    private fun point(x: Int, y: Int) = listOf(command(1, 1), zz(x), zz(y))
    private fun command(id: Int, count: Int) = (count shl 3) or id
    private fun zz(n: Int) = (n shl 1) xor (n shr 31)
    private fun text(s: String) = message { string(1, s) }

    private fun layer(name: String, keys: List<String>, values: List<String>, features: List<ByteArray>) =
        rawLayer(name, keys, values.map(::text), features)

    private fun rawLayer(name: String, keys: List<String>, values: List<ByteArray>, features: List<ByteArray>) = message {
        string(1, name)
        features.forEach { bytes(2, it) }
        keys.forEach { string(3, it) }
        values.forEach { v -> bytes(4, v) }
        varint(5, 4096)
    }

    private fun feature(type: Int, tags: List<Int>, geometry: List<Int>) = message {
        bytes(2, packed(tags))
        varint(3, type)
        bytes(4, packed(geometry))
    }

    private fun packed(values: List<Int>) = ByteArrayOutputStream().apply { values.forEach { put(it.toLong()) } }.toByteArray()

    private fun message(build: Writer.() -> Unit) = Writer().apply(build).out.toByteArray()

    private class Writer {
        val out = ByteArrayOutputStream()
        fun varint(field: Int, value: Int) {
            out.put((field shl 3).toLong())
            out.put(value.toLong())
        }
        fun bytes(field: Int, data: ByteArray) {
            out.put((field shl 3 or 2).toLong())
            out.put(data.size.toLong())
            out.write(data)
        }
        fun string(field: Int, s: String) = bytes(field, s.toByteArray())
    }
}

private fun ByteArrayOutputStream.put(v: Long) {
    var x = v
    while (x and 0x7F.inv().toLong() != 0L) {
        write(((x and 0x7F) or 0x80).toInt())
        x = x ushr 7
    }
    write(x.toInt())
}
