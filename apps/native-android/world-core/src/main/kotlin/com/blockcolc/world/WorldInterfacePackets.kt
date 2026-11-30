package com.blockcolc.world

import com.blockcolc.world.generation.*
import java.nio.FloatBuffer
import kotlin.math.*

fun interface WorldLetterRasterizer { fun lettering(text:String):NativePixelTexture }
data class WorldInterfacePackets(val layout:WorldInterfaceLayout,val structures:NativePacketSource,val readout:NativePacketSource)

/** Stable structure and changing clock ink have separate owner tokens. Changing a second never
 * recompiles the architecture, texture labels, buildings, trees, or the world pick index. */
class WorldInterfaceCompiler(private val rasterizer:WorldLetterRasterizer) {
    private val cube=CuboidGeometry.create()
    private val face=AttributeBlockGeometry(floatArrayOf(-.5f,-.5f,0f,.5f,-.5f,0f,.5f,.5f,0f,-.5f,.5f,0f),
        floatArrayOf(0f,0f,1f,0f,0f,1f,0f,0f,1f,0f,0f,1f),floatArrayOf(0f,0f,1f,0f,1f,1f,0f,1f),index=intArrayOf(0,1,2,0,2,3))
    private data class StableKey(val anchor:WorldInterfaceAnchor,val paper:Boolean,val boxes:List<SiteBox>,val words:List<SiteLettering>)
    private var priorKey:StableKey?=null
    private var prior:NativePacketSource?=null
    private var previousReadout:Pair<WorldInterfaceAnchor,List<SiteLettering>>?=null
    private var readout=emptyReadout
    fun prepare(scene:WorldInterfaceScene,anchor:WorldInterfaceAnchor,paper:Boolean):WorldInterfacePackets {
        val layout=WorldInterfaceArchitecture.layout(scene,anchor)
        val key=StableKey(anchor,paper,layout.boxes,layout.lettering.filterNot{it.live})
        val structures=if(key==priorKey)checkNotNull(prior) else {
            val builder=NativePacketBuilder(PacketOwners.INTERFACE)
            for((color,parts) in layout.boxes.groupBy{it.color}){
                val matrices=FloatBuffer.allocate(parts.size*16)
                for(p in parts)matrix(matrices,anchor,p.x,p.y,p.z,p.w,p.h,p.d)
                matrices.flip()
                val tint=LinearRgb.fromSrgb(color)
                val material=NativeRenderMaterial(color=tint,unlit=paper,emission=tint,emissionStrength=.23f,fog=false)
                builder.add(cube,material,matrices,castShadow=!paper,receiveShadow=!paper)
            }
            letters(builder,key.words,anchor)
            builder.build().also{priorKey=key;prior=it}
        }
        val live=layout.lettering.filter{it.live}
        val liveKey=anchor to live
        if(liveKey!=previousReadout) {
            readout=if(live.isEmpty())emptyReadout else NativePacketBuilder(PacketOwners.INTERFACE_READOUT).also{letters(it,live,anchor)}.build()
            previousReadout=liveKey
        }
        return WorldInterfacePackets(layout,structures,readout)
    }
    private fun letters(builder:NativePacketBuilder,words:List<SiteLettering>,anchor:WorldInterfaceAnchor){
        for(word in words){
            val texture=rasterizer.lettering(word.text)
            val h=min(word.h,word.w*texture.height/texture.width)
            val w=h*texture.width/texture.height
            val m=FloatBuffer.allocate(16)
            matrix(m,anchor,word.x,word.y,word.z,w,h,1.0,-.20)
            m.flip()
            val ink=NativeRenderMaterial(texture=texture,unlit=true,alphaCutoff=.47f,flipY=true,fog=false,toneMapped=false)
            builder.add(face,ink,m,castShadow=false,receiveShadow=false)
        }
    }
    private fun matrix(buffer:FloatBuffer,anchor:WorldInterfaceAnchor,x:Double,y:Double,z:Double,w:Double,h:Double,d:Double,tilt:Double=0.0){
        val transform=anchor.transform*BlockTransform.translation(x,y,z)*BlockTransform.rotationX(tilt)
        for(i in 0..15)buffer.put((transform[i]*when(i/4){0->w;1->h;2->d;else->1.0}).toFloat())
    }
    companion object {
        val emptyStructure by lazy{NativePacketBuilder(PacketOwners.INTERFACE).build()}
        val emptyReadout by lazy{NativePacketBuilder(PacketOwners.INTERFACE_READOUT).build()}
        /** A functioning foundation while terrain and imports are still being prepared. */
        fun foundation(aspect:Double,paper:Boolean):NativeGeneratedScene{
            val builder=NativePacketBuilder("world")
            val cube=CuboidGeometry.create()
            fun course(w:Double,y:Double,d:Double,color:Int){
                val matrix=FloatBuffer.wrap(floatArrayOf(w.toFloat(),0f,0f,0f,0f,.64f,0f,0f,0f,0f,d.toFloat(),0f,0f,y.toFloat(),3f,1f))
                builder.add(cube,NativeRenderMaterial(color=LinearRgb.fromSrgb(color),unlit=true),matrix,castShadow=false,receiveShadow=false)
            }
            course(19.0,-.39,23.0,0x798963);course(20.0,-1.03,24.0,0x74634c);course(21.0,-1.67,25.0,0x475552)
            val camera=NativeSceneCamera(BlockPoint(0.0,1.0,2.0),BlockPoint(16.0,12.0,18.0),30.0,40.0,
                SourceCamera(18.0,listOf(listOf(-12.0,-3.0,-12.0),listOf(12.0,10.0,18.0)),360.0,.82,.91,1.5,360.0),aspect,paper=paper)
            val daylight=SourceLight("DirectionalLight",listOf(1f,.93f,.81f),2.0f,listOf(.36f,.8f,.48f),listOf(20f,40f,19f),false,listOf(0f,0f,0f),0f,0f)
            val lighting=SourceLighting(1f,listOf(.39f,.54f,.55f),listOf(daylight),false,emptyList())
            return NativeGeneratedScene(listOf(builder.build(),emptyStructure,emptyReadout),lighting,SourcePost.NONE,camera,0,0)
        }
    }
}
