package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class WorldShotDirectionTest {
    private val house=NativeOrbitTarget("house",BlockPoint(12.0,3.0,8.0),11.0,9.0,9.0)
    private fun camera(paper:Boolean)=NativeSceneCamera(BlockPoint(0.0,3.0,0.0),BlockPoint(17.0,18.0,24.0),40.0,40.0,
        SourceCamera(34.0,listOf(listOf(-25.0,-3.0,-25.0),listOf(25.0,15.0,25.0)),360.0,.82,.91,1.5,360.0),.5,paper=paper)
    private fun face(orbit:NativeWorldNavigation,camera:NativeSceneCamera,shot:WorldInterfaceShot) {
        val scene=WorldInterfaceScene(WorldInterfaceSite.CLOCK,"",emptyList(),shot,buildingId=house.id)
        val anchor=WorldDistrictTour.anchor(scene.site,camera,house,listOf(house),null,shot,.71)
        orbit.interfaceFraming(WorldInterfaceArchitecture.layout(scene,anchor).framing)
    }
    @Test fun closeScenesDollyForwardOnOneAxisInBothDirectionsAndRenderers(){
        for(paper in listOf(false,true))for(aspect in listOf(.47,2.13)){
            val c=camera(paper);val orbit=NativeWorldNavigation(c,listOf(house),aspect)
            face(orbit,c,WorldInterfaceShot.QUICK);orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
            val q=orbit.frame
            face(orbit,c,WorldInterfaceShot.ARMED);val a=orbit.frame
            face(orbit,c,WorldInterfaceShot.FOCUS);val f=orbit.frame
            assertEquals(q.target,a.target);assertEquals(a.target,f.target)
            assertEquals(q.azimuth,f.azimuth,1e-9);assertEquals(q.pitch,f.pitch,1e-9)
            assertTrue(q.pitch in 0.0..Math.toRadians(3.0))
            assertEquals(.948,a.distance/q.distance,1e-8);assertEquals(.843,f.distance/q.distance,1e-8)
        }
    }
    @Test fun focusLeavesRoomForBothEavesAlongTheChosenFacade(){
        for(paper in listOf(false,true))for(aspect in listOf(.46,2.17))for(degrees in listOf(0.0,20.0,35.0,149.0,182.0)){
            val c=camera(paper);val orbit=NativeWorldNavigation(c,listOf(house),aspect)
            val scene=WorldInterfaceScene(WorldInterfaceSite.CLOCK,"",emptyList(),WorldInterfaceShot.FOCUS,buildingId=house.id)
            val address=WorldDistrictTour.anchor(scene.site,c,house,listOf(house),null,scene.shot,Math.toRadians(degrees))
            orbit.interfaceFraming(WorldInterfaceArchitecture.layout(scene,address).framing)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
            val width=(1000*aspect).roundToInt();val projection=orbit.projection(width,1000)
            for(x in listOf(-.5,.5))for(z in listOf(-.5,.5))for(y in listOf(0.0,1.0)){
                val point=BlockPoint(house.position.x+x*house.width,house.position.y+y*house.height,house.position.z+z*house.depth)
                val pixel=checkNotNull(projection.screen(point))
                assertTrue("$degrees° $aspect paper=$paper eave=$pixel",pixel.first/width in .026.. .974 && pixel.second/1000 in .04.. .96)
            }
        }
    }
    @Test fun panoramaTravelsThroughIntermediateViewsAndAUserCanCatchTheCoast(){
        val c=camera(false);val orbit=NativeWorldNavigation(c,listOf(house),.48)
        face(orbit,c,WorldInterfaceShot.QUICK);orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
        val start=orbit.frame
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),false);face(orbit,c,WorldInterfaceShot.OVERVIEW)
        orbit.advanceOpening(1);orbit.advanceOpening(880_000_001)
        val middle=orbit.frame;orbit.advanceOpening(1_760_000_001)
        val end=orbit.frame
        assertTrue(start.distance<middle.distance && middle.distance<end.distance)
        assertTrue(start.pitch<middle.pitch && middle.pitch<end.pitch)
        assertTrue(end.pitch<Math.toRadians(24.0))
        orbit.gesture(true);orbit.drag(4.0,1.0);orbit.gesture(false)
        val dragged=orbit.frame
        orbit.coast(91.0,5.0,1_800_000_000);assertTrue(orbit.advanceCoast(1_850_000_000))
        assertTrue(orbit.frame.azimuth>dragged.azimuth)
        orbit.gesture(true);val caught=orbit.frame
        assertFalse(orbit.advanceCoast(1_990_000_000));assertEquals(caught,orbit.frame)
    }
    private fun closeCamera(shot: WorldInterfaceShot, aspect: Double, reduced: Boolean = false): NativeWorldNavigation {
        val camera = camera(false)
        return NativeWorldNavigation(camera, listOf(house), aspect).apply {
            face(this, camera, shot)
            val cue = ImmersiveCameraCue(ImmersiveShot.TIMER, house.id)
            direct(cue, true)
            if (!reduced) direct(cue, false)
        }
    }

    @Test fun immersiveFlightsSettleOnTheirShorterBudgetsWithAnIntermediatePose() {
        for ((shot, millis) in listOf(
            WorldInterfaceShot.ARMED to 350L, WorldInterfaceShot.FOCUS to 620L,
            WorldInterfaceShot.OVERVIEW to 1200L, WorldInterfaceShot.GALLERY to 720L,
            WorldInterfaceShot.REST to 580L
        )) for (aspect in listOf(.46, 2.17)) {
            val orbit = closeCamera(WorldInterfaceShot.QUICK, aspect)
            val initial = orbit.frame
            face(orbit, camera(false), shot)
            orbit.advanceOpening(0L)
            orbit.advanceOpening(millis * 500_000L)
            assertTrue("$shot midpoint", orbit.transitionActive)
            assertEquals(.5, orbit.transitionFraction, 1e-9)
            val middle = orbit.frame
            assertNotEquals(initial, middle)
            orbit.advanceOpening(millis * 1_000_000L)
            assertFalse("$shot landed", orbit.transitionActive)
            assertNotEquals(middle, orbit.frame)
            val settled = closeCamera(WorldInterfaceShot.QUICK, aspect, reduced = true)
            face(settled, camera(false), shot)
            assertFalse(settled.transitionActive)
            assertEquals(settled.frame, orbit.frame)
        }
    }

    @Test fun aLongSweepTurnsMoreThanTheFormerMaximumWithoutSpeedingTheFirstPixels() {
        val orbit = closeCamera(WorldInterfaceShot.QUICK, .46)
        val initial = orbit.frame
        orbit.gesture(true)
        orbit.drag(8.0, 0.0)
        assertTrue(orbit.frame.azimuth - initial.azimuth < .0045 * 8)
        orbit.drag(172.0, 0.0)
        assertTrue(orbit.frame.azimuth - initial.azimuth > .0095 * 180)
        orbit.drag(-180.0, 0.0)
        assertEquals(initial.azimuth, orbit.frame.azimuth, 1e-10)
    }

    @Test fun theSameNearDragTurnsTheSameAngleEvenWhenAndroidBatchesMoves() {
        for (shot in listOf(WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS)) {
            for (aspect in listOf(.46, 2.17)) {
                val orbit = closeCamera(shot, aspect)
                val start = orbit.frame
                for (length in listOf(16.0, -40.0, 90.0)) {
                    var expected: Double? = null
                    for (count in listOf(1, 2, 4, 8, 16)) {
                        orbit.gesture(true)
                        repeat(count) { orbit.drag(length / count, 0.0) }
                        val turn = orbit.frame.azimuth - start.azimuth
                        assertTrue("correct direction", turn * length > 0)
                        if (expected == null) expected = turn else assertEquals(expected, turn, 1e-10)
                        repeat(8) { orbit.drag(-length / 8, 0.0) }
                        orbit.gesture(false)
                        assertEquals("same contact returning to origin", start.azimuth, orbit.frame.azimuth, 1e-10)
                        assertEquals(start.pitch, orbit.frame.pitch, 1e-10)
                    }
                }
            }
        }
    }

    @Test fun shortDirectorSwipesStayFineOnLandscapePhonesAndTabletsIncludingInertia() {
        val screens = listOf(Triple(1080, 2340, 2.75), Triple(2340, 1080, 2.75),
            Triple(2560, 1600, 2.0), Triple(1600, 2560, 2.0), Triple(2880, 1800, 1.75))
        for ((w, h, density) in screens) {
            val slop = (8 * density).roundToInt()
            val distance = max(w * .036f, slop * 2f + 2f).toInt()
            var reference: Double? = null
            for (steps in listOf(1, 9, 36)) {
                val orbit = closeCamera(WorldInterfaceShot.QUICK, w.toDouble() / h)
                val start = orbit.frame.azimuth
                val touch = WorldOrbitTouch(0f, 0f, 0, density, slop, w)
                orbit.gesture(true)
                for (i in 1..steps) touch.move(distance * i.toFloat() / steps, 0f, 360L * i / steps, orbit::drag)
                orbit.gesture(false)
                orbit.coast(touch.velocityX, touch.velocityY, 1_000_000_000L)
                orbit.advanceCoast(2_000_000_000L)
                val degrees = Math.toDegrees(orbit.frame.azimuth - start)
                assertTrue("${w}x$h @ $density: $degrees", degrees > .5 && degrees <= 7.0)
                if (reference == null) reference = degrees else assertEquals(reference, degrees, .0001)
            }
        }
    }

    @Test fun releaseSpeedDecaysWithoutAnyExtraAccelerationFromFramesOrFrameDrops() {
        fun coast(stepMs: Long, reduced: Boolean, drag: Double): Double {
            val orbit = closeCamera(WorldInterfaceShot.QUICK, .46, reduced)
            orbit.gesture(true)
            orbit.drag(drag, 0.0)
            orbit.gesture(false)
            val release = orbit.frame
            val start = 1_000_000_000L
            orbit.coast(390.0, 55.0, start)
            var previous = release.azimuth
            var lastStep = Double.POSITIVE_INFINITY
            for (age in stepMs..2000L step stepMs) {
                orbit.advanceCoast(start + age * 1_000_000L)
                val step = orbit.frame.azimuth - previous
                assertTrue("no kick after releasing", step >= 0.0 && step <= lastStep + 1e-10)
                lastStep = step
                previous = orbit.frame.azimuth
            }
            assertFalse(orbit.coasting)
            return orbit.frame.azimuth - release.azimuth
        }
        for (drag in listOf(0.0, 16.0, 54.0)) {
            val reference = coast(8, false, drag)
            assertTrue(reference > 0.0)
            for (step in listOf(16L, 32L, 96L, 256L)) assertEquals(reference, coast(step, false, drag), 1e-9)
            assertEquals(0.0, coast(16, true, drag), 0.0)
        }
    }

    @Test fun touchingWithoutDraggingResumesTheInterruptedPushWithoutSkippingTheHoldTime() {
        val orbit = closeCamera(WorldInterfaceShot.QUICK, .46)
        val start = orbit.frame
        face(orbit, camera(false), WorldInterfaceShot.ARMED)
        orbit.advanceOpening(0)
        orbit.advanceOpening(170_000_000L)
        val touched = orbit.frame
        orbit.gesture(true)
        assertFalse(orbit.advanceOpening(900_000_000L))
        assertEquals(touched, orbit.frame)
        orbit.releaseTap()
        orbit.advanceOpening(1_000_000_000L)
        assertEquals(touched, orbit.frame)
        orbit.advanceOpening(1_340_000_000L)
        assertEquals(.948, orbit.frame.distance / start.distance, 1e-9)
        assertFalse(orbit.transitionActive)
    }

    @Test fun aNewDestinationOrReducedMotionSupersedesTheFlightHeldByATap() {
        for (reduced in listOf(false, true)) {
            val orbit = closeCamera(WorldInterfaceShot.QUICK, .46)
            val start = orbit.frame
            face(orbit, camera(false), WorldInterfaceShot.ARMED)
            orbit.advanceOpening(0)
            orbit.advanceOpening(170_000_000L)
            orbit.gesture(true)
            assertTrue(orbit.holdingFlight)
            if (reduced) orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER, house.id), true)
            else face(orbit, camera(false), WorldInterfaceShot.FOCUS)
            orbit.releaseTap()
            assertFalse(orbit.holdingFlight)
            assertEquals(!reduced, orbit.transitionActive)
            orbit.advanceOpening(1_000_000_000L)
            orbit.advanceOpening(1_920_000_000L)
            assertEquals(if (reduced) .948 else .843, orbit.frame.distance / start.distance, 1e-9)
        }
    }

    @Test fun adjustingAnArmedClockKeepsTheSameDirectFeedbackAndReleasesWhileStationary() {
        val light = WorldContourLight()
        light.change(WorldInterfaceShot.QUICK, 1)
        light.drag(.92f)
        val adjusted = light.sample(2, true)
        light.change(WorldInterfaceShot.ARMED, 3)
        val resting = light.sample(4, true)
        light.drag(.92f)
        assertEquals(adjusted, light.sample(5, true))
        assertNotEquals(resting, adjusted)
        light.drag(null)
        assertEquals(resting, light.sample(6, true))
    }

    @Test fun contourBreathesChangesDuringDragThenDissolvesOnFocus(){
        val light=WorldContourLight()
        light.change(WorldInterfaceShot.QUICK,1)
        val idle=light.sample(1,false)
        assertTrue(light.sample(950_000_001,false).opacity>idle.opacity)
        assertEquals(idle.opacity,light.sample(950_000_001,true).opacity,1e-6f)
        light.drag(.05f);val dim=light.sample(960_000_001,false)
        light.drag(.95f);val bright=light.sample(961_000_001,false)
        assertTrue(bright.opacity>dim.opacity && bright.warmth>dim.warmth)
        assertTrue(bright.featherWidth > dim.featherWidth)
        light.change(WorldInterfaceShot.FOCUS,970_000_001)
        assertEquals(bright.opacity,light.sample(970_000_001,false).opacity,1e-5f)
        assertTrue(light.sample(1_100_000_001,false).opacity in .1f..bright.opacity)
        assertEquals(0f,light.sample(1_360_000_001,false).opacity,1e-5f)
        assertEquals(0f,light.sample(1_000_000_001,true).opacity,1e-6f)
    }
    @Test fun theActualSourceWeatherAndSkyAreContinuousBeforeSettlingAtTrueNoon(){
        val night=NativeAtmosphereInputs("Asia/Shanghai",weather=NativeDebugWeather.STORM.override,timeMinutes=60).sample(1795708800000L)
        val day=WorldInterfaceShot.OVERVIEW.atmosphere(night)
        for(q in listOf(NativeLightingQuality.PAPER,NativeLightingQuality.HIGH)){
            fun uniforms(v:NativeAtmosphereFacts)=NativeEnvironmentContext(v.inputs.zone,q,36.0,128.0,66.0).adopting(v).project(v).uniforms()
            val a=uniforms(night);val b=uniforms(day)
            assertSame(a,WorldDaylightFlight.mix(a,b,0.0));assertSame(b,WorldDaylightFlight.mix(a,b,1.0))
            val frames=(0..12).map{WorldDaylightFlight.mix(a,b,it/12.0)}
            val levels=frames.map{it.surfaceState!!.nightFactor}
            assertTrue(levels.zipWithNext().all{(first,second)->first>second})
            val cloud=frames.map{it.surfaceState!!.clearSky}
            assertTrue(cloud.zipWithNext().all{(first,second)->first<second})
            val air=frames.map{it.sky!!.gradient.zenith}
            assertTrue(air[6]!=air.first() && air[6]!=air.last())
            assertEquals(60,night.inputs.timeMinutes);assertTrue(night.weather.thunderstorm)
        }
    }
}
