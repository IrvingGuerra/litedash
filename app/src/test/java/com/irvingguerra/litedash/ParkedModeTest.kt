package com.irvingguerra.litedash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkedModeTest {
    /** El inicio con una velocidad y la espera a mano: [timeUp] = pasaron los minutos de la cuenta en curso. */
    private class Home(private val scope: CoroutineScope, kmh: Float?, private val motion: CarMotion = CarMotion()) {
        private val speed = MutableStateFlow(kmh)
        private var waiting: CompletableDeferred<Unit>? = null
        private var job: Job? = null
        var parked = false
        var counts = 0

        /** Un toque: la cuenta empieza otra vez, como en el inicio. */
        suspend fun touch() {
            job?.cancel()
            job = scope.launch {
                speed.watchParked(motion, wait = {
                    counts++
                    val mine = CompletableDeferred<Unit>().also { waiting = it }
                    try { mine.await() } finally { if (waiting === mine) waiting = null }
                }) { parked = it }
            }
            settle()
        }

        suspend fun drive(kmh: Float?) {
            speed.value = kmh
            settle()
        }

        suspend fun timeUp() {
            waiting?.complete(Unit)
            settle()
        }

        fun close() = job?.cancel()

        private suspend fun settle() = repeat(20) { yield() }
    }

    private fun home(kmh: Float?, test: suspend Home.() -> Unit) = runBlocking {
        val home = Home(this, kmh)
        home.touch()
        home.test()
        home.close()
        Unit
    }

    @Test fun showsAfterAWhileStill() = home(0f) {
        assertFalse(parked)
        timeUp()
        assertTrue(parked)
    }

    @Test fun neverCountsWhileDriving() = home(60f) {
        timeUp()
        assertFalse(parked)
        assertEquals(0, counts)
    }

    // Minutos manejando sin tocar la pantalla y un semáforo: antes salía en la primera lectura lenta.
    @Test fun aTrafficLightIsNotParked() = home(60f) {
        drive(0f)
        assertFalse(parked)
        drive(40f)
        timeUp()
        assertFalse(parked)
        // La siguiente parada cuenta desde cero.
        drive(0f)
        assertFalse(parked)
        assertEquals(2, counts)
        timeUp()
        assertTrue(parked)
    }

    @Test fun drivingOffHidesIt() = home(0f) {
        timeUp()
        assertTrue(parked)
        drive(20f)
        assertFalse(parked)
    }

    @Test fun smallGpsDriftDoesNotRestartTheCount() = home(0f) {
        drive(3f)
        drive(1f)
        assertEquals(1, counts)
        timeUp()
        assertTrue(parked)
        drive(4f)
        assertTrue(parked)
    }

    // Una lectura sin velocidad (o el GPS suelto) no es ir a 0.
    @Test fun losingTheSpeedWhileDrivingIsNotStopping() = home(60f) {
        drive(null)
        touch()
        timeUp()
        assertFalse(parked)
        drive(0f)
        timeUp()
        assertTrue(parked)
    }

    // Sin GPS ni OBD nunca hay velocidad: sale solo por no tocar, como siempre.
    @Test fun withoutAnySpeedItStillShows() = home(null) {
        timeUp()
        assertTrue(parked)
    }
}
