package com.blockcolc.world.filament

import com.blockcolc.world.*
import com.blockcolc.world.generation.CuboidGeometry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.FloatBuffer

class SettlementDrawsTest {
    private fun building(index: Int, x: Int = index, count: Int = 1,
                         material: NativeRenderMaterial = NativeRenderMaterial(), animated: Boolean = false,
                         width: Double = 1.0, cast: Boolean = true, receive: Boolean = true,
                         hasAux: Boolean = true): NativePacketSource {
        val wave: ((Int) -> Int)? = if (animated) ({ _: Int -> 1 }) else null
        val builder = NativePacketBuilder("building:$index", constructionWaveForMember = wave)
        val transforms = FloatBuffer.wrap(FloatArray(16 * count) {
            when (it % 16) {
                0, 5, 10, 15 -> 1f
                12 -> x.toFloat()
                else -> 0f
            }
        })
        builder.add(CuboidGeometry.create(width), material, transforms, aux = if (!hasAux) null else FloatBuffer.wrap(FloatArray(count * 4) { if (it % 4 == 0) index.toFloat() else 0f }),
            castShadow = cast, receiveShadow = receive, sourceMember = { it })
        return builder.build()
    }

    private fun input(s: NativePacketSource) = PacketSource(
        JSONObject(), checkNotNull(s.world), s.geometryKeys, s.surfaces,
        SourceLighting(1f, listOf(0f, 0f, 0f), emptyList(), false, emptyList()), s.footprint, null, emptyMap(),
        null, null, 1.0, emptyList(), nativePixels = s.textures.withIndex().associate { it.index to it.value },
        nativeBindings = s.bindings, nativeOwner = s.owner, constructionSlices = s.constructionSlices,
    )

    @Test fun exactRowsBoundsAndLocalOwnerReplacement() {
        val owners = List(17) { building(it) }
        val sources = owners.map(::input)
        val plan = SettlementDraws.Plan().apply { plan(sources) }
        val draws = sources.map { it.world.packets.single() }
        assertEquals(14, draws.count(plan::isFollower))
        val batch = checkNotNull(plan.batch(draws[0]))
        val bytes = batch.upload()
        assertEquals(8 * 96, bytes.remaining())
        for (i in 0..7) {
            assertEquals(i.toFloat(), bytes.getFloat(i * 96 + 48), 0f)
            assertEquals(i.toFloat(), bytes.getFloat(i * 96 + 80), 0f)
            val original = sources[i].world.instanceRows(draws[i])
            for (j in 0 until 96) assertEquals(original.get(j), bytes.get(i * 96 + j))
        }
        assertEquals(draws[0].bounds.min.x, batch.bounds.min.x, 0f)
        assertEquals(draws[7].bounds.max.x, batch.bounds.max.x, 0f)
        assertEquals(owners.take(8), SettlementDraws.expand(plan.groups, listOf(owners[4]), owners))
        val fresh = building(0, x = 21)
        val next = listOf(fresh) + owners.drop(1)
        assertEquals(next.take(8) + owners.last(), SettlementDraws.expand(plan.groups, listOf(fresh, owners.last()), next))
        assertNull(plan.batch(draws.last()))
    }

    @Test fun refreshingARealFollowerRebuildsItsBatchFromFreshRowsWithoutRewritingTheOtherCohort() {
        val originals = List(16) { building(it) }
        val initial = SettlementDraws.Plan().apply { plan(originals.map(::input)) }
        val edited = building(5,x = 19)
        val all = originals.toMutableList().apply { set(5,edited) }
        val next = SettlementDraws.expand(initial.groups,listOf(edited),all).map(::input)
        val fresh = SettlementDraws.Plan().apply { rebuild(initial.groups,next) }
        val draws = next.map { it.world.packets.single() }
        val merged = checkNotNull(fresh.batch(draws.first()))
        assertEquals(8,merged.rows)
        assertEquals(19f,merged.upload().getFloat(5*96+48),0f)
        assertTrue(fresh.isFollower(draws[5]))
        assertEquals(all.take(8),SettlementDraws.expand(fresh.groups,listOf(edited),all))
        assertFalse("Only staged memberships can replace the old ones",fresh.groups.containsKey("building:8"))
        assertEquals(16,initial.groups.size)
    }

