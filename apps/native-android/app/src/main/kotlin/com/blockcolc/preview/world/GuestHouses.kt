package com.blockcolc.preview.world

import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import java.nio.FloatBuffer
import kotlin.math.*

/** Only visual state reaches the renderer. No names, tokens, task data or
 * record identifiers are packed into a world, disk cache or backup. */
internal data class VisitorLight(val roof:Int,val lit:Boolean,val together:Boolean,val tower:Int?) {
    companion object {
        private val palette=intArrayOf(0xc9573c,0x427e9d,0xb57b36,0x5b8d62,0x8c6893,0x378481,0xa75866,0x576cad)
        fun colour(id:String)=palette[id.hashCode().mod(palette.size)]
    }
}

data class Neighbourhood(val berths:List<BlockPoint>,val paper:Boolean) {
    companion object {
        val EMPTY=Neighbourhood(emptyList(),false)
        /** Search next to the settled core. A berth is a dry terrace or a small
         * pier with its own piles. Never occupy buildings, reserves or roads. */
        fun locate(world:WorldTerrainPlan,paper:Boolean):Neighbourhood {
            val buildings=world.input.buildings
            if(buildings.isEmpty())return EMPTY
            val rows=ArrayList<BlockPoint>(16)
            val bounds=buildings.map { b->b.placement.let { p->SceneryRect(p.worldPosition.x,p.worldPosition.z,p.footprint.width,p.footprint.depth) } }+
                world.rewards.map { r->r.support.placement.let { p->SceneryRect(p.worldPosition.x,p.worldPosition.z,p.footprint.width,p.footprint.depth) } }+
                world.input.facts.plan.lots.map { SceneryRect(it.x.toDouble(),it.z.toDouble(),it.size.toDouble(),it.size.toDouble()) }+
                world.scenery.objects.filter { it.role!=SceneryRole.PATH }.map{it.rect}
            val roads=world.input.spatial.roads.toHashSet()
            fun attempt(x:Int,z:Int){
                if(rows.any { abs(it.x-x)<7 && abs(it.z-z)<7 })return
                if(bounds.any { abs(it.x-x)<it.width/2+3 && abs(it.z-z)<it.depth/2+3 })return
                val anchor=world.surfaces.sample(x.toDouble(),z.toDouble()) ?: return
                var high=anchor.supportY
                var low=anchor.supportY
                for(dx in -2..2)for(dz in -2..2){
                    if(RoadCell(x+dx,z+dz) in roads)return
                    val y=world.surfaces.sample(x+dx.toDouble(),z+dz.toDouble())?.supportY?:return
                    high=max(high,y);low=min(low,y)
                    if(high-low>1.2)return
                }
                rows+=BlockPoint(x.toDouble(),high-.5,z.toDouble())
            }
            val core=buildings.minBy{it.fact.settlementIndex}.placement
            val x=core.worldPosition.x;val z=core.worldPosition.z
            val radius=(min(core.footprint.width,core.footprint.depth)/2).roundToInt()+3
            for(r in radius..radius+68 step 3) {
                val n=max(12,r*2)
                for(i in 0 until n) {
                    // Alternate opposite sides, keeping the centre of the frame visible.
                    val a=PI*(i%2+(i/2)*2.0/n)+.82
                    attempt((x+cos(a)*r).roundToInt(),(z+sin(a)*r).roundToInt())
                    if(rows.size>=16)return Neighbourhood(rows,paper)
                }
            }
            return Neighbourhood(rows,paper)
        }
    }
}

/** Small instanced harbour houses. A change from idle to focusing replaces
 * only this owner, not terrain, imported buildings, picking, or the camera. */
internal object GuestHouses {
    val empty by lazy { NativePacketBuilder(PacketOwners.NEIGHBOURS).build() }
    fun colliders(sites:Neighbourhood,lights:List<VisitorLight>):List<AnimalSolid> = buildList {
        for ((i,light) in lights.take(sites.berths.size).withIndex()) {
            val point = sites.berths[i]
            val owner = PacketOwners.NEIGHBOURS
            val stages = light.tower?.let { 1 + it / 1250 }
            val top = if (stages==null) 3.99 else 2.69 + stages*.56
            val width = if (stages==null) 2.24 else 2.13
            add(AnimalSolid("$owner:$i:body",owner,point.x-width,point.x+width,point.y-1.58,point.y+top,point.z-width,point.z+width))
            if (stages==null) add(AnimalSolid("$owner:$i:chimney",owner,point.x+.72,point.x+1.64,point.y+2.9,point.y+4.34,point.z-1.2,point.z-.28,walkable=false))
            if (light.tower==10000) add(AnimalSolid("$owner:$i:light",owner,point.x-.25,point.x+.25,point.y+top,point.y+top+.7,point.z-.25,point.z+.25,walkable=false))
        }
    }

