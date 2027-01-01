package com.irvingguerra.litedash.feature.obd

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Falla 6 de la auditoría del 2026-12-31: el viaje del escáner se perdía sin corriente y se partía si se caía. */
class TripResumeTest {
    private fun TripRecorder.drive(from: Int, to: Int) = apply {
        for (s in from..to) add(s * 1000L, speedKmh = 60f, rpm = 2000f, coolant = 90f, maf = null, fuelRate = 6f)
    }

    private fun withStore(block: suspend (TripStore, File) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("trips").toFile()
        try {
            block(TripStore(File(dir, "trips.csv")), dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun powerLossKeepsTheTrip() = withStore { store, dir ->
        store.keepOpen(TripRecorder(0).drive(1, 600).encode())
        assertTrue(store.all().isEmpty())
        // Otro arranque.
        val next = TripStore(File(dir, "trips.csv"))
        assertNotNull(next.leftOpen())
        val t = next.all().single()
        assertEquals(10f, t.km, 0.05f)
        assertEquals(60f, t.avgKmh, 0.5f)
        assertEquals(1f, t.liters!!, 0.01f)
        // Abrir otra vez no lo repite.
        next.leftOpen()
        assertEquals(1, next.all().size)
    }

    @Test
    fun scannerDropIsTheSameTrip() = withStore { store, _ ->
        val first = TripRecorder(0).drive(1, 300)
        store.keepOpen(first.encode(), first.summary())
        val left = store.leftOpen()!!
        assertTrue(left.goesOn(360_000))
        left.drive(360, 660)
        store.keepOpen(left.encode(), left.summary())
        // El minuto sin datos no suma.
        assertEquals(10f, store.all().single().km, 0.05f)
    }

    @Test
    fun hoursLaterOrWithTheClockBehindIsAnotherTrip() {
        val r = TripRecorder(0).drive(1, 300)
        assertTrue(r.goesOn(300_000 + 10 * 60_000L))
        assertFalse(r.goesOn(300_000 + 10 * 60_000L + 1))
        assertFalse(r.goesOn(200_000))
    }

    @Test
    fun aTripThatDoesNotCountYetIsNotListed() = withStore { store, _ ->
        val r = TripRecorder(0).drive(1, 20)
        store.keepOpen(r.encode(), r.summary())
        assertNotNull(store.leftOpen())
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun stateComesBackTheSameAndGarbageIsIgnored() {
        val r = TripRecorder(5).drive(1, 300)
        assertEquals(r.encode(), TripRecorder.decode(r.encode())!!.encode())
        val noFuel = TripRecorder(0).apply { add(1000, 60f, null, null, null, null) }
        assertEquals(noFuel.encode(), TripRecorder.decode(noFuel.encode())!!.encode())
        for (bad in listOf("", "1,2,3", "9,1,1,1,1,1,1,,", "0,1,NaN,1,1,1,1,,", "x,1,1,1,1,1,1,,")) assertNull(bad, TripRecorder.decode(bad))
    }
}
