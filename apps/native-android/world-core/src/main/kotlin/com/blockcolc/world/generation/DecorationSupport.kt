package com.blockcolc.world.generation

import java.util.Collections
import java.util.concurrent.CancellationException
import kotlin.math.*

class SupportedDecoration internal constructor(val placement:DecorationPlacement,foundation:List<RenderVoxel>) {
    val foundation:List<RenderVoxel> = Collections.unmodifiableList(foundation.toList())
}

data class OccupiedBox(val minX:Double,val maxX:Double,val minZ:Double,val maxZ:Double)

object DecorationSupport {
    private fun overlaps(a:OccupiedBox,b:OccupiedBox,gap:Double)=
        a.minX<b.maxX+gap&&a.maxX+gap>b.minX&&a.minZ<b.maxZ+gap&&a.maxZ+gap>b.minZ

    private fun hitsRoad(box:OccupiedBox,roads:Set<RoadCell>):Boolean {
        for(x in floor(box.minX-1).toInt()..ceil(box.maxX+1).toInt())
            for(z in floor(box.minZ-1).toInt()..ceil(box.maxZ+1).toInt())
                if(RoadCell(x,z) in roads)return true
        return false
    }

    private fun spiralStep(index:Long):Position2 {
        if(index==0L)return Position2(0.0,0.0)
        val ring=ceil((sqrt(index+1.0)-1)/2).toLong();val side=ring*2;val first=(side-1)*(side-1);val offset=index-first
        val point=when{
            offset<side->(-ring+offset) to -ring
            offset<side*2->ring to (-ring+offset-side)
            offset<side*3->(ring-offset+side*2) to ring
            else->-ring to (ring-offset+side*3)
        }
        return Position2(point.first*3.0,point.second*3.0)
    }

    /** Relocates a reward off open water or steep drop-offs onto the nearest
     * dry, clear ground tile before computing its stone foundation footing. */
    fun placeDry(
        input:DecorationPlacement,
        blueprint:BlueprintSnapshot,
        surfaces:TerrainSurfaceTable,
        blocked:List<OccupiedBox>,
        roads:Set<RoadCell>,
        cancelled:()->Boolean={false},
    ):SupportedDecoration {
        fun checkpoint(){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Reward support superseded")}
        val halfW=input.footprint.width/2.0;val halfD=input.footprint.depth/2.0
        fun evaluate(x:Double,z:Double,strictFlat:Boolean):Boolean {
            val box=OccupiedBox(x-halfW,x+halfW,z-halfD,z+halfD)
            if(blocked.any{overlaps(box,it,1.0)}||hitsRoad(box,roads))return false
            val fp=surfaces.footprint(TerrainPlanBounds(box.minX,box.maxX,box.minZ,box.maxZ))?:return false
            if(!fp.hasLand||fp.hasWater)return false
            if(strictFlat&&fp.high-fp.low>3.5)return false
            // Verify center and 4 corners all sit on dry land.
            for((cx,cz) in arrayOf(x to z,box.minX to box.minZ,box.maxX to box.minZ,box.minX to box.maxZ,box.maxX to box.maxZ)) {
                val s=surfaces.sample(cx,cz)?:return false
                if(s.water)return false
            }
            return true
        }
        val baseX=input.worldPosition.x;val baseZ=input.worldPosition.z
        if(evaluate(baseX,baseZ,strictFlat=true))return place(input,blueprint,surfaces,cancelled)
        var fallback:Position2?=null
        for(i in 1L..288L) {
            if(i%32L==0L)checkpoint()
            val d=spiralStep(i);val cx=baseX+d.x;val cz=baseZ+d.z
            if(evaluate(cx,cz,strictFlat=true)) {
                return place(input.copy(worldPosition=input.worldPosition.copy(x=cx,z=cz)),blueprint,surfaces,cancelled)
            }
            if(fallback==null&&evaluate(cx,cz,strictFlat=false))fallback=Position2(cx,cz)
        }
        val chosen=fallback
        return if(chosen!=null)place(input.copy(worldPosition=input.worldPosition.copy(x=chosen.x,z=chosen.z)),blueprint,surfaces,cancelled)
        else place(input,blueprint,surfaces,cancelled)
    }

    fun place(input:DecorationPlacement,blueprint:BlueprintSnapshot,surfaces:TerrainSurfaceTable,cancelled:()->Boolean={false}):SupportedDecoration {
        fun checkpoint(){if(cancelled()||Thread.currentThread().isInterrupted)throw CancellationException("Reward support superseded")}
        checkpoint();var ground=Double.NEGATIVE_INFINITY;val width=input.footprint.width;val depth=input.footprint.depth
        var dx=-width/2
        while(dx<=width/2) {
            var dz=-depth/2
            while(dz<=depth/2) {
                surfaces.sample(input.worldPosition.x+dx,input.worldPosition.z+dz)?.let{ground=max(ground,it.supportY)};dz+=2
            };checkpoint();dx+=2
        }
        val y=(if(ground.isFinite())ground else input.worldPosition.y)-blueprint.bounds.minY
        val placement=input.copy(worldPosition=input.worldPosition.copy(y=y));val result=ArrayList<RenderVoxel>()
        val cosine=cos(input.rotationY);val sine=sin(input.rotationY);var visited=0
        for(voxel in blueprint.voxels) {
            if(visited++%128==0)checkpoint()
            if(voxel.y!=blueprint.bounds.minY.toDouble())continue
            val x=voxel.x+placement.blueprintOffset.x;val z=voxel.z+placement.blueprintOffset.z
            val surface=surfaces.sample(placement.worldPosition.x+x*cosine+z*sine,placement.worldPosition.z-x*sine+z*cosine)?:continue
            val bottom=ceil(surface.supportY-placement.worldPosition.y);var footing=voxel.y-1
            while(footing>=bottom) {
                if(visited++%128==0)checkpoint()
                result+=RenderVoxel(voxel.x,footing,voxel.z,"stone",0,"minecraft:stone_bricks");footing--
            }
        }
        checkpoint();return SupportedDecoration(placement,result)
    }
}
