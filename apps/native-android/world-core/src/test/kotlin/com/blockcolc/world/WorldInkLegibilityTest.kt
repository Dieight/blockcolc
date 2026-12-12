package com.blockcolc.world

import com.blockcolc.world.generation.AttributeBlockGeometry
import com.blockcolc.world.generation.BlockPoint
import java.nio.FloatBuffer
import kotlin.math.min
import org.junit.Assert.*
import org.junit.Test

class WorldInkLegibilityTest {
    private val house = NativeOrbitTarget("workshop", BlockPoint(11.0, 1.0, 15.0), 9.0, 11.0, 10.0)
    private val camera = NativeSceneCamera(BlockPoint(0.0,2.0,0.0), BlockPoint(16.0,12.0,18.0), 40.0, 40.0,
        SourceCamera(34.0,listOf(listOf(-25.0,-3.0,-25.0),listOf(25.0,15.0,25.0)),360.0,.82,.91,1.5,360.0),.5)
    private val viewports = listOf(360 to 800, 412 to 915, 915 to 412, 800 to 360, 768 to 1024, 1440 to 900)
    private val subject = WorldInterfaceObject("gallery/subject", WorldInterfaceRole.DISPLAY,
        "窗边的建筑手记", "已施工 59%", "gallery/details")
    private val track = WorldInterfaceObject("gallery/track", WorldInterfaceRole.ENTRY,
        "1 / 3", action="gallery/track", rangeStart=true)
    private val gallery = WorldInterfaceScene(WorldInterfaceSite.STATISTICS, "Gallery", listOf(subject,track),
        WorldInterfaceShot.GALLERY, buildingId=house.id)
    private fun place(scene: WorldInterfaceScene, width: Int, height: Int, vararg sources: NativePacketSource) =
        WorldInkPlacement(camera,listOf(house),null,width,height,NativeWorldPickIndex.EMPTY,
            WorldInterfaceOcclusion(),sources.toList()).place(WorldInterfaceArchitecture.layout(scene,
            WorldInterfaceAnchor.place(scene.site,camera,house,null)))

    private fun screenPlane(view: WorldScreenProjection, name: String, top: Double, bottom: Double,
                            color: Int, distance: Double): NativePacketSource {
        val corners = listOf(.0 to top,1.0 to top,1.0 to bottom,.0 to bottom).map { (x,y) ->
            view.at(x * view.width, y * view.height, view.frame.distance * distance)
        }
        val geometry = AttributeBlockGeometry(FloatArray(12) { i -> corners[i/3][i%3].toFloat() },
            FloatArray(12) { i -> if (i%3 == 1) 1f else 0f },index=intArrayOf(0,1,2,0,2,3))
        return NativePacketBuilder(name).also {
            it.add(geometry, NativeRenderMaterial(color=LinearRgb.fromSrgb(color)),
                FloatBuffer.wrap(FloatArray(16) { i -> if (i%5 == 0) 1f else 0f }))
        }.build()
    }

    @Test fun galleryCounterUsesTheGrassUnderItsDigitsRatherThanWaterAtTheEdgeOfItsTouchArea() {
        val view = checkNotNull(place(gallery,1080,2340).arrival)
        val grass = screenPlane(view,"world",.0,1.0,0x495025,1.0)
        val lake = screenPlane(view,"world",.143,.156,0xF2F2F2,.91)
        val sky = screenPlane(view,"world",.0,1.0,0xF2F2F2,.91)
        fun dark(vararg mesh: NativePacketSource) = place(gallery,1080,2340,*mesh).lettering.single {
            it.sourceId == track.id && it.detail == WorldInkDetail.MAIN
        }.brightBackground
        assertFalse("one bright bank cannot turn the entire counter dark",dark(grass,lake))
        assertTrue("snow needs the inverse face",dark(sky))
    }

    @Test fun galleryCaptionLeavesANearbyRoofAndDoesNotResizeItsTitleWhenOpeningDetails() {
        for ((w,h) in viewports) {
            val original = place(gallery,w,h)
            val view = checkNotNull(original.arrival)
            val roof = screenPlane(view,"building:neighbor",.61,1.0,0x762210,.7)
            val clear = place(gallery,w,h,roof)
            val title = clear.lettering.single { it.sourceId == subject.id && it.detail == WorldInkDetail.MAIN }
            val named = clear.objects.single { it.obj.id == subject.id }
            val (_, y) = checkNotNull(view.screen(title.center))
            assertTrue("$w × $h: title is still on the roof at ${y/h}",y < h*.60)
            assertEquals(original.framing,clear.framing)
            assertEquals(subject.text,title.text)
            val expanded = gallery.copy(objects=listOf(subject.copy(value="累计 20 h · 20 轮 · 2026-12-10"),track))
            val detail = place(expanded,w,h,roof)
            assertEquals(title,detail.lettering.single { it.sourceId == subject.id && it.detail == WorldInkDetail.MAIN })
            val value = detail.lettering.single { it.detail == WorldInkDetail.CAPTION_BELOW }
            assertTrue(title.height > value.height)
            assertEquals(title.plane,value.plane)
            for (word in listOf(title,value)) {
                val (x,y) = checkNotNull(view.screen(word.center))
                assertEquals(subject.id,detail.pick(view.ray(x,y),WorldInkPlane(view.frame))?.first?.id)
                assertEquals(named.plane,word.plane)
            }
        }
    }

