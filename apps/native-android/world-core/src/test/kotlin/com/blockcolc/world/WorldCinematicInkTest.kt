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
    private fun prepare(scene:WorldInterfaceScene):WorldInterfacePackets {
        val compiler = WorldInterfaceCompiler { NativePixelTexture(12,8, ByteBuffer.allocate(12*8*4),mipmaps=false,minFilter=1006) }
        return compiler.prepare(scene, WorldInterfaceAnchor.place(scene.site,camera,house,null),false,
            inkPlacement=WorldInkPlacement(camera,listOf(house),null,720,1440, NativeWorldPickIndex.EMPTY, WorldInterfaceOcclusion()))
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

    @Test fun airHasNoRectangularEdgeAndChartsReflectSavedDaysWithoutExtraHitTargets() {
        for (bright in listOf(false,true)) {
            val air = WorldAirField.texture(bright)
            val pixels = air.pixels()
            fun alpha(x:Int,y:Int) = pixels[(y*air.width+x)*4+3].toInt() and 255
            assertTrue(alpha(air.width/2,air.height/2) in 18..110)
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
        assertEquals(layout.objects.first().plane,chart.plane)
        assertNotEquals(graphic.texture(true).sha256,WorldWeekInk(values.reversed()).texture(true).sha256)
        val (x,y) = requireNotNull(layout.arrival?.screen(chart.center))
        assertTrue(x in 0.0..720.0 && y in 0.0..1440.0)
    }
}
