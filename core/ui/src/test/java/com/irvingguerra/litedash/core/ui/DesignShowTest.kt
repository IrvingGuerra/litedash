package com.irvingguerra.litedash.core.ui

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignShowTest {
    @Test
    fun theLevelRisesHoldsFallsAndEnds() {
        assertNull(DesignShow.levelAt(-1))
        assertEquals(0f, DesignShow.levelAt(0))
        assertEquals(0.5f, DesignShow.levelAt(650)!!, 0.001f)
        assertEquals(1f, DesignShow.levelAt(1300))
        assertEquals(1f, DesignShow.levelAt(1699))
        assertEquals(0.5f, DesignShow.levelAt(2350)!!, 0.001f)
        assertNull(DesignShow.levelAt(3000))
        val rise = (0L..1300L step 50).map { DesignShow.levelAt(it)!! }
        assertEquals(rise.sorted(), rise)
    }

    @Test
    fun eachRequestIsTakenOnlyOnce() {
        DesignShow.take()
        assertFalse(DesignShow.take())
        DesignShow.start()
        assertTrue(DesignShow.take())
        assertFalse(DesignShow.take())
    }

    /** Corre la demostración a [kmh] (según los cuadros que van) y da los niveles que se vieron. */
    private fun levels(kmh: (frames: Int) -> Float?): List<Float> {
        val seen = mutableListOf<Float>()
        var frames = 0
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                frames++
                return onFrame(frames * 40_000_000L).also { DesignShow.level?.let(seen::add) }
            }
        }
        runBlocking { withContext(clock) { DesignShow.play { kmh(frames) } } }
        assertNull(DesignShow.level)
        return seen
    }

    @Test
    fun audit04A3_theShowDoesNotRunWithTheCarMoving() {
        assertEquals(emptyList<Float>(), levels { 60f })
        // Detenido, con el brinco del GPS o sin dato, completa.
        for (still in listOf(0f, 4f, null)) assertEquals(1f, levels { still }.max())
        // Arranca a la mitad: se quita antes de llegar arriba.
        val cut = levels { frames -> if (frames < 10) null else 30f }
        assertTrue(cut.isNotEmpty() && cut.max() < 1f)
    }
}
