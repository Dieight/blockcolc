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
