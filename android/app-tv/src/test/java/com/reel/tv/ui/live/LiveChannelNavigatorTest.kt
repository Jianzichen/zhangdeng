package com.reel.tv.ui.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveChannelNavigatorTest {

    @Test
    fun stepIndex_respectsUpIsNextAndWrapsAround() {
        assertEquals(1, LiveChannelNavigator.stepIndex(0, 5, isUpKey = true, upIsNext = true))
        assertEquals(0, LiveChannelNavigator.stepIndex(4, 5, isUpKey = true, upIsNext = true))
        assertEquals(4, LiveChannelNavigator.stepIndex(0, 5, isUpKey = false, upIsNext = true))

        // Inverted mode (Up = previous, Down = next)
        assertEquals(4, LiveChannelNavigator.stepIndex(0, 5, isUpKey = true, upIsNext = false))
        assertEquals(1, LiveChannelNavigator.stepIndex(0, 5, isUpKey = false, upIsNext = false))
    }

    @Test
    fun jumpByChannelNumber_guardsOutOfRangeAndEmptyList() {
        assertEquals(0, LiveChannelNavigator.jumpByChannelNumber(1, 10))
        assertEquals(9, LiveChannelNavigator.jumpByChannelNumber(10, 10))
        assertNull(LiveChannelNavigator.jumpByChannelNumber(0, 10))
        assertNull(LiveChannelNavigator.jumpByChannelNumber(9999, 10))
        assertNull(LiveChannelNavigator.jumpByChannelNumber(1, 0))
    }
}
