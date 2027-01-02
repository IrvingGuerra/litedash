package com.irvingguerra.litedash

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockFaceTest {
    @Test
    fun theHourHandMovesWithTheMinutes() {
        assertEquals(0f to 0f, handAngles(0, 0))
        assertEquals(0f to 0f, handAngles(12, 0))
        assertEquals(105f to 180f, handAngles(3, 30))
        assertEquals(105f to 180f, handAngles(15, 30))
    }

    @Test
    fun numbersAndCardAreTheFactoryChoice() {
        assertEquals(false, WidgetFlags.clockHands("date=off"))
        assertEquals(true, WidgetFlags.clockHands("date=off;face=hands"))
        assertEquals(false, WidgetFlags.clockCentered("date=off"))
        assertEquals(true, WidgetFlags.clockCentered("align=center;date=off"))
        assertEquals(false, WidgetFlags.round("backdrop=full"))
        assertEquals(true, WidgetFlags.round("shape=round"))
    }
}
