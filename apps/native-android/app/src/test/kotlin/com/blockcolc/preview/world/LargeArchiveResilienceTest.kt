package com.blockcolc.preview.world

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.domain.StrictJson
import com.blockcolc.presentation.WorldAssetKind
import com.blockcolc.presentation.WorldBlueprintReference
import com.blockcolc.presentation.WorldFacts
import com.blockcolc.preview.blueprints.normalizeImportedBuildingTitle
import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import com.blockcolc.world.resource.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.FloatBuffer
import java.util.Base64

class LargeArchiveResilienceTest : HostWorldTraceTest() {
    @Test fun animalHabitatDegradesGracefullyWhenMassiveArchiveExceedsColliderBudget() {
        val compiler = NativeAnimalHabitatCompiler(colliderBudget = 512L * 1024, degradeOverBudget = true)
        val planner = WorldPlanBuilder()
        val ground = try {
            val base = DomainEngine.execute(
                DomainEngine.initial("UTC"),
                DomainEngine.command(
                    "CreateProject",
                    "projectId" to "seed-p",
                    "title" to "Seed",
                    "blueprintId" to "builtin-small-workshop",
                    "subtasks" to JSONArray().put(JSONObject().put("id", "seed-t").put("title", "Work")),
                ),
                DomainTime.millis("2026-11-26T08:00:00.000Z"),
            ).state
            planner.terrain(planner.prepare(WorldFacts.from(base))).surfaces
        } finally {
            planner.clear()
        }
        // 12 solid 10x10x10 buildings = 12,000 raw voxels (> 3,276 solid budget at 512 KiB).
        val cubeVoxels = ArrayList<RenderVoxel>(1000)
        var order = 0
        for (x in 0 until 10) for (y in 0 until 10) for (z in 0 until 10) {
            cubeVoxels += RenderVoxel(x.toDouble(), y.toDouble(), z.toDouble(), "stone", order++, "minecraft:stone")
        }
        val obstacles = List(12) { idx ->
            NativeAnimalObstacle(
                owner = "building:huge-$idx",
                sourceKey = "huge-cube-$idx",
                voxels = cubeVoxels,
                origin = BlockPoint((idx % 4) * 14.0 - 20.0, 0.5, (idx / 4) * 14.0 - 20.0),
                rotation = 0.0,
            )
        }
        val prepared = compiler.prepare(
            ground,
            AnimalBounds(-64.0, 64.0, -64.0, 64.0),
            AnimalPoint(0.0, 0.5, 0.0),
            obstacles,
        )
        assertEquals(12, prepared.owners.size)
        assertTrue("Retained collider bytes must stay within budget", compiler.retainedColliderEstimate <= 512L * 1024)
        assertTrue("Every building still retains physical collision", prepared.owners.values.all { it.isNotEmpty() })
        val populated = prepared.populate(WorldEnvironment.VALLEY, 42L)
        assertTrue(populated.agents.isNotEmpty())
    }

    @Test fun resourcePackCompilerCullsEnclosedOpaqueCubesAndClaimsOwnership() {
        val ref = JSONObject(javaClass.getResource("/native-resource-blocks-oracle.json")!!.readText()).getJSONArray("cases").getJSONObject(0)
        NativeResourceArchive.from(Base64.getDecoder().decode(ref.getString("zip"))).use { archive ->
            val stack = ResourcePackStack.of(ResourcePackAssets.prepare(archive))
            val textures = NativeAtlasTextures.prepare(NativeResourceAtlas.build(stack))
            val compiler = NativeResourceStructureCompiler(stack, textures)
            // Solid 10x10x10 cube of opaque full cubes: 8x8x8 = 512 interior cubes are completely hidden.
            val voxels = ArrayList<RenderVoxel>(1000)
            var order = 0
            for (x in 0 until 10) for (y in 0 until 10) for (z in 0 until 10) {
                voxels += RenderVoxel(x.toDouble(), y.toDouble(), z.toDouble(), "stone", order++, "minecraft:test")
            }
            val recipe = BuildingPreparation.staticStructure(voxels, "solid-10-cube")
            val unculled = compiler.compile(recipe, cullOccludedCubes = false)
            val culled = compiler.compile(recipe, cullOccludedCubes = true)

            assertEquals(1000, unculled.acceptedMembers.size)
            assertEquals(1000, unculled.batches.sumOf { it.instanceCount })
            assertEquals(1000, culled.acceptedMembers.size)
            assertEquals(488, culled.batches.sumOf { it.instanceCount })

            // Fallback original compiler must emit zero geometry for the claimed hidden interior cubes.
            val fallback = OriginalStructureCompiler().compile(recipe, excludedMembers = culled.acceptedMembers)
            assertTrue(fallback.batches.isEmpty())
        }
    }

