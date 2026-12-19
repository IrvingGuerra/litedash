package com.irvingguerra.litedash.feature.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HereRouteTest {
    @Test
    fun flexiblePolyline() {
        // Los ejemplos de github.com/heremaps/flexible-polyline: sin altura y con ella (que se salta).
        val expected = intArrayOf(50_102_280, 8_698_210, 50_102_010, 8_695_670, 50_100_630, 8_691_500, 50_098_780, 8_687_520)
        assertArrayEquals(expected, decodeFlexiblePolyline("BFoz5xJ67i1B1B7PzIhaxL7Y"))
        assertArrayEquals(expected, decodeFlexiblePolyline("BlBoz5xJ67i1BU1B7PUzIhaUxL7YU"))
        // Ida y vuelta con el codificador de la prueba, también con seis decimales y coordenadas negativas.
        val mexico = intArrayOf(19_432_608, -99_133_209, 19_432_610, -99_133_000, 19_400_000, -99_100_000)
        assertArrayEquals(mexico, decodeFlexiblePolyline(encodeFlexible(mexico, precision = 6)))
        assertArrayEquals(intArrayOf(19_432_610, -99_133_210), decodeFlexiblePolyline(encodeFlexible(intArrayOf(19_432_610, -99_133_210), precision = 5)))
        // Lo que no es una línea: otra versión, letras de otro formato, cortada a medias o vacía.
        assertNull(decodeFlexiblePolyline("CFoz5xJ67i1B"))
        assertNull(decodeFlexiblePolyline("BFoz5xJ67i1B1B7P~"))
        assertNull(decodeFlexiblePolyline("BFoz5xJ"))
        assertNull(decodeFlexiblePolyline(""))
        assertEquals(0, decodeFlexiblePolyline("BF")!!.size)
    }

    @Test
    fun requestUrl() {
        assertEquals(
            "https://router.hereapi.com/v8/routes?transportMode=car&routingMode=fast&origin=19.432608,-99.133209" +
                "&destination=20.588800,-100.389900&return=polyline,turnByTurnActions,summary&spans=speedLimit&apiKey=KEY",
            hereRouteUrl("KEY", 19.432608, -99.133209, 20.5888, -100.3899, null),
        )
        // Recalculando andando: sale hacia donde vas (de cualquier rumbo, también negativo o de más de una vuelta).
        assertTrue("origin=19.400000,-99.100000;course=270&" in hereRouteUrl("KEY", 19.4, -99.1, 19.5, -99.2, -90f))
        assertTrue(";course=0&" in hereRouteUrl("KEY", 19.4, -99.1, 19.5, -99.2, 719.8f))
    }

    @Test
    fun turnTypes() {
        assertEquals(ManeuverType.LEFT, hereType("turn", "left", "quite"))
        assertEquals(ManeuverType.SLIGHT_LEFT, hereType("turn", "left", "light"))
        assertEquals(ManeuverType.SHARP_RIGHT, hereType("turn", "right", "heavy"))
        assertEquals(ManeuverType.RIGHT, hereType("turn", "right", ""))
        assertEquals(ManeuverType.UTURN, hereType("uTurn", "left", ""))
        // Bifurcaciones y salidas: se toma un lado.
        assertEquals(ManeuverType.SLIGHT_RIGHT, hereType("exit", "right", ""))
        assertEquals(ManeuverType.SLIGHT_LEFT, hereType("keep", "left", ""))
        assertEquals(ManeuverType.STRAIGHT, hereType("keep", "middle", ""))
        assertEquals(ManeuverType.SLIGHT_RIGHT, hereType("enterHighway", "right", ""))
        // Seguir por la misma no es vuelta, ni lo que HERE agregue después.
        assertNull(hereType("continue", "", ""))
        assertNull(hereType("continueHighway", "", ""))
        assertNull(hereType("roundaboutPass", "", ""))
        assertNull(hereType("algoNuevo", "left", ""))
    }

    @Test
    fun speedLimits() {
        assertEquals(50, hereLimit(13.8888889))
        assertEquals(105, hereLimit(29.0576))
        // Sin dato, o una vía sin límite.
        assertEquals(0, hereLimit(Double.NaN))
        assertEquals(0, hereLimit(0.0))
        assertEquals(0, hereLimit(277.0))
    }

    @Test
    fun exitSigns() {
        val sign = hereSign(JSONObject("""{"exitSign":{"number":[{"value":"12","language":"es"}]},
            "signpost":{"labels":[{"routeNumber":{"value":"MEX 57D","language":"es"}},{"name":{"value":"Querétaro","language":"es"}}]}}"""))!!
        assertEquals("12", sign.number)
        assertEquals("MEX 57D", sign.ref)
        assertEquals("Querétaro", sign.to)
        // Sin letrero, lo que diga la calle a la que se entra.
        val road = hereSign(JSONObject("""{"nextRoad":{"number":[{"value":"A9"}],"toward":[{"value":"München"}]}}"""))!!
        assertEquals("", road.number)
        assertEquals("A9", road.ref)
        assertEquals("München", road.to)
        assertNull(hereSign(JSONObject("""{"nextRoad":{"name":[{"value":"Calle Uno"}]}}""")))
    }

    /** Hacia el este por Calle Uno, a la derecha por Avenida Dos, una glorieta (segunda salida, a Calle Tres), una salida a la derecha y se llega. */
    private val shape = intArrayOf(
        19_400_000, -99_100_000, 19_400_000, -99_099_000, 19_400_000, -99_098_000, 19_399_000, -99_098_000,
        19_398_000, -99_098_000, 19_397_900, -99_097_900, 19_397_800, -99_097_800, 19_397_800, -99_097_000,
        19_397_800, -99_096_000, 19_397_600, -99_095_000, 19_397_600, -99_094_000,
    )

    private fun action(kind: String, offset: Int, length: Int, seconds: Int, more: String = "") =
        JSONObject("""{"action":"$kind","offset":$offset,"length":$length,"duration":$seconds${if (more.isEmpty()) "" else ",$more"}}""")

    private fun road(key: String, name: String) = """"$key":{"name":[{"value":"$name","language":"es"}]}"""

    private fun response(actions: List<JSONObject>, polyline: String = encodeFlexible(shape, 5)): String {
        val section = JSONObject()
            .put("type", "vehicle")
            .put("polyline", polyline)
            .put("summary", JSONObject("""{"duration":120,"length":900,"baseDuration":95}"""))
            .put("turnByTurnActions", JSONArray(actions))
            .put("spans", JSONArray("""[{"offset":0,"speedLimit":13.8888889},{"offset":2,"speedLimit":16.6666667},{"offset":8}]"""))
            .put("arrival", JSONObject("""{"place":{"location":{"lat":19.3976,"lng":-99.094},"originalLocation":{"lat":19.3976,"lng":-99.0939}}}"""))
        return JSONObject().put("routes", JSONArray().put(JSONObject().put("id", "x").put("sections", JSONArray().put(section)))).toString()
    }

    private val actions = listOf(
        action("depart", 0, 210, 20, road("currentRoad", "Calle Uno")),
        action("turn", 2, 222, 30, """"direction":"right","severity":"quite","turnAngle":88.5,""" + road("currentRoad", "Calle Uno") + "," + road("nextRoad", "Avenida Dos")),
        action("roundaboutEnter", 4, 15, 3, """"direction":"right""""),
        action("roundaboutPass", 5, 15, 2),
        action("roundaboutExit", 6, 210, 25, """"exit":2,""" + road("nextRoad", "Calle Tres")),
        action(
            "exit", 8, 212, 40,
            """"direction":"right","exitSign":{"number":[{"value":"12"}]},"signpost":{"labels":[{"routeNumber":{"value":"MEX 57D"}},{"name":{"value":"Querétaro"}}]}""",
        ),
        action("arrive", 10, 0, 0),
    )

    @Test
    fun parsesARoute() {
        val route = parseHere(response(actions))!!
        assertTrue(route.online)
        // Marcada como de HERE (el crédito y «con tráfico» en la tarjeta), también después de suavizarla.
        assertTrue(route.here)
        assertTrue(route.rounded().here)
        assertArrayEquals(shape, route.points)
        // Los totales son los de HERE: los metros y los segundos con el tráfico de ahora.
        assertEquals(900.0, route.distanceM, 0.001)
        assertEquals(120.0, route.seconds, 0.001)
        assertEquals(900.0, route.atM.last(), 0.001)
        assertEquals(120.0, route.atS.last(), 0.001)
        for (i in 1 until route.pointCount) assertTrue(route.atM[i] > route.atM[i - 1] && route.atS[i] > route.atS[i - 1])
        // Cada vuelta a su paso: los 20 s de la salida son de los dos primeros tramos.
        assertEquals(20.0, route.atS[2], 0.001)
        assertEquals(50.0, route.atS[4], 0.001)
        assertEquals(
            listOf(ManeuverType.DEPART, ManeuverType.RIGHT, ManeuverType.ROUNDABOUT, ManeuverType.SLIGHT_RIGHT, ManeuverType.ARRIVE),
            route.maneuvers.map { it.type },
        )
        assertEquals(listOf(0, 2, 4, 8, 10), route.maneuvers.map { it.point })
        assertEquals(listOf("Calle Uno", "Avenida Dos", "Calle Tres", "", ""), route.maneuvers.map { it.road })
        for (m in route.maneuvers) assertEquals(route.atM[m.point], m.atM, 0.001)
        // El ángulo de HERE cuando va hacia el lado de la vuelta.
        assertEquals(88.5f, route.maneuvers[1].angle, 0.001f)
        // La glorieta, una sola vuelta donde se entra: la segunda salida, y se sale a la izquierda de como se entró (del sur al este).
        assertEquals(2, route.maneuvers[2].exit)
        assertEquals(-90f, route.maneuvers[2].angle, 0.5f)
        val sign = route.maneuvers[3].sign!!
        assertEquals("12", sign.number)
        assertEquals("MEX 57D", sign.ref)
        assertEquals("Querétaro", sign.to)
        assertNull(route.maneuvers[1].sign)
        assertEquals("Avenida Dos", route.mainRoad)
        // Los límites: 50 al salir, 60 desde la vuelta y sin dato al final.
        assertTrue(route.limits.known)
        assertEquals(50, route.limits.at(100.0))
        assertEquals(60, route.limits.at(route.atM[2] + 1))
        assertEquals(60, route.limits.at(route.atM[8] - 1))
        assertEquals(0, route.limits.at(route.atM[8] + 1))
        // HERE movió el destino unos 10 m para llegar a la calle: no es «a pie».
        assertEquals(10.5, route.walkM, 1.0)
        assertTrue(!route.walkRest)
        // Y se puede suavizar como cualquier otra.
        assertNotNull(route.rounded())
    }

    @Test
    fun turnAngleMustAgreeWithTheTurn() {
        // HERE dice «a la derecha» con un ángulo hacia la izquierda: vale el tipo (es lo que se dice en voz alta).
        val odd = actions.toMutableList().also {
            it[1] = action("turn", 2, 222, 30, """"direction":"right","severity":"quite","turnAngle":-4.0,""" + road("nextRoad", "Avenida Dos"))
        }
        assertEquals(90f, parseHere(response(odd))!!.maneuvers[1].angle, 0.001f)
    }

    @Test
    fun routeEndingInsideARoundabout() {
        val inside = listOf(actions[0], actions[1], actions[2], actions[3], action("arrive", 10, 0, 0))
        val route = parseHere(response(inside))!!
        assertEquals(ManeuverType.ROUNDABOUT, route.maneuvers[2].type)
        assertEquals(Maneuver.EXIT_INSIDE, route.maneuvers[2].exit)
        assertEquals(ManeuverType.ARRIVE, route.maneuvers.last().type)
    }

    @Test
    fun closePointsAreDropped() {
        // Un punto a menos de 3 m del anterior no se queda; las vueltas siguen en su lugar.
        val dense = IntArray(shape.size + 2)
        shape.copyInto(dense, 0, 0, 4)
        dense[4] = 19_400_000
        dense[5] = -99_098_990
        shape.copyInto(dense, 6, 4)
        val moved = actions.map { a -> JSONObject(a.toString()).also { if (it.getInt("offset") >= 2) it.put("offset", it.getInt("offset") + 1) } }
        val route = parseHere(response(moved, encodeFlexible(dense, 5)))!!
        assertArrayEquals(shape, route.points)
        assertEquals(listOf(0, 2, 4, 8, 10), route.maneuvers.map { it.point })
    }

    @Test
    fun whatIsNotARoute() {
        assertNull(parseHere("no es json"))
        assertNull(parseHere("""{"routes":[]}"""))
        // HERE no encontró camino: sin rutas y con avisos.
        assertNull(parseHere("""{"routes":[],"notices":[{"title":"Route calculation failed","code":"noRouteFound"}]}"""))
        // La clave no sirve (HERE contesta 401 con esto).
        assertNull(parseHere("""{"error":"Unauthorized","error_description":"apiKey invalid. apiKey not found."}"""))
        assertNull(parseHere(response(actions, polyline = "~~~")))
        assertNull(parseHere(response(actions.drop(1))))
        assertNull(parseHere(response(actions.dropLast(1))))
    }

    /** El codificador de Flexible Polyline (solo para armar las pruebas): [points] en millonésimas, con [precision] decimales. */
    private fun encodeFlexible(points: IntArray, precision: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val out = StringBuilder()
        fun unsigned(value: Long) {
            var v = value
            while (v > 0x1F) {
                out.append(chars[((v and 0x1F) or 0x20).toInt()])
                v = v shr 5
            }
            out.append(chars[v.toInt()])
        }
        fun signed(value: Long) = unsigned(if (value < 0) (value shl 1).inv() else value shl 1)
        var scale = 1L
        repeat(6 - precision) { scale *= 10 }
        unsigned(1)
        unsigned(precision.toLong())
        var lat = 0L
        var lon = 0L
        for (i in points.indices step 2) {
            val la = Math.round(points[i].toDouble() / scale)
            val lo = Math.round(points[i + 1].toDouble() / scale)
            signed(la - lat)
            signed(lo - lon)
            lat = la
            lon = lo
        }
        return out.toString()
    }
}