    @Test fun rebuildKeepsSmallCohortsSeparateAndDropsChangedAnimationOrMaterial() {
        val original = List(16) { building(it) }
        val initial = SettlementDraws.Plan().apply { plan(original.map(::input)) }
        val updated = original.toMutableList().apply {
            set(1,building(1,animated=true))
            set(3,building(3,material=NativeRenderMaterial(transparent=true)))
        }
        val next = updated.map(::input)
        val rebuilt = SettlementDraws.Plan().apply { rebuild(initial.groups,next) }
        assertEquals(setOf("building:0","building:2","building:4","building:5","building:6","building:7"),rebuilt.groups["building:0"])
        assertEquals(initial.groups["building:8"],rebuilt.groups["building:8"])
        assertFalse(rebuilt.groups.containsKey("building:1"))
        assertFalse(rebuilt.groups.containsKey("building:3"))
        val first = next.first().world.packets.single()
        assertEquals(6,checkNotNull(rebuilt.batch(first)).rows)
    }

    @Test fun rowLimitAndAtomicBoundaries() {
        val sources = List(8) { input(building(it, count = 256)) }
        val plan = SettlementDraws.Plan().apply { plan(sources) }
        val draws = sources.map { it.world.packets.single() }
        assertEquals(6, draws.count(plan::isFollower))
        assertEquals(listOf(1024, 1024), draws.mapNotNull(plan::batch).map { it.rows })
    }

    @Test fun excludesAnimatedTransparentDissimilarAndFarParts() {
        val owners = listOf(
            building(0, animated = true), building(1, animated = true),
            building(2, material = NativeRenderMaterial(transparent = true)),
            building(3, material = NativeRenderMaterial(transparent = true)),
            building(4, material = NativeRenderMaterial(roughness = .2f)),
            building(5, x = 230), building(6), building(7),
            building(8, material = NativeRenderMaterial(alphaCutoff = .5f)),
            building(9, material = NativeRenderMaterial(alphaCutoff = .5f)),
        )
        val sources = owners.map(::input)
        assertTrue(sources[0].constructionSlices.isNotEmpty())
        val plan = SettlementDraws.Plan().apply { plan(sources) }
        assertEquals(setOf("building:6", "building:7"), plan.groups.keys)
        assertSame(owners.first(), SettlementDraws.expand(plan.groups, listOf(owners.first()), owners).single())
    }

    @Test fun followerOnlyFailureAndRetryKeepNeighboursAndVersionsCorrect() {
        val sources = List(16) { building(it) }
        val plan = SettlementDraws.Plan().apply { plan(sources.map(::input)) }
        val edited = building(5, x = 19)
        val updated = sources.toMutableList().apply { set(5, edited) }
        val staged = SettlementDraws.expand(plan.groups, listOf(edited), updated)
        val freed = mutableListOf<String>()
        val owners = OwnerResources(sources.associate {
            it.owner to if (it.owner in setOf("building:0", "building:8")) listOf("pre:" + it.owner) else emptyList()
        }) { freed += it }
        val before = owners.snapshot()
        val old = staged.associate { it.owner to checkNotNull(owners.token(it.owner)) }
        assertTrue(before.getValue(edited.owner).isEmpty())
        assertEquals(8, old.size)
        assertThrows(IllegalStateException::class.java) {
            owners.replaceMany(old, { id, draws ->
                draws += "stage:$id"
                if (id == edited.owner) error("injected failure")
            }, { _, _ -> fail("must not publish partial geometry") })
        }
        assertEquals(before, owners.snapshot())
        assertTrue(old.all { (id, token) -> owners.token(id) == token })
        assertEquals(6, freed.size)
        assertTrue(freed.all { it.startsWith("stage:") })
        val result = owners.replaceMany(old, { id, draws ->
            val item = staged.single { it.owner == id }
            val world = checkNotNull(item.world)
            val x = world.instanceRows(world.packets.single()).getFloat(48)
            draws += "$id@$x"
        }, { previous, next ->
            assertEquals(1, previous.values.flatten().size)
            assertEquals(8, next.values.flatten().size)
        })
        assertTrue(result.accepted)
        assertEquals(listOf("building:5@19.0"), owners.snapshot()[edited.owner])
        assertEquals("pre:building:0", freed.last())
        assertTrue(old.all { (id, token) -> owners.token(id) != token })
        assertEquals(before["building:8"], owners.snapshot()["building:8"])
        assertFalse(owners.replaceMany(old, { _, _ -> fail() }, { _, _ -> fail() }).accepted)
        owners.close()
    }

