package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.map.AlertKind
import com.irvingguerra.litedash.feature.map.RoadMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** D#131: los radares se avisan manejando sin ruta, solo los de adelante en tu calle y una vez cada uno. */
class FreeCameraWatchTest {
    private val m = 1 / 111_320.0

    // Vas hacia el norte por lon 0.
    private val ahead = RoadMark(500 * m, 0.0, AlertKind.CAMERA)
    private val far = RoadMark(900 * m, 0.0, AlertKind.CAMERA)
    private val behind = RoadMark(-300 * m, 0.0, AlertKind.CAMERA)
    private val sideStreet = RoadMark(300 * m, 120 * m, AlertKind.CAMERA)
    private val bump = RoadMark(200 * m, 0.0, AlertKind.BUMP)

    @Test
    fun d131_theCameraAheadIsSaidOnce() {
        val w = FreeCameraWatch()
        assertEquals(ahead, w.next(0.0, 0.0, 0f, listOf(behind, ahead, sideStreet, bump)))
        assertNull(w.next(100 * m, 0.0, 0f, listOf(ahead)))
    }

    @Test
    fun d131_behindSideStreetsAndOtherMarksAreNotSaid() {
        assertNull(FreeCameraWatch().next(0.0, 0.0, 0f, listOf(behind, sideStreet, bump)))
    }

    @Test
    fun d131_aFarCameraWaitsForItsRange() {
        val w = FreeCameraWatch()
        assertNull(w.next(0.0, 0.0, 0f, listOf(far)))
        assertEquals(far, w.next(400 * m, 0.0, 0f, listOf(far)))
    }

    @Test
    fun d131_goingTheOtherWayItIsBehind() {
        assertNull(FreeCameraWatch().next(0.0, 0.0, 180f, listOf(ahead)))
    }

    @Test
    fun d131_isSaidAgainAfterLeavingIt() {
        val w = FreeCameraWatch()
        assertEquals(ahead, w.next(0.0, 0.0, 0f, listOf(ahead)))
        // Más de 1 km lejos, se olvida; de regreso hacia él se vuelve a decir.
        assertNull(w.next(1_600 * m, 0.0, 180f, listOf(ahead)))
        assertEquals(ahead, w.next(1_000 * m, 0.0, 180f, listOf(ahead)))
    }
}
