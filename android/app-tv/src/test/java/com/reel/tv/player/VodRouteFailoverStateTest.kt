package com.reel.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VodRouteFailoverStateTest {

    @Test
    fun nextUntriedAfter_triesEachRouteOnceThenStops() {
        val state = VodRouteFailoverState(totalRoutes = 3)
        assertEquals(1, state.nextUntriedAfter(0))
        assertEquals(2, state.nextUntriedAfter(1))
        assertNull(state.nextUntriedAfter(2))
    }

    @Test
    fun nextUntriedAfter_singleOrZeroRouteReturnsNull() {
        assertNull(VodRouteFailoverState(0).nextUntriedAfter(0))
        assertNull(VodRouteFailoverState(1).nextUntriedAfter(0))
    }
}
