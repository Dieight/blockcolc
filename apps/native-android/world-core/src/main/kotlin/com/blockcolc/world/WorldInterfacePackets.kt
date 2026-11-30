package com.blockcolc.world

import com.blockcolc.world.generation.*
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.*

fun interface WorldLetterRasterizer { fun lettering(text:String):NativePixelTexture }
data class WorldInterfacePackets(val layout:WorldInterfaceLayout,val structures:NativePacketSource,val readout:NativePacketSource,
                                 val occlusion:WorldInterfaceOcclusion=WorldInterfaceOcclusion())

/** Every glyph keeps a world-space centre. The GPU faces its thin edge toward the camera,
 * so orbiting and countdown updates do not re-upload any building or the static labels. */
class WorldInterfaceCompiler(private val rasterizer:WorldLetterRasterizer) {
    // The smaller rear offset gives individual cutout glyphs a dark physical edge.
    // Both surfaces share the same texture and draw call.
    private val face=AttributeBlockGeometry(
        floatArrayOf(-.5f,-.5f,0f,.5f,-.5f,0f,.5f,.5f,0f,-.5f,.5f,0f,
            -.494f,-.518f,-.075f,.506f,-.518f,-.075f,.506f,.482f,-.075f,-.494f,.482f,-.075f),
        FloatArray(24){if(it%3==2)1f else 0f},FloatArray(16){floatArrayOf(0f,0f,1f,0f,1f,1f,0f,1f)[it%8]},
        color=FloatArray(24){if(it<12)1f else .22f},index=intArrayOf(0,1,2,0,2,3,4,5,6,4,6,7))
    private var staticKey:List<SiteLettering>?=null
    private var dynamicKey:List<SiteLettering>?=null
    private var structure=emptyStructure
    private var readout=emptyReadout
    fun prepare(scene:WorldInterfaceScene,placement:WorldInterfaceAnchor,paper:Boolean,ground:NativePrecipitationGround?=null,inkPlacement:WorldInkPlacement?=null):WorldInterfacePackets {
        val raw=WorldInterfaceArchitecture.layout(scene,placement)
        val layout=inkPlacement?.place(raw)?:raw
        val (dynamic,stable)=layout.lettering.partition{it.live}
        if(stable!=staticKey){structure=compile(PacketOwners.INTERFACE,stable);staticKey=stable}
        if(dynamic!=dynamicKey){readout=compile(PacketOwners.INTERFACE_READOUT,dynamic);dynamicKey=dynamic}
        return WorldInterfacePackets(layout,structure,readout,WorldInterfaceOcclusion(ground))
    }
    private fun compile(owner:String,words:List<SiteLettering>):NativePacketSource {
        val builder=NativePacketBuilder(owner)
        for((style,items) in words.groupBy{Triple(it.text,it.tint,it.graphic)}){
            if(style.first.isBlank() && style.third==null)continue
            val texture=style.third?.texture()?:rasterizer.lettering(style.first)
            val matrices=FloatBuffer.allocate(16*items.size)
            for(word in items){
                val h=min(word.height,word.width*texture.height/texture.width)
                val w=h*texture.width/texture.height
                matrices.put(floatArrayOf(w.toFloat(),0f,0f,0f,0f,h.toFloat(),0f,0f,0f,0f,1f,0f,
                    word.center.x.toFloat(),word.center.y.toFloat(),word.center.z.toFloat(),1f))
            }
            matrices.flip()
            val ink=NativeRenderMaterial(color=LinearRgb.fromSrgb(style.second),texture=texture,unlit=true,
                alphaCutoff=.47f,vertexColors=true,flipY=true,fog=false,toneMapped=false,billboardMode=3)
            builder.add(face,ink,matrices,castShadow=false,receiveShadow=false)
        }
        return builder.build()
    }
    companion object {
        val emptyStructure by lazy{NativePacketBuilder(PacketOwners.INTERFACE).build()}
        val emptyContour by lazy{NativePacketBuilder(PacketOwners.INTERFACE_CONTOUR).build()}
        val emptyReadout by lazy{NativePacketBuilder(PacketOwners.INTERFACE_READOUT).build()}
    }
}
