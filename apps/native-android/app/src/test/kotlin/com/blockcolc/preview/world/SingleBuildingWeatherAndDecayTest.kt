package com.blockcolc.preview.world

import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.WorldFacts
import com.blockcolc.world.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Verifies Point #8: both Single-Building backdrops (Maquette & Sky) respect
 * real/local/debug weather (including under ocean-island settlement!), debug
 * decay condition, and full restoration when debug overrides are turned off. */
class SingleBuildingWeatherAndDecayTest : HostWorldTraceTest() {
    private val now = DomainTime.millis("2026-11-28T04:00:00.000Z")

    @Test fun maquetteKeepsItsBackdropAndLightSourcesWhileTheModelDimsAtNight() {
        for (dark in listOf(false, true)) for (quality in NativeLightingQuality.entries) {
            fun at(minutes: Int): NativeEnvironmentSample {
                val context = NativeEnvironmentContext("UTC", quality, 8.0, 32.0, 15.0,
                    weather = NativeWeatherOverride(NativeWeatherKind.CLEAR), timeMinutes = minutes)
                return NativeWorldPacketCompiler.maquetteEnvironment(context.sample(now), quality, dark)
            }
            val day = at(720)
            val twilight = at(1070)
            val night = at(0)
            assertEquals(day.lighting.clearColor, night.lighting.clearColor)
            assertEquals(1f, night.surface.nightFactor, 0f)
            assertEquals(if (dark) 1.28f else 1.18f, day.lighting.exposure, 1e-6f)
            assertEquals(.8f, night.lighting.exposure / day.lighting.exposure, 1e-6f)
            for ((type, ratio) in mapOf("DirectionalLight" to .58f, "HemisphereLight" to .67f)) {
                fun strength(frame: NativeEnvironmentSample) = frame.lighting.lights.single { it.type == type }.intensity
                assertEquals(ratio, strength(night) / strength(day), 1e-6f)
                assertTrue(strength(day) > strength(twilight) && strength(twilight) > strength(night))
            }
        }
    }

    private fun oceanWorldWithBuiltProject(): WorldFacts {
        var doc = DomainEngine.initial("Asia/Shanghai")
        doc = DomainEngine.execute(
            doc,
            DomainEngine.command(
                "CreateProject",
                "projectId" to "p1",
                "title" to "海岛工坊",
                "blueprintId" to "builtin-small-workshop",
                "subtasks" to JSONArray().put(JSONObject().put("id", "t1").put("title", "主体")),
            ),
            now,
        ).also { check(it.ok) }.state
        // Complete subtask so building is 100% built (making decay missing blocks & vines visible!)
        doc = DomainEngine.execute(doc, DomainEngine.command("StartFocus", "sessionId" to "s1", "projectId" to "p1", "subtaskId" to "t1", "plannedDurationMs" to 60_000L), now).also { check(it.ok) }.state
        doc = DomainEngine.execute(doc, DomainEngine.command("CompleteFocusEarly", "reportId" to "r1"), now + 10_000L).also { check(it.ok) }.state
        doc = DomainEngine.execute(doc, DomainEngine.command("ConfigureWorldEnvironment", "environmentStyle" to "ocean-island"), now + 20_000L).also { check(it.ok) }.state
        return WorldFacts.from(doc)
    }