    @Test fun galleryTrackOnlyPointsToExistingNeighborsWithoutAddingTargets() {
        for (n in 1..3) {
            val label = track.copy(text="$n / 3", rangeStart=n==1, rangeEnd=n==3)
            val scene = gallery.copy(objects=listOf(subject,label))
            val layout = place(scene,1080,2340)
            assertEquals(scene.objects,layout.objects.map { it.obj })
            val view = checkNotNull(layout.arrival)
            val words = layout.lettering.filter { it.sourceId == label.id }
            val center = checkNotNull(view.screen(layout.objects.last().center)).first
            val arrows = words.filter { it.graphic != null }.map { checkNotNull(view.screen(it.center)).first }
            assertEquals(n>1,arrows.any { it < center })
            assertEquals(n<3,arrows.any { it > center })
            for (word in words) {
                val (x,y) = checkNotNull(view.screen(word.center))
                assertEquals(label.id,layout.pick(view.ray(x,y),WorldInkPlane(view.frame))?.first?.id)
            }
        }
    }

    @Test fun overviewCaptionStaysLargeEnoughAndInsideTheStatisticsFace() {
        val scene = WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Settlement",listOf(
            WorldInterfaceObject("overview/summary",WorldInterfaceRole.DISPLAY,"近七日专注","22 h","nav/statistics",
                samples=listOf(0,1,2,3,4,0,0)),
            WorldInterfaceObject("overview/directory",WorldInterfaceRole.ENTRY,"Explore",action="overview/directory")
        ),WorldInterfaceShot.OVERVIEW)
        for ((w,h) in viewports) {
            val layout = place(scene,w,h)
            val view = checkNotNull(layout.arrival)
            val caption = layout.lettering.single { it.type == WorldInkType.SKY_CAPTION }
            val face = checkNotNull(caption.plane)
            val top = checkNotNull(view.screen(face.corner(caption.center,0.0,caption.height*.5)))
            val bottom = checkNotNull(view.screen(face.corner(caption.center,0.0,-caption.height*.5)))
            val relative = (bottom.second-top.second)/min(w,h)
            assertTrue("$w × $h: sky heading only $relative of the short edge",relative>.050)
            for ((x,y) in listOf(top,bottom)) {
                assertEquals("nav/statistics",layout.pick(view.ray(x,y),WorldInkPlane(view.frame))?.first?.action)
            }
        }
    }

    @Test fun heroAndRulerOrStartHaveSeparateReachableFacesOnBothPhoneOrientations() {
        for (armed in listOf(false,true)) for ((w,h) in viewports) {
            val next = if (armed) "timer/start" else "clock/scale"
            val scene = WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Timer",listOf(
                WorldInterfaceObject("clock/idle",WorldInterfaceRole.DISPLAY,"整理书架","45:00","time/arm"),
                WorldInterfaceObject(next,WorldInterfaceRole.ENTRY,"进入专注",action=next)
            ),if (armed) WorldInterfaceShot.ARMED else WorldInterfaceShot.QUICK)
            val layout = place(scene,w,h)
            val view = checkNotNull(layout.arrival)
            val mark = layout.objects.last()
            val word = layout.lettering.single { it.sourceId == next }
            val top = checkNotNull(view.screen(mark.plane!!.corner(mark.center,0.0,mark.height*.5)))
            val bottom = checkNotNull(view.screen(mark.plane!!.corner(mark.center,0.0,-mark.height*.5)))
            val span = bottom.second-top.second
            assertTrue("$w × $h $next: projected touch span $span",span>=48.0)
            assertTrue(bottom.second<h)
            for (at in listOf(-.45,0.0,.45)) {
                val (x,y) = checkNotNull(view.screen(word.plane!!.corner(word.center,at*word.width,0.0)))
                assertEquals(next,layout.pick(view.ray(x,y),WorldInkPlane(view.frame))?.first?.id)
            }
            val clock = layout.objects.first()
            val edge = checkNotNull(view.screen(clock.plane!!.corner(clock.center,0.0,-clock.height*.5)))
            assertTrue("targets overlap",edge.second<top.second)
        }
    }
}
