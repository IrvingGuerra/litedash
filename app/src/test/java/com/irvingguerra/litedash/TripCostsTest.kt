package com.irvingguerra.litedash

import com.irvingguerra.litedash.feature.obd.TripSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Currency
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

class TripCostsTest {
    private val zone = TimeZone.getTimeZone("America/Mexico_City")
    private val mx = Locale.forLanguageTag("es-MX")
    private val metric = UnitChoice(miles = false, fahrenheit = false)

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0) =
        GregorianCalendar(zone, Locale.US).apply { clear(); set(year, month - 1, day, hour, minute) }.timeInMillis

    /** Un litro a [price]. */
    private fun trip(start: Long, price: Float? = 1f, liters: Float? = 1f) =
        TripSummary(start, 600, 10f, 80f, 60f, 3000f, 90f, liters, price)

    @Test
    fun todayWeekAndMonth() {
        // Miércoles 20 de enero de 2027.
        val now = at(2027, 1, 20)
        val trips = listOf(
            trip(at(2027, 1, 20, 0, 0), 1f), trip(at(2027, 1, 19, 23, 59), 10f), trip(at(2027, 1, 17), 100f),
            trip(at(2027, 1, 1, 0, 0), 1_000f), trip(at(2026, 12, 31, 23, 59), 10_000f), trip(at(2027, 1, 21, 0, 0), 100_000f),
        )
        // En Alemania la semana empieza el lunes 18; en Estados Unidos, el domingo 17.
        assertEquals(TripCosts(1f, 11f, 1_111f), tripCosts(trips, null, now, Locale.GERMANY, zone))
        assertEquals(TripCosts(1f, 111f, 1_111f), tripCosts(trips, null, now, Locale.US, zone))
    }

    @Test
    fun weekCanStartInThePreviousMonth() {
        val trips = listOf(trip(at(2027, 1, 31), 5f), trip(at(2027, 2, 1), 2f))
        assertEquals(TripCosts(2f, 7f, 2f), tripCosts(trips, null, at(2027, 2, 1, 15), Locale.US, zone))
    }

    @Test
    fun impossibleDatesAndMissingDataDoNotCount() {
        val now = at(2027, 1, 20)
        assertEquals(TripCosts(2f, 2f, 2f), tripCosts(listOf(trip(now, 2f), trip(at(2015, 1, 1), 50f), trip(now, liters = null)), 9f, now, mx, zone))
        assertNull(tripCosts(listOf(trip(at(2015, 1, 1))), 9f, now, mx, zone))
        assertNull(tripCosts(listOf(trip(now, price = null)), null, now, mx, zone))
        assertNull(tripCosts(emptyList(), 9f, now, mx, zone))
        // Con la hora de la pantalla mal no se sabe qué es hoy.
        assertNull(tripCosts(listOf(trip(at(2015, 1, 1))), 9f, at(2015, 1, 1), mx, zone))
    }

    @Test
    fun moneyFollowsTheRegion() {
        assertEquals(Currency.getInstance("MXN"), moneyFormat(mx).currency)
        assertTrue(moneyFormat(mx).format(1234.5f).contains("1,234.50"))
        assertTrue(moneyFormat(Locale.GERMANY).format(1234.5f).contains("€"))
        for (tag in listOf("en", "es-419")) assertFalse(tag, moneyFormat(Locale.forLanguageTag(tag)).format(12.5f).any { !it.isDigit() && it !in ".," })
        assertEquals("12.50", moneyFormat(Locale.forLanguageTag("en")).format(12.5f))
    }

    @Test
    fun tripPriceField() {
        assertEquals(23.5f, parseFuelPrice("23.5", perGallon = false)!!, 0f)
        assertEquals(23.5f, parseFuelPrice(" 23,5 ", perGallon = false)!!, 0f)
        for (bad in listOf("", "abc", "0", "-5", "NaN", "Infinity", "99999999")) assertNull(bad, parseFuelPrice(bad, perGallon = false))
        // Por galón se guarda por litro y regresa igual.
        assertEquals(0.914f, parseFuelPrice("3.459", perGallon = true)!!, 0.001f)
        for (t in listOf("3.459", "15999", "4", "0.9")) assertEquals(t, fuelPriceText(parseFuelPrice(t, true)!!, true, Locale.US))
        assertEquals("1,799", fuelPriceText(1.799f, false, Locale.GERMANY))
        assertEquals("", fuelPriceText(0f, false, Locale.US))
        assertEquals("", fuelPriceText(Float.NaN, false, Locale.US))
    }

    @Test
    fun tripPriceIsPerGallonOnlyWhenConsumptionIs() {
        assertFalse(metric.pricePerGallon)
        assertFalse(metric.copy(economy = FuelEconomy.L_PER_100KM).pricePerGallon)
        assertTrue(metric.copy(economy = FuelEconomy.KM_PER_GAL).pricePerGallon)
        assertTrue(metric.copy(miles = true).pricePerGallon)
    }
}
