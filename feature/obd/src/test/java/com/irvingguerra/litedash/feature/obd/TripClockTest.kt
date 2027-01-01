package com.irvingguerra.litedash.feature.obd

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** La pantalla prende con fecha vieja y la corrige a medio viaje; y el precio de la gasolina que se guarda con cada viaje. */
class TripClockTest {
    private val wrong = 1_420_070_400_000L // 2015
    private val right = 1_798_800_000_000L // 2027

    /** Como lo hace la app: cada segundo, primero la hora y luego la lectura. */
    private fun TripRecorder.drive(clock: Long, seconds: IntRange) = apply {
        for (s in seconds) {
            syncClock(clock + s * 1000L, s * 1000L)
            add(clock + s * 1000L, 60f, 2000f, 90f, null, 6f)
        }
    }

    private fun withStore(block: suspend (TripStore) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("trips").toFile()
        try {
            block(TripStore(File(dir, "trips.csv")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun clockFixedMidTripMovesTheStart() {
        val t = TripRecorder(wrong).drive(wrong, 0..300).drive(right, 301..600).summary()!!
        assertEquals(right, t.start)
        // Nada se pierde, ni el segundo del salto.
        assertEquals(600, t.seconds)
        assertEquals(10f, t.km, 0.05f)
        assertEquals(1f, t.liters!!, 0.01f)
    }

    @Test
    fun smallClockAdjustmentsDoNotMoveTheTrip() {
        val r = TripRecorder(right).drive(right, 0..300)
        assertFalse(r.syncClock(right + 360_000L, 300_000L))
        assertTrue(r.oldStarts.isEmpty())
        assertTrue(r.syncClock(right + 420_001L, 300_000L))
    }

    @Test
    fun tripAlreadyListedIsReplacedAfterTheClockIsFixed() = withStore { store ->
        val r = TripRecorder(wrong).drive(wrong, 0..300)
        // Una pausa lo dejó en la lista con la fecha vieja.
        store.keepOpen(r.encode(), r.summary())
        assertEquals(listOf(wrong), store.all().map { it.start })
        r.drive(right, 301..600)
        store.keepOpen(r.encode(), r.summary(), r.oldStarts)
        assertEquals(listOf(right), store.all().map { it.start })
    }

    @Test
    fun powerLossAfterTheFixDoesNotDuplicateTheTrip() = withStore { store ->
        val r = TripRecorder(wrong).drive(wrong, 0..300)
        store.keepOpen(r.encode(), r.summary())
        store.keepOpen(r.drive(right, 301..600).encode())
        store.leftOpen()
        assertEquals(listOf(right), store.all().map { it.start })
    }

    @Test
    fun priceSurvivesResumeAndPowerLoss() = withStore { store ->
        val r = TripRecorder(right).apply { pricePerLiter = 23.5f }.drive(right, 0..300)
        store.keepOpen(r.encode(), r.summary())
        val left = store.leftOpen()!!
        assertEquals(23.5f, left.pricePerLiter!!, 0f)
        assertEquals(23.5f, store.all().single().pricePerLiter!!, 0f)
        store.keepOpen(left.encode(), left.drive(right, 301..600).summary())
        assertEquals(23.5f, store.all().single().pricePerLiter!!, 0f)
    }

    @Test
    fun rowsAndOpenTripsWithoutPriceStillLoad() {
        val old = TripSummary.fromCsv("1700000000000,1234,12.34,118,47,5200,90,1.50")!!
        assertEquals(1.5f, old.liters!!, 0f)
        assertNull(old.pricePerLiter)
        assertNull(TripSummary.fromCsv(old.toCsv())!!.pricePerLiter)
        for (bad in listOf("NaN", "-1", "0", "x")) assertNull(bad, TripSummary.fromCsv("1,60,1,1,1,1,,1,$bad")!!.pricePerLiter)
        val open = TripRecorder.decode("0,300000,300.0,300.0,5.0,60.0,2000.0,90.0,0.5")!!
        assertEquals(0.5f, open.summary()!!.liters!!, 0f)
        assertNull(open.pricePerLiter)
    }

    @Test
    fun costUsesTheTripsOwnPriceFirst() {
        val t = TripSummary(right, 600, 10f, 80f, 60f, 3000f, 90f, 2f)
        assertEquals(50f, t.copy(pricePerLiter = 25f).cost(30f)!!, 0f)
        assertEquals(60f, t.cost(30f)!!, 0f)
        assertNull(t.cost(null))
        assertNull(t.copy(liters = null).cost(30f))
    }

    @Test
    fun keepsTheLastThousandTrips() = withStore { store ->
        val t = TripSummary(1, 600, 10f, 80f, 60f, 3000f, 90f, 2f)
        for (i in 1L..1001L) store.add(t.copy(start = i))
        val all = store.all()
        assertEquals(1000, all.size)
        assertEquals(2L, all.last().start)
    }
}
