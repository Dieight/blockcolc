package com.blockcolc.preview.world

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.domain.StrictJson
import com.blockcolc.presentation.WorldAssetKind
import com.blockcolc.presentation.WorldBlueprintReference
import com.blockcolc.presentation.WorldFacts
import com.blockcolc.presentation.errors.AppErrorCode
import com.blockcolc.presentation.errors.AppErrorMapper
import com.blockcolc.preview.blueprints.normalizeImportedBuildingTitle
import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import com.blockcolc.world.importing.*
import com.blockcolc.world.resource.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.FloatBuffer
import java.util.Base64
import java.util.zip.GZIPOutputStream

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

    private fun seedGround(): TerrainSurfaceTable {
        val planner = WorldPlanBuilder()
        return try {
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
    }

    @Test fun animalHabitatBoundsPeakMemoryBeforeRetainingAndReusesCompactedCacheOnRepeatAndEdit() {
        val ground = seedGround()
        // 24,576 surface-exposed voxels (32x16x48 checkerboard-spaced floors so surface culling leaves all 24,576 intact).
        val voxels = ArrayList<RenderVoxel>(24_576)
        var order = 0
        for (y in 0 until 16) for (x in 0 until 32) for (z in 0 until 48) {
            voxels += RenderVoxel(x.toDouble(), (y * 2).toDouble(), z.toDouble(), "stone", order++, "minecraft:stone")
        }
        assertEquals(24_576, voxels.size)
        val obstacles = List(72) { idx ->
            NativeAnimalObstacle(
                owner = "building:massive-$idx",
                sourceKey = "shared-24576-bp",
                voxels = voxels,
                origin = BlockPoint((idx % 9) * 40.0 - 160.0, 0.5, (idx / 9) * 60.0 - 200.0),
                rotation = 0.0,
            )
        }
        val bounds = AnimalBounds(-512.0, 512.0, -512.0, 512.0)
        val center = AnimalPoint(0.0, 0.5, 0.0)
        val compiler = NativeAnimalHabitatCompiler(colliderBudget = 64L * 1024 * 1024, degradeOverBudget = true)

        var coldChecks = 0
        val cold = compiler.prepare(ground, bounds, center, obstacles) { coldChecks++; false }
        assertEquals(72, cold.owners.size)
        assertTrue("Retained estimate must stay within 64 MiB: ${compiler.retainedColliderEstimate}", compiler.retainedColliderEstimate <= 64L * 1024 * 1024)
        assertTrue("Should keep fine colliders for fitting owners", cold.owners.values.any { it.size > 1 })
        assertTrue("Should compact overflow owners to 1-solid envelopes", cold.owners.values.any { it.size == 1 })
        assertTrue("Every owner must retain collision", cold.owners.values.all { it.isNotEmpty() })

        // Identical hot repeat must reuse previous prepared result with zero rebuild work.
        var hotChecks = 0
        val hot = compiler.prepare(ground, bounds, center, obstacles) { hotChecks++; false }
        assertSame(cold, hot)
        assertTrue("Hot repeat should perform at most 1 entry checkpoint, got $hotChecks", hotChecks <= 1)

        // Incremental edit of 1 extra small owner must reuse all 72 cached (both fine & compacted) owners.
        val tiny = NativeAnimalObstacle(
            owner = "building:tiny-extra",
            sourceKey = "tiny-1",
            voxels = listOf(RenderVoxel(0.0, 0.0, 0.0, "stone", 0, "minecraft:stone")),
            origin = BlockPoint(0.0, 0.5, 0.0),
            rotation = 0.0,
        )
        var warmChecks = 0
        val warm = compiler.prepare(ground, bounds, center, obstacles + tiny) { warmChecks++; false }
        assertEquals(73, warm.owners.size)
        assertTrue("Incremental edit must reuse compacted owners without rebuilding all 55: warmChecks=$warmChecks", warmChecks < 1000)
        val compactedOwner = cold.owners.entries.first { it.value.size == 1 }.key
        assertSame("Unchanged compacted owner solids must be reused by reference", cold.owners[compactedOwner], warm.owners[compactedOwner])

        // Scale-down recovery: when only 2 previously compacted owners remain, they upgrade back to fine colliders.
        val compactedSources = obstacles.filter { cold.owners[it.owner]?.size == 1 }.take(2)
        val recovered = compiler.prepare(ground, bounds, center, compactedSources)
        assertEquals(2, recovered.owners.size)
        assertTrue("Previously compacted owners must upgrade back when budget frees up", recovered.owners.values.all { it.size == 24_576 })
    }

    @Test fun animalSurfaceCullingPreservesPondFloorsAndNonFullBlockBoundaries() {
        // 1. Pond boundary: 40x40, y=0 stone, y=1 stone (walkable pond floor), y=2 water => 4,800 voxels (> 4,000 threshold).
        val pondVoxels = ArrayList<RenderVoxel>(4800)
        var order = 0
        for (x in 0 until 40) for (z in 0 until 40) {
            pondVoxels += RenderVoxel(x.toDouble(), 0.0, z.toDouble(), "stone", order++, "minecraft:stone")
            pondVoxels += RenderVoxel(x.toDouble(), 1.0, z.toDouble(), "stone", order++, "minecraft:stone")
            pondVoxels += RenderVoxel(x.toDouble(), 2.0, z.toDouble(), "accent", order++, "minecraft:water")
        }
        val pondObstacle = NativeAnimalObstacle("building:pond", "pond-40x40", pondVoxels, BlockPoint(0.0, 0.0, 0.0), 0.0)
        val refPond = NativeAnimalHabitatCompiler(degradeOverBudget = false).obstacle(pondObstacle)
        val culledPond = NativeAnimalHabitatCompiler(degradeOverBudget = true).obstacle(pondObstacle)
        assertEquals("Pond floor under water must not be culled", refPond.size, culledPond.size)
        val middleStone = culledPond.filter { !it.water && it.walkable && it.minY == 0.5 && it.maxY == 1.5 }
        val topWater = culledPond.filter { it.water && it.minY == 1.5 && it.maxY == 2.5 }
        assertEquals("All 1,600 walkable pond-floor stone tiles must survive", 1600, middleStone.size)
        assertEquals("All 1,600 upper water cells must survive", 1600, topWater.size)

        // 2. Non-full solid boundary: 40x40, y=0 stone, y=1 stone, y=2 slabs / stairs / fences => 4,800 voxels.
        val slabVoxels = ArrayList<RenderVoxel>(4800)
        order = 0
        for (x in 0 until 40) for (z in 0 until 40) {
            slabVoxels += RenderVoxel(x.toDouble(), 0.0, z.toDouble(), "stone", order++, "minecraft:stone")
            slabVoxels += RenderVoxel(x.toDouble(), 1.0, z.toDouble(), "stone", order++, "minecraft:stone")
            slabVoxels += when ((x + z) % 4) {
                0 -> RenderVoxel(x.toDouble(), 2.0, z.toDouble(), "plank", order++, "minecraft:oak_slab", mapOf("type" to "bottom"))
                1 -> RenderVoxel(x.toDouble(), 2.0, z.toDouble(), "plank", order++, "minecraft:oak_slab", mapOf("type" to "top"))
                2 -> RenderVoxel(x.toDouble(), 2.0, z.toDouble(), "plank", order++, "minecraft:oak_stairs", mapOf("facing" to "north", "half" to "bottom", "shape" to "straight"))
                else -> RenderVoxel(x.toDouble(), 2.0, z.toDouble(), "wood", order++, "minecraft:oak_fence", mapOf("north" to "false", "east" to "false", "south" to "false", "west" to "false"))
            }
        }
        val slabObstacle = NativeAnimalObstacle("building:slabs", "slabs-40x40", slabVoxels, BlockPoint(0.0, 0.0, 0.0), 0.0)
        val refSlabs = NativeAnimalHabitatCompiler(degradeOverBudget = false).obstacle(slabObstacle)
        val culledSlabs = NativeAnimalHabitatCompiler(degradeOverBudget = true).obstacle(slabObstacle)
        assertEquals("Stone beneath slabs, stairs, and fences must not be culled", refSlabs.size, culledSlabs.size)
        assertEquals(1600, culledSlabs.count { !it.water && it.walkable && it.minY == 0.5 && it.maxY == 1.5 })

        // 3. Double slab + solid stone interior control: 40x40, y=0 stone, y=1 stone, y=2 double slab => interior y=1 IS safely culled.
        val doubleSlabVoxels = ArrayList<RenderVoxel>(4800)
        order = 0
        for (x in 0 until 40) for (z in 0 until 40) {
            doubleSlabVoxels += RenderVoxel(x.toDouble(), 0.0, z.toDouble(), "stone", order++, "minecraft:stone")
            doubleSlabVoxels += RenderVoxel(x.toDouble(), 1.0, z.toDouble(), "stone", order++, "minecraft:stone")
            doubleSlabVoxels += RenderVoxel(x.toDouble(), 2.0, z.toDouble(), "plank", order++, "minecraft:oak_slab", mapOf("type" to "double"))
        }
        val doubleObstacle = NativeAnimalObstacle("building:double-slab", "double-slab-40x40", doubleSlabVoxels, BlockPoint(0.0, 0.0, 0.0), 0.0)
        val culledDouble = NativeAnimalHabitatCompiler(degradeOverBudget = true).obstacle(doubleObstacle)
        assertEquals("Interior 38x38=1,444 completely sealed stone blocks should be culled", 4800 - 38 * 38, culledDouble.size)
    }

    private fun buildLegalLitematicNbt(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            fun tagHeader(type: Int, name: String) { d.writeByte(type); d.writeUTF(name) }
            d.writeByte(10); d.writeUTF("") // root compound
            tagHeader(3, "Version"); d.writeInt(6)
            tagHeader(3, "MinecraftDataVersion"); d.writeInt(3953)
            tagHeader(10, "Metadata")
            tagHeader(8, "Name"); d.writeUTF("Valid Test Hut")
            d.writeByte(0)
            tagHeader(10, "Regions")
            tagHeader(10, "Main")
            tagHeader(10, "Position")
            tagHeader(3, "x"); d.writeInt(0); tagHeader(3, "y"); d.writeInt(0); tagHeader(3, "z"); d.writeInt(0)
            d.writeByte(0)
            tagHeader(10, "Size")
            tagHeader(3, "x"); d.writeInt(2); tagHeader(3, "y"); d.writeInt(1); tagHeader(3, "z"); d.writeInt(1)
            d.writeByte(0)
            tagHeader(9, "BlockStatePalette"); d.writeByte(10); d.writeInt(3)
            for (name in listOf("minecraft:stone", "minecraft:oak_planks", "minecraft:glass")) {
                tagHeader(8, "Name"); d.writeUTF(name); d.writeByte(0)
            }
            tagHeader(12, "BlockStates"); d.writeInt(1); d.writeLong(0L)
            d.writeByte(0) // end Main
            d.writeByte(0) // end Regions
            d.writeByte(0) // end root
        }
        return out.toByteArray()
    }

    private fun gzipBytes(raw: ByteArray): ByteArray =
        ByteArrayOutputStream().also { GZIPOutputStream(it).use { gz -> gz.write(raw) } }.toByteArray()

    @Test fun blueprintImportDiagnosticsDistinguishNbtBudgetGzipCorruptionAndCorruptNbt() {
        val legalNbt = buildLegalLitematicNbt()
        val legalGzip = gzipBytes(legalNbt)

        // Baseline: legal blueprint parses cleanly.
        val parsed = NativeLitematic.parse(legalGzip.inputStream())
        assertEquals(2, parsed.preview.nonAirBlocks)

        fun mapError(err: NativeLitematicError) = AppErrorMapper.fromBlueprint(err.code, err.diagnostic.name)

        // 1. Trigger list tag quota inside NativeJavaNbt (list length > limits.tags - tags) -> ERR-BP-NBT-LIM.
        val listTagErr = assertThrows(NativeLitematicError::class.java) {
            // Root(1) + Version(2) + DataVersion(3) + Metadata(4) + Name(5) + Regions(6) + Main(7) +
            // Position(8) + x(9) + y(10) + z(11) + Size(12) + x(13) + y(14) + z(15) + BlockStatePalette(16)
            // Then palette list has n=3 (> 17 - 16 = 1), hitting list tag quota require!
            NativeLitematic.parse(legalGzip.inputStream(), NativeLitematicLimits(nbt = NativeNbtLimits(tags = 17)))
        }
        assertEquals(NativeLitematicDiagnostic.NBT_LIMIT_EXCEEDED, listTagErr.diagnostic)
        val listMapped = mapError(listTagErr)
        assertEquals(AppErrorCode.BP_NBT_LIMIT, listMapped.code)
        assertTrue(listMapped.message("zh-CN").endsWith("[ERR-BP-NBT-LIM]"))
        assertTrue(listMapped.message("en").endsWith("[ERR-BP-NBT-LIM]"))

        // 2. Corrupt GZIP trailer CRC32 (flip bit in byte length-6) -> ERR-BP-GZIP-BAD.
        val badCrc = legalGzip.copyOf().also { it[it.size - 6] = (it[it.size - 6].toInt() xor 0x55).toByte() }
        val crcErr = assertThrows(NativeLitematicError::class.java) { NativeLitematic.parse(badCrc.inputStream()) }
        assertEquals("INVALID_GZIP", crcErr.code)
        assertEquals(NativeLitematicDiagnostic.INVALID_GZIP, crcErr.diagnostic)
        val crcMapped = mapError(crcErr)
        assertEquals(AppErrorCode.BP_INVALID_GZIP, crcMapped.code)
        assertTrue(crcMapped.message("zh-CN").endsWith("[ERR-BP-GZIP-BAD]"))
        assertTrue(crcMapped.message("en").endsWith("[ERR-BP-GZIP-BAD]"))

        // 3. Truncated GZIP trailer (drop last 4 bytes) and mid-stream truncation (drop last 20 bytes) -> ERR-BP-GZIP-BAD.
        for (drop in listOf(4, 20)) {
            val truncated = legalGzip.copyOf(legalGzip.size - drop)
            val truncErr = assertThrows(NativeLitematicError::class.java) { NativeLitematic.parse(truncated.inputStream()) }
            assertEquals("drop=$drop", "INVALID_GZIP", truncErr.code)
            assertEquals("drop=$drop", NativeLitematicDiagnostic.INVALID_GZIP, truncErr.diagnostic)
            assertEquals("drop=$drop", AppErrorCode.BP_INVALID_GZIP, mapError(truncErr).code)
        }

        // 4. Control: genuinely corrupted NBT inside a VALID GZIP container -> ERR-BP-NBT-BAD.
        val truncatedValidGzipNbt = gzipBytes(legalNbt.copyOf(legalNbt.size - 10))
        val badNbtErr = assertThrows(NativeLitematicError::class.java) { NativeLitematic.parse(truncatedValidGzipNbt.inputStream()) }
        assertEquals("INVALID_NBT", badNbtErr.code)
        assertEquals(NativeLitematicDiagnostic.INVALID_NBT, badNbtErr.diagnostic)
        val badNbtMapped = mapError(badNbtErr)
        assertEquals(AppErrorCode.BP_INVALID_NBT, badNbtMapped.code)
        assertTrue(badNbtMapped.message("zh-CN").endsWith("[ERR-BP-NBT-BAD]"))
        assertTrue(badNbtMapped.message("en").endsWith("[ERR-BP-NBT-BAD]"))

        // Negative list length inside valid GZIP is malformed NBT (not budget).
        val negList = gzipBytes(byteArrayOf(10, 0, 0, 9, 0, 1, 120, 3, -1, -1, -1, -1, 0))
        val negErr = assertThrows(NativeLitematicError::class.java) { NativeLitematic.parse(negList.inputStream()) }
        assertEquals("INVALID_NBT", negErr.code)
        assertEquals(NativeLitematicDiagnostic.INVALID_NBT, negErr.diagnostic)
        assertEquals(AppErrorCode.BP_INVALID_NBT, mapError(negErr).code)
    }
}
