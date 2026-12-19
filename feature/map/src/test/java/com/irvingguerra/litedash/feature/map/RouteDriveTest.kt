package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteDriveTest {
    // 1000 m al norte en 100 s (36 km/h) y luego ~1000 m al este en 50 s (72 km/h).
    private val points = intArrayOf(19_400_000, -99_100_000, 19_408_983, -99_100_000, 19_408_983, -99_090_476)
    private val route = Route(
        points, 2000.0, 150.0, "",
        listOf(Maneuver(ManeuverType.DEPART, 0f, "", 0, 0.0), Maneuver(ManeuverType.RIGHT, 90f, "", 1, 1000.0), Maneuver(ManeuverType.ARRIVE, 0f, "", 2, 2000.0)),
        atM = doubleArrayOf(0.0, 1000.0, 2000.0), atS = doubleArrayOf(0.0, 100.0, 150.0),
    )

    @Test
    fun followsTheRouteAtItsOwnPace() {
        val drive = RouteDrive(route)
        assertEquals(150.0, drive.seconds, 0.001)
        val start = drive.at(0.0)
        assertEquals(19.4, start.lat, 1e-6)
        assertEquals(-99.1, start.lon, 1e-6)
        assertEquals(0f, start.bearingDeg, 0.5f)
        assertFalse(start.arrived)
        // A la mitad del primer tramo: 500 m al norte, a 10 m/s.
        val north = drive.at(50.0)
        assertEquals(19.4044915, north.lat, 1e-5)
        assertEquals(-99.1, north.lon, 1e-6)
        assertEquals(10f, north.speedMps, 0.2f)
        // En el segundo tramo: hacia el este y al doble de paso.
        val east = drive.at(125.0)
        assertEquals(19.408983, east.lat, 1e-6)
        assertEquals(-99.095238, east.lon, 1e-5)
        assertEquals(90f, east.bearingDeg, 0.5f)
        assertEquals(20f, east.speedMps, 0.5f)
        // Al final (y después) ya llegó, quieto y mirando hacia donde venía.
        for (t in listOf(150.0, 999.0)) {
            val end = drive.at(t)
            assertTrue(end.arrived)
            assertEquals(-99.090476, end.lon, 1e-6)
            assertEquals(0f, end.speedMps, 0f)
            assertEquals(90f, end.bearingDeg, 0.5f)
        }
        // Antes de salir, en la salida.
        assertEquals(19.4, drive.at(-5.0).lat, 1e-6)
    }

    @Test
    fun aGuidanceFedWithTheDriveStaysOnRouteAndArrives() {
        // La vista previa es esto: la guía recibe los puntos del recorrido y avanza sin salirse hasta llegar, también al
        // triple de velocidad (el paso que se le dice va al triple, como el avance).
        for (factor in listOf(1, 3)) {
            val guidance = Guidance(route)
            val drive = RouteDrive(route)
            var state: GuidanceState? = null
            var clock = 0L
            var t = 0.0
            while (t <= drive.seconds + 2.0) {
                val p = drive.at(t)
                state = guidance.update(p.lat, p.lon, accuracyM = 5f, speedMps = p.speedMps * factor, headingDeg = p.bearingDeg, timeMs = clock)
                assertFalse("fuera de la ruta a los $t s (x$factor)", state.offRoute)
                clock += 500L
                t += 0.5 * factor
            }
            assertTrue(state!!.arrived)
            assertEquals(2000.0, state.doneM, 30.0)
        }
    }

    @Test
    fun routesWithoutTimesAreDrivenAtCityPace() {
        // Sin segundos por punto: 2000 m a 50 km/h son ~144 s. Y un tramo con tiempo cero no se cruza de golpe.
        assertEquals(2000.0 / 13.9, RouteDrive(Route(points, 2000.0, 0.0, "", atM = doubleArrayOf(0.0, 1000.0, 2000.0))).seconds, 0.5)
        val frozen = RouteDrive(Route(points, 2000.0, 100.0, "", atM = doubleArrayOf(0.0, 1000.0, 2000.0), atS = doubleArrayOf(0.0, 100.0, 100.0)))
        assertEquals(100.0 + 1000.0 / 44.4, frozen.seconds, 0.5)
        // Una ruta de un solo punto, o vacía: ya se llegó.
        assertTrue(RouteDrive(Route(intArrayOf(19_400_000, -99_100_000), 0.0, 0.0, "")).at(0.0).arrived)
        assertTrue(RouteDrive(Route(IntArray(0), 0.0, 0.0, "")).at(0.0).arrived)
    }
}
