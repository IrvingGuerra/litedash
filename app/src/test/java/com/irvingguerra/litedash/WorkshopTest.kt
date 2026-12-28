package com.irvingguerra.litedash

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** El Taller: con qué pestaña abre, los contadores del auto y el récord de cada unidad. */
class WorkshopTest {
    @Test
    fun audit06A5_tappingTheEngineHoursAlwaysOpensTripsAndHours() {
        assertEquals(TRIPS_TAB, workshopStart(HoursTap.HOURS, linked = true))
        assertEquals(TRIPS_TAB, workshopStart(HoursTap.HOURS, linked = false))
        // Lo demás, como siempre: otro dato de la barra o el Taller desde Ajustes.
        assertNull(workshopStart(HoursTap.BAR, linked = true))
        assertEquals(TRIPS_TAB, workshopStart(HoursTap.BAR, linked = false))
        assertNull(workshopStart(HoursTap.NONE, linked = true))
        assertEquals(ADAPTER_TAB, workshopStart(HoursTap.NONE, linked = false))
    }

    @Test
    fun audit12A6_aFullCarCounterSaysItIsMore() {
        assertEquals("65535+", carDistanceText(65_535f, miles = false, Locale.US))
        assertEquals("40722+", carDistanceText(65_535f, miles = true, Locale.US))
        assertEquals("65534", carDistanceText(65_534f, miles = false, Locale.US))
        assertEquals("0", carDistanceText(0f, miles = false, Locale.US))
        assertEquals("62", carDistanceText(100f, miles = true, Locale.US))
    }

    @Test
    fun audit12A5_theRecordIsCopiedOnceToBothUnits() {
        val used = FakePrefs().apply { values[PrefKeys.BEST_ACCEL] = 8.4f }
        used.splitBestAccel()
        assertEquals(8.4f, used.getFloat(PrefKeys.BEST_ACCEL, 0f))
        assertEquals(8.4f, used.getFloat(PrefKeys.BEST_ACCEL_MPH, 0f))
        // Ya aparte: borrar o mejorar uno no toca al otro en el siguiente arranque.
        used.values[PrefKeys.BEST_ACCEL_MPH] = 0f
        used.values[PrefKeys.BEST_ACCEL] = 7.9f
        used.splitBestAccel()
        assertEquals(0f, used.getFloat(PrefKeys.BEST_ACCEL_MPH, -1f))
        // Sin récord al actualizar: uno nuevo de 0 a 100 no se vuelve el de 0 a 60.
        val fresh = FakePrefs().apply { splitBestAccel() }
        fresh.values[PrefKeys.BEST_ACCEL] = 9f
        fresh.splitBestAccel()
        assertEquals(0f, fresh.getFloat(PrefKeys.BEST_ACCEL_MPH, -1f))
    }
}
