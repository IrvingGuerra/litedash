package com.irvingguerra.litedash.core.ui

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
}
