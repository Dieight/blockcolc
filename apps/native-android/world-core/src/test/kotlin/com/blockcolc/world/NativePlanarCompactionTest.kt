package com.blockcolc.world

import com.blockcolc.world.generation.*
import org.junit.Assert.*
import org.junit.Test

class NativePlanarCompactionTest {
    @Test fun compactionKeepsHolesHeightsMaterialBoundariesAndVerticalFaces() {
        val mesh = TerrainMeshBuilder {}
        fun top(x: Double,z: Double,material: TerrainMaterial,y: Double = 0.0) =
            mesh.top(doubleArrayOf(x,y,z, x,y,z+1, x+1,y,z+1, x+1,y,z),material)
        top(0.0,0.0,TerrainMaterial.GRASS)
        top(1.0,0.0,TerrainMaterial.GRASS)
        top(0.0,1.0,TerrainMaterial.GRASS)
        top(1.0,1.0,TerrainMaterial.WATER)
        top(2.0,0.0,TerrainMaterial.GRASS,1.0)
        top(3.0,0.0,TerrainMaterial.DIRT,1.0)
        mesh.side(doubleArrayOf(2.0,0.0,0.0, 2.0,0.0,1.0, 2.0,1.0,1.0, 2.0,1.0,0.0),TerrainMaterial.DIRT)
        val footprint = TerrainPlanBounds(0.0,4.0,0.0,2.0)
        val source = mesh.finish(6,TerrainBounds(0.0,4.0,0.0,1.0,0.0,2.0),footprint,footprint,emptyList(),
            TerrainLodCounts(6,0,0),TerrainWaterStats(0,0,0,0,0,0,0.0,0,1.0,6.0),null,null)
        val original = NativePlanarGeometry.terrain(source)
        val compact = NativePlanarGeometry.terrain(source,compactOpaqueTops=true)
        val grass = TerrainMaterial.GRASS.ordinal
        assertEquals(24,original[grass]!!.indices()!!.remaining())
        val merged = compact[grass]!!
        // One extra triangle retains (1,0,1) on the long edge adjoining
        // grass and water. The opposite uninterrupted edge stays compact.
        assertEquals(21,merged.indices()!!.remaining())
        val p = merged.positions()
        val uv = merged.textureCoordinates()!!
        val normals = merged.normals()
        repeat(merged.vertexCount) { i ->
            assertEquals(p[i*3]/4,uv[i*2],0f)
            assertEquals(p[i*3+2]/4,uv[i*2+1],0f)
            assertEquals(1f,normals[i*3+1],0f)
            assertTrue(p[i*3] <= 1 || p[i*3+2] <= 1)
        }
        for (i in compact.indices.filter { it != grass }) {
            assertEquals(original[i]?.positions(),compact[i]?.positions())
            assertEquals(original[i]?.indices(),compact[i]?.indices())
        }
    }

