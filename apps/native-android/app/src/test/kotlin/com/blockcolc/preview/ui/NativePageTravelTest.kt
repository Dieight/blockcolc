package com.blockcolc.preview.ui

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class NativePageTravelTest {
    @Test fun aReverseFlingWinsOverDistanceAndCrossingTheOriginCanRevealTheOtherNeighbor(){
        val travel=NativePageTravel("tasks")
        assertTrue(travel.beginDrag(-2f))
        assertEquals("statistics",travel.drag(-.60f))
        assertEquals("tasks",travel.releaseDestination(1.8f,1f))
        assertEquals("statistics",travel.releaseDestination(0f,1f))
        assertEquals("timer",travel.drag(.12f))
        assertEquals("timer",travel.releaseDestination(1.8f,1f))
        assertEquals(-.88f,travel.position("timer","tasks"),.0001f)
        assertFalse(NativePageTravel("timer").beginDrag(2f))
    }

    @Test fun grabbingAnInFlightPageKeepsBothPagesInPlaceAndCancelsItsOldCommit(){
        val clock=BroadcastFrameClock()
        runBlocking(clock){
            val travel=NativePageTravel("tasks")
            val arrived=mutableListOf<String>()
            travel.beginDrag(-1f);travel.drag(-.32f)
            travel.settle("statistics",this,false,-2f){arrived+=it}
            yield();clock.sendFrame(1_000_000_000);yield();clock.sendFrame(1_032_000_000);yield()
            val before=travel.position("tasks","tasks")
            assertTrue("Release should have advanced: $before",before< -.32f&&before> -1f)
            assertTrue(travel.catchMotion())
            assertTrue(travel.beginDrag(1f))
            travel.drag(.08f)
            assertEquals(before+.08f,travel.position("tasks","tasks"),.0001f)
            assertEquals(1f,travel.position("statistics","tasks")-travel.position("tasks","tasks"),.0001f)
            travel.settle("tasks",this,true){arrived+=it}
            yield()
            assertEquals(listOf("tasks"),arrived)
            assertEquals("tasks",travel.origin)
            assertNull(travel.target)
        }
    }
}
