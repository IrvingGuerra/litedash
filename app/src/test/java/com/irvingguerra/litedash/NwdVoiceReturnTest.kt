package com.irvingguerra.litedash

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** La radio de las NWD tras la voz de la guía (docs/REVISION_2026-12-29.md §3.11; mismo caso que el pitido, #134). */
class NwdVoiceReturnTest {
    /** Una NWD de mentira: 4 = la radio, 0 = Android. */
    private class FakeNwd(var source: Int) : RadioReturn.Audio {
        var android = false
        var givenBack = 0
        override fun source() = source
        override fun radioHeard() = source == 4
        override fun androidPlays() = android
        override fun giveBackIfTaken(): Boolean {
            if (source == 4) return false
            givenBack++
            source = 4
            return true
        }
    }

    // Todo en el hilo de la prueba, como en [radioGuard] pero con esperas cortas.
    private fun CoroutineScope.returning(nwd: FakeNwd) = RadioReturn(this, longArrayOf(20, 30), nwd)

    @Test
    fun theRadioComesBackAfterTheVoice() = runBlocking {
        val nwd = FakeNwd(4)
        val radio = returning(nwd)
        assertNull(radio.describe())
        radio.before()
        delay(5)
        nwd.source = 0
        radio.after()
        radio.after()
        delay(120)
        assertEquals(1, nwd.givenBack)
        assertEquals("fuente antes=4; 20 ms después=0, se le devolvió a la radio", radio.describe())
    }

    @Test
    fun withoutTheRadioBeforeNothingIsGivenBack() = runBlocking {
        val nwd = FakeNwd(0)
        val radio = returning(nwd)
        radio.before()
        delay(5)
        radio.after()
        delay(120)
        assertEquals(0, nwd.givenBack)
        assertEquals("fuente antes=0", radio.describe())
    }

    @Test
    fun ifTheUnitGivesItBackAloneNothingIsSent() = runBlocking {
        val nwd = FakeNwd(4)
        val radio = returning(nwd)
        radio.before()
        delay(5)
        radio.after()
        delay(120)
        assertEquals(0, nwd.givenBack)
        // Ya no se debe nada: otro cierre de la voz no se la quita a lo que la persona ponga después.
        nwd.source = 0
        radio.after()
        delay(120)
        assertEquals(0, nwd.givenBack)
    }

    /** Dos frases seguidas: la segunda ya no oye la radio, y no se devuelve a media frase. */
    @Test
    fun twoLinesInARowGiveItBackOnceAtTheEnd() = runBlocking {
        val nwd = FakeNwd(4)
        val radio = returning(nwd)
        radio.before()
        delay(5)
        nwd.source = 0
        radio.after()
        radio.before()
        delay(120)
        assertEquals(0, nwd.givenBack)
        radio.after()
        delay(120)
        assertEquals(1, nwd.givenBack)
    }

    @Test
    fun musicStartedDuringTheVoiceKeepsPlaying() = runBlocking {
        val nwd = FakeNwd(4)
        val radio = returning(nwd)
        radio.before()
        delay(5)
        nwd.source = 0
        nwd.android = true
        radio.after()
        delay(120)
        assertEquals(0, nwd.givenBack)
    }
}
