package com.blockcolc.preview.world

import com.blockcolc.domain.*
import com.blockcolc.presentation.WorldFacts
import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import com.blockcolc.world.resource.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.Base64

class NativeWorldPacketCompilerTest : HostWorldTraceTest() {
    @Test fun lowTierKeepsTheTerrainCellEdgesAndTheSameWorldLayout(){
        val planner=WorldPlanBuilder()
        val optimized=NativeWorldPacketCompiler()
        val original=NativeWorldPacketCompiler(signRasterizer=null,allocator=null,parallel=false,
            staticWorldCache=null,compactGeometry=false)
        try{
            val document=apply(initial(),"ConfigureWorldEnvironment","environmentStyle" to WorldEnvironment.VALLEY.wireValue)
            val world=planner.terrain(planner.prepare(WorldFacts.from(document)))
            val identity=WorldRequestIdentity("terrain-seams.db",0,1)
            val low=options.copy(quality=NativeLightingQuality.LOW)
            val reference=original.prepare(identity,world,low)
            val active=optimized.prepare(identity,world,low)
            assertEquals(reference.spatialKey,active.spatialKey)
            assertEquals(reference.scene.sources.first{it.owner=="world"}.geometryKeys,
                active.scene.sources.first{it.owner=="world"}.geometryKeys)
        }finally{original.close();optimized.close();planner.clear()}
    }
    @Test fun parallelPreparationRetainsEveryPacketAndTheCurrentOwnerReuse() {
        val builder=WorldPlanBuilder();val sequential=NativeWorldPacketCompiler();val parallel=NativeWorldPacketCompiler(parallel=true)
        fun fingerprint(source:NativePacketSource):String {
            val digest=java.security.MessageDigest.getInstance("SHA-256")
            fun text(value:Any?){digest.update(value.toString().toByteArray(Charsets.UTF_8));digest.update(0)}
            text(source.owner);text(source.layer);text(source.geometryKeys);text(source.surfaces)
            source.textures.forEach{ text(it.samplingIdentity) }
            source.world?.let{world->
                text(world.materials)
                for(g in world.geometries){text(g);digest.update(world.section(g.vertex));digest.update(world.section(g.index))}
                for(packet in world.packets){text(packet);digest.update(world.section(packet.instances));packet.aux?.let{digest.update(world.section(it))}}
            }
            return digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        }
        try {
            val world=builder.terrain(builder.prepare(WorldFacts.from(initial())))
            val identity=WorldRequestIdentity("parallel.db",0,1)
            val expected=sequential.prepare(identity,world,options)
            val actual=parallel.prepare(identity,world,options)
            assertEquals(expected.scene.sources.map(::fingerprint),actual.scene.sources.map(::fingerprint))
            assertEquals(expected.scene.camera.metadata().toString(),actual.scene.camera.metadata().toString())
            assertEquals(expected.scene.camera.aspect,actual.scene.camera.aspect,0.0)
            val again=parallel.prepare(identity,world,options)
            for(i in actual.scene.sources.indices)assertSame(actual.scene.sources[i],again.scene.sources[i])
        }finally{parallel.close();sequential.close();builder.clear()}
    }

