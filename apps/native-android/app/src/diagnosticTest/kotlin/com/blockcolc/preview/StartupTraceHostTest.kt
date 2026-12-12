package com.blockcolc.preview

import com.blockcolc.preview.world.HostWorldTraceTest
import org.junit.Assert.*
import org.junit.Test

class StartupTraceHostTest : HostWorldTraceTest() {
    @Test fun successfulAndFailedNestedSectionsStillPublishMonotonicTimingReceipts(){
        val cursor=NativeStartupTrace.cursor()
        assertEquals(42,NativeStartupTrace.measure("host-outer"){
            assertThrows(IllegalStateException::class.java){NativeStartupTrace.measure("host-inner"){error("expected")}}
            42
        })
        val spans=NativeStartupTrace.since(cursor)
        assertEquals(2,spans.length())
        val inner=spans.getJSONObject(0);val outer=spans.getJSONObject(1)
        assertEquals("host-inner",inner.getString("stage"));assertEquals("host-outer",outer.getString("stage"))
        assertTrue(outer.getString("startBootNs").toLong()<=inner.getString("startBootNs").toLong())
        assertTrue(inner.getString("startBootNs").toLong()<=inner.getString("endBootNs").toLong())
        assertTrue(inner.getString("endBootNs").toLong()<=outer.getString("endBootNs").toLong())
    }
}
