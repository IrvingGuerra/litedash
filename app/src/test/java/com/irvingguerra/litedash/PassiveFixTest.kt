package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** El filtro de puntos con el GPS pasivo: los de otras apps ayudan, pero no cuentan doble ni pisan al GPS. */
class PassiveFixTest {
    private val second = 1_000_000_000L

    @Test fun thePassiveCopyOfOurOwnFixIsARepeat() =
        assertTrue(isRepeatFix(10 * second, 5_000L, 10 * second, 5_000L, sameSpot = true))

    @Test fun anotherAppAskingFasterIsThrottled() =
        assertTrue(isRepeatFix(10 * second + 200_000_000L, 5_200L, 10 * second, 5_000L, sameSpot = false))

    @Test fun theNextSecondIsANewFix() =
        assertFalse(isRepeatFix(11 * second, 6_000L, 10 * second, 5_000L, sameSpot = false))

    @Test fun anOlderFixIsNotDroppedForOddClocks() =
        assertFalse(isRepeatFix(5 * second, 1_000L, 10 * second, 5_000L, sameSpot = false))

    @Test fun withoutBootClockTheSameTimeAndSpotIsARepeat() =
        assertTrue(isRepeatFix(0L, 5_000L, 0L, 5_000L, sameSpot = true))

    @Test fun withoutBootClockAStuckTimeElsewhereIsNew() =
        assertFalse(isRepeatFix(0L, 5_000L, 0L, 5_000L, sameSpot = false))

    @Test fun aRepeatIsSkippedEvenFromTheGps() = assertEquals(FixUse.SKIP, fixUse(gps = true, repeat = true, sinceGpsMs = 60_000L))

    @Test fun aGpsFixCountsForEverything() = assertEquals(FixUse.FULL, fixUse(gps = true, repeat = false, sinceGpsMs = 1_000L))

    @Test fun aNetworkFixNeverBeatsAFreshGpsFix() = assertEquals(FixUse.SKIP, fixUse(gps = false, repeat = false, sinceGpsMs = 1_000L))

    @Test fun aNetworkFixMovesTheMapWithoutGps() = assertEquals(FixUse.MAP, fixUse(gps = false, repeat = false, sinceGpsMs = 5_000L))
}
