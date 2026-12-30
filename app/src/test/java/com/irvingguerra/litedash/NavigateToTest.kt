package com.irvingguerra.litedash

import com.irvingguerra.litedash.DestinationStep.GEO_TO_ANY
import com.irvingguerra.litedash.DestinationStep.GEO_TO_APP
import com.irvingguerra.litedash.DestinationStep.OPEN_APP
import com.irvingguerra.litedash.DestinationStep.OWN_LINK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #152: la app de navegación que elegiste es la que se abre, aunque no reciba destinos. */
class NavigateToTest {
    @Test fun issue152_chosenAppWithoutGeoOpensItself() {
        assertEquals(listOf(OPEN_APP), destinationSteps("com.autonavi.amapauto", takesGeo = false))
        // Dice que recibe destinos pero no se deja abrir así: también ella, no otra.
        assertEquals(listOf(GEO_TO_APP, OPEN_APP), destinationSteps("net.osmand", takesGeo = true))
    }

    @Test fun issue152_knownAppsStillGetTheirLink() {
        for (takesGeo in listOf(true, false)) {
            assertEquals(listOf(OWN_LINK, GEO_TO_ANY), destinationSteps("com.waze", takesGeo))
            assertEquals(listOf(OWN_LINK, GEO_TO_ANY), destinationSteps("com.google.android.apps.maps", takesGeo))
        }
    }

    @Test fun issue152_withoutAChosenAppAnyMapAppTakesIt() = assertEquals(listOf(GEO_TO_ANY), destinationSteps(null, takesGeo = false))

    @Test fun issue152_chineseMapAppsAreKnownAndGoLast() {
        val chinese = listOf("com.autonavi.amapauto", "com.autonavi.minimap", "com.baidu.BaiduMap", "com.baidu.navi")
        assertTrue(NAVIGATION_PACKAGES.toList().takeLast(4) == chinese)
    }
}