    @Test fun singleBuildingSkyAndMaquetteApplyDebugWeatherDecayAndRestoreCleanlyUnderOceanSettlement() {
        val facts = oceanWorldWithBuiltProject()
        val builder = WorldPlanBuilder()
        val compiler = NativeWorldPacketCompiler()
        val id = WorldRequestIdentity("test-db", 0, 1)
        try {
            val normalInputs = NativeAtmosphereInputs(zone = "Asia/Shanghai", ocean = true)
            val normalFacts = normalInputs.sample(now)
            val stormDebug = NativeWorldDebug(enabled = true, weather = NativeDebugWeather.STORM, timeMinutes = 22 * 60, decayAmount = 0.75)
            val stormFacts = stormDebug.project(normalInputs).sample(now)
            val restoredDebug = stormDebug.copy(enabled = false)
            val restoredFacts = restoredDebug.project(normalInputs).sample(now)

            for (backdrop in listOf(SingleBuildingBackdrop.MAQUETTE, SingleBuildingBackdrop.SKY)) {
                val basePlan = builder.terrain(builder.prepare(facts, buildingCondition = null))
                val baseFrame = compiler.prepare(
                    id, basePlan,
                    WorldRenderOptions(now, zone = "Asia/Shanghai", quality = NativeLightingQuality.HIGH, atmosphere = normalFacts, narrative = WorldDisplayNarrative.SINGLE, singleBackdrop = backdrop, singleOwnerId = "p1"),
                )
                assertEquals(true, baseFrame.environmentContext.ocean)

                // Debug storm + night + 75% decay
                val decayPlan = builder.terrain(builder.prepare(facts, buildingCondition = stormDebug.buildingCondition))
                val stormFrame = compiler.prepare(
                    id, decayPlan,
                    WorldRenderOptions(now, zone = "Asia/Shanghai", quality = NativeLightingQuality.HIGH, atmosphere = stormFacts, narrative = WorldDisplayNarrative.SINGLE, singleBackdrop = backdrop, singleOwnerId = "p1"),
                )
                assertTrue("Backdrop $backdrop must adopt thunderstorm precipitation", stormFrame.precipitation.capacity > 0)
                assertTrue("Backdrop $backdrop must adopt thunderstorm flag", stormFrame.scene.environment.storm?.thunderstorm == true)
                assertTrue("Decay must create weathering > 0", decayPlan.input.buildings.first().recipe.weathering > 0.5)
                assertTrue("Decay must add vines", decayPlan.input.buildings.first().recipe.vines.isNotEmpty())
                // Plinth owner identity MUST remain unchanged between normal & decay so GPU performs clean local swap!
                val baseWorldId = baseFrame.scene.sources.first { it.owner == "world" }.ownerIdentity
                val stormWorldId = stormFrame.scene.sources.first { it.owner == "world" }.ownerIdentity
                assertEquals(baseWorldId, stormWorldId)

                // Turn debug OFF -> MUST restore clean building (weathering=0, vines empty) and normal atmosphere!
                assertNull(restoredDebug.buildingCondition)
                val restoredPlan = builder.terrain(builder.prepare(facts, buildingCondition = restoredDebug.buildingCondition))
                val restoredFrame = compiler.prepare(
                    id, restoredPlan,
                    WorldRenderOptions(now, zone = "Asia/Shanghai", quality = NativeLightingQuality.HIGH, atmosphere = restoredFacts, narrative = WorldDisplayNarrative.SINGLE, singleBackdrop = backdrop, singleOwnerId = "p1"),
                )
                assertEquals(0.0, restoredPlan.input.buildings.first().recipe.weathering, 1e-6)
                assertTrue(restoredPlan.input.buildings.first().recipe.vines.isEmpty())
                // Live atmosphere adopting on ocean-island single-building MUST succeed without throwing!
                val adopted = restoredFrame.environmentContext.adopting(stormFacts)
                assertEquals(NativeWeatherKind.RAIN, adopted.project(stormFacts).weather.kind)
                val adoptedBack = adopted.adopting(restoredFacts)
                assertEquals(restoredFacts.weather.kind, adoptedBack.project(restoredFacts).weather.kind)
            }
        } finally {
            compiler.close()
        }
    }

    @Test fun singleBuildingLarge60x1x60ModelFitsInsideDefaultCameraFrustumWithoutClipping() {
        val voxels = JSONArray()
        for (x in listOf(0, 59)) for (z in listOf(0, 59)) {
            voxels.put(JSONObject().put("x", x).put("y", 0).put("z", z).put("materialId", "stone").put("stage", "foundation").put("buildOrder", 0))
        }
        val bigBp = JSONObject().put("schemaVersion", 1).put("id", "big-60").put("title", "大平层")
            .put("bounds", JSONObject().put("minX", 0).put("maxX", 59).put("minY", 0).put("maxY", 0).put("minZ", 0).put("maxZ", 59))
            .put("voxels", voxels)
        var doc = DomainEngine.initial("Asia/Shanghai")
        doc = DomainEngine.execute(
            doc,
            DomainEngine.command(
                "CreateProject",
                "projectId" to "big-p",
                "title" to "大平层项目",
                "blueprintId" to "big-60",
                "importedBlueprint" to bigBp,
                "subtasks" to JSONArray().put(JSONObject().put("id", "t1").put("title", "铺地")),
            ),
            now,
        ).also { check(it.ok) }.state
        val facts = WorldFacts.from(doc)
        val builder = WorldPlanBuilder()
        val compiler = NativeWorldPacketCompiler()
        val id = WorldRequestIdentity("test-db", 0, 1)
        try {
            val plan = builder.terrain(builder.prepare(facts))
            val atmo = NativeAtmosphereInputs(zone = "Asia/Shanghai", ocean = false).sample(now)
            for ((w, h) in listOf(1080 to 920, 750 to 1000)) {
                val aspect = w.toDouble() / h
                val frame = compiler.prepare(
                    id, plan,
                    WorldRenderOptions(now, zone = "Asia/Shanghai", quality = NativeLightingQuality.HIGH, aspect = aspect, atmosphere = atmo, narrative = WorldDisplayNarrative.SINGLE, singleBackdrop = SingleBuildingBackdrop.MAQUETTE, singleOwnerId = "big-p"),
                )
                val nav = NativeWorldNavigation(frame.scene.camera, frame.scene.orbitTargets, aspect)
                for (cx in listOf(-30.0, 30.0)) for (cy in listOf(0.0, 1.0)) for (cz in listOf(-30.0, 30.0)) {
                    val pt = nav.screen(com.blockcolc.world.generation.BlockPoint(cx, cy, cz), w, h)
                    assertNotNull("Corner ($cx,$cy,$cz) must stay visible", pt)
                    val (sx, sy) = pt!!
                    assertTrue("Corner ($cx,$cy,$cz) x=$sx clipped for ${w}x${h}", sx in 0.0..w.toDouble())
                    assertTrue("Corner ($cx,$cy,$cz) y=$sy clipped for ${w}x${h}", sy in 0.0..h.toDouble())
                }
            }
        } finally {
            compiler.close()
        }
    }
}
