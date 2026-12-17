package com.blockcolc.world

import org.junit.Assert.assertEquals
import org.junit.Test

class WorldOpeningOutlineTest {
    @Test fun aWindowDoesNotAddAnInternalWhiteLine() {
        val pixels = BooleanArray(49) { index ->
            val x = index % 7
            val y = index / 7
            x in 1..5 && y in 1..5 && (x != 3 || y != 3)
        }
        assertEquals("M1 1h5M1 6h5M1 1v5M6 1v5", WorldOpeningOutline.exterior(7, 7, pixels))
    }

    @Test fun theEdgesOfTheDisplayAreNotPartOfTheSettlement() {
        val pixels = BooleanArray(20) { it / 5 >= 2 }
        assertEquals("M0 2h5", WorldOpeningOutline.exterior(5, 4, pixels))
    }
}
