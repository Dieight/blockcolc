package com.blockcolc.preview.world

import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import org.junit.Assert.*
import org.junit.Test

class PaperConnectorTest {
    private fun fence(x:Int=0,y:Int=0)=RenderVoxel(x.toDouble(),y.toDouble(),0.0,"wood",0,"minecraft:oak_fence")
    private fun quads(voxels:List<RenderVoxel>):List<List<BlockPoint>> {
        val zero=BlockPoint(0.0,0.0,0.0)
        val target=NativePacketBuilder("building:paper-connector")
        PaperWorldMesh.appendOwner(target,BuildingPreparation.pistonDisplay(voxels).voxels,emptyList(),zero,NativeStructurePlacement(zero),0.0,null){false}
        val world=target.build().world!!
        return world.geometries.flatMap{g->
            val b=world.section(g.vertex)
            List(g.vertexCount){i->val at=i*PaperWorldMesh.STRIDE;BlockPoint(b.getFloat(at).toDouble(),b.getFloat(at+4).toDouble(),b.getFloat(at+8).toDouble())}.chunked(4)
        }
    }
    @Test fun paperPorchPostsAreQuarterCellWideAndHaveNoCapAtTheVerticalJoin(){
        val quads=quads(listOf(fence(),fence(y=1)))
        val vertices=quads.flatten()
        assertEquals(.25,vertices.maxOf{it.x}-vertices.minOf{it.x},0.0)
        assertEquals(2.0,vertices.maxOf{it.y}-vertices.minOf{it.y},0.0)
        assertFalse(quads.any{quad->quad.all{it.y==.5}})
    }
    @Test fun paperAdjacentFencesHaveTwoRailsReachingTheSeamAndNoDoubleCap(){
        val quads=quads(listOf(fence(),fence(x=1)))
        val seam=quads.flatten().filter{it.x==.5}
        assertEquals(setOf(6/16.0-.5,9/16.0-.5,12/16.0-.5,15/16.0-.5),seam.map{it.y}.toSet())
        assertEquals(setOf(-1/16.0,1/16.0),seam.map{it.z}.toSet())
        assertFalse(quads.any{quad->quad.all{it.x==.5}})
        val solid=RenderVoxel(1.0,0.0,0.0,"stone",0,"minecraft:stone")
        val attached=quads(listOf(fence(),solid))
        assertTrue("stone face behind thin rails stays visible",attached.any{quad->quad.all{it.x==.5} && quad.minOf{it.z}==-.5 && quad.maxOf{it.z}==.5})
    }
}
