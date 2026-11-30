package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.CuboidGeometry
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.*

class WorldInterfaceTest {
    private val house=NativeOrbitTarget("workshop",BlockPoint(11.0,1.0,15.0),9.0,11.0,10.0)
    private fun camera(paper:Boolean=false)=NativeSceneCamera(BlockPoint(0.0,2.0,0.0),BlockPoint(16.0,12.0,18.0),40.0,40.0,
        SourceCamera(34.0,listOf(listOf(-25.0,-3.0,-25.0),listOf(25.0,15.0,25.0)),360.0,.82,.91,1.5,360.0),.5,paper=paper)
    private val camera=camera()
    private fun scene(shot:WorldInterfaceShot,clock:String="45:00")=WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Workshop",listOf(
        WorldInterfaceObject("clock/idle",WorldInterfaceRole.DISPLAY,"Focus",clock,"time/arm"),
        WorldInterfaceObject("clock/scale",WorldInterfaceRole.ENTRY,"Set duration",action="time/arm"),
        WorldInterfaceObject("clock/info",WorldInterfaceRole.ENTRY,"Today","2 / 4","overview/open")
    ),shot,WorldInterfaceTimeScale(45,5,120,5),house.id)
    @Test fun nearShotsPushInAlongTheUsersBearingAndEveryGlyphCanBePickedInBothProjections(){
        for(paper in listOf(true,false))for((w,h) in listOf(720 to 1440,1440 to 720)){
            val cam=camera(paper)
            val orbit=NativeWorldNavigation(cam,listOf(house),w.toDouble()/h)
            val anchor=WorldInterfaceAnchor.place(WorldInterfaceSite.CLOCK,cam,house,null)
            fun shot(s:WorldInterfaceShot):WorldInterfaceLayout{
                val original=WorldInterfaceArchitecture.layout(scene(s),anchor)
                val layout=WorldInkPlacement(cam,listOf(house),null,w,h,NativeWorldPickIndex.EMPTY,WorldInterfaceOcclusion()).place(original)
                orbit.interfaceFraming(layout.framing);orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
                return layout
            }
            val quick=shot(WorldInterfaceShot.QUICK)
            val projected=quick.targets(orbit,w,h,0,NativeWorldPickIndex.EMPTY)
            assertEquals("$paper: ${w}x$h",setOf("clock/idle","clock/scale","clock/info"),projected.map{it.id}.toSet())
            val digits=projected.single{it.id=="clock/idle"}
            assertEquals(.617,digits.y.toDouble()/h, .002)
            assertTrue(quick.objects.first{it.obj.id=="clock/idle"}.center.y > house.position.y+2.0)
            assertTrue(digits.bottom-digits.top > min(w,h)*.16)
            assertFalse("Paper ink uses an eye-level perspective lens for actual near-field parallax",orbit.orthographic)
            for(t in projected){
                assertEquals(t.id,quick.pick(orbit.ray(t.x.toDouble(),t.y.toDouble(),w,h),WorldInkPlane(orbit.frame))?.first?.id)
                assertTrue(t.left<=t.x && t.x<=t.right && t.top<=t.y && t.y<=t.bottom)
            }
            val start=orbit.frame
            assertTrue(Math.toDegrees(start.pitch)<17)
            orbit.gesture(true);orbit.drag(20.0,0.0);orbit.gesture(false)
            val bearing=orbit.frame.azimuth
            shot(WorldInterfaceShot.ARMED)
            val armed=orbit.frame
            assertEquals(bearing,armed.azimuth,1e-9)
            assertTrue(armed.distance<start.distance)
            shot(WorldInterfaceShot.FOCUS)
            assertTrue(orbit.frame.distance<armed.distance)
            assertEquals(bearing,orbit.frame.azimuth,1e-9)
            shot(WorldInterfaceShot.OVERVIEW)
            assertTrue(orbit.frame.pitch>armed.pitch && orbit.frame.distance>armed.distance)
        }
    }
    @Test fun crossingTheStudyWindowTravelsFromTheActualOutdoorEyeAndPausesWithTheSurface(){
        val orbit=NativeWorldNavigation(camera,listOf(house),.5)
        fun location(site:WorldInterfaceSite,room:NativeInteriorPose?=null){
            val scene=if(site==WorldInterfaceSite.STUDY) WorldInterfaceScene(site,"Study",emptyList()) else scene(WorldInterfaceShot.OVERVIEW)
            val anchor=WorldInterfaceAnchor.place(site,camera,house,room)
            orbit.interfaceFraming(WorldInterfaceArchitecture.layout(scene,anchor).framing)
        }
        val cue=ImmersiveCameraCue(ImmersiveShot.PANORAMA,null)
        location(WorldInterfaceSite.CLOCK);orbit.direct(cue,true)
        val start=orbit.frame
        orbit.direct(cue,false)
        val room=NativeInteriorPose(BlockPoint(5.0,7.0,85.0),.05)
        orbit.interior(room)
        location(WorldInterfaceSite.STUDY,room)
        assertEquals(start.eye,orbit.frame.eye);assertTrue(orbit.crossingRoom)
        orbit.advanceOpening(0);orbit.advanceOpening(500_000_000)
        val middle=orbit.frame
        assertNotEquals(start.eye,middle.eye)
        orbit.pauseOpening();orbit.advanceOpening(7_000_000_000)
        assertEquals(middle,orbit.frame)
        orbit.advanceOpening(8_100_000_000)
        val inside=orbit.frame
        assertEquals(WorldInterfaceAnchor.place(WorldInterfaceSite.STUDY,camera,house,room).roomEye,inside.eye)
        assertFalse(orbit.crossingRoom)
        orbit.interior(null);location(WorldInterfaceSite.CLOCK)
        assertEquals(inside.eye,orbit.frame.eye)
        orbit.advanceOpening(9_000_000_000);orbit.advanceOpening(9_400_000_000)
        val visible=orbit.frame
        orbit.gesture(true)
        assertFalse(orbit.crossingRoom)
        assertEquals(visible.eye.x,orbit.frame.eye.x,1e-8)
        assertEquals(visible.eye.z,orbit.frame.eye.z,1e-8)
        val azimuth=orbit.frame.azimuth
        orbit.drag(10.0,0.0);orbit.gesture(false)
        assertTrue(orbit.frame.azimuth>azimuth)
        orbit.direct(cue,true);orbit.interior(room);location(WorldInterfaceSite.STUDY,room)
        assertFalse(orbit.crossingRoom)
        assertEquals(inside.eye,orbit.frame.eye)
    }
    @Test fun theGalleryTravelsBetweenSavedBuildingsAndReturnsToTheActualStatisticsView(){
        val second=house.copy(id="library",position=BlockPoint(-18.0,2.0,-7.0))
        val homes=listOf(house,second)
        for(still in listOf(false,true)){
            val nav=NativeWorldNavigation(camera,homes,.55)
            fun framing(shot:WorldInterfaceShot,target:NativeOrbitTarget):WorldInterfaceFraming{
                val data=WorldInterfaceScene(WorldInterfaceSite.STATISTICS,"Gallery",
                    listOf(WorldInterfaceObject("gallery/subject",WorldInterfaceRole.DISPLAY,target.id)),shot,buildingId=target.id)
                return WorldInterfaceArchitecture.layout(data,WorldDistrictTour.anchor(data.site,camera,target,homes,null,shot,.84)).framing
            }
            val stats=framing(WorldInterfaceShot.STANDARD,house)
            nav.interfaceFraming(stats)
            val cue=ImmersiveCameraCue(ImmersiveShot.PANORAMA,house.id)
            nav.direct(cue,true)
            nav.gesture(true);nav.drag(9.0,4.0);nav.pinch(80.0,85.0);nav.gesture(false)
            val original=nav.frame
            nav.direct(cue,still)
            nav.interfaceFraming(framing(WorldInterfaceShot.GALLERY,house))
            if(!still){assertTrue(nav.transitionActive);nav.advanceOpening(0);nav.advanceOpening(1_100_000_000)}
            assertEquals(34.0,Math.toDegrees(nav.frame.pitch),1e-6)
            val first=nav.frame
            nav.interfaceFraming(framing(WorldInterfaceShot.GALLERY,second))
            if(!still){
                assertEquals(first.target,nav.frame.target)
                nav.advanceOpening(2_000_000_000);nav.advanceOpening(2_500_000_000)
                assertTrue(nav.frame.target.x in second.position.x..house.position.x)
                assertTrue(nav.frame.target.y>minOf(first.target.y,second.position.y+second.height*.28))
                nav.advanceOpening(3_100_000_000)
            }
            assertEquals(second.position.x,nav.frame.target.x,.001)
            nav.interfaceFraming(stats)
            if(!still){assertTrue(nav.transitionActive);nav.advanceOpening(4_000_000_000);nav.advanceOpening(5_000_000_000)}
            assertEquals(original.target,nav.frame.target)
            assertEquals(original.pitch,nav.frame.pitch,1e-8)
            assertEquals(original.azimuth,nav.frame.azimuth,1e-8)
            assertEquals(original.distance,nav.frame.distance,1e-8)
        }
    }
    @Test fun countdownKeepsStaticGpuOwnersAndRotatingPerspectiveInkUsesActualDepth(){
        val compiler=WorldInterfaceCompiler{NativePixelTexture(24,12,ByteBuffer.wrap(ByteArray(24*12*4){-1}),mipmaps=false,minFilter=1003)}
        val anchor=WorldInterfaceAnchor.place(WorldInterfaceSite.CLOCK,camera,house,null)
        val first=compiler.prepare(scene(WorldInterfaceShot.QUICK),anchor,false)
        val second=compiler.prepare(scene(WorldInterfaceShot.QUICK,"44:59"),anchor,false)
        assertSame(first.structures,second.structures)
        assertNotSame(first.readout,second.readout)
        for(source in listOf(first.structures,first.readout)){
            for(material in source.world!!.materials){
                val m=org.json.JSONObject(material)
                assertTrue(m.getBoolean("transparent")&&m.getBoolean("depthTest")&&!m.getBoolean("depthWrite")&&!m.isNull("texture"))
                assertTrue(m.getDouble("alphaTest")>0)
                assertEquals(3,m.getInt("billboard"))
            }
        }
        val physical=WorldInkPlacement(camera,listOf(house),null,720,1440,NativeWorldPickIndex.EMPTY,WorldInterfaceOcclusion())
        val placed=compiler.prepare(scene(WorldInterfaceShot.FOCUS),anchor,false,inkPlacement=physical)
        val tick=compiler.prepare(scene(WorldInterfaceShot.FOCUS,"44:59"),anchor,false,inkPlacement=physical)
        assertSame(placed.layout.arrival,tick.layout.arrival)
        assertSame(placed.structures,tick.structures)
        val scale=scene(WorldInterfaceShot.QUICK).timeScale!!
        assertEquals(45,scale.move(.001));assertEquals(55,scale.move(.25))
        assertEquals(5,scale.move(-2.0));assertEquals(120,scale.move(2.0))
    }
    @Test fun contourTracesTheWholeInstalledMeshWithoutDoorHolesOrVoxelSeams(){
        val boxes=FloatBuffer.allocate(16*4)
        fun box(x:Float,y:Float,w:Float,h:Float){
            boxes.put(floatArrayOf(w,0f,0f,0f,0f,h,0f,0f,0f,0f,1f,0f,x,y,0f,1f))
        }
        box(-2f,0f,1f,5f);box(2f,0f,1f,5f);box(0f,2f,3f,1f);box(0f,-2f,3f,1f)
        boxes.flip()
        val owner=NativePacketBuilder("building:door").also{it.add(CuboidGeometry.create(),NativeRenderMaterial(),boxes)}.build()
        val pick=NativeWorldPickCompiler().prepare(listOf(owner))
        val frame=NativeOrbitFrame(BlockPoint(0.0,0.0,0.0),BlockPoint(0.0,0.0,16.0),16.0,16.0,1.0,30.0,0.0,PI/2,40.0,"door")
        val projection=WorldScreenProjection(frame,400,400,false,0.0)
        val masks=WorldMeshDepth(projection,100).apply{add(owner)}
        assertTrue(masks.at(200.0,200.0).isInfinite())
        assertTrue(masks.nearest(200.0,200.0,80.0,16.0).isFinite())
        val ring=WorldBuildingContour.trace(pick,"door",projection,owner)
        val world=checkNotNull(ring.world)
        val geometry=world.geometries.single()
        val points=world.section(geometry.vertex)
        assertTrue(geometry.vertexCount>30)
        for(i in 0 until geometry.vertexCount){
            val start=i*geometry.vertexStride
            val p=BlockPoint(points.getFloat(start).toDouble(),points.getFloat(start+4).toDouble(),points.getFloat(start+8).toDouble())
            assertTrue("Interior edge at $p",max(abs(p.x),abs(p.y))>2.40)
        }
        assertSame(WorldInterfaceCompiler.emptyContour,WorldBuildingContour.trace(pick,"missing",projection))
    }
    @Test fun overviewSamplesClearLocalNoonAndLeavingRestoresTheUnmodifiedProvider(){
        val weather=NativeWeatherOverride(NativeWeatherKind.RAIN,true,cloudIntensity=1.0,precipitationIntensity=.78)
        val source=NativeAtmosphereInputs("Asia/Shanghai",weather=weather,timeMinutes=23*60+15)
        for(t in listOf(1795708800000L,1795708860000L)){
            val night=source.sample(t)
            val day=WorldInterfaceShot.OVERVIEW.atmosphere(night)
            assertEquals(720,day.inputs.timeMinutes)
            assertEquals(NativeWeatherKind.CLEAR,day.weather.kind)
            assertFalse(day.weather.thunderstorm)
            assertEquals(0,day.weather.rainDropCount)
            assertEquals(0,day.weather.snowFlakeCount)
            assertTrue(day.sun.sunVisibility>night.sun.sunVisibility)
            assertEquals(source,night.inputs)
            assertEquals(weather,source.weather)
            assertSame(night,WorldInterfaceShot.QUICK.atmosphere(night))
            assertEquals(NativeWeatherKind.RAIN,night.weather.kind)
        }
    }
    @Test fun calendarRetainsEachDateAndUsesOnlyFloatingInk(){
        val cells=(1..31).map{WorldInterfaceObject("day/$it",WorldInterfaceRole.CELL,it.toString(),action="day/$it",level=it%5)}
        val s=WorldInterfaceScene(WorldInterfaceSite.STATISTICS,"Calendar",cells)
        val layout=WorldInterfaceArchitecture.layout(s,WorldInterfaceAnchor.place(s.site,camera,house,null))
        assertEquals(31,layout.objects.size);assertEquals(31,layout.lettering.map{it.center}.toSet().size)
        assertEquals(cells.size,layout.lettering.size)
    }
}
