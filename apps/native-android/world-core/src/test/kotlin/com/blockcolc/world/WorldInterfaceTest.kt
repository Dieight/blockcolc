package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.AttributeBlockGeometry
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
    @Test fun timeAndRulerAvoidTheInstalledFacadeWithoutASecondPickingIndex() {
        val width = 720
        val height = 1440
        val layout = WorldInterfaceArchitecture.layout(scene(WorldInterfaceShot.QUICK),
            WorldInterfaceAnchor.place(WorldInterfaceSite.CLOCK, camera, house, null))
        val orbit = NativeWorldNavigation(camera, listOf(house), width.toDouble()/height)
        orbit.interfaceFraming(layout.framing)
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER, house.id), true)
        val view = orbit.projection(width, height)
        val wall = listOf(.04 to .59, .55 to .59, .55 to .74, .04 to .74).map { (x,y) ->
            view.at(x * width, y * height, view.frame.distance)
        }
        val vertices = FloatArray(12) { i -> wall[i/3][i%3].toFloat() }
        val geometry = AttributeBlockGeometry(vertices, FloatArray(12) { i -> if (i%3 == 1) 1f else 0f },
            index=intArrayOf(0,1,2,0,2,3))
        val identity = FloatBuffer.wrap(FloatArray(16) { i -> if (i%5 == 0) 1f else 0f })
        val mesh = NativePacketBuilder("building:" + house.id).also {
            it.add(geometry, NativeRenderMaterial(), identity)
        }.build()
        val placement = WorldInkPlacement(camera, listOf(house), null, width, height,
            NativeWorldPickIndex.EMPTY, WorldInterfaceOcclusion(), listOf(mesh)).place(layout)
        val time = placement.objects.single { it.obj.id == "clock/idle" }
        val ruler = placement.objects.single { it.obj.id == "clock/scale" }
        val timeY = requireNotNull(view.screen(time.center)).second
        val rulerY = requireNotNull(view.screen(ruler.center)).second
        assertTrue("Keep the whole countdown beneath the projected wall",timeY - .105 * width > .74 * height)
        assertTrue(rulerY > timeY && rulerY < height)
    }

    @Test fun orbitKeepsTheTimeAndRulerTogetherWithoutPinningTheSummaryToTheGlass() {
        for ((w,h) in listOf(1080 to 2340, 1440 to 720)) {
            val orbit = NativeWorldNavigation(camera,listOf(house),w.toDouble()/h)
            val layout = WorldInterfaceArchitecture.layout(scene(WorldInterfaceShot.QUICK),
                WorldInterfaceAnchor.place(WorldInterfaceSite.CLOCK,camera,house,null))
            val ink = WorldInkPlacement(camera,listOf(house),null,w,h,NativeWorldPickIndex.EMPTY,
                WorldInterfaceOcclusion()).place(layout)
            orbit.interfaceFraming(ink.framing)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
            val time = ink.objects.single { it.obj.id == "clock/idle" }
            val ruler = ink.objects.single { it.obj.id == "clock/scale" }
            val note = ink.objects.single { it.obj.id == "clock/info" }
            assertEquals(time.plane,ruler.plane)
            assertEquals(0.0,NativeWorldNavigation.dot(requireNotNull(time.plane).normal,
                NativeWorldNavigation.sub(time.center,ruler.center)),1e-7)
            fun x(point:BlockPoint) = requireNotNull(orbit.projection(w,h).screen(point)).first
            val x0=x(time.center)
            val note0=x(note.center)
            orbit.gesture(true)
            orbit.drag(16.0,0.0)
            orbit.gesture(false)
            val projected = orbit.projection(w,h)
            val centre = requireNotNull(projected.screen(ruler.center))
            assertEquals("projected readout spine", x(time.center),centre.first,w*.012)
            assertTrue("different depths must still move differently",abs((x(time.center)-x0)-(x(note.center)-note0)) > 1.0)
            assertEquals("clock/scale",ink.pick(projected.ray(centre.first,centre.second),WorldInkPlane(orbit.frame))?.first?.id)
        }
    }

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
            assertTrue(digits.x.toDouble()/w in .15.. .38)
            assertTrue(digits.y.toDouble()/h in .63.. .73)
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
    @Test fun returningHalfwayThroughTheGalleryKeepsThePoseAndVelocityThenSettlesPrecisely() {
        val second=house.copy(id="library",position=BlockPoint(-18.0,2.0,-7.0))
        val homes=listOf(house,second)
        val nav=NativeWorldNavigation(camera,homes,.55)
        fun frameFor(target: NativeOrbitTarget): WorldInterfaceFraming {
            val scene=WorldInterfaceScene(WorldInterfaceSite.STATISTICS,"Tour",
                listOf(WorldInterfaceObject("gallery/subject",WorldInterfaceRole.DISPLAY,target.id)),
                WorldInterfaceShot.GALLERY,buildingId=target.id)
            return WorldInterfaceArchitecture.layout(scene,
                WorldDistrictTour.anchor(scene.site,camera,target,homes,null,scene.shot,.84)).framing
        }
        val first=frameFor(house)
        val cue=ImmersiveCameraCue(ImmersiveShot.PANORAMA,house.id)
        nav.interfaceFraming(first)
        nav.direct(cue,true)
        val start=nav.frame
        nav.direct(cue,false)
        nav.interfaceFraming(frameFor(second))
        nav.advanceOpening(0)
        nav.advanceOpening(479_000_000L)
        val before=nav.frame
        nav.advanceOpening(480_000_000L)
        val visible=nav.frame
        nav.interfaceFraming(first)
        nav.advanceOpening(480_000_000L)
        assertEquals(visible.target,nav.frame.target)
        assertEquals(visible.distance,nav.frame.distance,1e-9)
        assertEquals(visible.azimuth,nav.frame.azimuth,1e-9)
        nav.advanceOpening(481_000_000L)
        val after=nav.frame
        for (axis in 0..2) {
            val incoming = visible.target[axis]-before.target[axis]
            val outgoing = after.target[axis]-visible.target[axis]
            assertEquals("interrupted axis $axis",incoming,outgoing,abs(incoming)*.05+.00005)
        }
        nav.advanceOpening(1_600_000_000L)
        assertFalse(nav.transitionActive)
        assertEquals(start.target,nav.frame.target)
        assertEquals(start.distance,nav.frame.distance,1e-7)
        nav.interfaceFraming(frameFor(second))
        nav.advanceOpening(2_000_000_000L);nav.advanceOpening(2_350_000_000L)
        val interrupted=nav.frame
        nav.gesture(true)
        assertFalse(nav.transitionActive)
        nav.advanceOpening(2_900_000_000L)
        assertEquals(interrupted.target,nav.frame.target)
        nav.drag(-6.0,0.0)
        assertTrue(nav.frame.azimuth < interrupted.azimuth)
    }

    @Test fun galleryLiftsOverAnInstalledRoofWithoutChangingBearing() {
        fun block(name:String,at:BlockPoint,w:Float,h:Float,d:Float):NativePacketSource {
            val matrix=floatArrayOf(w,0f,0f,0f,0f,h,0f,0f,0f,0f,d,0f,
                at.x.toFloat(),at.y.toFloat(),at.z.toFloat(),1f)
            return NativePacketBuilder("building:$name").also{
                it.add(CuboidGeometry.create(),NativeRenderMaterial(),FloatBuffer.wrap(matrix))
            }.build()
        }
        val front = house.copy(id="near",position=house.position.copy(z=26.5))
        val homes = listOf(house,front)
        val workshop = block(house.id,house.position.copy(y=4.0),9f,6f,10f)
        val roof = block(front.id,front.position.copy(y=5.0),11f,8f,7f)
        val behind = block(front.id,front.position.copy(y=5.0,z=2.0),11f,8f,7f)
        val scene = WorldInterfaceScene(WorldInterfaceSite.STATISTICS,"Gallery",listOf(
            WorldInterfaceObject("gallery/subject",WorldInterfaceRole.DISPLAY,"Workshop","59%"),
            WorldInterfaceObject("gallery/track",WorldInterfaceRole.METER,"3 / 3")),
            WorldInterfaceShot.GALLERY,buildingId=house.id)
        val address = WorldInterfaceAnchor.place(scene.site,camera,house,null,PI/2)
        val layout = WorldInterfaceArchitecture.layout(scene,address)
        for ((width,height) in listOf(720 to 1440,1440 to 720)) {
            fun ink(other:NativePacketSource) = WorldInkPlacement(camera,homes,null,width,height,
                NativeWorldPickIndex.EMPTY,WorldInterfaceOcclusion(),listOf(workshop,other))
            fun hidden(view:WorldScreenProjection):Double {
                val target = WorldMeshDepth(view,96).apply{add(workshop)}
                val obstruction = WorldMeshDepth(view,96).apply{add(roof)}
                return checkNotNull(target.coveredFraction(obstruction))
            }
            val clear = ink(behind).place(layout)
            assertSame(layout.framing,clear.framing)
            val blocked = hidden(checkNotNull(clear.arrival))
            assertTrue("setup did not obscure any wall: $blocked",blocked > .025)
            val placement = ink(roof)
            val lifted = placement.place(layout)
            val projection = checkNotNull(lifted.arrival)
            assertTrue("nearer roof still obscures the wall", hidden(projection) < blocked*.25)
            assertEquals(PI/2,projection.frame.azimuth,1e-8)
            assertTrue(lifted.framing.galleryPitchDegrees > 34.0)
            assertEquals(lifted.framing.galleryPitchDegrees,Math.toDegrees(projection.frame.pitch),1e-6)
            assertSame(layout.framing,WorldDistrictTour.visibleGallery(layout.framing,
                listOf(roof)) { error("No exhibit to inspect") })
        }
    }

    @Test fun returningFromAGalleryRestoresTheUsersNoonCameraRegardlessOfCueOrder() {
        val homes = listOf(house)
        val subject = listOf(WorldInterfaceObject("gallery/subject", WorldInterfaceRole.DISPLAY, house.id))
        fun frame(site: WorldInterfaceSite, shot: WorldInterfaceShot): WorldInterfaceFraming {
            val scene = WorldInterfaceScene(site, "", subject, shot, buildingId = house.id)
            val anchor = WorldDistrictTour.anchor(site, camera, house, homes, null, shot, .84)
            return WorldInterfaceArchitecture.layout(scene, anchor).framing
        }
        val overview = frame(WorldInterfaceSite.CLOCK, WorldInterfaceShot.OVERVIEW)
        val gallery = frame(WorldInterfaceSite.STATISTICS, WorldInterfaceShot.GALLERY)
        val noon = ImmersiveCameraCue(ImmersiveShot.TIMER, house.id)
        val exhibit = ImmersiveCameraCue(ImmersiveShot.PANORAMA, house.id)
        for (cueFirst in listOf(true, false)) {
            val nav = NativeWorldNavigation(camera, homes, .55)
            nav.interfaceFraming(overview)
            nav.direct(noon, true)
            nav.gesture(true)
            nav.drag(27.0, 6.0)
            nav.pinch(80.0, 95.0)
            nav.gesture(false)
            val original = nav.frame
            nav.interfaceFraming(gallery)
            nav.direct(exhibit, true)
            if (cueFirst) nav.direct(noon, true)
            nav.interfaceFraming(overview)
            if (!cueFirst) nav.direct(noon, true)
            assertEquals(original.target, nav.frame.target)
            assertEquals(original.pitch, nav.frame.pitch, 1e-8)
            assertEquals(original.azimuth, nav.frame.azimuth, 1e-8)
            assertEquals(original.distance, nav.frame.distance, 1e-8)
        }
    }

    @Test fun narrowGalleryCanFindAClearCaptionWithoutCoveringOtherRoofs() {
        val home = NativeOrbitTarget("A", BlockPoint(0.0, 0.0, 0.0), 6.0, 5.1, 3.0)
        val homes = listOf(home,
            NativeOrbitTarget("B", BlockPoint(11.0, 0.0, 1.0), 10.0, 10.0, 12.0),
            NativeOrbitTarget("C", BlockPoint(-11.0, 0.0, 1.0), 10.0, 10.0, 12.0))
        val walls = homes.map { building ->
            val at = building.position
            val transform = floatArrayOf(
                building.width.toFloat(), 0f, 0f, 0f, 0f, building.height.toFloat(), 0f, 0f,
                0f, 0f, building.depth.toFloat(), 0f, at.x.toFloat(),
                (at.y + building.height * .5).toFloat(), at.z.toFloat(), 1f)
            NativePacketBuilder("building:" + building.id).also {
                it.add(CuboidGeometry.create(), NativeRenderMaterial(), FloatBuffer.wrap(transform))
            }.build()
        }
        val objects = listOf(WorldInterfaceObject("gallery/subject", WorldInterfaceRole.DISPLAY, "A", action = "gallery/details"),
            WorldInterfaceObject("gallery/exit", WorldInterfaceRole.ACTION, "Back", action = "gallery/exit"),
            WorldInterfaceObject("gallery/track", WorldInterfaceRole.ACTION, "1 / 3", action = "gallery/track"))
        val scene = WorldInterfaceScene(WorldInterfaceSite.STATISTICS, "Gallery", objects,
            WorldInterfaceShot.GALLERY, buildingId = "A")
        for (area in listOf(WorldSafeArea(640,320,1f,18,6,18,24,1.35f), WorldSafeArea(1080,2340,2.75f,0,84,0,72))) {
            val orbit = NativeWorldNavigation(camera, homes, area.width.toDouble() / area.height)
            for (angle in 0 until 24 step 3) {
                val anchor = WorldDistrictTour.anchor(scene.site, camera, home, homes, null, scene.shot, PI * angle / 12)
                val prepared = WorldInkPlacement(camera, homes, null, area.width, area.height, NativeWorldPickIndex.EMPTY,
                    WorldInterfaceOcclusion(), walls).cameraFrame(scene, anchor, area)
                assertTrue(prepared.objects.isEmpty())
                orbit.interfaceFraming(prepared.framing)
                orbit.direct(ImmersiveCameraCue(ImmersiveShot.PANORAMA, home.id), true)
                val projection = orbit.projection(area.width, area.height)
                val roofs = homes.mapNotNull { WorldRoof.project(projection, it) }
                val layout = WorldScreenLayout.arrange(scene, area, WorldHorizon(true, roofs))
                val tag = layout.targets.single { it.id == "gallery/subject" }
                assertTrue(tag.left >= area.left && tag.top >= area.top &&
                    tag.right <= area.width - area.right && tag.bottom <= area.height - area.bottom)
                assertFalse(roofs.any { tag.left < it.right && tag.right > it.left && tag.top < it.bottom && tag.bottom > it.top })
            }
        }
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
    @Test fun calendarAndExhibitsRevisitOnlyExactWorldContentAndViewport(){
        val compiler=WorldInterfaceCompiler{NativePixelTexture(24,12,ByteBuffer.wrap(ByteArray(24*12*4){-1}),mipmaps=false,minFilter=1003)}
        val anchor=WorldInterfaceAnchor.place(WorldInterfaceSite.STATISTICS,camera,house,null)
        fun viewport(width:Int)=WorldInkPlacement(camera,listOf(house),null,width,1440,NativeWorldPickIndex.EMPTY,WorldInterfaceOcclusion())
        val portrait=viewport(720)
        fun page(title:String)=WorldInterfaceScene(WorldInterfaceSite.STATISTICS,title,listOf(
            WorldInterfaceObject("day/2026-11-26",WorldInterfaceRole.CELL,title,action="select")))
        val stats=page("26")
        val first=compiler.prepare(stats,anchor,false,inkPlacement=portrait)
        compiler.prepare(page("Selected 26"),anchor,false,inkPlacement=portrait)
        val revisit=compiler.prepare(stats,anchor,false,inkPlacement=portrait)
        assertSame(first.structures,revisit.structures)
        assertSame(first.layout,revisit.layout)
        assertTrue(revisit.cost.revisited)
        assertFalse(compiler.prepare(page("Different range"),anchor,false,inkPlacement=portrait).cost.revisited)
        repeat(4){i->compiler.prepare(page("Exhibit "+i),anchor,false,inkPlacement=portrait)}
        assertFalse(compiler.prepare(stats,anchor,false,inkPlacement=portrait).cost.revisited)
        assertFalse(compiler.prepare(stats,anchor,false,inkPlacement=viewport(840)).cost.revisited)
    }
    @Test fun anOversizedPacketIsNeverRetainedAcrossVisits(){
        val compiler=WorldInterfaceCompiler{text->
            val width=if(text.contains("huge"))2048 else 16
            val height=if(width==2048)1100 else 16
            NativePixelTexture(width,height,ByteBuffer.allocate(width*height*4),mipmaps=false,minFilter=1003)
        }
        val placement=WorldInkPlacement(camera,listOf(house),null,720,1440,NativeWorldPickIndex.EMPTY,WorldInterfaceOcclusion())
        val anchor=WorldInterfaceAnchor.place(WorldInterfaceSite.STATISTICS,camera,house,null)
        fun page(title:String)=WorldInterfaceScene(WorldInterfaceSite.STATISTICS,title,listOf(
            WorldInterfaceObject("display",WorldInterfaceRole.DISPLAY,title)))
        val big=page("huge")
        compiler.prepare(big,anchor,false,inkPlacement=placement)
        val little=compiler.prepare(page("small"),anchor,false,inkPlacement=placement)
        assertFalse(compiler.prepare(big,anchor,false,inkPlacement=placement).cost.revisited)
        val restored=compiler.prepare(page("small"),anchor,false,inkPlacement=placement)
        assertSame(little.structures,restored.structures)
        assertTrue(restored.cost.revisited)
        assertFalse(compiler.prepare(page("small"),anchor,true,inkPlacement=placement).cost.revisited)
    }
    private fun groundField(height:(Double,Double)->Float):NativePrecipitationGround {
        val size=128
        val data=ByteBuffer.allocate(size*size*4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for(z in 0 until size)for(x in 0 until size)data.putFloat(height(x*2.0-128,z*2.0-128))
        data.flip()
        return NativePrecipitationGround(NativeGroundTexture(size,size,data),-128.0,-128.0,256.0,256.0,0.0,100.0)
    }
    @Test fun northernRidgeRedirectsOnlyTheObstructedOverview(){
        val scene=WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Village",emptyList(),WorldInterfaceShot.OVERVIEW)
        val homes=listOf(house)
        val anchor=WorldDistrictTour.anchor(scene.site,camera,house,homes,null,scene.shot,0.0)
        val clear=groundField{_,_->0f}
        assertSame(anchor,WorldDistrictTour.visibleOverview(scene,anchor,camera,homes,.5,clear))
        val ridge=groundField{x,z->if(x in 25.0..45.0 && abs(z-house.position.z)<18.0)80f else 0f}
        val chosen=WorldDistrictTour.visibleOverview(scene,anchor,camera,homes,.5,ridge)
        assertNotEquals(anchor.bearing,chosen.bearing,.01)
        val orbit=NativeWorldNavigation(camera,homes,.5)
        orbit.interfaceFraming(WorldInterfaceArchitecture.layout(scene,chosen).framing)
        orbit.direct(ImmersiveCameraCue(ImmersiveShot.PANORAMA),true)
        val eye=orbit.frame.eye
        val vector=NativeWorldNavigation.sub(house.position.copy(y=house.position.y+house.height*.76),eye)
        val length=sqrt(NativeWorldNavigation.dot(vector,vector))
        assertFalse(WorldInterfaceOcclusion(ridge).blocked(NativePickRay(eye,NativeWorldNavigation.unit(vector)),length))
    }
    @Test fun hillyStudyRaisesWindowFurnitureAndCameraTogetherAboveTheFootprint(){
        val compiler=NativeInteriorCompiler()
        val chair=NativeInteriorItem("reading-chair",1.0,0.0,1.0)
        val classic=compiler.prepare(camera,listOf(house),listOf(chair))
        val floorY=classic.pose.eye.y-NativeInteriorBlocks.EYE_HEIGHT+12
        val repaired=compiler.onLandscape(groundField{_,_->floorY.toFloat()},null).prepare(camera,listOf(house),listOf(chair))
        assertEquals(floorY+.18,repaired.pose.eye.y-NativeInteriorBlocks.EYE_HEIGHT,.001)
        assertEquals(classic.pose.eye.x,repaired.pose.eye.x,.0001)
        assertEquals(classic.lamp.y-classic.pose.eye.y,repaired.lamp.y-repaired.pose.eye.y,.0001)
        assertEquals(classic.items,repaired.items)
        assertEquals(classic.blocks,repaired.blocks)
    }
    @Test fun theTerrainOwnersTreesParticipateInEveryCloseShot(){
        fun block(owner:String,at:BlockPoint,w:Double,h:Double,d:Double):NativePacketSource {
            val matrix=floatArrayOf(w.toFloat(),0f,0f,0f,0f,h.toFloat(),0f,0f,0f,0f,d.toFloat(),0f,at.x.toFloat(),at.y.toFloat(),at.z.toFloat(),1f)
            return NativePacketBuilder(owner).also{it.add(CuboidGeometry.create(),NativeRenderMaterial(),FloatBuffer.wrap(matrix))}.build()
        }
        val home=block("building:"+house.id,house.position.copy(y=5.0),9.0,8.0,10.0)
        val town=listOf(house)
        val pick=NativeWorldPickCompiler().prepare(listOf(home))
        fun select(landscape:List<NativePacketSource>)=WorldDistrictTour.facadeBearing(camera,house,town,pick,emptyList(),.5,sources=listOf(home)+landscape)
        fun pose(bearing:Double,shot:WorldInterfaceShot):WorldScreenProjection {
            val address=WorldDistrictTour.anchor(WorldInterfaceSite.CLOCK,camera,house,town,null,shot,bearing)
            val orbit=NativeWorldNavigation(camera,town,.5)
            orbit.interfaceFraming(WorldInterfaceArchitecture.layout(scene(shot),address).framing)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
            return orbit.projection(256,512)
        }
        val original=select(emptyList())
        val near=pose(original,WorldInterfaceShot.FOCUS).frame
        fun between(a:Double,b:Double)=a+(b-a)*.46
        val tree=block("world",BlockPoint(between(near.eye.x,house.position.x),between(near.eye.y,5.0),between(near.eye.z,house.position.z)),10.0,18.0,10.0)
        val repaired=select(listOf(tree))
        assertTrue(abs(repaired-original)>.10)
        for(shot in listOf(WorldInterfaceShot.QUICK,WorldInterfaceShot.ARMED,WorldInterfaceShot.FOCUS)){
            val projection=pose(repaired,shot)
            val face=WorldMeshDepth(projection,80).apply{add(home)}
            val forest=WorldMeshDepth(projection,80).apply{add(tree)}
            var visible=0;var sampled=0
            for(y in 0 until 80)for(x in 0 until 40){
                val px=(x+.5)*256/40;val py=(y+.5)*512/80;val distance=face.at(px,py)
                if(distance.isFinite()){sampled++;if(forest.at(px,py)>=distance-.04)visible++}
            }
            assertTrue(sampled>50 && visible.toDouble()/sampled>.97)
        }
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
