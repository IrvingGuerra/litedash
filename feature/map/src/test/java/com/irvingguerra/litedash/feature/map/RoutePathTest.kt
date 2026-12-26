package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo recorrido se desliza con tu flecha: la línea no brinca con cada lectura del GPS. */
class RoutePathTest {
    // Puntos a distancias muy distintas, uno repetido y una vuelta.
    private val route = RoutePath(doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 11.0, 0.0, 11.0, 2.0))

    @Test fun pointAndDistanceAreInverse() {
        for (p in listOf(0.0, 0.25, 2.5, 3.0, 3.75, 4.0)) assertEquals(p, route.pointAt(route.alongAt(p)), 1e-9)
        assertEquals(6.0, route.alongAt(2.5), 1e-9)
    }

    @Test fun outsideTheRouteStaysAtItsEnds() {
        assertEquals(0.0, route.pointAt(-5.0), 0.0)
        assertEquals(4.0, route.pointAt(99.0), 0.0)
        assertEquals(13.0, route.alongAt(9.0), 1e-9)
        assertEquals(0.0, RoutePath(doubleArrayOf(1.0, 1.0)).pointAt(3.0), 0.0)
    }

    @Test fun theLineAdvancesEvenlyBetweenTwoReadings() {
        val from = Pose().apply { set(19.0, -99.0, 0f, route, route.alongAt(0.5)) }
        val to = Pose().apply { set(19.001, -99.0, 0f, route, route.alongAt(3.5)) }
        val out = Pose()
        var before = from.along
        for (k in 1..30) {
            between(from, to, k / 30f, out)
            assertEquals(11.5 / 30, route.alongAt(route.pointAt(out.along)) - before, 1e-5)
            before = out.along
        }
        assertEquals(3.5, route.pointAt(out.along), 1e-6)
    }

    @Test fun aLongJumpAlongTheRouteDoesNotSweep() {
        assertTrue(alongSlides(14.0, 14.0))
        assertTrue(alongSlides(20.0, 14.0)) // una esquina: la flecha corta en recta
        assertTrue(alongSlides(-3.0, 1.0))
        assertFalse(alongSlides(300.0, 12.0)) // vuelta en U o lazo
        assertFalse(alongSlides(-250.0, 14.0)) // fuera de la ruta: regresa al inicio del tramo
    }

    @Test fun aNewRouteIsNotMixedWithTheOldOne() {
        val other = RoutePath(doubleArrayOf(0.0, 0.0, 50.0, 0.0))
        val out = Pose()
        between(Pose().apply { set(19.0, -99.0, 0f, other, 40.0) }, Pose().apply { set(19.0, -99.0, 0f, route, 2.0) }, 0.1f, out)
        assertTrue(out.path === route)
        assertEquals(2.0, out.along, 0.0)
    }
}
