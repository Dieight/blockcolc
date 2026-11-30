package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class WorldInterfaceTest {
    private val house=NativeOrbitTarget("workshop",BlockPoint(11.0,1.0,15.0),9.0,11.0,10.0)
    private fun scene(site:WorldInterfaceSite,clock:String="45:00")=WorldInterfaceScene(site,"Workshop",buildList{
        add(WorldInterfaceObject("clock/focus",WorldInterfaceRole.DISPLAY,"Focus",clock,"clock/actions"))
        repeat(6){add(WorldInterfaceObject("entry$it",WorldInterfaceRole.ENTRY,"Row $it","task","open$it"))}
        if(site==WorldInterfaceSite.STATISTICS)repeat(35){add(WorldInterfaceObject("cell$it",WorldInterfaceRole.CELL,"$it",level=it%5))}
        repeat(5){add(WorldInterfaceObject("nav$it",WorldInterfaceRole.NAVIGATION,"Way $it",action="go$it"))}
    })
    @Test fun anchoredWaystonesAndActionsProjectInsideBothViewportsAndTheirRaysReturnTheSameObject(){
        for(paper in listOf(true,false))for(size in listOf(720 to 1440,1440 to 720))for(site in WorldInterfaceSite.entries){
            val (w,h)=size
            val camera=WorldInterfaceCompiler.foundation(w.toDouble()/h,paper).camera
            val orbit=NativeWorldNavigation(camera,listOf(house),w.toDouble()/h)
            val scene=scene(site)
            val anchor=WorldInterfaceAnchor.place(site,camera,house,null)
            val layout=WorldInterfaceArchitecture.layout(scene,anchor)
            orbit.interfaceFraming(layout.framing)
            orbit.direct(ImmersiveCameraCue(ImmersiveShot.TIMER,house.id),true)
            val projected=layout.targets(orbit,w,h,0,NativeWorldPickIndex.EMPTY)
            assertEquals("$site $paper $size",scene.objects.filter{it.action!=null}.map{it.id}.toSet(),projected.filter{it.action.isNotEmpty()}.map{it.id}.toSet())
            for(target in projected){
                val hit=layout.pick(orbit.ray(target.x.toDouble(),target.y.toDouble(),w,h))
                assertEquals(target.id,hit?.first?.id)
                assertTrue(target.left<=target.x && target.right>=target.x && target.top<=target.y && target.bottom>=target.y)
            }
            val pre=projected.first{it.id=="nav0"}
            orbit.gesture(true);orbit.drag(38.0,5.0);orbit.gesture(false)
            val moved=layout.targets(orbit,w,h,0,NativeWorldPickIndex.EMPTY).find{it.id==pre.id}
            assertTrue(moved==null||kotlin.math.abs(moved.x-pre.x)>3.0)
        }
    }
    @Test fun aChangedSecondReplacesOnlyReadoutAndEveryInkDrawUsesOpaqueDepthAndCutoutPixels(){
        val c=WorldInterfaceCompiler{NativePixelTexture(12,12,ByteBuffer.wrap(ByteArray(12*12*4){-1}),mipmaps=false,minFilter=1003)}
        val camera=WorldInterfaceCompiler.foundation(.5,true).camera
        val anchor=WorldInterfaceAnchor.place(WorldInterfaceSite.CLOCK,camera,house,null)
        val a=c.prepare(scene(WorldInterfaceSite.CLOCK),anchor,true)
        val b=c.prepare(scene(WorldInterfaceSite.CLOCK,"44:59"),anchor,true)
        assertSame(a.structures,b.structures)
        assertNotSame(a.readout,b.readout)
        for(packet in listOf(a,b))for(material in packet.readout.world!!.materials){
            val m=org.json.JSONObject(material)
            assertTrue(m.getBoolean("depthWrite")&&m.getBoolean("depthTest"))
            assertTrue(m.getDouble("alphaTest")>0)
            assertEquals(0,m.getInt("billboard"))
        }
    }
    @Test fun daylightDistrictsHaveDistinctLocationsAndTheDeskSitsBelowTheReadersEye(){
        val camera=WorldInterfaceCompiler.foundation(.6,false).camera
        val sites=WorldInterfaceSite.entries.map{WorldInterfaceAnchor.place(it,camera,house,null)}
        assertEquals(sites.size,sites.map{it.origin}.distinct().size)
        val room=NativeInteriorPose(BlockPoint(3.0,4.0,5.0),.045)
        val desk=WorldInterfaceAnchor.place(WorldInterfaceSite.STUDY,camera,house,room)
        assertTrue(desk.indoors&&desk.origin.z<room.eye.z&&desk.origin.y<room.eye.y)
    }
}
