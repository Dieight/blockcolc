package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import java.nio.ByteBuffer
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class WorldCinematicInkTest {
    private val house = NativeOrbitTarget("workshop", BlockPoint(11.0, 1.0, 15.0), 9.0, 11.0, 10.0)
    private val camera = NativeSceneCamera(BlockPoint(0.0,2.0,0.0), BlockPoint(16.0,12.0,18.0), 40.0, 40.0,
        SourceCamera(34.0,listOf(listOf(-25.0,-3.0,-25.0),listOf(25.0,15.0,25.0)),360.0,.82,.91,1.5,360.0),.5)
    private fun prepare(scene:WorldInterfaceScene,width:Int=720,height:Int=1440):WorldInterfacePackets {
        val compiler = WorldInterfaceCompiler { NativePixelTexture(12,8, ByteBuffer.allocate(12*8*4),mipmaps=false,minFilter=1006) }
        return compiler.prepare(scene, WorldInterfaceAnchor.place(scene.site,camera,house,null),false,
            inkPlacement=WorldInkPlacement(camera,listOf(house),null,width,height, NativeWorldPickIndex.EMPTY, WorldInterfaceOcclusion()))
    }

    @Test fun timerUsesIdenticalFixedFacesForGpuAndTouchWhileCameraMoves() {
        val scene = WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Focus",listOf(
            WorldInterfaceObject("clock/focus",WorldInterfaceRole.DISPLAY,"Working","25:00","open/end")),WorldInterfaceShot.FOCUS)
        val packets = prepare(scene)
        val layout = packets.layout
        val target = layout.objects.single()
        val plane = requireNotNull(target.plane)
        val value = layout.lettering.single { it.type == WorldInkType.TIMER }
        assertEquals(target.center, value.center)
        assertEquals(plane, value.plane)
        val projected = requireNotNull(layout.arrival)
        val eyeAxes = WorldInkPlane(projected.frame)
        assertTrue(abs(NativeWorldNavigation.dot(plane.right,eyeAxes.normal)) > .07)
        val world = requireNotNull(packets.readout.world)
        val actual = world.section(world.packets.single().instances).asFloatBuffer()
        val normal = BlockPoint(actual[8].toDouble(),actual[9].toDouble(),actual[10].toDouble())
        assertEquals(1.0,NativeWorldNavigation.dot(normal,plane.normal),.00001)
        val right = NativeWorldNavigation.unit(BlockPoint(actual[0].toDouble(),actual[1].toDouble(),actual[2].toDouble()))
        assertEquals(1.0,NativeWorldNavigation.dot(right,plane.right),.00001)
        val corner = plane.corner(target.center,target.width*.43,target.height*.32)
        val nav = NativeWorldNavigation(camera,listOf(house),.5)
        nav.interfaceFraming(layout.framing)
        nav.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
        nav.gesture(true)
        nav.drag(9.0,2.0)
        nav.gesture(false)
        val p = nav.projection(720,1440)
        val (x,y) = requireNotNull(p.screen(corner))
        assertEquals(target.obj.id,layout.pick(p.ray(x,y),WorldInkPlane(nav.frame))?.first?.id)
        val reverse = NativePickRay(BlockPoint(target.center.x-plane.normal.x,target.center.y-plane.normal.y,
            target.center.z-plane.normal.z),plane.normal)
        assertNull(layout.pick(reverse,WorldInkPlane(nav.frame)))
    }

    @Test fun theSettlementEntryDoesNotCoverStartOnASavedPlan() {
        val scene = WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Planned focus",listOf(
            WorldInterfaceObject("clock/prepared",WorldInterfaceRole.DISPLAY,"Chapter one","02:00","clock"),
            WorldInterfaceObject("timer/start",WorldInterfaceRole.ACTION,"Enter focus",action="timer/start"),
            WorldInterfaceObject("overview/open",WorldInterfaceRole.ACTION,"Settlement",action="overview/open"),
            WorldInterfaceObject("cancel/prepared",WorldInterfaceRole.ACTION,"Cancel plan",action="cancel/prepared")
        ),WorldInterfaceShot.ARMED)
        for ((width,height) in listOf(1080 to 2340,2340 to 1080)) {
            for (plan in listOf(scene,scene.copy(objects=scene.objects.dropLast(1)))) {
                val layout = prepare(plan,width,height).layout
                val nav = NativeWorldNavigation(camera,listOf(house),width.toDouble()/height)
                nav.interfaceFraming(layout.framing)
                nav.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
                val targets=layout.targets(nav,width,height,0,NativeWorldPickIndex.EMPTY).associateBy{it.id}
                val start=targets.getValue("timer/start")
                val overview=targets.getValue("overview/open")
                assertTrue(start.right < overview.left)
                assertEquals(plan.objects.map{it.id}.toSet(),targets.keys)
            }
        }
    }

    @Test fun airHasNoRectangularEdgeAndChartsReflectSavedDaysWithoutExtraHitTargets() {
        for (bright in listOf(false,true)) {
            val air = WorldAirField.texture(bright)
            val pixels = air.pixels()
            fun alpha(x:Int,y:Int) = pixels[(y*air.width+x)*4+3].toInt() and 255
            assertTrue(alpha(air.width/2,air.height/2) in 8..46)
            for(x in 0 until air.width){assertEquals(0,alpha(x,0));assertEquals(0,alpha(x,air.height-1))}
            for(y in 0 until air.height){assertEquals(0,alpha(0,y));assertEquals(0,alpha(air.width-1,y))}
        }
        val values=listOf(0,3,1,4,2,1,4)
        val scene = WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Settlement",listOf(
            WorldInterfaceObject("overview/summary",WorldInterfaceRole.DISPLAY,"This week","2 h","nav/statistics",samples=values),
            WorldInterfaceObject("overview/directory",WorldInterfaceRole.ENTRY,"Explore",action="overview/directory")),WorldInterfaceShot.OVERVIEW)
        val layout = prepare(scene).layout
        assertEquals(scene.objects,layout.objects.map{it.obj})
        assertEquals(2,layout.lettering.count{it.graphic===WorldAirField})
        val chart = layout.lettering.single{it.graphic is WorldWeekInk}
        val graphic=chart.graphic as WorldWeekInk
        assertEquals(values,graphic.levels)
        val image=graphic.texture(true)
        val rgba=image.pixels()
        val heights=values.indices.map{i->(0 until image.height).count{y->
            rgba[(y*image.width+i*17+8)*4+3].toInt() and 255 > 112
        }}
        for(i in values.indices)for(j in values.indices)
            if(values[i]<values[j])assertTrue(heights[i]<heights[j])
        assertEquals(layout.objects.first().plane,chart.plane)
        assertNotEquals(graphic.texture(true).sha256,WorldWeekInk(values.reversed()).texture(true).sha256)
        val (x,y) = requireNotNull(layout.arrival?.screen(chart.center))
        assertTrue(x in 0.0..720.0 && y in 0.0..1440.0)
    }

    @Test fun summaryCaptionNumberAndWeekStayInSkyAndShareTheStatisticsAffordance() {
        val scene=WorldInterfaceScene(WorldInterfaceSite.CLOCK,"Town",listOf(
            WorldInterfaceObject("overview/summary",WorldInterfaceRole.DISPLAY,"This week","22 h","nav/statistics",samples=listOf(0,1,3,4,1,1,2)),
            WorldInterfaceObject("overview/directory",WorldInterfaceRole.ENTRY,"Explore town",action="overview/directory")),WorldInterfaceShot.OVERVIEW)
        for((width,height) in listOf(720 to 1440,1440 to 720)) {
            val layout=prepare(scene,width,height).layout
            val p=requireNotNull(layout.arrival)
            val number=layout.lettering.single{it.type==WorldInkType.SKY_METRIC}
            val heading=layout.lettering.single{it.type==WorldInkType.SKY_CAPTION}
            val week=layout.lettering.single{it.graphic is WorldWeekInk}
            assertEquals("22 h",number.text);assertEquals("This week",heading.text)
            assertTrue(number.height>heading.height*2)
            for(word in listOf(number,heading,week)) {
                val (px,py)=requireNotNull(p.screen(word.center))
                assertTrue(px>width*.04 && px<width*.50 && py>height*.015 && py<height*.18)
                assertEquals("nav/statistics",layout.pick(p.ray(px,py),WorldInkPlane(p.frame))?.first?.action)
            }
            val route=layout.objects.single{it.obj.id=="overview/directory"}
            val (px,py)=requireNotNull(p.screen(route.center))
            val top=requireNotNull(p.screen(requireNotNull(route.plane).corner(route.center,0.0,route.height*.5))).second
            val right=requireNotNull(p.screen(requireNotNull(route.plane).corner(route.center,route.width*.5,0.0))).first
            assertTrue(px>width*.61 && right<width*.92 && top>height*.074 && py<height*.18)
            assertEquals("overview/directory",layout.pick(p.ray(px,py),WorldInkPlane(p.frame))?.first?.action)
        }
    }

    @Test fun noteUsesRealTimeOfDayAndReturnsToPaleInkAtNight(){
        fun at(minute:Int)=NativeAtmosphereInputs("Asia/Shanghai",timeMinutes=minute,
            weather=NativeWeatherOverride(NativeWeatherKind.CLEAR)).sample(1795708800000L)
        assertTrue(WorldInkPlacement.lightSky(at(720)))
        assertTrue("The observed 17:00 warm sky needs dark note ink",WorldInkPlacement.lightSky(at(1020)))
        assertFalse(WorldInkPlacement.lightSky(at(60)))
    }
}
