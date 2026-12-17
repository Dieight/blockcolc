package com.blockcolc.world.filament

import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.FloatBuffer
import kotlin.math.abs

class StaticVoxelBakerTest {
    private fun packetSource(s: NativePacketSource) = PacketSource(
        JSONObject(), checkNotNull(s.world), s.geometryKeys, s.surfaces,
        SourceLighting(1f, listOf(0f, 0f, 0f), emptyList(), false, emptyList()), s.footprint, null, emptyMap(),
        null, null, 1.0, emptyList(), nativePixels = s.textures.withIndex().associate { it.index to it.value },
        nativeBindings = s.bindings, nativeOwner = s.owner, constructionSlices = s.constructionSlices,
    )

    @Test fun bakedUnitCubeMatchesCuboidGeometryPositionsNormalsUvsAndWindingForAllSixFaces() {
        val state = NativeSurfaceState()
        val voxels = listOf(RenderVoxel(3.0, 5.0, -7.0, "stone", 0, "minecraft:stone"))
        val recipe = BuildingPreparation.staticStructure(voxels, "single-cube")
        val structure = OriginalStructureCompiler().compile(recipe)
        val built = NativePacketBuilder("building:unit").also {
            NativeOriginalPackets().append(it, structure, NativeStructurePlacement(BlockPoint(0.0, 0.0, 0.0)), state)
        }.build()
        val result = StaticVoxelBaker.bakeOwner(packetSource(built), splitQuadrants = false)
        assertEquals(1, result.meshes.size)
        val mesh = result.meshes.single()
        assertEquals(6, mesh.faceCount)
        assertEquals(24, mesh.vertexCount)
        assertEquals(36, mesh.indexCount)

        // Compare every emitted triangle's positions, UVs, and outward winding against CuboidGeometry.create()
        val ref = CuboidGeometry.create()
        val refPos = ref.positions()
        val refNorm = ref.normals()
        val refUv = checkNotNull(ref.textureCoordinates())
        val vFloats = mesh.vertexData.duplicate().order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        val iShorts = mesh.indexData.duplicate().order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()

        for (tri in 0 until 12) {
            for (corner in 0..2) {
                val refVert = tri * 3 + corner
                val bakedVert = iShorts.get(refVert).toInt() and 0xffff
                val bo = bakedVert * 16
                assertEquals("tri $tri corner $corner x", refPos.get(refVert * 3) + 3f, vFloats.get(bo), 1e-5f)
                assertEquals("tri $tri corner $corner y", refPos.get(refVert * 3 + 1) + 5f, vFloats.get(bo + 1), 1e-5f)
                assertEquals("tri $tri corner $corner z", refPos.get(refVert * 3 + 2) - 7f, vFloats.get(bo + 2), 1e-5f)
                assertEquals("tri $tri corner $corner u", refUv.get(refVert * 2), vFloats.get(bo + 7), 1e-5f)
                assertEquals("tri $tri corner $corner v", refUv.get(refVert * 2 + 1), vFloats.get(bo + 8), 1e-5f)
                assertEquals("tri $tri corner $corner srcNx", refNorm.get(refVert * 3), vFloats.get(bo + 13), 1e-5f)
                assertEquals("tri $tri corner $corner srcNy", refNorm.get(refVert * 3 + 1), vFloats.get(bo + 14), 1e-5f)
                assertEquals("tri $tri corner $corner srcNz", refNorm.get(refVert * 3 + 2), vFloats.get(bo + 15), 1e-5f)
            }
        }
    }

    @Test fun exposedFaceMaskCullsInteriorFacesAndMergesDifferentBaseColorsSharingTexture() {
        val state = NativeSurfaceState()
        // Two adjacent opaque cubes of DIFFERENT wood colors sharing the PLANKS texture:
        // Total 12 faces -> 2 internal contacting faces culled -> exactly 10 faces in ONE merged mesh!
        val voxels = listOf(
            RenderVoxel(0.0, 0.0, 0.0, "wood", 0, "minecraft:oak_planks"),
            RenderVoxel(1.0, 0.0, 0.0, "wood", 1, "minecraft:spruce_planks"),
        )
        val recipe = BuildingPreparation.staticStructure(voxels, "pair")
        val structure = OriginalStructureCompiler().compile(recipe)
        val built = NativePacketBuilder("building:pair").also {
            NativeOriginalPackets().append(
                it, structure, NativeStructurePlacement(BlockPoint(0.0, 0.0, 0.0)), state,
                cubeContacts = voxels, memberVoxels = voxels,
            )
        }.build()
        // Original had 2 separate packets (oak + spruce).
        assertEquals(2, built.world!!.packets.size)
        val result = StaticVoxelBaker.bakeOwner(packetSource(built), splitQuadrants = false)
        assertEquals(2, result.consumed.size)
        assertEquals(1, result.meshes.size)
        assertEquals(10, result.meshes.single().faceCount)
        assertEquals(40, result.meshes.single().vertexCount)
        assertEquals(60, result.meshes.single().indexCount)
    }

    @Test fun ninetyDegreeRotationPreservesObjectSpaceSourceNormalWhileRotatingWorldPositionAndTangent() {
        val state = NativeSurfaceState()
        val voxels = listOf(RenderVoxel(1.0, 0.0, 0.0, "stone", 0, "minecraft:stone"))
        val recipe = BuildingPreparation.staticStructure(voxels, "rot")
        val structure = OriginalStructureCompiler().compile(recipe)
        val built = NativePacketBuilder("building:rot").also {
            NativeOriginalPackets().append(
                it, structure, NativeStructurePlacement(BlockPoint(0.0, 0.0, 0.0), rotationY = Math.PI / 2), state,
            )
        }.build()
        val result = StaticVoxelBaker.bakeOwner(packetSource(built), splitQuadrants = false)
        val mesh = result.meshes.single()
        val v = mesh.vertexData.duplicate().order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        // Face 0 has object-space sourceNormal (+1, 0, 0), rotated +90deg around Y -> world normal (0, 0, -1),
        // center at (0, 0, -1), so face 0 sits at z = -1.5.
        assertEquals(1f, v.get(13), 1e-5f)
        assertEquals(0f, v.get(14), 1e-5f)
        assertEquals(0f, v.get(15), 1e-5f)
        assertTrue(abs(v.get(2) - (-1.5f)) < 1e-4f)
    }

    @Test fun animatedBuildingsAreNeverBaked() {
        val state = NativeSurfaceState()
        val voxels = listOf(RenderVoxel(0.0, 0.0, 0.0, "stone", 0, "minecraft:stone"))
        val recipe = BuildingPreparation.staticStructure(voxels, "anim")
        val structure = OriginalStructureCompiler().compile(recipe)
        val built = NativePacketBuilder("building:anim", constructionWaveForMember = { 1 }).also {
            NativeOriginalPackets().append(it, structure, NativeStructurePlacement(BlockPoint(0.0, 0.0, 0.0)), state)
        }.build()
        val result = StaticVoxelBaker.bakeOwner(packetSource(built), splitQuadrants = false)
        assertTrue(result.consumed.isEmpty())
        assertTrue(result.meshes.isEmpty())
    }
}
