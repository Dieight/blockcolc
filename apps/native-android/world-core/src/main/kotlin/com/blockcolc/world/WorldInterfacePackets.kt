package com.blockcolc.world

import com.blockcolc.world.generation.*
import java.nio.FloatBuffer
import kotlin.math.*

fun interface WorldLetterRasterizer {
    fun lettering(text:String):NativePixelTexture
    fun lettering(text:String,brightBackground:Boolean):NativePixelTexture=lettering(text)
    fun lettering(text:String,brightBackground:Boolean,type:WorldInkType):NativePixelTexture=lettering(text,brightBackground)
}
data class WorldInterfaceCost(val placeNs:Long=0,val shapeNs:Long=0,val surveyNs:Long=0,val queueNs:Long=0,val reused:Boolean=false,val revisited:Boolean=false)
data class WorldInterfacePackets(val layout:WorldInterfaceLayout,val structures:NativePacketSource,val readout:NativePacketSource,
                                 val occlusion:WorldInterfaceOcclusion=WorldInterfaceOcclusion(),val contourSource:NativePacketSource?=null,val cost:WorldInterfaceCost=WorldInterfaceCost(),
                                 val lightSky:Boolean = true)

/** The GPU and touch rays use the same physical face. The stable inscriptions and live
 * readout keep separate owners so a countdown does not rebuild the town or its lettering. */
