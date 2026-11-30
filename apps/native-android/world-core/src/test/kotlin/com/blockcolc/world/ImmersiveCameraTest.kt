package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class ImmersiveCameraTest {
    private val house = NativeOrbitTarget("house", BlockPoint(10.0, 1.0, -12.0), 12.0, 8.0, 14.0)
    private fun navigation(paper: Boolean = false, aspect: Double = .58, subject: NativeOrbitTarget = house): NativeWorldNavigation {
        val camera = NativeSceneCamera(BlockPoint(0.0, 3.0, 0.0), BlockPoint(8.0, 6.0, 8.0), 100.0, 40.0,
            SourceCamera(58.0, listOf(listOf(-80.0, -8.0, -80.0), listOf(80.0, 40.0, 80.0)), 360.0, .82, .91, 1.5, 360.0),
            paper = paper)
        return NativeWorldNavigation(camera, listOf(subject), aspect)
    }
    private fun NativeWorldNavigation.finish(start: Long = 0L) {
        advanceOpening(start)
        advanceOpening(start + 1_000_000_000L)
        assertFalse(transitionActive)
    }
    @Test fun pageTourComposesTheSubjectAtBothProjectionsAndWidths() {
        for (paper in listOf(false, true)) for (wide in listOf(false, true)) {
            val width = if (wide) 1000 else 580
            val height = if (wide) 580 else 1000
            val orbit = navigation(paper, width.toDouble() / height)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER, house.id, sidePanel = wide), true)
            val timer = orbit.frame
            val (x, y) = checkNotNull(orbit.screen(house.center, width, height))
            assertEquals(.5, x / width, .002);assertEquals(.5, y / height, .002)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TASKS, sidePanel = wide), false)
            assertEquals(timer.eye, orbit.frame.eye)
            orbit.finish()
            val tasks = orbit.frame
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.PANORAMA, sidePanel = wide), false)
            orbit.finish()
            assertTrue(orbit.frame.pitch > tasks.pitch && tasks.pitch > timer.pitch)
            assertTrue(orbit.frame.distance > tasks.distance && tasks.distance > timer.distance)
            assertEquals(paper, orbit.orthographic)
        }
    }
    @Test fun touchingAFlightStopsItOnContactAndKeepsThePivotWhileReadingADrawer() {
        val orbit = navigation()
        val timer = ImmersiveCameraCue(ImmersiveShot.TIMER, house.id)
        orbit.direct(timer, false)
        orbit.advanceOpening(0)
        orbit.advanceOpening(150_000_000L)
        orbit.gesture(true)
        val stopped = orbit.frame
        assertFalse(orbit.advanceOpening(1_000_000_000L))
        orbit.pinch(100.0, 100.1)
        assertTrue(abs(orbit.frame.distance / stopped.distance - 1.0) < .002)
        orbit.drag(25.0, 2.0)
        val manual = orbit.frame
        orbit.direct(timer.copy(detailOpen = true), false)
        orbit.gesture(false)
        orbit.direct(timer.copy(celebrationKey = "today"), false)
        assertEquals(manual, orbit.frame)
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.PANORAMA), false)
        assertTrue(orbit.transitionActive)
    }
    @Test fun redirectMidFlightUsesTheDisplayedPoseAndNeverReplaysAPausedClock() {
        val orbit = navigation()
        orbit.drag(3400.0, 2.0)
        val initial = orbit.frame
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.PANORAMA), false)
        orbit.advanceOpening(0)
        orbit.advanceOpening(420_000_000L)
        val interrupted = orbit.frame
        assertTrue(abs(interrupted.azimuth - initial.azimuth) < PI)
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.BUILDING, house.id), false)
        assertEquals(interrupted.eye, orbit.frame.eye)
        orbit.advanceOpening(450_000_000L)
        orbit.pauseOpening()
        orbit.advanceOpening(120_000_000_000L)
        assertEquals(interrupted.eye, orbit.frame.eye)
        orbit.finish(120_020_000_000L)
        assertTrue(abs(orbit.frame.azimuth - interrupted.azimuth) <= PI)
    }
    @Test fun restoredClassicViewKeepsItsOwnZoomPivotAndBearing() {
        val orbit = navigation()
        orbit.focus(house.id)
        orbit.drag(81.0, 12.0)
        orbit.pinch(130.0, 125.0)
        val expected = orbit.frame
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.PANORAMA), true)
        orbit.direct(null, true)
        assertEquals(expected, orbit.frame)
    }
    @Test fun deskCompositionRespectfullyYieldsToAReaderAndReducedMotionSettlesInOneFrame() {
        val orbit = navigation(paper = true)
        val study = ImmersiveCameraCue(ImmersiveShot.STUDY)
        orbit.direct(study, true)
        orbit.interior(NativeInteriorPose(BlockPoint(7.0, 2.0, 11.0), .16))
        assertFalse(orbit.orthographic)
        assertFalse(orbit.transitionActive)
        val desk = orbit.frame
        orbit.direct(study.copy(detailOpen = true), false)
        assertTrue(orbit.transitionActive)
        orbit.finish()
        assertEquals(desk.eye, orbit.frame.eye)
        assertTrue(orbit.frame.fov < desk.fov)
        orbit.gesture(true)
        orbit.drag(40.0, 5.0)
        orbit.gesture(false)
        val chosen = orbit.frame
        orbit.direct(study.copy(detailOpen = true, celebrationKey = "home"), true)
        assertEquals(chosen, orbit.frame)
        orbit.interior(null)
        assertTrue(orbit.orthographic)
        assertFalse(orbit.transitionActive)
    }
    @Test fun milestoneHasAMidpointLiftAndSettlesExactlyOnce() {
        val orbit = navigation()
        val timer = ImmersiveCameraCue(ImmersiveShot.TIMER, house.id)
        orbit.direct(timer, true)
        val resting = orbit.frame
        val milestone = timer.copy(celebrationKey = "daily-goal")
        orbit.direct(milestone, false)
        orbit.advanceOpening(0)
        orbit.advanceOpening(320_000_000)
        assertTrue(orbit.frame.target.y > resting.target.y + .2)
        orbit.advanceOpening(640_000_000)
        assertEquals(resting.eye.y, orbit.frame.eye.y, 1e-10)
        orbit.direct(milestone, false)
        assertFalse(orbit.transitionActive)
    }
    @Test fun resettingAfterAUserOrbitReturnsToTheCompositionAndMotionPolicyChangesDoNotSpinAnIdleScene() {
        val orbit = navigation()
        val cue = ImmersiveCameraCue(ImmersiveShot.TIMER, house.id)
        orbit.direct(cue, true)
        val framed = orbit.frame
        orbit.gesture(true)
        orbit.drag(200.0, 40.0)
        orbit.gesture(false)
        orbit.resetView()
        assertEquals(framed.eye.x, orbit.frame.eye.x, 1e-8)
        assertEquals(framed.eye.y, orbit.frame.eye.y, 1e-8)
        orbit.direct(cue, false)
        assertFalse(orbit.transitionActive)
        orbit.resetMap()
        orbit.finish()
        assertNull(orbit.frame.selected)
    }
}
