package com.irvingguerra.litedash

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La tarjeta «Novedades»: una vez, y solo para quien actualiza. */
class WhatsNewTest {
    @Test
    fun anUpdateShowsIt() {
        assertTrue(shouldShow(current = 1, seen = 0, freshInstall = false))
        assertTrue(shouldShow(current = 3, seen = 1, freshInstall = false))
    }

    @Test
    fun aFreshInstallDoesNot() = assertFalse(shouldShow(current = 1, seen = 0, freshInstall = true))

    @Test
    fun onceSeenItStaysAway() {
        assertFalse(shouldShow(current = 1, seen = 1, freshInstall = false))
        assertFalse(shouldShow(current = 1, seen = 2, freshInstall = false))
    }

    @Test
    fun withNothingToAnnounceItNeverShows() = assertFalse(shouldShow(current = 0, seen = 0, freshInstall = false))
}