    @Test fun compactionStitchesOnlyRealJunctionsAcrossMaterialsAndHoles() {
        val mesh = TerrainMeshBuilder {}
        // Large flat patch, a short neighbour in the same material, a
        // different material and an opening along the same long edge.
        val width = 12
        val depth = 8
        var cells = 0
        for (z in 0 until depth) for (x in 0 until width) {
            if (z >= 6 && x in 6..8) continue
            val material = if (z >= 6 && x >= 9) TerrainMaterial.DIRT else TerrainMaterial.GRASS
            val u = x.toDouble()
            val v = z.toDouble()
            mesh.top(doubleArrayOf(u,0.0,v, u,0.0,v+1, u+1,0.0,v+1, u+1,0.0,v),material)
            cells++
        }
        val footprint = TerrainPlanBounds(0.0,width.toDouble(),0.0,depth.toDouble())
        val source = mesh.finish(cells,TerrainBounds(0.0,width.toDouble(),0.0,0.0,0.0,depth.toDouble()),
            footprint,footprint,emptyList(),TerrainLodCounts(cells,0,0),
            TerrainWaterStats(0,0,0,0,0,0,0.0,0,0.0,cells.toDouble()),null,null)
        val original = NativePlanarGeometry.terrain(source)
        val compact = NativePlanarGeometry.terrain(source,compactOpaqueTops=true)
        // Cancel opposing edges by exact endpoint, not by total length:
        // a long edge facing shorter segments is precisely the raster crack.
        fun outline(shape: BlockGeometry): Pair<Set<Pair<Int,Int>>,Int> {
            val p = shape.positions()
            val ix = shape.indices()!!
            val edges = mutableSetOf<Pair<Int,Int>>()
            var twiceArea = 0
            fun vertex(i: Int) = p[i*3].toInt() + (width+1)*p[i*3+2].toInt()
            fun edge(a: Int,b: Int) {
                if (!edges.remove(b to a)) assertTrue(edges.add(a to b))
            }
            while (ix.hasRemaining()) {
                val a = vertex(ix.get())
                val b = vertex(ix.get())
                val c = vertex(ix.get())
                val row = width + 1
                val area = (b / row - a / row)*(c % row - a % row) -
                    (b % row - a % row)*(c / row - a / row)
                assertTrue("flipped or degenerate top",area > 0)
                twiceArea += area
                edge(a,b); edge(b,c); edge(c,a)
            }
            return edges to twiceArea
        }
        val grass = TerrainMaterial.GRASS.ordinal
        val dirt = TerrainMaterial.DIRT.ordinal
        fun id(x: Int,z: Int) = z*(width+1)+x
        val (edges, area) = outline(compact[grass]!!)
        assertEquals(outline(original[grass]!!).second,area)
        assertEquals(outline(original[dirt]!!).second,outline(compact[dirt]!!).second)
        assertFalse(id(0,6) to id(6,6) in edges) // internal, exactly cancelled
        assertTrue(id(6,6) to id(9,6) in edges) // the opening
        assertTrue(id(9,6) to id(12,6) in edges) // the dirt
        assertTrue(id(12,6) to id(9,6) in outline(compact[dirt]!!).first)
        // Two grass rectangles, only two real cuts; no restored interior grid.
        assertEquals(6,compact[grass]!!.indices()!!.remaining()/3)
        assertEquals(2,compact[dirt]!!.indices()!!.remaining()/3)
    }

    @Test fun coarseTopUsesFineNeighbourAndCliffEndpointsWithoutBorrowingWallNormals() {
        val mesh = TerrainMeshBuilder {}
        fun top(x: Double,z: Double,size: Double,material: TerrainMaterial) =
            mesh.top(doubleArrayOf(x,0.0,z, x,0.0,z+size, x+size,0.0,z+size, x+size,0.0,z),material)
        top(0.0,0.0,2.0,TerrainMaterial.GRASS)
        top(0.0,2.0,1.0,TerrainMaterial.GRASS)
        top(1.0,2.0,1.0,TerrainMaterial.DIRT)
        top(2.0,0.0,1.0,TerrainMaterial.GRASS)
        top(2.0,1.0,1.0,TerrainMaterial.GRASS)
        mesh.side(doubleArrayOf(3.0,-1.0,0.0, 3.0,0.0,0.0, 3.0,0.0,1.0, 3.0,-1.0,1.0),TerrainMaterial.STONE)
        mesh.side(doubleArrayOf(3.0,-1.0,1.0, 3.0,0.0,1.0, 3.0,0.0,2.0, 3.0,-1.0,2.0),TerrainMaterial.STONE)
        // At x=0 the coarse cell has no original top vertex at z=1.
        // Only the two wall segments supply that location.
        mesh.side(doubleArrayOf(0.0,-1.0,1.0, 0.0,0.0,1.0, 0.0,0.0,0.0, 0.0,-1.0,0.0),TerrainMaterial.STONE)
        mesh.side(doubleArrayOf(0.0,-1.0,2.0, 0.0,0.0,2.0, 0.0,0.0,1.0, 0.0,-1.0,1.0),TerrainMaterial.STONE)
        val footprint = TerrainPlanBounds(0.0,3.0,0.0,3.0)
        val meshData = mesh.finish(5,TerrainBounds(0.0,3.0,-1.0,0.0,0.0,3.0),footprint,footprint,emptyList(),
            TerrainLodCounts(4,1,0),TerrainWaterStats(0,0,0,0,0,0,0.0,0,0.0,8.0),null,null)
        val geometry = NativePlanarGeometry.terrain(meshData,compactOpaqueTops=true)
        val grass = geometry[TerrainMaterial.GRASS.ordinal]!!
        val p = grass.positions()
        val uv = grass.textureCoordinates()!!
        val n = grass.normals()
        val ix = grass.indices()!!
        // Require the two halves on both the LOD border (z=2) and cliff (x=3).
        fun vertex(i: Int) = p[i*3].toInt() + 4*p[i*3+2].toInt()
        val edges = mutableSetOf<Pair<Int,Int>>()
        while (ix.hasRemaining()) {
            val a = vertex(ix.get()); val b = vertex(ix.get()); val c = vertex(ix.get())
            edges.add(a to b); edges.add(b to c); edges.add(c to a)
        }
        assertTrue(8 to 9 in edges && 9 to 10 in edges && 8 to 10 !in edges)
        assertTrue(0 to 4 in edges && 4 to 8 in edges && 0 to 8 !in edges)
        assertTrue(11 to 7 in edges && 7 to 3 in edges && 11 to 3 !in edges)
        repeat(grass.vertexCount) { i ->
            assertEquals(1f,n[i*3+1],0f)
            assertEquals(p[i*3]/4,uv[i*2],0f)
            assertEquals(p[i*3+2]/4,uv[i*2+1],0f)
        }
        val wall = geometry.last()!!
        repeat(wall.vertexCount) { i -> assertEquals(0f,wall.normals()[i*3+1],0f) }
    }

