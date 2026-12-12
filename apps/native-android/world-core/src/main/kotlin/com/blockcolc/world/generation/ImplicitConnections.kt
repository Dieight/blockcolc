package com.blockcolc.world.generation

import java.util.Collections
import java.util.concurrent.CancellationException

/** Render-only repair for blueprints which name a connector without a block state.
 * Read the complete blueprint, never a construction wave or a damage/progress subset.
 * Do not mutate stored geometry or override any explicit (even invalid) state. */
internal object ImplicitConnections {
    private val sides = listOf("north","east","south","west")
    private val dx = intArrayOf(0,1,0,-1)
    private val dz = intArrayOf(-1,0,1,0)
    private val masks = List(16) { bits -> Collections.unmodifiableMap(buildMap {
        sides.forEachIndexed { j,side -> put(side,(bits and (1 shl j) != 0).toString()) }
        put("waterlogged","false")
    }) }

    fun complete(voxels:List<RenderVoxel>,cancelled:()->Boolean):List<RenderVoxel> {
        var result:MutableList<RenderVoxel>? = null
        var neighbors:VoxelCoordinateIndex? = null
        for ((i,v) in voxels.withIndex()) {
            if(i%128==0 && (cancelled() || Thread.currentThread().isInterrupted))throw CancellationException("Connection lookup superseded")
            if(v.sourceBlockState!=null)continue
            val id=v.sourceBlockId?:continue
            if(!(id.endsWith("_fence") || id.endsWith("_bars") || id.endsWith("_pane")) || !id.startsWith("minecraft:"))continue
            val reg=OriginalShapeRegistry.bundled; val path=id.removePrefix("minecraft:")
            val family=reg.family(path)
            if(family!=OriginalShapeFamily.FENCE && family!=OriginalShapeFamily.PANE && family!=OriginalShapeFamily.IRON_BARS)continue
            val index=neighbors?:VoxelCoordinateIndex(voxels,cancelled=cancelled).also { neighbors=it }
            var bits=0
            for(j in sides.indices) {
                val n=index[v.x+dx[j],v.y,v.z+dz[j]]?:continue
                val p=n.sourceBlockId?.takeIf { it.startsWith("minecraft:") }?.removePrefix("minecraft:")?:continue
                val f=reg.family(p)
                val compatible=if(family==OriginalShapeFamily.FENCE)
                    f==OriginalShapeFamily.FENCE && (p=="nether_brick_fence")==(path=="nether_brick_fence")
                else f==OriginalShapeFamily.PANE || f==OriginalShapeFamily.IRON_BARS || f==OriginalShapeFamily.WALL
                val connected=if(compatible) {
                    val other=n.sourceBlockState?.get(sides[(j+2)%4])
                    other==null || other=="true" || other=="low" || other=="tall"
                }else if(family==OriginalShapeFamily.FENCE && f==OriginalShapeFamily.FENCE_GATE) {
                    val facing=n.sourceBlockState?.get("facing")
                    if(j%2==0)facing=="east" || facing=="west" else facing=="north" || facing=="south"
                }else reg.fullConnectionSide(p) || (f==OriginalShapeFamily.SLAB && n.sourceBlockState?.get("type")=="double")
                if(connected) bits=bits or (1 shl j)
            }
            val out=result?:voxels.toMutableList().also { result=it }
            out[i]=v.copy(sourceBlockState=masks[bits])
        }
        return result?:voxels
    }
}
