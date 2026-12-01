package com.blockcolc.preview.world

import com.blockcolc.world.LinearRgb
import com.blockcolc.world.NativeConstructionArrival
import com.blockcolc.world.NativePacketBuilder
import com.blockcolc.world.NativeRenderMaterial
import com.blockcolc.world.NativeStructurePlacement
import com.blockcolc.world.PacketOwners
import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.BlockTransform
import com.blockcolc.world.generation.CuboidGeometry
import com.blockcolc.world.generation.OriginalMaterialStyles
import java.nio.FloatBuffer
import java.util.concurrent.CancellationException

/** Prepare an inexpensive, representative set of arriving blocks. The owner
 * still receives one authoritative replacement at the end of the effect. */
internal class NativeConstructionFeedback {
    private data class Building(val sourceId:String,val completion:Int,val geometry:String,val placement:NativeStructurePlacement)
    private data class Frame(val request:WorldRequestIdentity,val view:String,val buildings:Map<Long,Building>)
    private var previous:Frame?=null
    private val cube by lazy { CuboidGeometry.create() }
    private val palette by lazy { OriginalMaterialStyles() }

    fun prepare(request:WorldRequestIdentity,view:String,buildings:List<Pair<PreparedBuilding,NativeStructurePlacement>>,
        flat:Boolean,cancelled:()->Boolean,nextHabitPlot:Long?=null):NativeConstructionArrival? {
        val before=previous
        val current=Frame(request,view,buildings.associate{(building,pose)->building.fact.settlementIndex to
            Building(building.fact.id,building.fact.completion,building.blueprint.geometrySha,pose)})
        val compatible=before!=null&&before.view==view&&before.request.database==request.database&&
            before.request.replacementGeneration==request.replacementGeneration&&before.request.revision<request.revision
        val result=if(compatible)arrival(checkNotNull(before),buildings,flat,cancelled) else null
        // A finished habit is shown at the old plot for this effect only. The
        // awaiting-blueprint frame has no live building to advance again.
        previous=if(nextHabitPlot==null)current else current.copy(buildings=current.buildings-nextHabitPlot)
        return result
    }

    private fun arrival(before:Frame,buildings:List<Pair<PreparedBuilding,NativeStructurePlacement>>,
        flat:Boolean,cancelled:()->Boolean):NativeConstructionArrival? {
        val waves=List(NativeConstructionArrival.MAX_WAVES){ArrayList<Pair<BlockTransform,LinearRgb>>()}
        val changes=buildings.mapNotNull{(building,pose)->
            val old=before.buildings[building.fact.settlementIndex]?:return@mapNotNull null
            val id=building.fact.id
            val sameOwner=old.sourceId==id||building.fact.cycleNumber?.let{id=="habit-building:${old.sourceId}:$it"}==true
            if(!sameOwner||old.placement!=pose||old.geometry!=building.blueprint.geometrySha||
                building.fact.completion<=old.completion)null else Triple(building,pose,old.completion)
        }.take(NativeConstructionArrival.MAX_WAVES)
        if(changes.isEmpty())return null
        val perBuilding=NativeConstructionArrival.MAX_BLOCKS/changes.size
        var index=0
        for((building,pose,progress)in changes){
            // Sample across the whole newly built range, without allocating a
            // second full copy of a large imported blueprint.
            val voxels=building.recipe.intact
            val count=voxels.count{it.buildOrder>progress}
            if(count==0)continue
            val stride=(count+perBuilding-1)/perBuilding
            var eligible=0
            for((position,voxel)in voxels.withIndex()){
                if(position%256==0&&cancelled())throw CancellationException("Construction effect superseded")
                if(voxel.buildOrder<=progress||eligible++%stride!=0)continue
                val at=pose.parent(BlockPoint(0.0,0.0,0.0))*BlockTransform.translation(voxel.x,voxel.y+.02,voxel.z)
                waves[index++%waves.size]+=at to LinearRgb.fromSrgb(palette.voxel(voxel).color)
            }
        }
        val scaled=BlockTransform.fromElements(doubleArrayOf(.94,0.0,0.0,0.0,0.0,.94,0.0,0.0,0.0,0.0,.94,0.0,0.0,0.0,0.0,1.0))
        val packets=waves.filter{it.isNotEmpty()}.map{rows->
            val matrices=FloatBuffer.allocate(rows.size*16)
            val colors=FloatBuffer.allocate(rows.size*4)
            for((matrix,color)in rows){
                val transform=matrix*scaled
                repeat(16){matrices.put(transform[it].toFloat())}
                colors.put(color.red).put(color.green).put(color.blue).put(1f)
            }
            matrices.flip();colors.flip()
            NativePacketBuilder(PacketOwners.CONSTRUCTION_WAVE).apply{
                add(cube,NativeRenderMaterial(vertexColors=true,unlit=flat),matrices,colors,castShadow=false,receiveShadow=false)
            }.build(cancelled)
        }
        return if(packets.isEmpty())null else NativeConstructionArrival(before.request.revision,packets)
    }
}