    @Test fun horizontalDuplicatesReuseVerticesWithoutChangingWaterTrianglesOrCliffAttributes() {
        val mesh = TerrainMeshBuilder {}
        // Equal-position water corners may be shared, but the original
        // two triangles per cell and both vertical UV directions must stay.
        for (x in 0..1) {
            val left = x.toDouble()
            val right = left + 1
            mesh.top(doubleArrayOf(left,.16,0.0, left,.16,1.0, right,.16,1.0, right,.16,0.0),
                TerrainMaterial.WATER)
        }
        mesh.side(doubleArrayOf(0.0,-1.0,1.0, 0.0,.16,1.0, 0.0,.16,0.0, 0.0,-1.0,0.0),
            TerrainMaterial.STONE)
        mesh.side(doubleArrayOf(0.0,-1.0,0.0, 0.0,.16,0.0, 1.0,.16,0.0, 1.0,-1.0,0.0),
            TerrainMaterial.STONE)
        val footprint = TerrainPlanBounds(0.0,2.0,0.0,1.0)
        val source = mesh.finish(2,TerrainBounds(0.0,2.0,-1.0,.16,0.0,1.0),footprint,footprint,emptyList(),
            TerrainLodCounts(2,0,0),TerrainWaterStats(0,0,0,0,0,0,0.0,0,2.0,2.0),null,null)
        val original = NativePlanarGeometry.terrain(source)
        val compact = NativePlanarGeometry.terrain(source,compactOpaqueTops=true)
        val water = TerrainMaterial.WATER.ordinal
        assertEquals(8,original[water]!!.vertexCount)
        assertEquals(6,compact[water]!!.vertexCount)
        fun expanded(shape: BlockGeometry): List<Float> {
            val p = shape.positions()
            val n = shape.normals()
            val uv = shape.textureCoordinates()!!
            val ix = shape.indices()!!
            return buildList {
                while (ix.hasRemaining()) {
                    val i = ix.get()
                    repeat(3) { add(p[3*i+it]); add(n[3*i+it]) }
                    add(uv[2*i]); add(uv[2*i+1])
                }
            }
        }
        assertEquals(expanded(original[water]!!),expanded(compact[water]!!))
        assertEquals(expanded(original.last()!!),expanded(compact.last()!!))
    }
}