    @Test fun requiresEqualGeometrySamplerEnvironmentAndShadowSemantics() {
        val matte = NativeRenderMaterial()
        fun image(color: Int, filtering: Float = 4f) = NativePixelTexture(
            1, 1, java.nio.ByteBuffer.wrap(byteArrayOf(color.toByte(), 9, 10, -1)), anisotropy = filtering,
        )
        val sources = listOf(
            building(0), building(1), building(2, width = .5),
            building(3, cast = false), building(4, receive = false),
            building(5, material = matte.copy(environment = NativeMaterialBinding(nightEmissionMaximum = .3f))),
            building(6, material = matte.copy(texture = image(8))),
            building(7, material = matte.copy(texture = image(9))),
            building(8, material = matte.copy(texture = image(8))),
            building(9, material = matte.copy(texture = image(8))),
            building(10, material = matte.copy(texture = image(8, 2f))),
            building(11, material = matte.copy(texture = image(9))),
            building(12, material = matte.copy(depthTest = false)),
            building(13, material = matte.copy(depthTest = false)),
            building(14, material = matte.copy(depthWrite = false)),
            building(15, material = matte.copy(depthWrite = false)),
        ).map(::input)
        val plan = SettlementDraws.Plan().apply { plan(sources) }
        assertEquals(setOf("building:0", "building:1", "building:8", "building:9"), plan.groups.keys)
        assertEquals(listOf(1, 9), sources.indices.filter { plan.isFollower(sources[it].world.packets.single()) })
    }

    @Test fun identicalUnmarkedAndOccludedGeometryCannotShareVoxelShaderFlags() {
        val sources = List(8) { input(building(it, hasAux = it % 2 == 0)) }
        val draws = sources.map { it.world.packets.single() }
        val plan = SettlementDraws.Plan().apply { plan(sources) }
        assertEquals(listOf(4, 4), draws.mapNotNull(plan::batch).map { it.rows })
        assertEquals(listOf(0, 1), draws.indices.filterNot { plan.isFollower(draws[it]) })
        for (batch in draws.mapNotNull(plan::batch)) {
            assertEquals(1, batch.parts.map { it.draw.auxChannels }.distinct().size)
        }
    }

    @Test fun densePanoramaRequiresBothKindsOfHeadroom() {
        val dense = SettlementDraws.Allowance.DENSE
        val regular = SettlementDraws.Allowance.REGULAR
        val bytes = 64L * 1024 * 1024
        assertEquals(regular, SettlementDraws.allowance(0, 2047))
        assertEquals(dense, SettlementDraws.allowance(0, 2048))
        assertEquals(dense, SettlementDraws.allowance(bytes - dense.bytes, 30_000 - dense.packets))
        assertEquals(regular, SettlementDraws.allowance(bytes - dense.bytes + 1, 2048))
        assertEquals(regular, SettlementDraws.allowance(0, 30_000 - dense.packets + 1))
        assertNull(SettlementDraws.allowance(bytes - regular.bytes + 1, 2048))
        assertNull(SettlementDraws.allowance(0, 30_000 - regular.packets + 1))
    }

    @Test fun densePanoramaPairsRespectModesAndLeaveOriginalDrawsIntact() {
        val all = List(512) { i -> input(building(i, x = i * 80)) }
        val plan = SettlementDraws.Plan().apply { plan(all) }
        val tier = SettlementDraws.Allowance.DENSE
        fun select(budget: SettlementDraws.Allowance?) = SettlementDraws.panorama(plan, all, budget) {
            it.getFloat(80).toInt() / 2
        }
        assertTrue(select(null).isEmpty())
        assertTrue(select(SettlementDraws.Allowance.REGULAR).isEmpty())
        val pairs = select(tier)
        assertEquals(256, pairs.size)
        for (pair in pairs) {
            assertEquals(2, pair.rows)
            val src = pair.parts.first()
            val bytes = pair.upload()
            assertEquals(src.source.world.instanceRows(src.draw).getFloat(80), bytes.getFloat(80), 0f)
            assertEquals(bytes.getFloat(80) + 1, bytes.getFloat(176), 0f)
            assertTrue(pair.parts.all { !plan.isFollower(it.draw) && plan.batch(it.draw) == null })
        }
        assertTrue(pairs.sumOf { it.rows * 96 } <= tier.bytes && pairs.size <= tier.packets)
    }