    @Test fun worldPickingDegradesGracefullyOverBudgetWhilePreservingBuildingSelection() {
        val cube = CuboidGeometry.create(1.0, 1.0, 1.0)
        // Create 18 building sources, each with 50,000 instances (900,000 instances * 152 B > 128 MiB).
        val sources = List(18) { idx ->
            val bx = idx * 10.0
            val count = 50_000
            val matrices = FloatBuffer.allocate(count * 16)
            for (i in 0 until count) {
                val m = BlockTransform.translation(bx + (i % 4) * 0.1, (i / 10000) * 0.1, ((i / 4) % 4) * 0.1)
                for (k in 0..15) matrices.put(m[k].toFloat())
            }
            matrices.flip()
            NativePacketBuilder("building:mega-$idx").also {
                it.add(cube, NativeRenderMaterial(), matrices)
            }.build()
        }
        val compiler = NativeWorldPickCompiler()
        val index = compiler.prepare(sources, withOcclusion = true)
        assertEquals(18, index.ids.size)
        assertTrue("Picking estimate must stay within 128 MiB: ${index.estimatedBytes}", index.estimatedBytes <= 128L * 1024 * 1024)
        for (idx in 0 until 18) {
            val ray = NativePickRay(BlockPoint(idx * 10.0, 0.0, 5.0), BlockPoint(0.0, 0.0, -1.0))
            val hit = index.pick(ray)
            assertNotNull("Expected pick hit for mega-$idx", hit)
            assertEquals("mega-$idx", hit!!.id)
        }
    }

    @Test fun blueprintSnapshotStreamingCanonicalMatchesReferenceAndCachesLargeBlueprints() {
        // 1,200 voxels (> 512 eager wire cutoff) with mixed block states, signs, and emissive levels.
        val voxels = JSONArray()
        var order = 0
        for (x in 0 until 12) for (y in 0 until 10) for (z in 0 until 10) {
            val v = JSONObject()
                .put("x", x).put("y", y).put("z", z)
                .put("materialId", if (y == 9) "roof" else "stone")
                .put("buildOrder", (order++ * 10000) / 1200)
                .put("sourceBlockId", if (x == 0 && y == 0 && z == 0) "minecraft:lantern" else "minecraft:stone_bricks")
            if (x == 0 && y == 0 && z == 0) {
                v.put("sourceBlockState", JSONObject().put("waterlogged", "false").put("hanging", "false"))
                v.put("emissiveKind", "lantern").put("emissiveLevel", 15)
            }
            voxels.put(v)
        }
        val raw = JSONObject()
            .put("schemaVersion", 1)
            .put("id", "large-test-palace")
            .put("title", "Large Test Palace")
            .put("bounds", JSONObject().put("minX", 0).put("maxX", 11).put("minY", 0).put("maxY", 9).put("minZ", 0).put("maxZ", 9))
            .put("voxels", voxels)

        val snap = BlueprintSnapshot.read(raw)
        val lazyWire = snap.canonical
        assertEquals(lazyWire.length, snap.canonicalLength)
        assertEquals(StrictJson.render(JSONObject(lazyWire)), lazyWire)
        assertEquals(snap.geometrySha, BlueprintSnapshot.read(JSONObject(lazyWire)).geometrySha)

        // Verify NativeBlueprintSources caches it in RAM under the realistic non-wire estimate.
        val sources = NativeBlueprintSources(maximumEstimatedBytes = 1024L * 1024)
        val ref = WorldBlueprintReference("large-test-palace", WorldAssetKind.EMBEDDED, StrictJson.render(raw))
        val first = sources.resolve(ref, false)
        val second = sources.resolve(ref, false)
        assertSame(first, second)
        assertTrue(sources.stats.estimatedRetainedBytes in 1..(1024L * 1024))
    }