    @Test fun equivalentSceneryFromANewCacheGenerationRetainsEveryCollisionOwnerAndBirthState(){
        val builder=WorldPlanBuilder();val animals=WorldAnimalPreparation()
        try{
            val state=apply(initial(),"ConfigureWorldEnvironment","environmentStyle" to WorldEnvironment.COAST.wireValue)
            val world=builder.terrain(builder.prepare(WorldFacts.from(state)))
            val first=checkNotNull(animals.prepare(world){false}).first
            val encoded=checkNotNull(SceneryCodec.encode(world.sceneryKey,world.scenery))
            val scenery=checkNotNull(SceneryCodec.decode(world.sceneryKey,encoded))
            assertNotSame(world.scenery,scenery)
            val rebuilt=WorldTerrainPlan(world.input,world.terrain,world.surfaces,world.rewards,world.reuse,world.cacheKey,
                scenery,"different-exclusion-generation",SceneryReuse.PERSISTENT)
            val next=checkNotNull(animals.prepare(rebuilt){false}).first
            assertTrue(first.prepared.owners.size>5)
            assertSame(first.prepared,next.prepared);assertSame(first.initial,next.initial)
            first.prepared.owners.forEach{(owner,solids)->assertSame(owner,solids,next.prepared.owners.getValue(owner))}
        }finally{animals.clear();builder.clear()}
    }
    @Test fun terrainPackAdoptionRetainsMeshAndRestoresOriginalSurfaceTextures(){
        val rows=JSONObject(javaClass.getResource("/native-resource-terrain-oracle.json")!!.readText()).getJSONArray("cases")
        val row=(0 until rows.length()).map{rows.getJSONObject(it)}.first{it.getString("name")=="terrain-gallery"}
        NativeResourceArchive.from(Base64.getDecoder().decode(row.getString("zip"))).use{archive->
            val assets=NativeResourceWorldAssets.prepare(ResourcePackStack.of(ResourcePackAssets.prepare(archive)))
            val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
            try{for((i,environment)in WorldEnvironment.entries.withIndex()){
                val document=apply(initial(),"ConfigureWorldEnvironment","environmentStyle" to environment.wireValue)
                val world=builder.terrain(builder.prepare(WorldFacts.from(document)))
                fun render(resources:NativeResourceWorldAssets?)=compiler.prepare(WorldRequestIdentity("terrain-pack.db",0,i.toLong()),world,options.copy(resources=resources))
                val original=render(null);val originalRoot=original.scene.sources.first{it.owner=="world"}
                val adopted=render(assets);val root=adopted.scene.sources.first{it.owner=="world"}
                val originalChunks=NativePlanarGeometry.terrainChunks(world.terrain,compactOpaqueTops=true,
                    compactFlatOcean=environment==WorldEnvironment.OCEAN)
                val adoptedChunks=NativePlanarGeometry.terrainChunks(world.terrain,compactOpaqueTops=true,
                    compactFlatOcean=false)
                for((kind,tile)in assets.terrain.tiles)if(world.terrain.topIndices(kind).hasRemaining()){
                    assertTrue("$environment $kind",root.textures.any{it.samplingIdentity==tile.texture.samplingIdentity})
                }
                if (environment == WorldEnvironment.OCEAN) {
                    // Built-in ocean batches a single plane. With a pack installed, retain
                    // source cell order for transparency, even if the water texture falls back.
                    val water = TerrainMaterial.WATER
                    fun chunkKeys(chunks: List<NativePlanarGeometry.TerrainChunk>): List<String> {
                        val matrix = java.nio.FloatBuffer.wrap(FloatArray(16) { BlockTransform.IDENTITY[it].toFloat() })
                        return NativePacketBuilder("world").apply {
                            for (chunk in chunks) add(chunk.geometry, NativeRenderMaterial(), matrix)
                        }.build().geometryKeys
                    }
                    val oceanKeys = chunkKeys(originalChunks)
                    val orderedKeys = chunkKeys(adoptedChunks)
                    assertEquals(oceanKeys, originalRoot.geometryKeys.take(oceanKeys.size))
                    assertEquals(orderedKeys, root.geometryKeys.take(orderedKeys.size))
                    val oceanWater = originalChunks.withIndex().filter { !it.value.side && it.value.material == water }.map { oceanKeys[it.index] }
                    val orderedWater = adoptedChunks.withIndex().filter { !it.value.side && it.value.material == water }.map { orderedKeys[it.index] }
                    assertTrue(oceanWater.isNotEmpty() && orderedWater.isNotEmpty())
                    assertNotEquals(oceanWater, orderedWater)
                    val oceanLand = originalChunks.withIndex().filter { it.value.side || it.value.material != water }.map { oceanKeys[it.index] }
                    val orderedLand = adoptedChunks.withIndex().filter { it.value.side || it.value.material != water }.map { orderedKeys[it.index] }
                    assertEquals(oceanLand, orderedLand)

                    fun waterSampling(source: NativePacketSource, chunks: List<NativePlanarGeometry.TerrainChunk>): Set<String> {
                        val packets = requireNotNull(source.world)
                        val indices = chunks.withIndex().filter { !it.value.side && it.value.material == water }.map { it.index }.toSet()
                        return indices.map { idx ->
                            val draw = packets.packets.single { it.geometry == idx }
                            val material = JSONObject(packets.materials[draw.material])
                            assertTrue(material.getBoolean("transparent"))
                            assertEquals(.7, material.getDouble("opacity"), .000001)
                            source.textures[material.getInt("texture")].samplingIdentity
                        }.toSet()
                    }
                    assertEquals(waterSampling(originalRoot, originalChunks), waterSampling(root, adoptedChunks))
                } else {
                    assertEquals(originalRoot.geometryKeys.take(originalChunks.size),root.geometryKeys.take(adoptedChunks.size))
                }
                assertEquals(original.terrainKey,adopted.terrainKey);assertEquals(original.spatialKey,adopted.spatialKey)
                val reused=render(assets);assertSame(root,reused.scene.sources.first{it.owner=="world"})
                val restored=render(null).scene.sources.first{it.owner=="world"}
                assertEquals(originalRoot.geometryKeys,restored.geometryKeys);assertEquals(originalRoot.textures.map{it.samplingIdentity},restored.textures.map{it.samplingIdentity})
            }}finally{compiler.clear();builder.clear()}
        }
    }
    @Test fun externalModelsAdoptThroughTheNormalWorldAndRemovingThePackRestoresOriginalRoutes(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        val blueprint=JSONObject().put("schemaVersion",1).put("id","pack-building").put("title","Pack building")
            .put("bounds",JSONObject().put("minX",0).put("maxX",1).put("minY",0).put("maxY",1).put("minZ",0).put("maxZ",0))
            .put("voxels",JSONArray().put(JSONObject().put("x",0).put("y",0).put("z",0).put("materialId","stone").put("sourceBlockId","minecraft:test").put("stage","foundation").put("buildOrder",0))
                .put(JSONObject().put("x",1).put("y",1).put("z",0).put("materialId","wood").put("sourceBlockId","minecraft:missing").put("stage","walls").put("buildOrder",4000)))
        var document=apply(DomainEngine.initial("UTC"),"CreateProject","projectId" to "a","title" to "A","blueprintId" to "pack-building","importedBlueprint" to blueprint,
            "subtasks" to JSONArray().put(JSONObject().put("id","t-a").put("title","Task A")))
        document=apply(document,"StartFocus","sessionId" to "resource-s","subtaskId" to "t-a","plannedDurationMs" to 1000)
        document=apply(document,"CompleteFocus",at=now+1000)
        document=apply(document,"ReportSubtaskProgress","reportId" to "resource-r","subtaskId" to "t-a","focusSessionIds" to JSONArray(listOf("resource-s")),"progressBasisPoints" to 5000,at=now+1000)
        try{
            val world=builder.terrain(builder.prepare(WorldFacts.from(document)));val owner="building:a"
            assertEquals(2,world.input.buildings.single().recipe.intact.size)
            val ref=JSONObject(javaClass.getResource("/native-resource-blocks-oracle.json")!!.readText()).getJSONArray("cases").getJSONObject(0)
            NativeResourceArchive.from(Base64.getDecoder().decode(ref.getString("zip"))).use{archive->
                val resources=NativeResourceWorldAssets.prepare(ResourcePackStack.of(ResourcePackAssets.prepare(archive)))
                fun render(pack:NativeResourceWorldAssets?)=compiler.prepare(WorldRequestIdentity("resource.db",0,1),world,options.copy(resources=pack))
                val original=render(null);assertFalse(original.scene.sources.flatMap{it.surfaces}.any{it.optics.atlas!=null})
                val adopted=render(resources);val building=adopted.scene.sources.first{it.owner==owner}
                assertTrue(building.surfaces.any{it.optics.atlas!=null});assertTrue(building.world!!.geometries.any{it.vertexPreparation=="atlas-static-v1"})
                val reused=render(resources);for(i in adopted.scene.sources.indices)assertSame(adopted.scene.sources[i],reused.scene.sources[i])
                val restored=render(null);assertFalse(restored.scene.sources.flatMap{it.surfaces}.any{it.optics.atlas!=null})
                assertEquals(original.scene.sources.first{it.owner==owner}.geometryKeys,restored.scene.sources.first{it.owner==owner}.geometryKeys)
                assertEquals(original.spatialKey,restored.spatialKey);assertEquals(original.terrainKey,restored.terrainKey)
            }
        }finally{compiler.clear();builder.clear()}
    }
    private val now=DomainTime.millis("2026-10-25T04:00:00.000Z")
    private val options=WorldRenderOptions(now,"UTC",weather=NativeWeatherOverride(NativeWeatherKind.CLEAR))
    private fun apply(s:DomainDocument,type:String,vararg fields:Pair<String,Any?>,at:Long=now):DomainDocument {
        val result=DomainEngine.execute(s,DomainEngine.command(type,*fields),at);check(result.ok){"$type ${result.error}"};return result.state
    }
    private fun initial():DomainDocument {
        var state=DomainEngine.initial("UTC")
        for(id in listOf("a","b"))state=apply(state,"CreateProject","projectId" to id,"title" to id,"blueprintId" to "builtin-small-workshop",
            "subtasks" to JSONArray().put(JSONObject().put("id","t-$id").put("title","Task $id")))
        return state
    }
    @Test fun sharedAtmosphereChangesOnlyEnvironmentPacketsAndRejectsWrongWorldFacts(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        try{
            val state=initial();val world=builder.terrain(builder.prepare(WorldFacts.from(state)))
            val input=NativeAtmosphereInputs("UTC",world.input.spatial.environment==WorldEnvironment.OCEAN,weather=NativeWeatherOverride(NativeWeatherKind.CLEAR))
            fun render(facts:NativeAtmosphereFacts)=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,
                options.copy(zone=facts.inputs.zone,weather=facts.inputs.weather,coordinates=facts.inputs.coordinates,atmosphere=facts))
            val firstFacts=input.sample(now);val first=render(firstFacts)
            assertSame(firstFacts.weather,first.environment.weather);assertSame(firstFacts.sun,first.environment.sun)
            val stormFacts=input.copy(weather=NativeWeatherOverride(NativeWeatherKind.RAIN,true)).sample(now+60_000)
            val storm=render(stormFacts)
            assertSame(stormFacts.weather,storm.environment.weather)
            for(i in 0..2)assertSame(first.scene.sources[i],storm.scene.sources[i])
            assertNotSame(first.scene.sources[3],storm.scene.sources[3]);assertNotSame(first.scene.sources[4],storm.scene.sources[4])
            assertThrows(IllegalArgumentException::class.java){render(input.copy(ocean=!input.ocean).sample(now))}
            val again=render(stormFacts);for(i in storm.scene.sources.indices)assertSame(storm.scene.sources[i],again.scene.sources[i])
            val debugFacts=NativeWorldDebug(true,NativeDebugWeather.SNOW,0).project(input).sample(now+120_000)
            val debug=render(debugFacts);assertEquals(0,debug.environmentContext.timeMinutes)
            assertEquals(debugFacts.visualTime,debug.environmentContext.atmosphere.visualTime(debugFacts.time))
            for(i in 0..2)assertSame(first.scene.sources[i],debug.scene.sources[i])
            val restoredFacts=NativeWorldDebug().project(input).sample(now+180_000);val restored=render(restoredFacts)
            assertNull(restored.environmentContext.timeMinutes);assertSame(restoredFacts.sun,restored.environment.sun)
            for(i in 0..2)assertSame(first.scene.sources[i],restored.scene.sources[i])
        }finally{compiler.clear();builder.clear()}
    }
    @Test fun visitorsAllowBirdsOntoTheLastChimneyButNeverOpenARouteForWalkers() {
        val sites=List(16){BlockPoint(-160.0+it*10.0,0.0,0.0)}
        for (paper in listOf(false,true)) {
            val layer=GuestHouses.prepare(Neighbourhood(sites,paper),List(sites.size){ VisitorLight(0x557a96,false,false) })
            assertTrue(layer.solids.all { !it.walkable })
            val habitat=NativeAnimalHabitat(AnimalHabitatInput(emptyList(),layer.solids),
                AnimalBounds(-180.0,10.0,-30.0,30.0),AnimalPoint(0.0,0.0,0.0),emptyList())
            val bird=NativeAnimalAgent(1,"finch","bird",AnimalPoint(-4.0,2.0,-.74),0.0,"fly",0.0,1.0)
            val perch=checkNotNull(habitat.dailyLife.perch(bird,listOf(bird),.1))
            assertEquals(-10.0+1.18,perch.x,1e-6)
            assertEquals(4.34,perch.y,1e-6)
            assertEquals(-.74,perch.z,1e-6)
            habitat.dailyLife.replace(PacketOwners.NEIGHBOURS,emptyList())
            assertNull(habitat.dailyLife.perch(bird,listOf(bird),.1))
        }
    }

    @Test fun neighboursAndImmersiveControlsOwnDifferentReplaceableLayers() {
        val builder = WorldPlanBuilder()
        val compiler = NativeWorldPacketCompiler()
        try {
            val world = builder.terrain(builder.prepare(WorldFacts.from(initial())))
            val frame = compiler.prepare(WorldRequestIdentity("test.db", 0, 1L), world,
                options.copy(immersiveInterface = true))
            val owners = frame.scene.sources.map { it.owner }
            for (owner in listOf(PacketOwners.NEIGHBOURS, PacketOwners.INTERFACE,
                    PacketOwners.INTERFACE_READOUT, PacketOwners.INTERFACE_CONTOUR)) {
                assertTrue(owner, PacketOwners.replaceable(owner))
                assertEquals(owner, 1, owners.count { it == owner })
            }
            assertNull(frame.scene.sources.single { it.owner == PacketOwners.NEIGHBOURS }.world)
            assertTrue(frame.neighbourhood.berths.isNotEmpty())
        } finally { compiler.clear(); builder.clear() }
    }

    @Test fun fourActualGeneratedEnvironmentsHaveTerrainRoadsSceneryAndIndependentBuildingOwners(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler();val base=initial()
        for((index,environment)in WorldEnvironment.entries.withIndex()){
            val state=apply(base,"ConfigureWorldEnvironment","environmentStyle" to environment.wireValue)
            val world=builder.terrain(builder.prepare(WorldFacts.from(state)));val frame=compiler.prepare(WorldRequestIdentity("test.db",0,index.toLong()),world,options)
            assertEquals(listOf("world","building:a","building:b",PacketOwners.CLOUDS,PacketOwners.PRECIPITATION,PacketOwners.SKY,PacketOwners.LIGHTNING,PacketOwners.ANIMALS,PacketOwners.INTERIOR,PacketOwners.NEIGHBOURS),frame.scene.sources.map{it.owner});assertTrue(frame.scene.sources.first().world!!.packets.size>10)
            val empty=frame.scene.sources.single{it.owner==PacketOwners.NEIGHBOURS}
            assertNull("An unauthorised visitor contributes no geometry",empty.world)
            val harbour=frame.neighbourhood
            // The user may never enable visitors. A dormant host must not
            // pin the previous terrain or a delayed search over its scenery.
            assertFalse(harbour.paper)
            assertNull(harbour.surfaces)
            assertSame(NativeHousePicks.EMPTY, GuestHouses.prepare(harbour,emptyList()).picks)
            assertFalse(Neighbourhood::class.java.declaredFields.any {
                kotlin.Lazy::class.java.isAssignableFrom(it.type) ||
                    kotlin.jvm.functions.Function0::class.java.isAssignableFrom(it.type)
            })
            val paperHarbour=Neighbourhood.locate(world,true)
            assertSame(world.surfaces,paperHarbour.surfaces)
            assertEquals(harbour.sites,paperHarbour.sites)
            try {
                Neighbourhood.locate(world,false){true}
                fail("Superseded harbour search ran to completion")
            } catch (_:CancellationException) { }
            for (bounds in listOf(
                TerrainPlanBounds(-9.5,10.0,-13.0,15.0), TerrainPlanBounds(1.0,3.0,8.0,10.0),
                TerrainPlanBounds(99998.0,99999.0,99998.0,99999.0))) {
                val cells=world.surfaces.query(bounds)
                val expected=if (cells.isEmpty()) null else TerrainSurfaceTable.Footprint(
                    cells.minOf { it.supportY },cells.maxOf { it.supportY },
                    cells.any { it.water },cells.any { !it.water })
                assertEquals(expected,world.surfaces.footprint(bounds))
            }
            assertTrue("Missing visitor space in $environment",harbour.berths.isNotEmpty())
            assertTrue(harbour.sites.size in 2..16)
            val kinds = harbour.sites.map { it.land }.toSet()
            assertEquals(when(environment) {
                WorldEnvironment.FLOATING -> setOf(HouseLand.SKY)
                WorldEnvironment.OCEAN -> setOf(HouseLand.SEA)
                WorldEnvironment.VALLEY -> setOf(HouseLand.HILLSIDE)
                WorldEnvironment.COAST -> setOf(HouseLand.GROUND, HouseLand.SEA)
            }, kinds)
            for ((slot, site) in harbour.sites.withIndex()) {
                val p = site.point
                val ground = world.surfaces.sample(p.x, p.z)
                when (site.land) {
                    HouseLand.SKY -> assertNull(ground)
                    HouseLand.SEA -> assertTrue(checkNotNull(ground).water)
                    HouseLand.HILLSIDE -> assertTrue(p.y >= 4.5 && !checkNotNull(ground).water)
                    HouseLand.GROUND -> assertFalse(checkNotNull(ground).water)
                }
                assertTrue(world.input.spatial.roads.none { kotlin.math.abs(it.x - p.x) < 3 && kotlin.math.abs(it.z - p.z) < 3 })
                assertTrue(harbour.sites.take(slot).none {
                    kotlin.math.abs(it.point.x - p.x) < 7 && kotlin.math.abs(it.point.z - p.z) < 7
                })
            }
            val visitors=listOf(VisitorLight(0x557a96,true,true),VisitorLight(0x988953,false,false))
            val layer=GuestHouses.prepare(harbour,visitors)
            val paperLayer=GuestHouses.prepare(paperHarbour,visitors)
            val first=harbour.berths.first()
            val down=NativePickRay(BlockPoint(first.x,first.y+8,first.z),BlockPoint(0.0,-1.0,0.0))
            assertEquals(0,paperLayer.picks.pick(down,frame.scene.picking,Double.POSITIVE_INFINITY))
            val lights=layer.source
            val idle=GuestHouses.prepare(harbour,visitors.map { it.copy(lit=false,together=false) })
            assertEquals(idle.solids,layer.solids)
            val many=GuestHouses.prepare(harbour,List(21){ visitors[it % 2] })
            assertEquals(harbour.sites.size,many.solids.count { it.id.endsWith(":body") })
            for ((slot,p) in harbour.berths.withIndex()) {
                val ray=NativePickRay(BlockPoint(p.x,p.y+8,p.z),BlockPoint(0.0,-1.0,0.0))
                assertEquals(slot,many.picks.pick(ray,frame.scene.picking,Double.POSITIVE_INFINITY))
                assertNull(many.picks.pick(ray,frame.scene.picking,1.0))
            }
            // With the original zoom limits and a portrait viewport, a real
            // shoreline home must be visible and tappable, not just drawable.
            val orbit = NativeWorldNavigation(frame.scene.camera, frame.scene.orbitTargets, .9)
            orbit.resetMap()
            val home = harbour.berths.first()
            val center = BlockPoint(home.x, home.y + 2, home.z)
            val visible = (0 until 36).any {
                orbit.drag((Math.PI / 18.0) / .011, if (it == 0) -35.0 else 0.0)
                val screen = orbit.screen(center, 360, 400) ?: return@any false
                if (screen.first !in 8.0..352.0 || screen.second !in 16.0..390.0) return@any false
                val ray = orbit.ray(screen.first,screen.second,360,400)
                val before = orbit.frame
                val slot = layer.picks.pick(ray,frame.scene.picking,frame.scene.picking.pick(ray)?.distance ?: Double.POSITIVE_INFINITY)
                assertEquals(before,orbit.frame)
                slot == 0
            }
            assertTrue("First home is unreachable in $environment at $home",visible)
            lights.validateRuntime(frame.scene.environment)
            val extended=frame.scene.inventory.replacing(lights)
            assertTrue(extended.footprint.instanceBytes>frame.scene.footprint.instanceBytes)
            assertEquals(frame.scene.inventory.payloadBytes,extended.replacing(empty).payloadBytes)
            val occupied=layer.solids
            assertTrue(occupied.isNotEmpty())
            assertTrue(occupied.all{it.owner==PacketOwners.NEIGHBOURS})
            assertTrue(GuestHouses.prepare(harbour,emptyList()).solids.isEmpty())
            assertNull("Outdoor scene reserves no study geometry",frame.scene.sources.single{it.owner==PacketOwners.INTERIOR}.world)
            val animals=checkNotNull(frame.scene.animals);assertTrue(animals.initial.agents.isNotEmpty())
            assertEquals(world.scenery.objects.count{it.role!=SceneryRole.PATH&&it.role!=SceneryRole.GARDEN}+2,animals.prepared.owners.size)
            assertTrue(animals.initial.agents.all{it.walker==null&&it.route==null});assertEquals(environment==WorldEnvironment.VALLEY||environment==WorldEnvironment.COAST,animals.initial.agents.any{it.kind=="land"})
            assertTrue(frame.scene.sources.first().world!!.geometries.sumOf{it.vertexCount}>1000);assertEquals(world.sceneryKey,frame.sceneryKey)
            assertEquals("native-generated",frame.scene.camera.metadata().getString("sourceKind"));assertTrue(frame.scene.footprint.instanceBytes>0)
            assertTrue(frame.scene.sources.flatMap{it.surfaces}.all{it.pending.isEmpty()})
            assertEquals(environment==WorldEnvironment.FLOATING,frame.scene.environment.sky!!.floating)
            assertEquals(frame.environment.sky!!.night,frame.environment.surface.night)
        }
        builder.clear();compiler.clear()
    }
    @Test fun immersiveOwnersAreOptInAndSwitchingKeepsTheSameUnderlyingSettlementSources(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        try{
            val plan=builder.terrain(builder.prepare(WorldFacts.from(initial())))
            val identity=WorldRequestIdentity("switch.db",0,1)
            for(narrative in WorldDisplayNarrative.entries){
                val base=options.copy(narrative=narrative)
                val classic=compiler.prepare(identity,plan,base).scene.sources
                val immersive=compiler.prepare(identity,plan,base.copy(immersiveInterface=true)).scene.sources
                assertEquals(classic.map{it.owner}+listOf(PacketOwners.INTERFACE,PacketOwners.INTERFACE_READOUT,PacketOwners.INTERFACE_CONTOUR),
                    immersive.map{it.owner})
                assertTrue(immersive.takeLast(3).all{it.world==null})
                assertSame(classic.first(),immersive.first())
                val restored=compiler.prepare(identity,plan,base).scene.sources
                assertEquals(classic.map{it.owner},restored.map{it.owner})
                assertSame(immersive.first(),restored.first())
            }
        }finally{compiler.clear();builder.clear()}
    }
    @Test fun onlyProgressedOwnerChangesAndMetadataOnlyChangesRetainTheExactGpuInputIdentities(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler();var state=initial();var revision=0L
        fun render():NativeWorldFrame {val plan=builder.terrain(builder.prepare(WorldFacts.from(state)));return compiler.prepare(WorldRequestIdentity("test.db",0,revision++),plan,options)}
        val first=render();state=apply(state,"AddQuickNote","noteId" to "n","text" to "A note");state=apply(state,"RenameProject","title" to "Different title")
        val notes=render();for(i in first.scene.sources.indices)assertSame(first.scene.sources[i],notes.scene.sources[i])
        assertSame(first.scene.animals,notes.scene.animals)
        state=apply(state,"SwitchActiveProject","projectId" to "a");val selected=render()
        assertSame(first.scene.sources.first(),selected.scene.sources.first())
        // The current-outline policy follows the actual active building.
        assertNotSame(notes.scene.sources[1],selected.scene.sources[1]);assertNotSame(notes.scene.sources[2],selected.scene.sources[2])
        state=apply(state,"StartFocus","sessionId" to "s","subtaskId" to "t-a","plannedDurationMs" to 1000)
        state=apply(state,"CompleteFocus",at=now+1000);state=apply(state,"ReportSubtaskProgress","reportId" to "r","subtaskId" to "t-a","focusSessionIds" to JSONArray(listOf("s")),"progressBasisPoints" to 5000,at=now+1000)
        val progressed=render();assertSame(selected.scene.sources.first(),progressed.scene.sources.first());assertSame(selected.scene.sources[2],progressed.scene.sources[2]);assertNotSame(selected.scene.sources[1],progressed.scene.sources[1])
        assertSame(selected.scene.sources.last(),progressed.scene.sources.last())
        val beforeAnimals=selected.scene.animals!!.prepared;val afterAnimals=progressed.scene.animals!!.prepared
        assertSame(beforeAnimals.habitat.surfaces,afterAnimals.habitat.surfaces);assertSame(beforeAnimals.owners["building:b"],afterAnimals.owners["building:b"])
        assertNotSame(beforeAnimals.owners["building:a"],afterAnimals.owners["building:a"])
        assertNotEquals(notes.scene.presentationIdentity,progressed.scene.presentationIdentity)
        builder.clear();compiler.clear()
    }
    @Test fun outlineSettingsReuseEveryOwnerWhoseVisibilityDoesNotChange(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        try{
            val world=builder.terrain(builder.prepare(WorldFacts.from(initial())));val identity=WorldRequestIdentity("test.db",0,1)
            fun render(value:NativeOutlineVisibility)=compiler.prepare(identity,world,options.copy(outlines=value))
            fun count(frame:NativeWorldFrame,owner:String)=frame.scene.sources.first{it.owner==owner}.world?.packets?.sumOf{it.count}?:0
            val current=render(NativeOutlineVisibility.CURRENT);val all=render(NativeOutlineVisibility.ALL)
            assertTrue(count(all,"building:a")>count(current,"building:a"));assertSame(current.scene.sources[2],all.scene.sources[2])
            assertSame(current.scene.sources.first(),all.scene.sources.first())
            val off=render(NativeOutlineVisibility.OFF)
            assertTrue(count(all,"building:b")>count(off,"building:b"));assertTrue(count(all,"building:a")>count(off,"building:a"))
            assertSame(current.scene.sources.first(),off.scene.sources.first())
            val restored=render(NativeOutlineVisibility.CURRENT)
            assertSame(off.scene.sources[1],restored.scene.sources[1]);assertEquals(count(current,"building:b"),count(restored,"building:b"))
            assertEquals(current.scene.camera.metadata().toString(),restored.scene.camera.metadata().toString())
        }finally{builder.clear();compiler.clear()}
    }
    @Test fun failedOrCancelledWorldPreparationCannotReplaceTheLastSuccessfulInputs(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler();val world=builder.terrain(builder.prepare(WorldFacts.from(initial())))
        val first=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,options)
        assertThrows(CancellationException::class.java){compiler.prepare(WorldRequestIdentity("test.db",0,2),world,options,cancelled={true})}
        val next=compiler.prepare(WorldRequestIdentity("test.db",0,3),world,options);for(i in first.scene.sources.indices)assertSame(first.scene.sources[i],next.scene.sources[i])
        builder.clear();compiler.clear()
    }
    @Test fun aspectDependentCameraAndFogKeepEveryGeometryAndMaterialInput(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        try{
            val world=builder.terrain(builder.prepare(WorldFacts.from(initial())))
            val first=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,options.copy(aspect=.75))
            val next=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,options.copy(aspect=1.45))
            assertNotEquals(first.scene.camera.fittedDistance,next.scene.camera.fittedDistance)
            assertNotEquals(first.scene.lighting.fog,next.scene.lighting.fog)
            assertEquals(first.scene.lighting,next.scene.lighting.copy(fog=first.scene.lighting.fog))
            for(i in first.scene.sources.indices)assertSame(first.scene.sources[i],next.scene.sources[i])
        }finally{builder.clear();compiler.clear()}
    }
    @Test fun dayNightAndStormChangeUniformsWithoutChangingAnyWorldPacketIdentity(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        try{
            val world=builder.terrain(builder.prepare(WorldFacts.from(initial())))
            val noon=options.copy(time=DomainTime.millis("2026-10-25T12:00:00.000Z"))
            val first=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,noon)
            val midnight=noon.copy(time=DomainTime.millis("2026-10-26T00:00:00.000Z"))
            val night=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,midnight)
            val storm=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,noon.copy(weather=NativeWeatherOverride(NativeWeatherKind.RAIN,true)))
            assertNotEquals(first.scene.lighting,night.scene.lighting);assertNotEquals(first.scene.lighting,storm.scene.lighting)
            assertNotEquals(first.scene.environment.surfaceState,night.scene.environment.surfaceState)
            assertTrue(first.scene.sources.flatMap{it.bindings}.any{it!=null})
            for(next in listOf(night,storm))for(i in first.scene.sources.indices)if(first.scene.sources[i].layer==NativePacketLayer.STATIC)assertSame(first.scene.sources[i],next.scene.sources[i])
            assertNotEquals(first.clouds.key,storm.clouds.key)
            assertNotEquals(first.precipitation.key,storm.precipitation.key);assertEquals(32768,storm.precipitation.capacity)
            assertSame(first.precipitationContext.ground,storm.precipitationContext.ground)
            val low=compiler.prepare(WorldRequestIdentity("test.db",0,1),world,noon.copy(quality=NativeLightingQuality.LOW))
            assertNotSame(first.scene.sources.first(),low.scene.sources.first())
        }finally{builder.clear();compiler.clear()}
    }
    @Test fun debugConditionUsesNormalFactsAndRetainsTerrainSceneryAndRestoredPacketIdentity(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        try{
            var state=initial();state=apply(state,"SwitchActiveProject","projectId" to "a")
            state=apply(state,"StartFocus","sessionId" to "s","subtaskId" to "t-a","plannedDurationMs" to 1000)
            state=apply(state,"CompleteFocus",at=now+1000)
            state=apply(state,"ReportSubtaskProgress","reportId" to "r","subtaskId" to "t-a","focusSessionIds" to JSONArray(listOf("s")),"progressBasisPoints" to 8000,at=now+1000)
            val sourceHash=state.sha256;val facts=WorldFacts.from(state);val identity=WorldRequestIdentity("test.db",0,1)
            fun plan(condition:Int?)=builder.terrain(builder.prepare(facts,buildingCondition=condition))
            val normal=plan(null);val first=compiler.prepare(identity,normal,options)
            val damaged=plan(0);val next=compiler.prepare(identity,damaged,options)
            assertSame(facts,damaged.input.facts);assertEquals(sourceHash,state.sha256)
            assertSame(normal.input.spatial,damaged.input.spatial);assertSame(normal.terrain,damaged.terrain);assertSame(normal.scenery,damaged.scenery)
            assertEquals(normal.input.buildings.map{it.fact.condition},damaged.input.buildings.map{it.fact.condition})
            assertTrue(damaged.input.buildings.all{it.recipe.weathering==1.0})
            assertTrue(damaged.input.buildings.first().recipe.missing.isNotEmpty())
            val vines=damaged.input.buildings.first().recipe.vines;assertTrue(vines.isNotEmpty())
            val packetInput=checkNotNull(next.scene.sources[1].world);val expectedVineColor=LinearRgb.fromSrgb(0x3f7044)
            val vineCount=packetInput.packets.filter{packet->val color=JSONObject(packetInput.materials[packet.material]).getJSONArray("color")
                (0..2).all{color.getDouble(it).toFloat()==expectedVineColor[it]}}.sumOf{it.count}
            assertEquals(vines.size,vineCount)
            assertSame(first.scene.sources.first(),next.scene.sources.first())
            assertNotEquals(first.scene.sources[1].ownerIdentity,next.scene.sources[1].ownerIdentity)
            assertEquals(first.scene.camera.metadata().toString(),next.scene.camera.metadata().toString())
            val restored=plan(null);val final=compiler.prepare(identity,restored,options)
            assertSame(normal.terrain,restored.terrain);assertSame(normal.scenery,restored.scenery)
            // Upload identities are lifetime tokens, not content hashes. An
            // evicted building can be rebuilt with identical contents and a
            // fresh token; compare its complete immutable packet input.
            for((before,after)in first.scene.sources.zip(final.scene.sources)){
                assertEquals(before.owner,after.owner);assertEquals(before.textures.map{it.identity},after.textures.map{it.identity})
                assertEquals("${before.owner}: empty-owner parity",before.world==null,after.world==null)
                val a=before.world?:continue;val b=checkNotNull(after.world)
                assertEquals(a.materials,b.materials);assertEquals(a.geometries,b.geometries);assertEquals(a.packets,b.packets)
                assertEquals(a.section(BufferRange(0,a.byteSize)),b.section(BufferRange(0,b.byteSize)))
            }
            assertEquals(normal.input.buildings.map{it.recipe.weathering},restored.input.buildings.map{it.recipe.weathering})
            assertThrows(IllegalArgumentException::class.java){WorldTerrainOptions(buildingCondition=10001)}
            assertThrows(IllegalArgumentException::class.java){builder.prepare(facts,buildingCondition=-1)}
        }finally{builder.clear();compiler.clear()}
    }
    @Test fun singleBuildingNarrativeSupportsMaquetteAndLiveSkyBackdrops(){
        val builder=WorldPlanBuilder();val compiler=NativeWorldPacketCompiler()
        try{
            val world=builder.terrain(builder.prepare(WorldFacts.from(initial())))
            val identity=WorldRequestIdentity("single.db",0,1)
            val maquetteLight=compiler.prepare(identity,world,options.copy(
                narrative=WorldDisplayNarrative.SINGLE,singleBackdrop=SingleBuildingBackdrop.MAQUETTE,singleOwnerId="a",darkSurface=false))
            assertEquals(listOf("world","building:a",PacketOwners.PRECIPITATION,PacketOwners.LIGHTNING,PacketOwners.INTERIOR),maquetteLight.scene.sources.map{it.owner})
            assertTrue(maquetteLight.scene.camera.preview)
            assertTrue(maquetteLight.scene.post.direct)
            assertNull(maquetteLight.scene.lighting.fog)
            assertNull(maquetteLight.scene.environment.sky)
            assertEquals(listOf("a"),maquetteLight.scene.orbitTargets.map{it.id})
            val expectedLightClear=LinearRgb.fromSrgb(0xF6F5F1)
            assertEquals(expectedLightClear.red,maquetteLight.scene.lighting.clearColor[0],1e-4f)

            val maquetteDark=compiler.prepare(identity,world,options.copy(
                narrative=WorldDisplayNarrative.SINGLE,singleBackdrop=SingleBuildingBackdrop.MAQUETTE,singleOwnerId="b",darkSurface=true))
            assertEquals(listOf("world","building:b",PacketOwners.PRECIPITATION,PacketOwners.LIGHTNING,PacketOwners.INTERIOR),maquetteDark.scene.sources.map{it.owner})
            assertNotEquals(maquetteLight.spatialKey,maquetteDark.spatialKey)
            val expectedDarkClear=LinearRgb.fromSrgb(0x0B0D0C)
            assertEquals(expectedDarkClear.red,maquetteDark.scene.lighting.clearColor[0],1e-4f)

            val sky=compiler.prepare(identity,world,options.copy(
                narrative=WorldDisplayNarrative.SINGLE,singleBackdrop=SingleBuildingBackdrop.SKY,singleOwnerId="a"))
            assertEquals(listOf("world","building:a",PacketOwners.CLOUDS,PacketOwners.PRECIPITATION,PacketOwners.SKY,PacketOwners.LIGHTNING,PacketOwners.INTERIOR),
                sky.scene.sources.map{it.owner})
            assertNotNull(sky.scene.environment.sky)
            assertTrue(sky.scene.camera.preview)
            assertEquals(listOf("a"),sky.scene.orbitTargets.map{it.id})
        }finally{builder.clear();compiler.clear()}
    }

    @Test fun awaitingHabitUsesANonInteractivePlaceholderInBothSingleBackdrops(){
        val builder=WorldPlanBuilder()
        val compiler=NativeWorldPacketCompiler()
        try{
            val world=builder.terrain(builder.prepare(WorldFacts.from(initial())))
            for(backdrop in SingleBuildingBackdrop.entries){
                val frame=compiler.prepare(WorldRequestIdentity("placeholder.db",0,1),world,options.copy(
                    narrative=WorldDisplayNarrative.SINGLE,singleBackdrop=backdrop,singleOwnerId="awaiting-habit"))
                val owners=frame.scene.sources.map{it.owner}
                assertTrue(PacketOwners.BLUEPRINT_PLACEHOLDER in owners)
                assertTrue(owners.none{it.startsWith("building:")})
                assertTrue(frame.scene.picking.ids.isEmpty())
                assertTrue(frame.scene.orbitTargets.isEmpty())
                assertNull(frame.scene.constructionArrival)
            }
        }finally{compiler.close();builder.clear()}
    }

    @Test fun progressAdoptsOneFinalSceneWithBoundedStaggeredConstruction(){
        val builder=WorldPlanBuilder()
        val compiler=NativeWorldPacketCompiler()
        fun frame(document:DomainDocument,generation:Long,revision:Long)=compiler.prepare(
            WorldRequestIdentity("construction.db",generation,revision),
            builder.terrain(builder.prepare(WorldFacts.from(document))),
            options.copy(narrative=WorldDisplayNarrative.SINGLE,singleOwnerId="a"))
        try{
            var document=apply(initial(),"SwitchActiveProject","projectId" to "a")
            assertNull(frame(document,0,1).scene.constructionArrival)
            document=apply(document,"StartFocus","sessionId" to "construction","subtaskId" to "t-a","plannedDurationMs" to 1000)
            document=apply(document,"CompleteFocus",at=now+1000)
            document=apply(document,"ReportSubtaskProgress","reportId" to "build","subtaskId" to "t-a",
                "focusSessionIds" to JSONArray(listOf("construction")),"progressBasisPoints" to 5500,at=now+1000)
            val settled=frame(document,0,2).scene
            val motion=checkNotNull(settled.constructionArrival)
            assertEquals(1L,motion.previousRevision)
            assertTrue(motion.durationMs in 1000L..1400L)
            assertNull(motion.height(1,0L))
            assertTrue(checkNotNull(motion.height(0,400L))<checkNotNull(motion.height(0,100L)))
            assertEquals(0f,checkNotNull(motion.height(0,motion.durationMs)),.001f)
            val last=motion.waveCount-1
            val near=checkNotNull(motion.height(last,motion.durationMs-115))
            val closer=checkNotNull(motion.height(last,motion.durationMs-45))
            assertTrue(near in .10f..1.5f && closer in .0001f..near)
            assertEquals(0f,checkNotNull(motion.height(last,motion.durationMs)),0f)
            val included=settled.sources.single{it.owner=="building:a"}
            assertTrue(included.textures.isNotEmpty())
            assertEquals(setOf(included.owner),motion.owners)
            val rows=included.world!!.packets.sumOf{packet->
                val slice=included.constructionSlices[packet.id]
                (0 until packet.count).count{i->(slice?.waveTag(i)?:0)>0}
            }
            assertTrue("The workshop must not be sampled to 32 blocks: $rows", rows>32)
            assertTrue(settled.sources.none{it.owner==PacketOwners.CONSTRUCTION_WAVE})
            assertNull(frame(document,0,3).scene.constructionArrival)
            assertNull(frame(document,1,4).scene.constructionArrival)
        }finally{compiler.close();builder.clear()}
    }

    @Test fun animatedAndColdOwnersHaveIdenticalContactGeometryAndAllNewRowsArrive() {
        // An exposed grid makes each of the 72 newly visible blocks observable.
        // Its old 24 blocks must stay still. The model alternates actual resource
        // models / original fallback when the synthetic resource pack is active.
        val voxels = JSONArray()
        repeat(96) { i -> voxels.put(JSONObject().put("x",2*(i%12)).put("y",0).put("z",2*(i/12))
            .put("materialId","stone").put("sourceBlockId",when(i%3){0->"minecraft:test";1->"minecraft:stone";else->"minecraft:glass"})
            .put("stage","foundation").put("buildOrder",if(i<24)0 else (i-23)*75)) }
        val blueprint=JSONObject().put("schemaVersion",1).put("id","motion-grid").put("title","Grid")
            .put("bounds",JSONObject().put("minX",0).put("maxX",22).put("minY",0).put("maxY",0).put("minZ",0).put("maxZ",14))
            .put("voxels",voxels)
        val start=apply(DomainEngine.initial("UTC"),"CreateProject","projectId" to "a","title" to "A",
            "blueprintId" to "motion-grid","importedBlueprint" to blueprint,"subtasks" to JSONArray().put(JSONObject().put("id","t").put("title","T")))
        var end=apply(start,"StartFocus","sessionId" to "f","subtaskId" to "t","plannedDurationMs" to 1000)
        end=apply(end,"CompleteFocus",at=now+1000)
        end=apply(end,"ReportSubtaskProgress","reportId" to "r","subtaskId" to "t","focusSessionIds" to JSONArray(listOf("f")),
            "progressBasisPoints" to 6500,at=now+1000)
        val builder=WorldPlanBuilder()
        val ref=JSONObject(javaClass.getResource("/native-resource-blocks-oracle.json")!!.readText()).getJSONArray("cases").getJSONObject(0)
        try { NativeResourceArchive.from(Base64.getDecoder().decode(ref.getString("zip"))).use { archive ->
            val pack=NativeResourceWorldAssets.prepare(ResourcePackStack.of(ResourcePackAssets.prepare(archive)))
            val before=builder.terrain(builder.prepare(WorldFacts.from(start)))
            val after=builder.terrain(builder.prepare(WorldFacts.from(end)))
            val single=options.copy(narrative=WorldDisplayNarrative.SINGLE,singleOwnerId="a",outlines=NativeOutlineVisibility.OFF)
            for (style in listOf(single,single.copy(resources=pack),single.copy(quality=NativeLightingQuality.PAPER))) {
                NativeWorldPacketCompiler().use { compiler ->
                    compiler.prepare(WorldRequestIdentity("grid",0,1),before,style)
                    val frame=compiler.prepare(WorldRequestIdentity("grid",0,2),after,style).scene
                    val motion=checkNotNull(frame.constructionArrival)
                    val source=frame.sources.single{it.owner=="building:a"}
                    val cold=compiler.prepare(WorldRequestIdentity("grid",1,2),after,style).scene.sources.single{it.owner=="building:a"}
                    assertTrue(cold.constructionSlices.isEmpty())
                    val world=checkNotNull(source.world);val reference=checkNotNull(cold.world)
                    assertEquals(reference.materials,world.materials)
                    assertEquals(reference.geometries,world.geometries)
                    assertEquals(reference.packets,world.packets)
                    assertEquals(cold.textures.map{it.samplingIdentity},source.textures.map{it.samplingIdentity})
                    if(style.resources!=null)assertTrue(source.surfaces.any{it.optics.atlas!=null})
                    val seen=mutableSetOf<Int>()
                    fun checkMember(x:Float,z:Float,tag:Int) {
                        val id=Math.round((z+7f)/2f)*12+Math.round((x+11f)/2f)
                        require(id in 0..95){"Bad landing coordinate: $x,$z"}
                        val expected=if(id<24)0 else 1+(id-24)*75*NativeConstructionArrival.MAX_WAVES/(71*75+1)
                        assertEquals("member $id",expected,tag)
                        if(tag!=0) {
                            assertEquals(0f,checkNotNull(motion.height(tag-1,motion.durationMs)),0f)
                            seen+=id
                        }
                    }
                    for(packet in world.packets) {
                        val slice=source.constructionSlices[packet.id]
                        val g=world.geometries[packet.geometry]
                        assertEquals(reference.section(g.index),world.section(g.index))
                        assertEquals(reference.section(packet.instances),world.section(packet.instances))
                        packet.aux?.let{assertEquals(reference.section(it),world.section(it))}
                        val actual=world.section(g.vertex);val baseline=reference.section(g.vertex)
                        if(g.paper) {
                            // All position and colour bytes match a cold compile;
                            // shader decodes tagged opaque face alpha back to 255.
                            for(i in 0 until g.vertexCount) {
                                val pos=i*g.vertexStride
                                for(k in 0..14)assertEquals(baseline.get(pos+k),actual.get(pos+k))
                                assertEquals(255,baseline.get(pos+15).toInt() and 255)
                                val tag=255-(actual.get(pos+15).toInt() and 255)
                                checkMember(actual.getFloat(pos),actual.getFloat(pos+8),tag)
                            }
                        } else if (slice?.waveTag(0)==-1) {
                            // One transparent glass union can contain stationary
                            // and flying cells. Test each final face, not its row.
                            assertEquals(1,packet.count)
                            val rows=world.instanceRows(packet);slice.bindInstanceRows(rows)
                            assertEquals(-1f,rows.getFloat(92),0f)
                            assertFalse(JSONObject(world.materials[packet.material]).getBoolean("vertexColors"))
                            for(i in 0 until g.vertexCount) {
                                val pos=i*g.vertexStride
                                for(k in 0..43)assertEquals(baseline.get(pos+k),actual.get(pos+k))
                                assertEquals(1f,baseline.getFloat(pos+44),0f)
                                checkMember(actual.getFloat(pos)+rows.getFloat(48),
                                    actual.getFloat(pos+8)+rows.getFloat(56),actual.getFloat(pos+44).toInt())
                            }
                        } else {
                            assertEquals(baseline,actual)
                            val rows=world.instanceRows(packet);val expected=reference.instanceRows(reference.packets[packet.id])
                            slice?.bindInstanceRows(rows)
                            repeat(packet.count) { i ->
                                val pos=i*96
                                for(k in 0..22)assertEquals(expected.getInt(pos+k*4),rows.getInt(pos+k*4))
                                checkMember(rows.getFloat(pos+48),rows.getFloat(pos+56),rows.getFloat(pos+92).toInt())
                            }
                        }
                    }
                    assertEquals((24 until 96).toSet(),seen)
                }
            }
        } } finally { builder.clear() }
    }

    @Test fun finishingAHabitStagesTheFullModelBeforeTheQuestionMarkAndNextBlueprint() {
        val builder=WorldPlanBuilder()
        val compiler=NativeWorldPacketCompiler()
        val habit="single-habit"
        val single=options.copy(narrative=WorldDisplayNarrative.SINGLE,singleOwnerId=habit)
        fun scene(document:DomainDocument,revision:Long)=compiler.prepare(WorldRequestIdentity("habit-motion.db",0,revision),
            builder.terrain(builder.prepare(WorldFacts.from(document))),single).scene
        try {
            var document=apply(initial(),"CreateHabitProject","projectId" to habit,"title" to "Habit",
                "blueprintId" to BuiltinBlueprintCatalog.QUESTION_MARK_ID,"targetRounds" to 10)
            fun advance(round:Int) {
                val started=now+round*2000
                document=apply(document,"StartFocus","sessionId" to "habit-round-$round","subtaskId" to JSONObject.NULL,
                    "plannedDurationMs" to 1000,at=started)
                document=apply(document,"CompleteFocus",at=started+1000)
            }
            repeat(9,::advance)
            val building=scene(document,1)
            advance(9)
            // Completing a chosen question mark creates an actual monument;
            // the visually identical waiting glyph is not a second building.
            val saved=document.projectionJson().getJSONArray("habitBuildings")
            assertEquals(1,saved.length())
            assertEquals(BuiltinBlueprintCatalog.QUESTION_MARK_ID,saved.getJSONObject(0).getString("blueprintId"))
            val question=scene(document,2)
            val finished=checkNotNull(question.completedSingleBuilding)
            assertEquals("building:$habit",checkNotNull(finished.singleModel).owner)
            assertNotEquals(building.sources[1].ownerIdentity,finished.sources[1].ownerIdentity)
            assertEquals(building.sources.first().ownerIdentity,finished.sources.first().ownerIdentity)
            assertEquals(1L,checkNotNull(question.constructionArrival).previousRevision)
            assertTrue(checkNotNull(building.singleModel).switchesBlueprintTo(question.singleModel))
            assertTrue(checkNotNull(question.singleModel).awaitingBlueprint)
            assertEquals(PacketOwners.BLUEPRINT_PLACEHOLDER,question.sources[1].owner)
            document=apply(document,"SelectNextHabitBuilding","projectId" to habit,"blueprintId" to BuiltinBlueprintCatalog.QUESTION_MARK_ID,
                "targetRounds" to 10,at=now+20_000)
            val next=scene(document,3)
            assertTrue(checkNotNull(question.singleModel).switchesBlueprintTo(next.singleModel))
            assertEquals("building:$habit",next.sources[1].owner)
            assertNull(next.constructionArrival)
            assertNull(next.completedSingleBuilding)
        } finally {
            compiler.close()
            builder.clear()
        }
    }
}
