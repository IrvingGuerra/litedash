package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** El filtro de puntos con el GPS pasivo: los de otras apps ayudan, pero no cuentan doble ni pisan al GPS. */
class PassiveFixTest {
    @Test fun thePassiveCopyOfOurOwnFixIsARepeat() = assertTrue(isRepeatFix(0L))

    @Test fun anotherAppAskingFasterIsThrottled() = assertTrue(isRepeatFix(200L))

    @Test fun theNextSecondIsANewFix() = assertFalse(isRepeatFix(1_000L))

    @Test fun aRepeatIsSkippedEvenFromTheGps() = assertEquals(FixUse.SKIP, fixUse(gps = true, repeat = true, sinceGpsMs = 60_000L))

    @Test fun aGpsFixCountsForEverything() = assertEquals(FixUse.FULL, fixUse(gps = true, repeat = false, sinceGpsMs = 1_000L))

    @Test fun aNetworkFixNeverBeatsAFreshGpsFix() = assertEquals(FixUse.SKIP, fixUse(gps = false, repeat = false, sinceGpsMs = 1_000L))

    @Test fun aNetworkFixMovesTheMapWithoutGps() = assertEquals(FixUse.MAP, fixUse(gps = false, repeat = false, sinceGpsMs = 5_000L))
}