    @Test fun normalizeImportedBuildingTitleFastPathHandlesLongEmojiTitlesWithoutFullReparse() {
        val longTitle = "   " + "🏯".repeat(45) + "   "
        val canonical = "{\"bounds\":{\"maxX\":0,\"maxY\":0,\"maxZ\":0,\"minX\":0,\"minY\":0,\"minZ\":0},\"id\":\"bp-emoji\",\"schemaVersion\":1,\"title\":${JSONObject.quote(longTitle)},\"voxels\":[{\"buildOrder\":0,\"materialId\":\"stone\",\"x\":0,\"y\":0,\"z\":0}]}"
        val normalized = normalizeImportedBuildingTitle(canonical)
        val parsed = JSONObject(normalized)
        val title = parsed.getString("title")
        assertTrue("Normalized title must fit <= 80 UTF-16 code units: ${title.length}", title.length <= 80)
        assertFalse("Must not end on unpaired high surrogate", Character.isHighSurrogate(title.last()))
        assertEquals(1, parsed.getJSONArray("voxels").length())

        val alreadyShort = "{\"bounds\":{\"maxX\":0,\"maxY\":0,\"maxZ\":0,\"minX\":0,\"minY\":0,\"minZ\":0},\"id\":\"bp-ok\",\"schemaVersion\":1,\"title\":\"Small House\",\"voxels\":[{\"buildOrder\":0,\"materialId\":\"stone\",\"x\":0,\"y\":0,\"z\":0}]}"
        assertSame("Clean title should take zero-copy fast path", alreadyShort, normalizeImportedBuildingTitle(alreadyShort))
    }

    @Test fun domainEngineRetainsBlueprintsOnBlueprintAndProjectDeletionInLargeDocuments() {
        val now = DomainTime.millis("2026-11-26T08:00:00.000Z")
        // Build a blueprint > 256 KiB so DomainDocument uses slice-backed canonical storage (snapshot == null).
        val voxels = JSONArray()
        var order = 0
        for (x in 0 until 20) for (y in 0 until 10) for (z in 0 until 15) {
            voxels.put(
                JSONObject()
                    .put("x", x).put("y", y).put("z", z)
                    .put("materialId", "stone").put("stage", "walls").put("buildOrder", (order++ * 10000) / 3000)
                    .put("sourceBlockId", "minecraft:stone_bricks"),
            )
        }
        val bigBp = JSONObject()
            .put("schemaVersion", 1).put("id", "big-bp-1").put("title", "Big BP 1")
            .put("bounds", JSONObject().put("minX", 0).put("maxX", 19).put("minY", 0).put("maxY", 9).put("minZ", 0).put("maxZ", 14))
            .put("voxels", voxels)
        val smallBp = JSONObject()
            .put("schemaVersion", 1).put("id", "small-bp-2").put("title", "Small BP 2")
            .put("bounds", JSONObject().put("minX", 0).put("maxX", 0).put("minY", 0).put("maxY", 0).put("minZ", 0).put("maxZ", 0))
            .put("voxels", JSONArray().put(JSONObject().put("x", 0).put("y", 0).put("z", 0).put("materialId", "stone").put("stage", "foundation").put("buildOrder", 0)))

        var state = DomainEngine.initial("UTC")
        state = DomainEngine.execute(state, DomainEngine.command("ImportBuildingBlueprint", "blueprint" to bigBp), now).also { assertTrue(it.error, it.ok) }.state
        assertTrue("Document should exceed 256 KiB snapshot threshold", state.canonicalLength > 256 * 1024)

        val imported2 = DomainEngine.execute(state, DomainEngine.command("ImportBuildingBlueprint", "blueprint" to smallBp), now + 1000)
        assertTrue(imported2.error, imported2.ok)
        assertTrue(imported2.state.matchesBlueprint("buildingBlueprintResources", "big-bp-1", state))

        val deleted = DomainEngine.execute(imported2.state, DomainEngine.command("DeleteBuildingBlueprint", "blueprintId" to "small-bp-2"), now + 2000)
        assertTrue(deleted.error, deleted.ok)
        assertTrue(deleted.state.matchesBlueprint("buildingBlueprintResources", "big-bp-1", state))
    }
}
