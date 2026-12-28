package com.irvingguerra.litedash.feature.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** En qué orden se prueban la ruta de la pantalla y la de internet ([planInOrder]). */
class RouteOrderTest {
    private val asked = ArrayList<String>()
    private fun route(online: Boolean) = Route(intArrayOf(0, 0, 1, 1), 1.0, 1.0, "", online = online)
    private val mine = RoutePlan.Found(route(online = false))
    private val byRoad = RoutePlan.Found(route(online = false))
    private val noPath = RoutePlan.Failed(RouteError.NO_PATH)
    private val got = OnlineTry.Got(route(online = true))
    private val noNet = OnlineTry.Missed(OnlineMiss.NO_NET)
    private val region = MapRegion("mx-jalisco", "MX", emptyMap(), doubleArrayOf(0.0, 0.0, 1.0, 1.0), emptyList(), PackFile("", 1, ""))

    private fun plan(byRoads: Boolean, guiding: Boolean, screen: RoutePlan, online: OnlineTry, fromRoads: RoutePlan? = null): RoutePlan {
        asked.clear()
        return planInOrder(
            byRoads, guiding, { asked += "screen"; screen }, { asked += "roads"; fromRoads }, { asked += "online"; online },
        )
    }

    private val RoutePlan.isOnline get() = (this as RoutePlan.Found).route.online

    @Test
    fun audit11A1_askingForARouteBetweenStatesTheInternetWins() {
        assertTrue(plan(byRoads = true, guiding = false, mine, got).isOnline)
        assertEquals("ni se calcula la de la pantalla", listOf("online"), asked)
    }

    @Test
    fun audit11A1_withoutInternetTheScreenRouteIsTheBackup() {
        for (miss in listOf(noNet, OnlineTry.Missed(OnlineMiss.FAILED), OnlineTry.Missed(OnlineMiss.OFF), OnlineTry.TooBig)) {
            assertSame(mine, plan(byRoads = true, guiding = false, mine, miss))
            assertEquals(listOf("online", "screen"), asked)
        }
        // Si ninguna sale, lo que dijo la pantalla.
        assertSame(noPath, plan(byRoads = true, guiding = false, noPath, noNet))
    }

    @Test
    fun audit11A1_recalculatingTheScreenGoesFirstAndTheInternetIfItFails() {
        assertSame(mine, plan(byRoads = true, guiding = true, mine, got))
        assertEquals(listOf("screen"), asked)
        assertTrue(plan(byRoads = true, guiding = true, noPath, got).isOnline)
        assertEquals(listOf("screen", "online"), asked)
        for (miss in listOf(noNet, OnlineTry.TooBig)) assertSame(noPath, plan(byRoads = true, guiding = true, noPath, miss))
    }

    @Test
    fun audit11A1_onTheRoadOutsideYourStatesFollowsTheSameOrder() {
        val outside = RoutePlan.NoState(region)
        // Al pedirla, internet; las carreteras, de respaldo.
        assertTrue(plan(byRoads = false, guiding = false, outside, got, byRoad).isOnline)
        assertEquals(listOf("screen", "online"), asked)
        assertSame(byRoad, plan(byRoads = false, guiding = false, outside, noNet, byRoad))
        // Al recalcular, las carreteras; si no salen, internet (y no se prueban dos veces).
        assertSame(byRoad, plan(byRoads = false, guiding = true, outside, got, byRoad))
        assertEquals(listOf("screen", "roads"), asked)
        assertTrue(plan(byRoads = false, guiding = true, outside, got).isOnline)
        val none = plan(byRoads = false, guiding = true, outside, noNet)
        assertEquals(listOf("screen", "roads", "online"), asked)
        assertEquals(OnlineMiss.NO_NET, none.onlineMiss)
    }

    @Test
    fun audit11A1_insideOneStateNothingChanges() {
        for (guiding in listOf(false, true)) for (local in listOf(mine, noPath, RoutePlan.Loading)) {
            assertSame(local, plan(byRoads = false, guiding, local, got))
            assertEquals("no se gasta el servidor", listOf("screen"), asked)
        }
    }

    @Test
    fun audit11A1_withoutTheRoadsTheInternetRouteStillOffersThem() {
        val roads = RoutePlan.NeedsRoads("MX", 8)
        val found = plan(byRoads = false, guiding = false, roads, got) as RoutePlan.Found
        assertTrue(found.isOnline)
        assertSame(roads, found.roadsOf)
        assertEquals(OnlineMiss.NO_NET, plan(byRoads = false, guiding = false, roads, noNet).onlineMiss)
        assertSame(roads, plan(byRoads = false, guiding = false, roads, OnlineTry.TooBig))
        val streets = RoutePlan.NeedsRoutes(region)
        assertSame(region, (plan(byRoads = false, guiding = false, streets, got) as RoutePlan.Found).routesOf)
        assertSame(streets, plan(byRoads = false, guiding = false, streets, noNet))
        assertNull(found.stateOf)
    }

    @Test
    fun audit11A1_aTripTooLongForTheMemorySaysSo() {
        val outside = RoutePlan.OtherState(region)
        assertEquals(RouteError.TOO_BIG, (plan(byRoads = false, guiding = false, outside, OnlineTry.TooBig) as RoutePlan.Failed).error)
        assertSame(byRoad, plan(byRoads = false, guiding = false, RoutePlan.NoState(region), OnlineTry.TooBig, byRoad))
    }
}
