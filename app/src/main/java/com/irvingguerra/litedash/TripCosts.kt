package com.irvingguerra.litedash

import com.irvingguerra.litedash.core.ui.Https
import com.irvingguerra.litedash.feature.obd.TripSummary
import java.text.NumberFormat
import java.util.Calendar
import java.util.Currency
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/** Lo gastado en gasolina en los viajes registrados. */
data class TripCosts(val today: Float, val week: Float, val month: Float)

/**
 * El gasto de hoy, de esta semana (empieza según [locale]) y de este mes hasta [now]; null si ningún viaje tiene costo o
 * si la hora de la pantalla está mal. Un viaje con fecha imposible no cuenta.
 */
fun tripCosts(trips: List<TripSummary>, currentPrice: Float?, now: Long, locale: Locale, zone: TimeZone = TimeZone.getDefault()): TripCosts? {
    if (Https.clockLooksWrong(now)) return null
    val priced = trips.filterNot { Https.clockLooksWrong(it.start) }.mapNotNull { t -> t.cost(currentPrice)?.let { t.start to it } }
    if (priced.isEmpty()) return null
    val day = GregorianCalendar(zone, locale).apply {
        timeInMillis = now
        for (field in listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND)) set(field, 0)
    }
    fun from(change: Calendar.() -> Unit) = (day.clone() as Calendar).apply(change).timeInMillis
    val tomorrow = from { add(Calendar.DAY_OF_MONTH, 1) }
    fun since(start: Long) = priced.filter { it.first in start until tomorrow }.map { it.second }.sum()
    return TripCosts(
        today = since(day.timeInMillis),
        week = since(from { add(Calendar.DAY_OF_MONTH, -((get(Calendar.DAY_OF_WEEK) - firstDayOfWeek + 7) % 7)) }),
        month = since(from { set(Calendar.DAY_OF_MONTH, 1) }),
    )
}

/** Cómo se escribe el dinero en la región de [locale]; sin región conocida, un número con dos decimales y sin símbolo. */
fun moneyFormat(locale: Locale): NumberFormat {
    val known = try {
        locale.country.isNotEmpty() && Currency.getInstance(locale) != null
    } catch (_: IllegalArgumentException) {
        // Una región que no es un país (es-419).
        false
    }
    if (known) return NumberFormat.getCurrencyInstance(locale)
    return NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
}