    fun compile(sites:Neighbourhood,lights:List<VisitorLight>):NativePacketSource {
        if(lights.isEmpty() || sites.berths.isEmpty())return empty
        val batches=linkedMapOf<Int,MutableList<BlockTransform>>()
        val timber=0x795034;val cream=0xffe3aa;val glass=0x445968
        val window=0xffde75;val sparks=0xff944d;val beam=0x92fff3
        val muted=0x475353
        for((index,guest) in lights.take(sites.berths.size).withIndex()){
            val site=sites.berths[index]
            fun box(x:Double,y:Double,z:Double,w:Double,h:Double,d:Double,color:Int){
                val transform=BlockTransform.fromElements(doubleArrayOf(
                    w,0.0,0.0,0.0,0.0,h,0.0,0.0,0.0,0.0,d,0.0,
                    site.x+x,site.y+y,site.z+z,1.0))
                batches.getOrPut(color){ArrayList()}+=transform
            }
            box(0.0,.14,0.0,4.9,.35,4.9,timber)
            for(x in listOf(-1.9,1.9))for(z in listOf(-1.9,1.9))box(x,-.62,z,.44,1.92,.44,muted)
            val pane=if(guest.lit)window else glass
            val progress=guest.tower
            if(progress==null){
                box(0.0,1.4,0.0,3.6,2.2,3.3,cream)
                for(side in listOf(-1,1)){
                    box(side*1.8,1.6,0.0,.11,1.05,1.52,pane)
                    box(0.0,1.6,side*1.67,2.52,.95,.11,pane)
                    box(0.0,1.16,side*1.74,.73,1.73,.1,timber)
                }
                for(i in 0..2)box(0.0,2.67+i*.52,0.0,4.48-1.24*i,.56,4.22,guest.roof)
                box(1.18,3.57,-.74,.73,1.3,.76,muted)
                box(1.18,4.24,-.74,.92,.2,.92,pane)
                box(0.0,3.25,1.83,1.36,1.05,.74,timber)
                box(0.0,3.25,2.22,.92,.75,.12,pane)
            }else{
                box(0.0,.55,0.0,4.26,.48,4.26,muted)
                val stages=1+progress/1250
                for(i in 0 until stages) {
                    val size=3.45-i*.14
                    box(0.0,1.05+i*.56,0.0,size,.57,size,if(i%4<2)cream else guest.roof)
                }
                val top=.8+stages*.56
                box(0.0,top,0.0,3.6,.25,3.6,timber)
                box(0.0,top+.65,0.0,2.12,1.08,2.12,if(progress==10000)beam else pane)
                box(0.0,top+1.34,0.0,3.0,.38,3.0,guest.roof)
                box(0.0,top+1.7,0.0,1.8,.38,1.8,guest.roof)
                if(progress==10000)box(0.0,top+2.23,0.0,.5,.72,.5,beam)
            }
            if(guest.together) {
                val y=if(progress==null)5.44 else 3.93+(1+progress/1250)*.56
                // Paired gold and cyan glints turn on only during simultaneous focus.
                for(side in listOf(-1,1)){
                    val ink=if(side<0)sparks else beam
                    val x=side*.81
                    box(x,y,0.0,1.24,.34,.34,ink)
                    box(x,y,0.0,.34,1.66,.34,ink)
                    box(x,y,0.0,.34,.34,1.24,ink)
                }
            }
        }
        val cube=CuboidGeometry.create()
        val builder=NativePacketBuilder(PacketOwners.NEIGHBOURS)
        for((ink,instances) in batches){
            val rgb=LinearRgb.fromSrgb(ink)
            val lit=ink==window||ink==sparks||ink==beam
            val material=NativeRenderMaterial(color=rgb,emission=rgb,emissionStrength=if(lit)2.9f else if(sites.paper).35f else .09f)
            val transforms=FloatArray(instances.size*16)
            instances.forEachIndexed{i,m->repeat(16){transforms[i*16+it]=m[it].toFloat()} }
            builder.add(cube,material,FloatBuffer.wrap(transforms),castShadow=!lit&&!sites.paper,receiveShadow=!sites.paper,priority=4)
        }
        return builder.build()
    }
}