class WorldInterfaceCompiler(private val rasterizer:WorldLetterRasterizer) {
    private val face=AttributeBlockGeometry(
        floatArrayOf(-.5f,-.5f,0f,.5f,-.5f,0f,.5f,.5f,0f,-.5f,.5f,0f),
        FloatArray(12){if(it%3==2)1f else 0f},floatArrayOf(0f,0f,1f,0f,1f,1f,0f,1f),index=intArrayOf(0,1,2,0,2,3))
    private var staticKey:List<SiteLettering>?=null
    private var dynamicKey:List<SiteLettering>?=null
    private var previousInk:WorldInkPlacement?=null
    private var original:WorldInterfaceLayout?=null
    private var placed:WorldInterfaceLayout?=null
    private var structure=emptyStructure
    private var readout=emptyReadout
    private data class Visit(val scene:WorldInterfaceScene,val anchor:WorldInterfaceAnchor,val paper:Boolean,
                             val ground:NativePrecipitationGround?,val packets:WorldInterfacePackets,val bytes:Long)
    // Only statistics and its exhibits can be revisited exactly. Each compiler belongs to
    // one font, and a new world mesh, room or viewport creates a different ink placement.
    private val visits=ArrayDeque<Visit>()
    private fun rememberVisit(packets:WorldInterfacePackets,paper:Boolean,ground:NativePrecipitationGround?){
        val sources=listOf(packets.structures,packets.readout)
        val bytes=sources.sumOf{source->(source.world?.byteSize?:0).toLong()+source.textures.sumOf{image->
            image.width.toLong()*image.height*4+image.manualMipmaps.sumOf{it.width.toLong()*it.height*4}}}+packets.layout.objects.size*512L
        if(bytes>VISIT_BYTES)return
        while(visits.size>=4 || visits.sumOf{it.bytes}+bytes>VISIT_BYTES)visits.removeFirst()
        visits.addLast(Visit(packets.layout.scene,packets.layout.framing.anchor,paper,ground,packets,bytes))
    }
    fun prepare(scene:WorldInterfaceScene,placement:WorldInterfaceAnchor,paper:Boolean,ground:NativePrecipitationGround?=null,inkPlacement:WorldInkPlacement?=null):WorldInterfacePackets {
        val started=System.nanoTime()
        if(previousInk!==inkPlacement)visits.clear()
        val remember=scene.site==WorldInterfaceSite.STATISTICS && inkPlacement!=null
        if(remember){
            val hit=visits.firstOrNull{it.scene==scene && it.anchor==placement && it.paper==paper && it.ground===ground}
            if(hit!=null){
                visits.remove(hit);visits.addLast(hit)
                return hit.packets.copy(cost=WorldInterfaceCost(placeNs=System.nanoTime()-started,reused=true,revisited=true))
            }
        }
        val raw=WorldInterfaceArchitecture.layout(scene,placement)
        val last=original
        val retained=placed
        val sameShape=previousInk===inkPlacement && retained!=null && last!=null && last.framing==raw.framing &&
            last.objects.size==raw.objects.size && last.lettering.size==raw.lettering.size &&
            raw.objects.indices.all{i->val a=last.objects[i];val b=raw.objects[i]
                a.obj.id==b.obj.id && a.obj.role==b.obj.role && a.center==b.center && a.width==b.width && a.height==b.height} &&
            raw.lettering.indices.all{i->val a=last.lettering[i];val b=raw.lettering[i]
                a.sourceId==b.sourceId && a.detail==b.detail && a.center==b.center && a.width==b.width && a.height==b.height}
        val layout=if(sameShape){
            val completed=checkNotNull(retained)
            val updated=raw.lettering.mapIndexed{i,word->
                val geometry=completed.lettering[i]
                word.copy(center=geometry.center,width=geometry.width,height=geometry.height,brightBackground=geometry.brightBackground,plane=geometry.plane)
            }
            WorldInterfaceLayout(raw.scene,completed.framing,updated,raw.objects.mapIndexed{i,item->completed.objects[i].copy(obj=item.obj)},completed.arrival)
        }else inkPlacement?.place(raw)?:raw
        val positioned=System.nanoTime()
        previousInk=inkPlacement;original=raw;placed=layout
        val (dynamic,stable)=layout.lettering.partition{it.live}
        if(stable!=staticKey){structure=compile(PacketOwners.INTERFACE,stable);staticKey=stable}
        if(dynamic!=dynamicKey){readout=compile(PacketOwners.INTERFACE_READOUT,dynamic);dynamicKey=dynamic}
        return WorldInterfacePackets(layout,structure,readout,WorldInterfaceOcclusion(ground),cost=WorldInterfaceCost(positioned-started,System.nanoTime()-positioned,reused=sameShape)).also{
            if(remember)rememberVisit(it,paper,ground)
        }
    }
    private fun compile(owner:String,words:List<SiteLettering>):NativePacketSource {
        val builder=NativePacketBuilder(owner)
        data class Style(val text:String,val tint:Int,val graphic:WorldInkGraphic?,val bright:Boolean,val type:WorldInkType)
        for((style,items) in words.groupBy{Style(it.text,it.tint,it.graphic,it.brightBackground,it.type)}){
            if(style.text.isBlank() && style.graphic==null)continue
            val texture=style.graphic?.texture(style.bright)?:rasterizer.lettering(style.text,style.bright,style.type)
            val matrices=FloatBuffer.allocate(16*items.size)
            for(word in items){
                val air=word.graphic===WorldAirField
                val h=if(air)word.height else min(word.height,word.width*texture.height/texture.width)
                val w=if(air)word.width else h*texture.width/texture.height
                val plane=word.plane?:WorldInkPlane(BlockPoint(1.0,0.0,0.0),BlockPoint(0.0,1.0,0.0))
                // Keep each inscription's leading edge on its fixed plane even as the number,
                // project title or current building changes width.
                val leading=word.sourceId in setOf("clock/idle","clock/focus","clock/info","clock/scale","timer/start","overview/summary","gallery/subject")
                    && word.detail in setOf(WorldInkDetail.MAIN,WorldInkDetail.CAPTION_ABOVE,WorldInkDetail.CAPTION_BELOW,WorldInkDetail.WEEK)
                val center=if(leading)plane.corner(word.center,(w-word.width)*.5,0.0) else word.center
                matrices.put(floatArrayOf((w*plane.right.x).toFloat(),(w*plane.right.y).toFloat(),(w*plane.right.z).toFloat(),0f,
                    (h*plane.up.x).toFloat(),(h*plane.up.y).toFloat(),(h*plane.up.z).toFloat(),0f,
                    plane.normal.x.toFloat(),plane.normal.y.toFloat(),plane.normal.z.toFloat(),0f,
                    center.x.toFloat(),center.y.toFloat(),center.z.toFloat(),1f))
            }
            matrices.flip()
            val ink=NativeRenderMaterial(color=LinearRgb.fromSrgb(style.tint),texture=texture,unlit=true,
                transparent=true,depthWrite=false,depthTest=true,alphaCutoff=.004f,flipY=true,fog=false,toneMapped=false,billboardMode=3)
            builder.add(face,ink,matrices,castShadow=false,receiveShadow=false)
        }
        return builder.build()
    }
    companion object {
        private const val VISIT_BYTES=8L*1024*1024
        val emptyStructure by lazy{NativePacketBuilder(PacketOwners.INTERFACE).build()}
        val emptyContour by lazy{NativePacketBuilder(PacketOwners.INTERFACE_CONTOUR).build()}
        val emptyReadout by lazy{NativePacketBuilder(PacketOwners.INTERFACE_READOUT).build()}
    }
}
