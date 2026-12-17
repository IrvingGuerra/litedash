package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.GregorianCalendar
import java.util.TimeZone

/** Amanecer y atardecer contra la calculadora de la NOAA. */
class DaylightTest {
    private fun day(y: Int, m: Int, d: Int, zone: String) =
        GregorianCalendar(TimeZone.getTimeZone(zone)).apply { clear(); set(y, m - 1, d, 12, 0) }

    @Test
    fun mexicoCityAtSummerSolstice() {
        // NOAA: 05:59 y 19:17 (UTC−6: sin horario de verano desde 2022).
        val (rise, set) = Daylight.sunTimes(day(2026, 6, 21, "America/Mexico_City"), 19.43, -99.13)
        assertEquals(5 * 60 + 59.0, rise, 3.0)
        assertEquals(19 * 60 + 17.0, set, 3.0)
    }

    @Test
    fun mexicoCityAtWinterSolstice() {
        // NOAA: 07:08 y 18:05.
        val (rise, set) = Daylight.sunTimes(day(2026, 12, 21, "America/Mexico_City"), 19.43, -99.13)
        assertEquals(7 * 60 + 8.0, rise, 3.0)
        assertEquals(18 * 60 + 5.0, set, 3.0)
    }

    /** #133 (Härnösand, Suecia): sin última conocida del sistema se usa la posición guardada, no la de México. */
    @Test
    fun issue133_savedPlaceIsReadBack() {
        assertEquals(Place(62.633, 17.943, PlaceFrom.SAVED), Daylight.parsePlace("62.633,17.943"))
        assertEquals(Place(-33.9, 151.2, PlaceFrom.SAVED), Daylight.parsePlace(" -33.9 , 151.2 "))
        assertNull(Daylight.parsePlace(null))
        assertNull(Daylight.parsePlace(""))
        assertNull(Daylight.parsePlace("91,0"))
        assertNull(Daylight.parsePlace("abc,def"))
    }

    /** #133: en diciembre en Härnösand el sol sale cerca de las 9:30 y se mete antes de las 14:30 (no 06:28/17:23). */
    @Test
    fun issue133_northernSwedenInDecember() {
        val (rise, set) = Daylight.sunTimes(day(2026, 12, 16, "Europe/Stockholm"), 62.633, 17.943)
        assertEquals(9 * 60 + 30.0, rise, 20.0)
        assertEquals(14 * 60 + 20.0, set, 20.0)
    }
}
