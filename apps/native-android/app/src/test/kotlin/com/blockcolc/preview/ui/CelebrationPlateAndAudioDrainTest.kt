package com.blockcolc.preview.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CelebrationPlateAndAudioDrainTest {
    @Test fun upwardDragFadesPlaqueAlphaSmoothlyAndClampsAtFloor() {
        val threshold = 100f
        assertEquals(1f, plaqueDragAlpha(unfold = 1f, dragPx = 0f, swipeThresholdPx = threshold), 1e-4f)
        val halfway = plaqueDragAlpha(unfold = 1f, dragPx = -threshold, swipeThresholdPx = threshold)
        assertTrue("Expected upward drag alpha < 1f, was $halfway", halfway in 0.55f..0.62f)
        assertEquals(0.35f, plaqueDragAlpha(unfold = 1f, dragPx = -threshold * 3f, swipeThresholdPx = threshold), 1e-4f)
        assertEquals(0.5f, plaqueDragAlpha(unfold = 0.5f, dragPx = 0f, swipeThresholdPx = threshold), 1e-4f)
        assertEquals(0f, plaqueDragAlpha(unfold = 0f, dragPx = -threshold, swipeThresholdPx = threshold), 1e-4f)
    }

    @Test fun latestEnqueuedCueAlwaysDrainsWithoutGettingStranded() {
        val lastExecuted = AtomicInteger(-1)
        val totalRounds = 120
        for (round in 1..totalRounds) {
            val done = CountDownLatch(1)
            val marker = round * 100
            // Rapidly submit a burst so concurrent worker drains race with new enqueue calls.
            for (step in 0 until 8) {
                val id = marker + step
                NativeTactileAudio.enqueueLatestCueForDrain {
                    lastExecuted.set(id)
                }
            }
            val finalId = marker + 99
            NativeTactileAudio.enqueueLatestCueForDrain {
                lastExecuted.set(finalId)
                done.countDown()
            }
            assertTrue("Final cue $finalId was stranded in round $round", done.await(5, TimeUnit.SECONDS))
            assertEquals(finalId, lastExecuted.get())
        }
    }
}
