package com.blockcolc.world.filament

import org.junit.Assert.*
import org.junit.Test

class OpeningWarmupTest {
    @Test fun primingIsBoundToThisWorldAndThisWindow() {
        val warmup = OpeningWarmup()
        assertFalse(warmup.submitted(5, 1))
        assertFalse(warmup.submitted(5, 1))
        // A new surface and a newer scene each discard preceding receipts.
        assertFalse(warmup.submitted(5, 2))
        assertFalse(warmup.submitted(6, 2))
        assertFalse(warmup.submitted(6, 2))
        assertTrue(warmup.submitted(6, 2))
        assertTrue(warmup.submitted(6, 2))
    }
}