    @Test fun panoramaPreservesNearRowsUsesSeparateNormalModesAndHonoursBudget() {
        val all = List(560) { i ->
            input(building(i, x = i * 80, count = if (i == 554) 129 else 96,
                animated = i == 555, receive = i != 556, cast = i != 557,
                material = NativeRenderMaterial(transparent = i == 558, flipY = i == 559)))
        }
        val plan = SettlementDraws.Plan().apply { plan(all) }
        val selected = SettlementDraws.panorama(plan, all) { rows -> rows.getFloat(80).toInt() % 2 }
        assertTrue(selected.isNotEmpty())
        assertTrue(selected.size <= SettlementDraws.MAX_PANORAMA_PACKETS)
        assertTrue(selected.sumOf { it.rows * 96 } <= SettlementDraws.MAX_PANORAMA_BYTES)
        val seen = mutableSetOf<String>()
        for (batch in selected) {
            assertTrue(batch.rows <= 1024)
            val joined = batch.upload()
            val mode = joined.getFloat(80).toInt() % 2
            for ((source, draw) in batch.parts) {
                assertFalse(plan.isFollower(draw))
                assertNull(plan.batch(draw))
                assertTrue(seen.add(draw.owner))
                assertTrue(draw.owner.removePrefix("building:").toInt() < 554)
                val individual = source.world.instanceRows(draw)
                assertEquals(mode, individual.getFloat(80).toInt() % 2)
                while (individual.hasRemaining()) assertEquals(individual.get(), joined.get())
            }
            assertFalse(joined.hasRemaining())
        }
        assertTrue(seen.size < 554)
        assertTrue(plan.groups.isEmpty())
        val camera = SettlementDraws.PanoramaBounds(selected.map { it.bounds })
        assertTrue(camera.fits(doubleArrayOf(22000.0,0.0,0.0), 80000.0, 40.0, 1.0, .1, 160000.0, false))
        assertFalse(camera.fits(doubleArrayOf(22000.0,0.0,0.0), 100.0, 40.0, 1.0, .1, 160000.0, true))
        assertFalse(camera.fits(doubleArrayOf(22000.0,0.0,0.0), 80000.0, 40.0, .3, .1, 160000.0, true))
        assertFalse(camera.fits(doubleArrayOf(22000.0,0.0,0.0), 80000.0, 40.0, 1.0, 70000.0, 160000.0, true))
    }

    @Test fun denseArrivalMayRetainButNeverEnterAndManualZoomKeepsOriginalGate() {
        val bounds = SettlementDraws.PanoramaBounds(listOf(
            Bounds(Point3(-100f, 0f, 0f), Point3(100f, 0f, 0f))))
        val target = doubleArrayOf(0.0, 0.0, 0.0)
        fun fits(distance: Double, active: Boolean, opening: Boolean) =
            bounds.fits(target, distance, 60.0, 1.0, .1, 500.0, active, opening)
        assertTrue(fits(80.0, active = true, opening = true))
        assertFalse(fits(80.0, active = false, opening = true))
        assertFalse(fits(80.0, active = true, opening = false))
        assertFalse(fits(70.0, active = true, opening = true))
        assertFalse(fits(500.0, active = true, opening = true))
        assertTrue(fits(140.0, active = false, opening = false))
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0), target, 0.0)
    }

    @Test fun farGroupingUsesHysteresisWithoutMovingTheCamera() {
        val bounds = SettlementDraws.PanoramaBounds(listOf(
            Bounds(Point3(-100f, 0f, 0f), Point3(100f, 0f, 0f))))
        val target = doubleArrayOf(0.0, 0.0, 0.0)
        fun eligible(distance: Double, active: Boolean) = bounds.fits(target, distance, 60.0, 1.0, .1, 500.0, active)
        assertTrue(eligible(140.0, false))
        assertTrue(eligible(117.0, true))
        assertFalse(eligible(117.0, false))
        assertFalse(eligible(100.0, true))
        assertFalse(eligible(450.0, true))
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0), target, 0.0)
    }
}
