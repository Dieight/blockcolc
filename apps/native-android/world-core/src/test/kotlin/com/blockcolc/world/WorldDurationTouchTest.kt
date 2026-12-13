package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class WorldDurationTouchTest {
    private fun contact(density: Float = 1f, minutes: Int = 45) = WorldDurationTouch(
        WorldInterfaceTimeScale(minutes, 1, 180, 1), 0f, 0f, 144f * density, 8f * density
    )

    @Test fun aTapWithFingerJitterNeverChangesMinutes() {
        for (d in listOf(1f, 2.75f, 3.5f)) {
            val touch = contact(d)
            touch.move(5 * d, -5 * d)
            assertTrue(touch.tapping)
            assertEquals(45, touch.minutes)
            assertEquals("time/arm", touch.release())
            assertEquals("open/plan", touch.release(onDigits = true))
        }
    }

    @Test fun aClearUpwardSwipeOpensTheEditorWithoutCommittingMinutes() {
        val swipe = contact()
        swipe.move(2f, -49f)
        assertEquals("open/plan", swipe.release())
        assertEquals(45, swipe.minutes)
        swipe.move(2f, -1f)
        assertEquals("time/cancel", swipe.release())
    }

    @Test fun offAxisExcursionsAndRetracesNeverArmOrStart() {
        for ((x, y) in listOf(0f to 40f, 22f to -22f, -60f to 2f)) {
            val touch = contact()
            touch.move(x, y)
            assertFalse(touch.tapping)
            if (x >= 0) {
                touch.move(83f, 0f)
                assertEquals("time/cancel", touch.release())
                assertEquals(45, touch.minutes)
            }
            touch.move(0f, 0f)
            assertFalse(touch.tapping)
            assertEquals("time/cancel", touch.release())
        }
    }

    @Test fun aScrubKeepsItsAxisAndOriginalScaleAcrossPreviewsAndReversals() {
        val touch = contact()
        touch.move(36f, 2f)
        assertEquals(55, touch.minutes)
        touch.move(72f, 90f)
        assertEquals(65, touch.minutes)
        touch.move(-36f, 3f)
        assertEquals("time/commit/35", touch.release())
        touch.move(-600f, 3f)
        assertEquals(1, touch.minutes)
        assertEquals(0f, touch.progress, 0f)
        touch.move(700f, 3f)
        assertEquals(180, touch.minutes)
        assertEquals(1f, touch.progress, 0f)
    }
}
