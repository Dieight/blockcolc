package com.blockcolc.preview

import com.blockcolc.presentation.TimerSurface
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConstructionRevealGateTest {
    @Test fun holdsWhileExtendingOrReportingOrSubmitting() {
        assertTrue(shouldHoldConstructionUpdates(true, false, false, false, false, false, false, "timer", false, true, TimerSurface.FOCUS))
        assertTrue(shouldHoldConstructionUpdates(false, true, false, false, true, true, false, "timer", false, true, TimerSurface.REPORT))
        assertTrue(shouldHoldConstructionUpdates(false, false, true, true, true, true, false, "timer", false, true, TimerSurface.IDLE))
    }

    @Test fun minimalModeReleasesOnceReportPanelClears() {
        assertTrue(
            shouldHoldConstructionUpdates(
                extendingFocus = false, reportVisible = true, reportSubmitting = true, pendingReportReveal = true,
                minimal = true, displayedImmersive = true, modeMotion = false,
                page = "timer", pageMoving = false, foreground = true, timerSurface = TimerSurface.IDLE,
            ),
        )
        assertFalse(
            shouldHoldConstructionUpdates(
                extendingFocus = false, reportVisible = false, reportSubmitting = false, pendingReportReveal = true,
                minimal = true, displayedImmersive = true, modeMotion = false,
                page = "timer", pageMoving = false, foreground = true, timerSurface = TimerSurface.IDLE,
            ),
        )
    }

    @Test fun normalModeWaitsUntilBackOnSettledTimerWorkbench() {
        // Still showing immersive world before transition starts
        assertTrue(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = false, displayedImmersive = true, modeMotion = false,
                page = "timer", pageMoving = false, foreground = true, timerSurface = TimerSurface.IDLE,
            ),
        )
        // Mode transition cover still animating out
        assertTrue(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = false, displayedImmersive = false, modeMotion = true,
                page = "timer", pageMoving = false, foreground = true, timerSurface = TimerSurface.IDLE,
            ),
        )
        // Away on another tab or mid-swipe
        assertTrue(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = false, displayedImmersive = false, modeMotion = false,
                page = "tasks", pageMoving = false, foreground = true, timerSurface = TimerSurface.IDLE,
            ),
        )
        assertTrue(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = false, displayedImmersive = false, modeMotion = false,
                page = "timer", pageMoving = true, foreground = true, timerSurface = TimerSurface.IDLE,
            ),
        )
        // Fully returned to normal timer page in foreground -> release!
        assertFalse(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = false, displayedImmersive = false, modeMotion = false,
                page = "timer", pageMoving = false, foreground = true, timerSurface = TimerSurface.IDLE,
            ),
        )
    }

    @Test fun normalMidPlanReportReleasesIntoRestOrWaiting() {
        assertFalse(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = false, displayedImmersive = true, modeMotion = false,
                page = "timer", pageMoving = false, foreground = true, timerSurface = TimerSurface.REST,
            ),
        )
        assertFalse(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = false, displayedImmersive = true, modeMotion = false,
                page = "timer", pageMoving = false, foreground = true, timerSurface = TimerSurface.WAITING,
            ),
        )
    }

    @Test fun normalCompletionLetsTheBuildingReachTheWorldBeforeCelebratingInFocus() {
        assertFalse(shouldHoldConstructionUpdates(false, false, false, true, false, true, false,
            "timer", false, true, TimerSurface.IDLE, milestoneInFocus = true))
        assertTrue(shouldHoldConstructionUpdates(false, false, false, true, false, true, false,
            "timer", false, false, TimerSurface.IDLE, milestoneInFocus = true))
    }

    @Test fun holdsPendingRevealWhileBackgrounded() {
        assertTrue(
            shouldHoldConstructionUpdates(
                false, false, false, true,
                minimal = true, displayedImmersive = true, modeMotion = false,
                page = "timer", pageMoving = false, foreground = false, timerSurface = TimerSurface.IDLE,
            ),
        )
    }
}
