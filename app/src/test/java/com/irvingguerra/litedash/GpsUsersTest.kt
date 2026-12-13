package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsUsersTest {
    @Test fun theLastOneLeavingSchedulesTheStop() {
        val gps = GpsUsers()
        gps.acquire()
        gps.acquire()
        assertFalse(gps.release())
        assertTrue(gps.release())
        assertEquals(0, gps.count)
    }

    @Test fun comingBackBeforeTheStopKeepsItOn() {
        val gps = GpsUsers()
        gps.acquire()
        gps.release()
        assertTrue(gps.acquire()) // se cancela el retiro: no se vuelve a registrar
        assertFalse(gps.due())
        assertEquals(1, gps.count)
    }

    @Test fun nobodyComingBackStopsIt() {
        val gps = GpsUsers()
        gps.acquire()
        gps.release()
        assertTrue(gps.due())
        assertFalse(gps.due()) // una sola vez
    }

    @Test fun afterTheStopTheNextOneStartsFresh() {
        val gps = GpsUsers()
        gps.acquire()
        gps.release()
        gps.due()
        assertFalse(gps.acquire()) // estaba apagado: hay que registrar otra vez
    }

    @Test fun aStaleTimerAfterComingBackDoesNothing() {
        val gps = GpsUsers()
        gps.acquire()
        gps.release()
        gps.acquire()
        assertFalse(gps.due())
    }

    @Test fun anExtraReleaseDoesNotGoNegative() {
        val gps = GpsUsers()
        assertTrue(gps.release())
        assertEquals(0, gps.count)
        gps.acquire()
        assertEquals(1, gps.count)
    }
}
