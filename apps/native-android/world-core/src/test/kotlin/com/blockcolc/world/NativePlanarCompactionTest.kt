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

    @Test fun cliffEdgesSplitAtAllNeighbourHeightsWithTheirOwnShading() {
        val mesh = TerrainMeshBuilder {}
        fun wall(z: Double, high: Double) =
            mesh.side(doubleArrayOf(1.0,0.0,z, 1.0,high,z, 1.0,high,z+1, 1.0,0.0,z+1),TerrainMaterial.DIRT)
        // Emit water first, as on an island. Its fractional height has no
        // matching side normal in the compact wall workspace.
        mesh.top(doubleArrayOf(1.0,.66,-1.0, 1.0,.66,0.0, 2.0,.66,0.0, 2.0,.66,-1.0),TerrainMaterial.WATER)
        wall(0.0,3.0)
        wall(1.0,1.0)
        // z=1 gets a second intermediate height from a perpendicular face.
        mesh.side(doubleArrayOf(1.0,1.0,1.0, 1.0,2.0,1.0, 2.0,2.0,1.0, 2.0,1.0,1.0),TerrainMaterial.STONE)
        val footprint = TerrainPlanBounds(1.0,2.0,-1.0,2.0)
        val source = mesh.finish(1,TerrainBounds(1.0,2.0,0.0,3.0,-1.0,2.0),footprint,footprint,emptyList(),
            TerrainLodCounts(1,0,0),TerrainWaterStats(0,0,0,0,0,0,0.0,0,1.0,1.0),null,null)
        val result = NativePlanarGeometry.terrain(source,compactOpaqueTops=true)
        val dirt = result[TerrainMaterial.entries.size]!!
        val ix = dirt.indices()!!
        val p = dirt.positions()
        val uv = dirt.textureCoordinates()!!
        val n = dirt.normals()
        val segments = mutableSetOf<Triple<Float,Float,Float>>()
        fun add(a: Int,b: Int) {
            if (p[3*a+2]==p[3*b+2]) segments.add(Triple(p[3*a+2],p[3*a+1],p[3*b+1]))
        }
        // The two dirt walls share z=1 at the foot and the added y=1
        // junction. A stone face crossing that junction cannot lend its
        // normal. Four + four corners, three cuts, two shared endpoints.
        assertEquals(9,dirt.vertexCount)
        assertEquals(7,ix.remaining()/3)
        while (ix.hasRemaining()) {
            val a=ix.get(); val b=ix.get(); val c=ix.get()
            add(a,b); add(b,c); add(c,a)
        }
        assertTrue(Triple(0f,0f,.66f) in segments && Triple(0f,.66f,3f) in segments)
        for (h in 3 downTo 1) assertTrue(Triple(1f,h.toFloat(),h-1f) in segments)
        repeat(dirt.vertexCount) { i ->
            assertEquals(1f,n[3*i],0f)
            assertEquals(0f,n[3*i+1],0f)
            assertEquals(0f,n[3*i+2],0f)
            assertEquals(p[3*i+2]/4,uv[2*i],0f)
            assertEquals(p[3*i+1]/4,uv[2*i+1],0f)
        }
    }

    @Test fun flatOceanMergesOnlyWhenOptedInAndRetainsIslandOutlineAndUVs() {
        val builder = TerrainMeshBuilder {}
        val cells = 18*12-1
        for (ix in 0 until 18) for (iz in 0 until 12) {
            if (ix==3 && iz==4) continue
            val x = 16.0*ix
            val z = 16.0*iz
            builder.top(doubleArrayOf(x,-.34,z, x,-.34,z+16, x+16,-.34,z+16, x+16,-.34,z),TerrainMaterial.WATER)
        }
        val footprint = TerrainPlanBounds(0.0,288.0,0.0,192.0)
        val mesh = builder.finish(cells,TerrainBounds(0.0,288.0,-.34,-.34,0.0,192.0),footprint,footprint,emptyList(),
            TerrainLodCounts(0,0,cells),TerrainWaterStats(0,0,0,0,0,0,0.0,0,256.0*cells,256.0*cells),
            emptyList(),OceanMain(48.0,8.0))
        val water = TerrainMaterial.WATER.ordinal
        val regular = NativePlanarGeometry.terrain(mesh,compactOpaqueTops=true)[water]!!
        val ocean = NativePlanarGeometry.terrain(mesh,compactOpaqueTops=true,compactFlatOcean=true)[water]!!
        assertEquals(cells*6,regular.indices()!!.remaining())
        assertTrue(ocean.indices()!!.remaining() < cells*6/3)
        val p = ocean.positions()
        val uv = ocean.textureCoordinates()!!
        val n = ocean.normals()
        repeat(ocean.vertexCount) { i ->
            assertEquals(-.34f,p[3*i+1],0f)
            assertEquals(1f,n[3*i+1],0f)
            assertEquals(p[3*i]/4,uv[2*i],0f)
            assertEquals(p[3*i+2]/4,uv[2*i+1],0f)
        }
        val ids = ocean.indices()!!
        var twiceArea = 0f
        fun x(i: Int) = p[3*i]
        fun z(i: Int) = p[3*i+2]
        fun area(a: Int,b: Int,u: Float,v: Float) = (z(b)-z(a))*(u-x(a))-(x(b)-x(a))*(v-z(a))
        while (ids.hasRemaining()) {
            val a=ids.get(); val b=ids.get(); val c=ids.get()
            val signed = area(a,b,x(c),z(c))
            assertTrue(signed>0f)
            twiceArea += signed
            assertTrue(maxOf(x(a),x(b),x(c))-minOf(x(a),x(b),x(c))<=128f)
            assertTrue(maxOf(z(a),z(b),z(c))-minOf(z(a),z(b),z(c))<=128f)
            // The missing cell's center must still lie outside every triangle.
            assertTrue(minOf(area(a,b,56f,72f),area(b,c,56f,72f),area(c,a,56f,72f))<0f)
        }
        assertEquals(cells*512f,twiceArea,0f)
    }

    @Test fun earlyRowRunsAcceptGapsBackfilledLaterAndCollidingRowHints() {
        val mesh = TerrainMeshBuilder {}
        // Column generation can revisit a strip later when emitting an
        // island patch. Rows 0 and 8 also occupy the same hint bucket.
        val cells = listOf(2 to 0,3 to 0,0 to 8,0 to 0,1 to 0,1 to 8,5 to 0,4 to 0)
        for ((col,row) in cells) {
            val x = col.toDouble()
            val z = row.toDouble()
            mesh.top(doubleArrayOf(x,0.0,z, x,0.0,z+1, x+1,0.0,z+1, x+1,0.0,z),TerrainMaterial.GRASS)
        }
        val footprint = TerrainPlanBounds(0.0,6.0,0.0,9.0)
        val source = mesh.finish(cells.size,TerrainBounds(0.0,6.0,0.0,0.0,0.0,9.0),footprint,footprint,emptyList(),
            TerrainLodCounts(8,0,0),TerrainWaterStats(0,0,0,0,0,0,0.0,0,0.0,8.0),null,null)
        val grass = NativePlanarGeometry.terrain(source,compactOpaqueTops=true)[TerrainMaterial.GRASS.ordinal]!!
        assertEquals(12,grass.indices()!!.remaining())
        val p = grass.positions()
        val corners = (0 until grass.vertexCount).map { p[it*3] to p[it*3+2] }.toSet()
        assertEquals(setOf(0f to 0f,0f to 1f,6f to 0f,6f to 1f,0f to 8f,0f to 9f,2f to 8f,2f to 9f),corners)
    }

    @Test fun terrainChunksBoundTriangleSpansAndSplitLargeMeshesWithoutSeams() {
        val builder = TerrainMeshBuilder {}
        // 60x60 grid of 2-unit cells across [-60, +60] with stepped cliff borders
        // (> 1500 triangles after maxSpan=16 compaction with cliff cuts, testing 3x3 chunking).
        var cells = 0
        for (ix in -30 until 30) for (iz in -30 until 30) {
            val x = ix * 2.0
            val z = iz * 2.0
            val y = if ((ix + iz) and 7 == 0) 1.0 else 0.0
            builder.top(doubleArrayOf(x,y,z, x,y,z+2, x+2,y,z+2, x+2,y,z), TerrainMaterial.GRASS)
            cells++
        }
        val footprint = TerrainPlanBounds(-60.0,60.0,-60.0,60.0)
        val mesh = builder.finish(cells, TerrainBounds(-60.0,60.0,0.0,1.0,-60.0,60.0), footprint, footprint,
            emptyList(), TerrainLodCounts(cells,0,0),
            TerrainWaterStats(0,0,0,0,0,0,0.0,0,0.0,cells*4.0), null, null)
        val single = NativePlanarGeometry.terrain(mesh, compactOpaqueTops = true)
        val singleGrass = single[TerrainMaterial.GRASS.ordinal]!!
        val singleDirtSide = single[TerrainMaterial.entries.size]!!
        val chunks = NativePlanarGeometry.terrainChunks(mesh, compactOpaqueTops = true, chunkThreshold = 1500)
        val grassChunks = chunks.filter { !it.side && it.material == TerrainMaterial.GRASS }
        val dirtSideChunks = chunks.filter { it.side && it.material == TerrainMaterial.DIRT }
        assertEquals(4, grassChunks.size)
        assertEquals(4, dirtSideChunks.size)
        assertEquals(singleDirtSide.indices()!!.remaining() / 3, dirtSideChunks.sumOf { it.geometry.indices()!!.remaining() / 3 })
        var chunkTris = 0
        var chunkArea = 0.0
        for (chunk in grassChunks) {
            val g = chunk.geometry
            // Every quadrant chunk must have tighter X/Z bounds than the full 120x120 terrain.
            val bounds = checkNotNull(g.bounds)
            assertTrue(bounds.max.x - bounds.min.x < 80.0 && bounds.max.z - bounds.min.z < 80.0)
            val p = g.positions()
            val ix = g.indices()!!
            chunkTris += ix.remaining() / 3
            while (ix.hasRemaining()) {
                val a = ix.get(); val b = ix.get(); val c = ix.get()
                val ax = p[3*a].toDouble(); val az = p[3*a+2].toDouble()
                val bx = p[3*b].toDouble(); val bz = p[3*b+2].toDouble()
                val cx = p[3*c].toDouble(); val cz = p[3*c+2].toDouble()
                // Bounded maxSpan=16 keeps every merged edge <= sqrt(16^2+16^2) < 23.
                assertTrue(maxOf(kotlin.math.abs(ax-bx), kotlin.math.abs(bx-cx), kotlin.math.abs(cx-ax)) <= 16.01)
                assertTrue(maxOf(kotlin.math.abs(az-bz), kotlin.math.abs(bz-cz), kotlin.math.abs(cz-az)) <= 16.01)
                val twice = (bz - az) * (cx - ax) - (bx - ax) * (cz - az)
                assertTrue("Flipped or degenerate chunk triangle", twice > 0.0)
                chunkArea += twice * 0.5
            }
        }
        assertEquals(singleGrass.indices()!!.remaining() / 3, chunkTris)
        assertEquals(cells * 4.0, chunkArea, 1e-3)
    }

    @Test fun cliffMergingPreservesAreaNormalsUvsAndReducesValleySides() {
        val valley = SteppedTerrain.generate(
            emptyList(), emptyList(), emptyList(),
            options = TerrainOptions(WorldEnvironment.VALLEY, "cliff-merge-check"),
        )
        val unmerged = NativePlanarGeometry.terrainChunks(valley, compactOpaqueTops = true, mergeCliffs = false)
        val merged = NativePlanarGeometry.terrainChunks(valley, compactOpaqueTops = true, mergeCliffs = true)
        fun sideMetrics(chunks: List<NativePlanarGeometry.TerrainChunk>): Pair<Int, Double> {
            var tris = 0
            var area = 0.0
            for (c in chunks) if (c.side) {
                val g = c.geometry
                val p = g.positions()
                val n = g.normals()
                val uv = g.textureCoordinates()!!
                val ix = g.indices()!!
                repeat(g.vertexCount) { i ->
                    assertEquals(0f, n[i * 3 + 1], 1e-5f)
                    val alongZ = kotlin.math.abs(n[i * 3]) > 0.5f
                    if (alongZ || kotlin.math.abs(n[i * 3 + 2]) > 0.5f) {
                        val expectedU = p[i * 3 + if (alongZ) 2 else 0] / 4f
                        val expectedV = p[i * 3 + 1] / 4f
                        assertEquals(expectedU, uv[i * 2], 1e-4f)
                        assertEquals(expectedV, uv[i * 2 + 1], 1e-4f)
                    }
                }
                while (ix.hasRemaining()) {
                    val a = ix.get(); val b = ix.get(); val d = ix.get()
                    val ax = p[3 * a].toDouble(); val ay = p[3 * a + 1].toDouble(); val az = p[3 * a + 2].toDouble()
                    val bx = p[3 * b].toDouble() - ax; val by = p[3 * b + 1].toDouble() - ay; val bz = p[3 * b + 2].toDouble() - az
                    val cx = p[3 * d].toDouble() - ax; val cy = p[3 * d + 1].toDouble() - ay; val cz = p[3 * d + 2].toDouble() - az
                    val nx = by * cz - bz * cy; val ny = bz * cx - bx * cz; val nz = bx * cy - by * cx
                    area += 0.5 * kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
                    tris++
                }
            }
            return tris to area
        }
        val (uTris, uArea) = sideMetrics(unmerged)
        val (mTris, mArea) = sideMetrics(merged)
        assertEquals(uArea, mArea, 1e-2)
        assertTrue("Expected merged cliffs ($mTris) < unmerged ($uTris)", mTris < uTris)
        println("VALLEY_CLIFF_MERGE: $uTris -> $mTris tris (-${"%.1f".format(100.0 * (uTris - mTris) / uTris)}%)")
    }
}
