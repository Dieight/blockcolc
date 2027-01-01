package com.blockcolc.world.filament

import android.content.res.AssetManager
import com.blockcolc.world.*
import com.google.android.filament.*
import org.json.JSONObject
import kotlin.math.*

/** Render-thread only. Stage a complete owner before swapping attachments;
 * other owners keep their entities and pooled VBOs / textures. */
class PacketRenderer(
    private val engine: Engine,
    private val scene: Scene,
    assets: AssetManager,
    private val cullingEnabled: Boolean = true,
    private val surfaceEffectsEnabled: Boolean = true,
    private val surfaceOpticsEnabled: Boolean = true,
    private val nightReflectionsEnabled: Boolean = true,
    private val fogEnabled: Boolean = true,
    initialCloudSeconds: Float = 0f,
    initialWeatherElapsedMs: Float = 0f,
    private val environmentView: View? = null,
) {
    internal var directionalShadows: DirectionalShadowCache? = null
    private val fixtures = FixtureWorldReader(assets, fogEnabled)
    private val gpu = PacketGpuFactory(engine, assets, surfaceEffectsEnabled, surfaceOpticsEnabled, nightReflectionsEnabled, fogEnabled)
    private var constructionDraws: List<PacketGpu> = emptyList()
    private val constructionHeights = FloatArray(NativeConstructionArrival.MAX_WAVES)
    private val geometry = ResourcePool<String, GeometryGpu> { value ->
        try { engine.destroyVertexBuffer(value.vertex) } finally { engine.destroyIndexBuffer(value.index) }
    }
    private val textures = ResourcePool<String, Texture> { engine.destroyTexture(it) }
    private var owners: OwnerResources<PacketGpu>? = null
    internal var batchSettlements = false
    private val drawGroups = mutableMapOf<String, Set<String>>()
    private val panoramas = mutableListOf<PacketGpu>()
    private val panoramaOwners = mutableSetOf<String>()
    private var panoramaBounds: SettlementDraws.PanoramaBounds? = null
    private var panoramaBytes = 0L
    private var panoramaVisible = false

    /** No re-upload or shadow invalidation on zoom. The original scene is
     * still the only source for picking, construction and sun-depth casters. */
    internal fun panoramaBand(cachedSun: Boolean, target: DoubleArray, distance: Double,
                             fov: Double, aspect: Double, near: Double, far: Double, opening: Boolean,
                             indoors: Boolean = false): Int {
        val denseOpening = opening && panoramas.size > SettlementDraws.MAX_PANORAMA_PACKETS
        panoramaVisible = cachedSun && panoramaBounds != null && (
            indoors || panoramaBounds!!.fits(
                target, distance, fov, aspect, near, far, panoramaVisible, denseOpening,
            )
        )
        return if (panoramaVisible) SettlementDraws.WIDE else SettlementDraws.NEAR
    }

    private fun retirePanorama() {
        panoramaBounds = null
        panoramaVisible = false
        panoramaOwners.clear()
        panoramaBytes = 0L
        var failed: Throwable? = null
        for (draw in panoramas) try { destroyPacket(draw) } catch (error: Throwable) {
            if (failed == null) failed = error else failed.addSuppressed(error)
        }
        panoramas.clear()
        failed?.let { throw it }
    }

    internal fun coupledOwners(changed: List<NativePacketSource>, all: List<NativePacketSource>) =
        SettlementDraws.expand(drawGroups, changed, all)
    private var projectionOnly = false
    private var closed = false
    data class GeneratedEnvironment(val uniforms: NativeSceneEnvironment, val camera: NativeSceneCamera)
    private var nativeEnvironment: GeneratedEnvironment? = null
    private var nativeInventory: NativeSceneInventory? = null
    lateinit var metadata: JSONObject; private set
    var payloadBytes = 0; private set
    private var coverage = emptyList<SurfaceCoverage>()
    private var skyPackets = emptyList<PacketGpu>()
    private var lodPackets = emptyMap<String, List<PacketGpu>>()
    private var lodSelector: ScenerySelector? = null
    private var runtimeData: Texture? = null
    private var dummyInstanceData: Texture? = null
    private var bakedGeometrySeq = 0L
    private val runtimeUniforms = WorldRuntimeUniforms()
    private val shareSurfaceLighting = environmentView != null && surfaceEffectsEnabled && surfaceOpticsEnabled
    private var publishedEnvironment: NativeSceneEnvironment? = null
    private var publishedProjection: FloatArray? = null
    private var pendingClock = false
    private var cameraDistance = 1.0
    private var cameraDepthOffset = 0.0
    private var projectedFog: NativeFogRange? = null
    private var fogProjectionUploads = 0
    private var clockUploads = 0
    private var instanceRowUploads = 0
    private var runtimeCloudSeconds = initialCloudSeconds.also { require(it.isFinite() && it >= 0f) }
    private var runtimeWeatherElapsedMs = initialWeatherElapsedMs.also { require(it.isFinite() && it >= 0f) }
    private var footprint: GpuFootprint? = null
    private var weatherContext: SourceWeatherContext? = null
    private var weatherState: WeatherFieldState? = null
    private var weatherPackets = emptyList<PacketGpu>()
    private var weatherFrame: WeatherRenderFrame? = null
    private data class WeatherSurfaceField(val key: String, val bounds: List<Double>, val texture: Texture)
    private var weatherSurfaceField: WeatherSurfaceField? = null
    private val weatherSurfaceSampler = TextureSampler(
        TextureSampler.MinFilter.NEAREST, TextureSampler.MagFilter.NEAREST, TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )
    private var animalRuntime: NativeAnimalRuntime? = null
    private var nativeAnimalPrepared: NativeAnimalPrepared? = null
    private var nativeAnimalPicking: NativeAnimalPickTemplate? = null
    private var animalPackets = emptyList<PacketGpu>()
    private val animalSlots = mutableMapOf<Int, Pair<Int, IntArray>>()
    private val animalUploads = mutableMapOf<Int, AnimalRowUploads>()
    private var animalPending = false
    private var animalUploadFrames = 0
    private var animalBackpressure = 0
    private var atlasGpu = emptyList<AtlasGpu>()
    private var atlasUploads = 0
    private var atlasBackpressure = 0
    private var stormRuntime: NativeStormRuntime? = null
    private var stormWeather: NativeStormWeather? = null
    private var stormLight = 0
    private var stormFlash = NativeStormFlash.NONE
    private var stormFlashPeak = 0f
    private var cloudPackets = emptyList<PacketGpu>()
    private var stormPackets = emptyList<PacketGpu>()
    private var paperPackets = emptyList<PacketGpu>()
    private val stormUploads = mutableMapOf<Int, InstanceRowUploads>()
    private var stormElapsedMs = 0.0
    private var stormPose = -1L
    private var stormScale = Double.NaN
    private var stormOpacity = Float.NaN
    private var stormVisible = false
    var hasAnimation = false; private set
    val hasNightAnimation get() = coverage.any { it.optics.night.stars > .01f }
    private val sourceEye = DoubleArray(3)
    private var sourceSkyRadius = 1.0
    val hasSkyBackdrop get() = coverage.any { it.optics.sky }
    private val skyTransform = FloatArray(16).apply { this[0] = 1f; this[5] = 1f; this[10] = 1f; this[15] = 1f }
    val loadedPackets: Int get() = (owners?.snapshot()?.values?.sumOf { it.size } ?: 0) + panoramas.size

    fun load(fixture: String, allowProjectionOnly: Boolean = false) {
        check(!closed && owners == null)
        projectionOnly = allowProjectionOnly
        val source = fixtures.read(fixture, projectionOnly)
        adopt(listOf(source), source.world.packets.map { it.owner }.toSet(), source.footprint)
    }

    /** Native CPU generation supplies validated buffers and immutable pixels.
     * No fixture name, file, captured world or JavaScript execution is involved. */
    fun loadGenerated(input: NativeGeneratedScene, replacingScene: Boolean = false) {
        // Cold start of a large archive can enqueue as many Vulkan upload calls
        // as a full scene replacement. Always flush in bounded chunks on Vulkan.
        withVulkanBulkCommands(enabled = true) { loadGeneratedPackets(input) }
    }

    private fun loadGeneratedPackets(input: NativeGeneratedScene) {
        check(!closed && owners == null)
        projectionOnly = false
        val prepared = input.sources.mapNotNull { source -> source.world?.let { generatedSource(source, input.environment, input.camera, input.animals) } }
        adopt(prepared, input.sources.map { it.owner }.toSet(), input.footprint)
        nativeAnimalPrepared = input.animals?.prepared
        nativeAnimalPicking = input.animals?.picking
        nativeEnvironment = GeneratedEnvironment(input.environment, input.camera)
        refreshWeatherSurfaceField()
        updateAnimalActivity(input.environment)
        nativeInventory = input.inventory
        input.stormContext?.let { context ->
            stormRuntime = NativeStormRuntime(context)
            stormWeather = checkNotNull(input.environment.storm)
            val light = EntityManager.get().create()
            val color = NativeStormFlash.COLOR
            try {
                LightManager.Builder(LightManager.Type.POINT).color(color.red, color.green, color.blue).intensityCandela(0f)
                    .falloff(NativeStormFlash.RANGE).castShadows(false).build(engine, light)
                scene.addEntity(light)
                stormLight = light
            } catch (error: Throwable) {
                engine.destroyEntity(light)
                EntityManager.get().destroy(light)
                throw error
            }
        }
        hasAnimation = hasAnimation || stormWeather?.thunderstorm == true
        val camera = input.camera
        val p = camera.position
        val t = camera.target
        projectFog(sqrt((p.x - t.x).pow(2) + (p.y - t.y).pow(2) + (p.z - t.z).pow(2)))
    }

    /** Uniform-only updates retain every entity, geometry, texture and instance
     * row. On failure restore the previous uniforms before exposing the input. */
    fun updateGeneratedEnvironment(uniforms: NativeSceneEnvironment, camera: NativeSceneCamera? = null): GeneratedEnvironment {
        check(!closed)
        val current = checkNotNull(nativeEnvironment)
        // Identical clock receipts still complete the host handshake. No
        // need to rebind every material while the arrival is in flight.
        if (camera == null && current.uniforms.sameUniforms(uniforms)) return current
        val draws = owners?.snapshot().orEmpty().values.flatten() + panoramas
        require(!uniforms.directColor || draws.none { it.lit } || uniforms.lighting.lights.any { it.type == "DirectionalLight" }) {
            "Native direct lit colour requires the generated directional-light contract"
        }
        require(uniforms.surfaceState != null || draws.all { it.environment == null })
        require(uniforms.cloudColor != null || draws.none { it.environment?.cloud == true })
        require(uniforms.sky != null || draws.none { it.environment?.sky != null })
        for (draw in draws) if (draw.environment?.sky == NativeSkyRole.DOME) require(draw.coverage.optics.floatingSky == uniforms.sky!!.floating)
        // Validate unsupported point-light influence before touching any GPU
        // uniform; its finite support must not intersect a wrapping cloud.
        for (draw in draws) if (draw.environment?.cloud == true) SourceLambert.read(uniforms.lighting, draw.packet.bounds)
        val shared = shareSurfaceLighting && camera == null && NativeFrameLighting.canShare(current.uniforms, uniforms)
        val lampChange = current.uniforms.surfaceState?.nightFactor != uniforms.surfaceState?.nightFactor
        try {
            for (draw in draws) {
                val binding = draw.environment
                val viewOnly = shared && !draw.paper && binding?.surface != null &&
                    (!lampChange || binding.nightEmissionMaximum == null)
                applyGeneratedUniforms(draw, uniforms, viewOnly)
            }
            applyProjectedFog(uniforms.fogProjection)
        } catch (error: Throwable) {
            for (draw in draws) try { applyGeneratedUniforms(draw, current.uniforms) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
            try { applyProjectedFog(current.uniforms.fogProjection) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
            throw error
        }
        nativeEnvironment = GeneratedEnvironment(uniforms, camera ?: current.camera)
        updateAnimalActivity(uniforms)
        uniforms.storm?.let { stormWeather = it }
        coverage = draws.map { it.coverage }.distinct()
        hasAnimation = draws.any { it.coverage.optics.let { o -> o.night.stars > 0 || o.cloud != null || o.precipitation != null || o.cascade != null || o.atlas?.animated == true } || it.entity in animalSlots } || stormWeather?.thunderstorm == true
        return current
    }

    private fun updateAnimalActivity(environment: NativeSceneEnvironment) {
        val state = environment.surfaceState ?: return
        animalRuntime?.habitat?.dailyLife?.environment(state)
        animalRuntime?.updateActivityScale(if (state.nightFactor > .55f) .45 else if (state.clearSky == 1f) 1.0 else .7)
    }

    // The root's translucent paper pass is exclusively terrain water. Other
    // owners (including user blueprints and animals) retain their own pigment.
    private fun bindSeason(material: MaterialInstance, season: SeasonalPalette?, terrainWater: Boolean) {
        val s = season ?: SeasonalPalette.NONE
        val kind = s.firstChannel(terrainWater)
        material.setParameter("season", kind, s.summer, s.autumn, s.winter)
    }

    private fun applyGeneratedUniforms(draw: PacketGpu, uniforms: NativeSceneEnvironment, viewOnly: Boolean = false) {
        if (draw.paper) {
            if (draw.packet.owner == "world") bindSeason(draw.material, uniforms.surfaceState?.season, !draw.receivesWeather)
            if (draw.receivesWeather) bindPaperWeather(draw.material, uniforms.surfaceState?.weather)
            gpu.paperUniforms(draw.material, uniforms.lighting, uniforms.surfaceState, uniforms.storm?.thunderstorm == true, projectedFog)
            return
        }
        val state = uniforms.surfaceState
        val projected = if (state != null) draw.environment?.surface?.resolve(state) ?: draw.coverage else draw.coverage
        val surface = projected.copy(optics = projected.optics.copy(atlas = draw.coverage.optics.atlas))
        val coverage = if (draw.environment?.sky == NativeSkyRole.DOME) surface.copy(optics = surface.optics.copy(night = checkNotNull(uniforms.sky).night.copy(gain = 1f))) else surface
        if (viewOnly) {
            // Preserve coverage diagnostics and animation decisions without
            // dirtying a distinct GPU uniform buffer for each packet.
            draw.coverage = coverage
            return
        }
        gpu.applySurfaceUniforms(draw.material, coverage)
        val weatherField = weatherSurfaceField?.takeIf { draw.receivesWeather }
        if (draw.receivesWeather) draw.material.setParameter("weatherGround", weatherField?.texture ?: runtimeTexture(), weatherSurfaceSampler)
        draw.skyVisible = gpu.applySkyUniforms(draw.material, draw.environment?.sky, uniforms.sky, uniforms.lighting.exposure, uniforms.directColor,
            draw.toneMapped, state?.weather ?: NativeSurfaceWeather.DRY, weatherField?.bounds,
            state?.season?.takeIf { draw.packet.owner == "world" }, draw.environment?.surface?.weatherWater == true,
            state?.nightFactor ?: 0f)
        if (draw.environment?.sky != null) attach(draw, true)
        val fog = uniforms.lighting.fog
        val color = fog?.color ?: listOf(0f, 0f, 0f)
        draw.material.setParameter("fogEnabled", fogEnabled && draw.fog && fog != null)
        draw.material.setParameter("fogColor", color[0], color[1], color[2])
        draw.material.setParameter("fogRange", fog?.near ?: 0f, fog?.far ?: 1f)
        if (draw.environment?.cloud == true) {
            val cloud = checkNotNull(uniforms.cloudColor)
            draw.material.setParameter("baseColor", cloud.red, cloud.green, cloud.blue, 1f)
            gpu.applyLambert(draw.material, SourceLambert.read(uniforms.lighting, draw.packet.bounds))
        }
        if (draw.lit) {
            val optics = if (surfaceOpticsEnabled) coverage.optics else SurfaceOptics.NONE
            draw.material.setParameter("roughness", optics.roughness(draw.roughness))
            draw.material.setParameter("metallic", optics.metallic(draw.metallic))
            val strength = if (state != null) draw.environment?.emission(state, draw.emissionStrength) ?: draw.emissionStrength else draw.emissionStrength
            draw.material.setParameter("emissive", draw.emission.red * strength, draw.emission.green * strength, draw.emission.blue * strength)
        }
        draw.coverage = coverage
    }

    private fun bindPaperWeather(material: MaterialInstance, weather: NativeSurfaceWeather?) {
        val field = weatherSurfaceField
        val cover = weather?.takeIf { field != null } ?: NativeSurfaceWeather.DRY
        val active = cover != NativeSurfaceWeather.DRY
        val bounds = field?.bounds
        material.setParameter("surfaceWeather", cover.snow, cover.wet)
        material.setParameter("weatherSurfaceBounds", bounds?.get(0)?.toFloat() ?: 0f, bounds?.get(1)?.toFloat() ?: 0f,
            bounds?.get(2)?.toFloat() ?: 1f, bounds?.get(3)?.toFloat() ?: 1f)
        material.setParameter("weatherGround", if (active) checkNotNull(field).texture else runtimeTexture(), weatherSurfaceSampler)
    }

    private fun refreshWeatherSurfaceField() {
        val particle = weatherPackets.firstOrNull()
        val key = particle?.groundKey
        val bounds = particle?.weather?.groundBounds
        val previous = weatherSurfaceField
        if (previous?.key == key && previous?.bounds == bounds) return

        weatherSurfaceField = if (key == null) null else WeatherSurfaceField(key, checkNotNull(bounds),
            textures.acquire(key) { error("Missing particle height texture") })
        nativeEnvironment?.uniforms?.let { uniforms ->
            for (draw in owners?.snapshot().orEmpty().values.flatten() + panoramas) {
                if (draw.receivesWeather) applyGeneratedUniforms(draw, uniforms)
            }
        }
        previous?.let { textures.release(it.key) }
    }

    private fun receivesWeather(source: PacketSource, packet: DrawPacket, material: JSONObject): Boolean {
        if (source.nativeSurfaceState == null || packet.layer != "static" || !material.getBoolean("depthWrite") ||
            material.getBoolean("transparent") || !material.getBoolean("colorWrite")) return false
        return packet.owner == "world" || packet.owner.startsWith("building:") || packet.owner.startsWith("reward:") ||
            packet.owner == PacketOwners.BLUEPRINT_PLACEHOLDER || packet.owner == PacketOwners.NEIGHBOURS
    }

    private fun generatedSource(input: NativePacketSource, environment: NativeSceneEnvironment, camera: NativeSceneCamera, animals: NativeAnimalScene? = null): PacketSource {
        val world = requireNotNull(input.world)
        input.validateRuntime(environment)
        for (material in world.materials) {
            val m = JSONObject(material)
            if (!m.isNull("texture")) require(m.getInt("texture") in input.textures.indices)
        }
        for (packet in world.packets) if (input.surfaces[packet.material].optics.fluidSurface) {
            require(packet.auxChannels == listOf("instanceFaceOcclusion", "instanceMaterialResponse"))
        }
        val metadata = camera.metadata().put("textures", input.textureMetadata())
        require(environment.surfaceState != null || input.bindings.all { it == null })
        val ground = input.precipitation?.input?.ground?.texture
        val animal = animals?.takeIf { input.layer == NativePacketLayer.ANIMALS }
        return PacketSource(
            metadata, world, input.geometryKeys, input.surfaces, environment.lighting, input.footprint, input.precipitation?.context,
            if (ground == null) emptyMap() else mapOf(0 to ground.heights),
            animal?.prepared?.habitat, animal?.initial, animal?.activityScale ?: 1.0,
            input.atlasSchedules.map { it.timeline() },
            input.textures.mapIndexed { i, t -> i to t }.toMap(),
            input.bindings, environment.surfaceState, environment.cloudColor, input.layer, ground,
            environment.sky, environment.directColor, input.owner,
            nativePaper = camera.paper, nativeThunderstorm = environment.storm?.thunderstorm == true, constructionSlices = input.constructionSlices,
        )
    }

    private fun uploadPlanned(plan: SettlementDraws.Plan, source: PacketSource, packet: DrawPacket): PacketGpu? {
        if (plan.isFollower(packet)) return null
        val batch = plan.batch(packet) ?: return createPacket(source, packet)
        return createPacket(source, packet.copy(count = batch.rows, bounds = batch.bounds), batch.upload())
    }

    private fun adopt(sources: List<PacketSource>, ownerNames: Set<String>, inputFootprint: GpuFootprint) {
        val source = sources.first()
        metadata = source.metadata
        coverage = sources.flatMap { it.surfaceCoverage }
        footprint = inputFootprint
        val weather = sources.mapNotNull { it.weather }
        require(weather.size <= 1)
        weatherContext = weather.singleOrNull()
        weatherState = weatherContext?.let { WeatherFieldState(it) }
        val animalSource = sources.filter { it.animalInitial != null }
        require(animalSource.size <= 1)
        animalSource.singleOrNull()?.let { a -> animalRuntime = NativeAnimalRuntime(requireNotNull(a.animalInput), checkNotNull(a.animalInitial), a.animalScale, a.nativePaper) }
        val eye = metadata.getJSONObject("camera").getJSONArray("position")
        for (i in 0..2) sourceEye[i] = eye.getDouble(i)
        sourceSkyRadius = SourceCamera.read(metadata.getJSONObject("cameraVolume")).sourceSkyRadius
        val staged = mutableListOf<PacketGpu>()
        val preparedAtlas = mutableListOf<AtlasGpu>()
        try {
            // Bake static opaque unit cubes (world trees/landmarks + static buildings/rewards)
            // into exposed-face-only, color-unified, USHORT-indexed world meshes.
            val bakedConsumed = java.util.IdentityHashMap<DrawPacket, Boolean>()
            val ownerBaked = LinkedHashMap<PacketSource, StaticVoxelBaker.OwnerBakeResult>()
            val panoramaBaked = if (batchSettlements && directionalShadows != null) {
                StaticVoxelBaker.bakePanorama(sources)
            } else StaticVoxelBaker.OwnerBakeResult(java.util.IdentityHashMap(), emptyList())
            val bakedPanoramaOwners = mutableSetOf<String>()
            if (batchSettlements) {
                for (current in sources) {
                    val owner = current.nativeOwner ?: continue
                    val bake = when {
                        owner == "world" -> StaticVoxelBaker.bakeOwner(current, splitQuadrants = true)
                        owner.startsWith("building:") || owner.startsWith("reward:") -> StaticVoxelBaker.bakeOwner(current, splitQuadrants = false)
                        else -> null
                    }
                    if (bake != null && bake.meshes.isNotEmpty()) {
                        ownerBaked[current] = bake
                        bakedConsumed.putAll(bake.consumed)
                    }
                }
            }
            val plan = SettlementDraws.Plan()
            if (batchSettlements) plan.plan(sources, bakedConsumed)
            val alternatives = if (batchSettlements && directionalShadows != null) {
                val budget = SettlementDraws.allowance(inputFootprint.instanceBytes, sources.sumOf { it.world.packets.size })
                SettlementDraws.panorama(plan, sources, budget, bakedConsumed, ::instanceNormalFlag)
            } else emptyList()
            val nearOnly = java.util.IdentityHashMap<DrawPacket, Boolean>()
            for (batch in alternatives) for (part in batch.parts) {
                nearOnly[part.draw] = true
                panoramaOwners += part.draw.owner
            }
            for (mesh in panoramaBaked.meshes) for (srcPkt in mesh.sourcePackets) {
                bakedPanoramaOwners += srcPkt.owner
                panoramaOwners += srcPkt.owner
            }
            for (current in sources) {
                preparedAtlas += prepareAtlasRuntime(current)
                val baked = ownerBaked[current]
                if (baked != null) {
                    val isNearPanorama = current.nativeOwner in bakedPanoramaOwners
                    for (mesh in baked.meshes) {
                        val layer = if (isNearPanorama && mesh.key.priority == 4 && mesh.key.castShadow && mesh.key.receiveShadow) {
                            SettlementDraws.NEAR
                        } else 1
                        staged += createBakedPacket(mesh, layer = layer)
                    }
                }
                for (packet in current.world.packets) {
                    if (bakedConsumed.containsKey(packet)) continue
                    val draw = if (nearOnly.containsKey(packet)) createPacket(current, packet, layer = SettlementDraws.NEAR)
                        else uploadPlanned(plan, current, packet) ?: continue
                    staged += draw
                }
            }
            if (alternatives.isNotEmpty() || panoramaBaked.meshes.isNotEmpty()) {
                val boxes = alternatives.map { it.bounds } + panoramaBaked.meshes.map { it.bounds }
                panoramaBounds = SettlementDraws.PanoramaBounds(boxes)
                for (mesh in panoramaBaked.meshes) {
                    panoramas += createBakedPacket(mesh, layer = SettlementDraws.WIDE, castShadowOverride = false)
                }
                for (batch in alternatives) {
                    val (input, leader) = batch.parts.first()
                    val packet = leader.copy(count = batch.rows, bounds = batch.bounds, castShadow = false)
                    panoramas += createPacket(input, packet, batch.upload(unifyColor = true), SettlementDraws.WIDE, overrideWhiteBaseColor = true)
                    panoramaBytes += batch.rows * 96L
                }
                for (draw in panoramas) attach(draw, true)
                footprint = inputFootprint.copy(instanceBytes = inputFootprint.instanceBytes + panoramaBytes)
            }
            drawGroups.putAll(plan.groups)
            for (draw in staged) attach(draw, true)
            val grouped = staged.groupBy { it.packet.owner }
            owners = OwnerResources(ownerNames.associateWith { grouped[it].orEmpty() }, ::destroyPacket)
            coverage = staged.map { it.coverage }.distinct()
            skyPackets = staged.filter { it.packet.layer == "sky" }
            stormPackets = staged.filter { it.coverage.optics.lightning }
            cloudPackets = staged.filter { it.coverage.optics.cloud != null }
            paperPackets = staged.filter { it.paper }
            lodPackets = staged.filter { it.packet.lod != null }.groupBy { it.packet.lod!!.id }
            lodSelector = ScenerySelector(sources.flatMap { it.world.packets })
            weatherPackets = staged.filter { it.weather != null }
            animalPackets = staged.filter { it.entity in animalSlots }
            payloadBytes = sources.sumOf { it.world.byteSize }
            atlasGpu = preparedAtlas
        } catch (error: Throwable) {
            for (a in preparedAtlas) a.close()
            try { retirePanorama() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            for (draw in staged.asReversed()) try { destroyPacket(draw) } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            throw error
        } finally {
            gpu.retireStaging()
        }
    }

    fun ownerToken(owner: String): OwnerToken? = owners?.token(owner)

    internal fun prepareConstruction(arrival: NativeConstructionArrival) {
        check(constructionDraws.isEmpty())
        val live = checkNotNull(owners).snapshot()
        // Stationary rows in a moving building can have faces normally
        // hidden by the approaching blocks. They receive the same offsets
        // uniform to expose their own cube faces until contact.
        val draws = arrival.owners.flatMap(live::getValue)
        check(draws.fold(0) { all, draw -> all or draw.constructionMask } == arrival.mask)
        constructionDraws = draws
        for (draw in draws) if (draw.constructionMask != 0) setConstructionBounds(draw, NativeConstructionArrival.MAX_HEIGHT)
        positionConstruction(arrival, 0L)
    }

    private fun setConstructionBounds(draw: PacketGpu, rise: Float) {
        val b = draw.packet.bounds
        val center = FloatArray(3) { (b.min[it] + b.max[it]) * .5f }
        val half = FloatArray(3) { max(.001f, (b.max[it] - b.min[it]) * .5f) }
        center[1] += rise * .5f
        half[1] += rise * .5f
        val renderables = engine.renderableManager
        renderables.setAxisAlignedBoundingBox(renderables.getInstance(draw.entity), Box(center, half))
    }

    internal fun positionConstruction(arrival: NativeConstructionArrival, elapsedMs: Long) {
        var changed = false
        for (i in constructionHeights.indices) {
            val next = if (arrival.mask and (1 shl i) != 0) arrival.height(i, elapsedMs) ?: -1f else 0f
            if (next != constructionHeights[i]) changed = true
            constructionHeights[i] = next
        }
        if (!changed) return
        val (a,b,c,d) = constructionHeights
        for (draw in constructionDraws) draw.material.setParameter("constructionHeights", a,b,c,d)
        if (constructionDraws.any { it.staticCaster }) directionalShadows?.invalidateMovingCasters()
    }

    internal fun clearConstruction() {
        for (draw in constructionDraws) {
            draw.material.setParameter("constructionHeights", 0f,0f,0f,0f)
            if (draw.constructionMask != 0) setConstructionBounds(draw, 0f)
        }
        if (constructionDraws.any { it.staticCaster }) directionalShadows?.invalidateMovingCasters()
        constructionDraws = emptyList()
        constructionHeights.fill(0f)
    }

    internal fun scaleSingleModel(owner: String, scale: Float) {
        val draws = owners?.snapshot()?.get(owner) ?: return
        val transforms = engine.transformManager
        val model = floatArrayOf(scale, 0f, 0f, 0f, 0f, scale, 0f, 0f, 0f, 0f, scale, 0f, 0f, 0f, 0f, 1f)
        for (draw in draws) transforms.setTransform(transforms.getInstance(draw.entity), model)
    }

    fun moonCenter(): DoubleArray {
        val draw = skyPackets.firstOrNull { it.coverage.optics.moon != null } ?: error("No source moon for this probe")
        return DoubleArray(3) { (draw.packet.bounds.min[it].toDouble() + draw.packet.bounds.max[it]) * .5 }
    }

    fun animalPickSnapshot(): NativeAnimalPickSnapshot? = animalRuntime?.let { nativeAnimalPicking?.snapshot(it.rig) }

    fun animalPickPoints(): List<Pair<Int, com.blockcolc.world.generation.BlockPoint>> {
        val rig = animalRuntime?.rig ?: return emptyList()
        val result = LinkedHashMap<Int, com.blockcolc.world.generation.BlockPoint>()
        repeat(rig.counts[0]) { slot ->
            val id = rig.actorId(0, slot)
            if (id !in result) result[id] = com.blockcolc.world.generation.BlockPoint(
                rig.value(0, slot, 12).toDouble(),
                rig.value(0, slot, 13).toDouble(),
                rig.value(0, slot, 14).toDouble(),
            )
        }
        return result.entries.map { it.key to it.value }
    }

    fun tapAnimal(id: Int): Boolean = animalRuntime?.community?.tap(id) == true

    fun animalCenter(kind: String): DoubleArray {
        val agents = animalRuntime?.community?.agents.orEmpty().filter { it.kind == kind }
        val a = (if (kind == "land") agents.lastOrNull() else agents.firstOrNull()) ?: error("No native animal kind $kind")
        return doubleArrayOf(a.position.x, a.position.y + .35, a.position.z)
    }

    private fun attach(draw: PacketGpu, visible: Boolean, updateShadows: Boolean = true) {
        beforeBulkPacketCommand()
        val next = visible && draw.skyVisible
        if (updateShadows && draw.packet.castShadow && draw.packet.lod?.detail != "distant" &&
            draw.packet.owner != PacketOwners.INTERIOR) {
            directionalShadows?.setCaster(draw.entity, next, draw.staticCaster, draw.material.takeIf { draw.casterDepthOverride })
        }
        if (draw.attached == next) return
        if (next) scene.addEntity(draw.entity) else scene.removeEntity(draw.entity)
        draw.attached = next
    }

    fun selectLod(eye: DoubleArray, target: DoubleArray, fov: Double, cssHeight: Double) {
        for ((id, full) in lodSelector?.update(eye, target, fov, cssHeight).orEmpty()) {
            for (draw in lodPackets.getValue(id)) attach(draw, (draw.packet.lod!!.detail == "full") == full, updateShadows = false)
        }
    }

    fun moveSky(x: Double, y: Double, z: Double, radius: Double) {
        if (closed || skyPackets.isEmpty()) return
        for (p in skyPackets) {
            val native = p.environment?.sky != null
            val scale = radius / (if (native) NativeSky.RADIUS else sourceSkyRadius)
            require(scale.isFinite() && scale > 0)
            skyTransform[0] = scale.toFloat(); skyTransform[5] = scale.toFloat(); skyTransform[10] = scale.toFloat()
            skyTransform[12] = (x - if (native) 0.0 else scale * sourceEye[0]).toFloat()
            skyTransform[13] = (y - if (native) 0.0 else scale * sourceEye[1]).toFloat()
            skyTransform[14] = (z - if (native) 0.0 else scale * sourceEye[2]).toFloat()
            engine.transformManager.setTransform(engine.transformManager.getInstance(p.entity), skyTransform)
        }
    }

    private fun dummyInstanceTexture(): Texture {
        dummyInstanceData?.let { return it }
        val texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA32F).build(engine)
        try {
            val buf = java.nio.ByteBuffer.allocateDirect(16).order(java.nio.ByteOrder.nativeOrder())
            buf.putFloat(1f).putFloat(1f).putFloat(1f).putFloat(1f).flip()
            texture.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.FLOAT))
            dummyInstanceData = texture
            return texture
        } catch (error: Throwable) {
            engine.destroyTexture(texture)
            throw error
        }
    }

    private fun runtimeTexture(): Texture {
        runtimeData?.let { return it }
        val texture = Texture.Builder().width(WorldRuntimeUniforms.texels(directionalShadows != null)).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA32F).build(engine)
        runtimeData = texture
        setRuntime(0f, false, cloudSeconds = runtimeCloudSeconds, weatherElapsedMs = runtimeWeatherElapsedMs)
        return texture
    }

    fun setRuntime(
        seconds: Float,
        enabled: Boolean = true,
        cloudSeconds: Float = seconds,
        weatherElapsedMs: Float = seconds * 1000f,
        cascadeSeconds: Float = seconds,
        atlasElapsedMs: Float = weatherElapsedMs,
        atlasMotion: Boolean = true,
        waitForCamera: Boolean = false,
    ) {
        require(
            seconds in 0f..Float.MAX_VALUE && cloudSeconds in 0f..Float.MAX_VALUE &&
                weatherElapsedMs in 0f..Float.MAX_VALUE && cascadeSeconds in 0f..Float.MAX_VALUE,
        )
        runtimeCloudSeconds = cloudSeconds
        runtimeWeatherElapsedMs = weatherElapsedMs
        val texture = runtimeData ?: return
        runtimeUniforms.time(seconds, enabled, cloudSeconds, weatherElapsedMs, cascadeSeconds)
        // A zoom changes the fog range in this same frame. Let the camera
        // publish both sets of values in one texture transfer when possible.
        pendingClock = true
        if (!waitForCamera) uploadRuntime(texture)
        clockUploads++
        for (a in atlasGpu) {
            a.timeline.sample(floor(atlasElapsedMs.toDouble() / 50) * 50, freeze = !atlasMotion)
            if (!a.timeline.dirty) continue
            val frames = textures[a.framesKey]
            val blend = textures[a.blendKey]
            if (frames == null || blend == null) continue
            if (!a.frames.available || !a.blends.available) {
                atlasBackpressure++
                continue
            }
            a.frames.upload(engine, frames, a.timeline.pixels)
            a.blends.upload(engine, blend, a.timeline.blendPixels)
            a.timeline.uploaded()
            atlasUploads++
        }
    }

    /** Staged scenes can share the underlying View. Publish after adoption,
     * before the first draw, including rollback and interior shadow changes. */
    internal fun publishFrameEnvironment() {
        val environment = nativeEnvironment?.uniforms
        if (shareSurfaceLighting && environment?.surfaceState != null && environment !== publishedEnvironment) {
            NativeFrameLighting.vectors(environment).forEachIndexed { slot, vector ->
                checkNotNull(environmentView).setMaterialGlobal(slot, vector)
            }
            publishedEnvironment = environment
        }
        if (directionalShadows?.projection !== publishedProjection) runtimeData?.let(::uploadRuntime)
    }

    private fun uploadRuntime(texture: Texture) {
        val projection = directionalShadows?.projection
        texture.setImage(engine, 0, Texture.PixelBufferDescriptor(runtimeUniforms.bytes(projection), Texture.Format.RGBA, Texture.Type.FLOAT))
        publishedProjection = projection
        pendingClock = false
    }

    /** One shared upload, independent of packet count. A sample that was
     * calculated before a gesture is always projected at the latest distance. */
    fun projectFog(distance: Double, depthOffset: Double = 0.0) {
        require(distance.isFinite() && distance > 0 && depthOffset.isFinite() && depthOffset >= 0)
        cameraDistance = distance
        cameraDepthOffset = depthOffset
        applyProjectedFog(nativeEnvironment?.uniforms?.fogProjection)
    }

    private fun applyProjectedFog(projection: NativeFogProjection?) {
        val next = projection?.range(cameraDistance)?.let { NativeFogRange(it.near + cameraDepthOffset, it.far + cameraDepthOffset) }
        if (next == projectedFog) {
            if (pendingClock) runtimeData?.let(::uploadRuntime)
            return
        }
        val previous = projectedFog
        try {
            runtimeUniforms.fog(next)
            runtimeData?.let(::uploadRuntime)
            for (draw in paperPackets) gpu.applyPaperFog(draw.material, next)
            projectedFog = next
            fogProjectionUploads++
        } catch (error: Throwable) {
            try {
                runtimeUniforms.fog(previous)
                runtimeData?.let(::uploadRuntime)
                for (draw in paperPackets) gpu.applyPaperFog(draw.material, previous)
            } catch (rollback: Throwable) {
                error.addSuppressed(rollback)
            }
            throw error
        }
    }

    private fun prepareAtlasRuntime(source: PacketSource): List<AtlasGpu> {
        val prepared = mutableListOf<AtlasGpu>()
        try {
            for (t in source.atlasTimelines) prepared += AtlasGpu(t, gpu.textureKey(source, t.texture), gpu.textureKey(source, t.blendTexture), source.nativeOwner)
            return prepared
        } catch (error: Throwable) {
            for (a in prepared) a.close()
            throw error
        }
    }

    fun updateWeather(eye: DoubleArray, target: DoubleArray, fov: Double, aspect: Double, near: Double, far: Double, cssHeight: Double, coarse: Boolean = false) {
        val state = weatherState ?: return
        val context = weatherContext ?: return
        val weather = weatherPackets.firstOrNull()?.weather ?: return
        val population = context.populations.single { it.kind == if (weather.snow) "snow" else "rain" }
        val frame = state.update(weather, population, eye, target, fov, aspect, near, far, cssHeight, coarse = coarse)
        if (frame == weatherFrame) return
        weatherFrame = frame
        val data = weather.motionData(frame)
        for (draw in weatherPackets) {
            val visible = draw.weatherMinimumIndex < frame.count
            attach(draw, visible)
            if (visible) {
                data[0] = weather.elapsedMs.toFloat() - (draw.weatherOriginMs ?: 0f)
                draw.material.setParameter("motionData", MaterialInstance.FloatElement.MAT4, data, 0, 1)
            }
        }
    }

    fun advanceAnimals(nowNs: Long, eye: DoubleArray, target: DoubleArray, fov: Double, aspect: Double, near: Double, far: Double, motion: Boolean, orthographic: Boolean = false, planningBudgetNs: Long = 2_000_000L) {
        val runtime = animalRuntime ?: return
        if (!runtime.isDue(nowNs) && !animalPending) return
        if (runtime.advance(nowNs, AnimalCamera(eye, target, fov, aspect, near, far, orthographic), motion, planningBudgetNs)) animalPending = true
        if (!animalPending) return
        val targets = animalPackets.filter { draw ->
            val (kind, slots) = animalSlots.getValue(draw.entity)
            slots.any { it < runtime.rig.counts[kind] }
        }
        if (targets.any { !animalUploads.getValue(it.entity).available }) {
            animalBackpressure++
            return
        }
        for (draw in animalPackets) {
            if (draw in targets) {
                val (kind, slots) = animalSlots.getValue(draw.entity)
                animalUploads.getValue(draw.entity).upload(engine, checkNotNull(draw.data), runtime.rig, kind, slots)
                attach(draw, true)
            } else {
                attach(draw, false)
            }
        }
        animalUploadFrames++
        animalPending = false
    }

    fun updateLightning(elapsedMs: Double, distance: Double, fov: Double, cssHeight: Double, motion: Boolean) {
        val runtime = stormRuntime ?: return
        stormElapsedMs = elapsedMs
        // Configure on this renderer's actual double-precision visible clock.
        // A scene replacement can inherit a long-running clock; neither zero
        // nor a rounded GPU float is a valid first-strike time origin.
        runtime.configure(checkNotNull(stormWeather), elapsedMs)
        val frame = runtime.update(elapsedMs, motion)
        val burst = frame.burst
        applyStormFlash(NativeStormFlash.from(frame))
        if (burst == null) {
            for (draw in stormPackets) attach(draw, false)
            stormVisible = false
            return
        }
        val scale = PrecipitationMath.crossSection(.11, distance, fov, cssHeight, 2.6, 32.0).first
        if (stormPose != burst.index || stormScale != scale) {
            if (stormPackets.any { !stormUploads.getValue(it.entity).available }) {
                for (draw in stormPackets) attach(draw, false)
                stormVisible = false
                return
            }
            for (draw in stormPackets) stormUploads.getValue(draw.entity).upload(engine, checkNotNull(draw.data)) { NativeLightningRows.write(burst.vertices, scale, it) }
            stormPose = burst.index
            stormScale = scale
        }
        val opacity = frame.opacity.toFloat()
        if (stormOpacity != opacity) {
            val color = LinearRgb.fromSrgb(0xf2f7ff)
            for (draw in stormPackets) draw.material.setParameter("baseColor", color.red, color.green, color.blue, opacity)
            stormOpacity = opacity
        }
        for (draw in stormPackets) attach(draw, true)
        stormVisible = stormPackets.isNotEmpty()
    }

    private fun applyStormFlash(value: NativeStormFlash) {
        if (value == stormFlash) return
        val position = value.position
        if (stormLight != 0) {
            val lights = engine.lightManager
            val instance = lights.getInstance(stormLight)
            lights.setPosition(instance, position.x.toFloat(), position.y.toFloat(), position.z.toFloat())
            lights.setIntensityCandela(instance, value.intensity)
        }
        for (draw in cloudPackets) draw.material.setParameter("stormFlash", position.x.toFloat(), position.y.toFloat(), position.z.toFloat(), value.intensity)
        stormFlash = value
        stormFlashPeak = max(stormFlashPeak, value.intensity)
    }

    fun pauseRuntime() {
        animalRuntime?.pause()
        stormRuntime?.update(stormElapsedMs, false)
        applyStormFlash(NativeStormFlash.NONE)
        for (draw in stormPackets) attach(draw, false)
        stormVisible = false
    }

    fun resize(width: Int, height: Int) {
        require(width > 0 && height > 0)
        for (draw in owners?.snapshot().orEmpty().values.flatten() + panoramas) if (!draw.paper) {
            draw.material.setParameter("viewportSize", width.toFloat(), height.toFloat())
        }
    }

    /** Diagnostic injection exercises genuine partial-upload cleanup. */
    fun replaceOwner(fixture: String, owner: String, expected: OwnerToken, failAfterPackets: Int? = null): OwnerUpdateResult {
        check(!closed)
        check(nativeEnvironment == null) { "A generated world cannot load a fixture replacement" }
        val store = owners ?: error("World not loaded")
        if (store.token(owner) != expected) return OwnerUpdateResult(false)
        return replaceSource(owner, expected, fixtures.read("$fixture-update", projectionOnly), failAfterPackets)
    }

    fun replaceGenerated(input: NativePacketSource, expected: OwnerToken, failAfterPackets: Int? = null): OwnerUpdateResult =
        replaceGeneratedMany(listOf(input), mapOf(input.owner to expected), failAfterPackets)

    private var neighbours: List<AnimalSolid> = emptyList()

    /** Anonymous tap points in the committed geometry, for instrumented
     * projection checks. No peer identifiers or project orbit targets. */
    fun housePickPoints() = neighbours.filter { it.id.endsWith(":body") }.map {
        com.blockcolc.world.generation.BlockPoint(
            (it.minX + it.maxX) * .5, (it.minY + it.maxY) * .5, (it.minZ + it.maxZ) * .5,
        )
    }

    internal fun replaceNeighbours(source: NativePacketSource, expected: OwnerToken, solids: List<AnimalSolid>): OwnerUpdateResult {
        require(source.owner == PacketOwners.NEIGHBOURS)
        // Lighting toggles shouldn't interrupt a walk or send birds back to
        // their origin. Only changed footprints need a new collision revision.
        val collision = if (neighbours == solids) null else animalRuntime?.prepareOwners(mapOf(source.owner to solids))
        val result = replaceGenerated(source, expected)
        if (result.accepted) {
            collision?.commit()
            neighbours = solids
        }
        return result
    }

    internal fun replacePlanner(source: NativePacketSource, expected: OwnerToken): OwnerUpdateResult {
        require(source.owner == PacketOwners.PLANNER)
        return replaceGenerated(source, expected)
    }

    /** Weather owns multiple independent sources, but publishes one result.
     * Validate the final world's budget, then upload every new owner before
     * changing attachments. A failed cloud/rain upload keeps both old owners. */
    fun replaceGeneratedMany(
        inputs: List<NativePacketSource>,
        expected: Map<String, OwnerToken>,
        failAfterPackets: Int? = null,
        animals: NativeAnimalScene? = null,
    ): OwnerUpdateResult {
        check(!closed)
        val environment = requireNotNull(nativeEnvironment) { "No generated world loaded" }
        val sources = inputs.toList()
        val tickets = expected.toMap()
        val store = owners ?: error("World not loaded")
        require(sources.isNotEmpty() && sources.map { it.owner }.distinct().size == sources.size && sources.map { it.owner }.toSet() == tickets.keys)
        require(sources.all { it.owner != "world" })
        if (tickets.any { store.token(it.key) != it.value }) return OwnerUpdateResult(false)
        require(tickets.keys.all { owner -> drawGroups[owner]?.all { it in tickets } != false }) {
            "A settlement batch must be replaced atomically"
        }
        for (input in sources) input.validateRuntime(environment.uniforms)
        val inventory = requireNotNull(nativeInventory).replacing(sources)
        val previousAnimals = nativeAnimalPrepared
        val candidateAnimals = animals?.prepared
        val collision = if (previousAnimals != null && candidateAnimals != null) {
            require(
                previousAnimals.habitat.surfaces === candidateAnimals.habitat.surfaces &&
                    previousAnimals.bounds == candidateAnimals.bounds &&
                    previousAnimals.center == candidateAnimals.center &&
                    previousAnimals.owners.keys == candidateAnimals.owners.keys,
            ) { "Animal terrain or owner layout needs a full scene adoption" }
            val changed = candidateAnimals.owners.filter { (owner, values) -> previousAnimals.owners[owner] !== values }
            require(changed.keys.all { owner -> sources.any { it.owner == owner } }) { "Animal collision changes need matching GPU owner uploads" }
            if (changed.isEmpty()) null else checkNotNull(animalRuntime).prepareOwners(changed)
        } else {
            require(previousAnimals == null || sources.none { it.owner.startsWith("building:") || it.owner.startsWith("reward:") }) {
                "Generated building updates need current animal collision input"
            }
            null
        }
        val prepared = sources.associate { it.owner to it.world?.let { _ -> generatedSource(it, environment.uniforms, environment.camera) } }
        val bakedConsumed = java.util.IdentityHashMap<DrawPacket, Boolean>()
        val ownerBaked = LinkedHashMap<String, StaticVoxelBaker.OwnerBakeResult>()
        if (batchSettlements) {
            for ((owner, src) in prepared) {
                if (src != null && (owner.startsWith("building:") || owner.startsWith("reward:"))) {
                    val bake = StaticVoxelBaker.bakeOwner(src, splitQuadrants = false)
                    if (bake.meshes.isNotEmpty()) {
                        ownerBaked[owner] = bake
                        bakedConsumed.putAll(bake.consumed)
                    }
                }
            }
        }
        val plan = SettlementDraws.Plan()
        if (batchSettlements && tickets.keys.any(drawGroups::containsKey)) {
            plan.rebuild(drawGroups, prepared.values.filterNotNull(), bakedConsumed)
        }
        val preparedAtlas = mutableListOf<AtlasGpu>()
        var uploads = 0
        var result = OwnerUpdateResult(false)
        try {
            withVulkanBulkCommands(enabled = true) {
                for (source in prepared.values.filterNotNull()) preparedAtlas += prepareAtlasRuntime(source)
                result = store.replaceMany(
                    tickets,
                    { owner, staged ->
                        val baked = ownerBaked[owner]
                        if (baked != null) {
                            for (mesh in baked.meshes) {
                                staged += createBakedPacket(mesh)
                                uploads++
                                if (failAfterPackets != null && uploads >= failAfterPackets) error("Injected staged-upload failure")
                            }
                        }
                        for (packet in prepared[owner]?.world?.packets.orEmpty()) {
                            if (bakedConsumed.containsKey(packet)) continue
                            val draw = uploadPlanned(plan, checkNotNull(prepared[owner]), packet) ?: continue
                            staged += draw
                            uploads++
                            if (failAfterPackets != null && uploads >= failAfterPackets) error("Injected staged-upload failure")
                        }
                    },
                    { previous, next ->
                        val old = previous.values.flatten()
                        val visible = old.map { it.attached }
                        val staged = next.values.flatten()
                        try {
                            for (draw in staged) attach(draw, true)
                            for (draw in old) attach(draw, false)
                        } catch (error: Throwable) {
                            for (draw in staged) try { attach(draw, false) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                            for ((i, draw) in old.withIndex()) try { attach(draw, visible[i]) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                            throw error
                        }
                    },
                )
            }
        } catch (error: Throwable) {
            for (a in preparedAtlas) a.close()
            refreshGeneratedRuntime()
            throw error
        } finally {
            gpu.retireStaging()
        }
        if (result.accepted) {
            // Publish only after attachment succeeded. On rollback the old
            // owner tokens and their coupling remain an exact match.
            // Any changed member retires the optional far draws as a single
            // operation. The old near packets were always retained; current
            // owner replacements and a failed swap need no second upload.
            if (panoramas.isNotEmpty() && (tickets.keys.any(panoramaOwners::contains) ||
                    inventory.footprint.instanceBytes + panoramaBytes > 64L * 1024 * 1024 ||
                    loadedPackets > 30_000)) retirePanorama()
            for (owner in tickets.keys) drawGroups.remove(owner)
            drawGroups.putAll(plan.groups)
            val replaced = atlasGpu.filter { it.owner in tickets.keys }
            atlasGpu = atlasGpu.filter { it.owner !in tickets.keys } + preparedAtlas
            for (a in replaced) a.close()
            collision?.commit()
            if (candidateAnimals != null) nativeAnimalPrepared = candidateAnimals
            refreshGeneratedRuntime()
            if (sources.any { it.owner == PacketOwners.PRECIPITATION }) {
                weatherContext = sources.single { it.owner == PacketOwners.PRECIPITATION }.precipitation?.context
                weatherState = weatherContext?.let { WeatherFieldState(it) }
                weatherFrame = null
                refreshWeatherSurfaceField()
            }
            if (sources.any { it.owner == PacketOwners.LIGHTNING }) {
                stormPose = -1L; stormScale = Double.NaN; stormOpacity = Float.NaN; stormVisible = false
            }
            nativeInventory = inventory
            footprint = inventory.footprint.copy(instanceBytes = inventory.footprint.instanceBytes + panoramaBytes)
            payloadBytes = inventory.payloadBytes.toInt()
        } else {
            for (a in preparedAtlas) a.close()
        }
        return result
    }

    private fun refreshGeneratedRuntime() {
        val draws = owners?.snapshot().orEmpty().values.flatten() + panoramas
        coverage = draws.map { it.coverage }.distinct()
        weatherPackets = draws.filter { it.weather != null }
        skyPackets = draws.filter { it.packet.layer == "sky" }
        stormPackets = draws.filter { it.coverage.optics.lightning }
        cloudPackets = draws.filter { it.coverage.optics.cloud != null }
        paperPackets = draws.filter { it.paper }
        animalPackets = draws.filter { it.entity in animalSlots }
        animalPending = true
        hasAnimation = draws.any { it.coverage.optics.let { o -> o.night.stars > 0 || o.cloud != null || o.precipitation != null || o.cascade != null || o.atlas?.animated == true } || it.entity in animalSlots } || stormWeather?.thunderstorm == true
    }

    /** Every admitted threshold is generated by the current production builder,
     * including newly exposed faces and collision. No 60%-only demonstration. */
    fun replaceConstruction(fixture: String, progress: Int, expected: OwnerToken): OwnerUpdateResult {
        val source = fixtures.readConstructionUpdate(fixture, progress, metadata.getString("binarySha256"), projectionOnly)
        return replaceSource("building:complex-0", expected, source, null)
    }

    private fun replaceSource(owner: String, expected: OwnerToken, source: PacketSource, failAfterPackets: Int?): OwnerUpdateResult {
        check(!closed)
        val store = owners ?: error("World not loaded")
        if (store.token(owner) != expected) return OwnerUpdateResult(false)
        require(source.world.packets.all { it.owner == owner }) { "Replacement crosses owner boundary" }
        val colliders = source.animalInput?.solids
        if (animalRuntime != null) {
            require(colliders != null)
            animalRuntime!!.habitat.world.validateOwner(owner, colliders)
        }
        val preparedAtlas = prepareAtlasRuntime(source)
        var adopted = false
        try {
            return store.replace(
                owner,
                expected,
                { staged ->
                    for (packet in source.world.packets) {
                        staged += createPacket(source, packet)
                        if (failAfterPackets != null && staged.size >= failAfterPackets) error("Injected staged-upload failure")
                    }
                },
                { previous, staged ->
                    val visible = previous.map { it.attached }
                    try {
                        for (draw in staged) attach(draw, true)
                        for (draw in previous) attach(draw, false)
                        if (colliders != null) animalRuntime?.replaceOwner(owner, colliders)
                    } catch (error: Throwable) {
                        for (draw in staged) try { attach(draw, false) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                        for ((i, draw) in previous.withIndex()) try { attach(draw, visible[i]) } catch (rollback: Throwable) { error.addSuppressed(rollback) }
                        throw error
                    }
                },
            ).also { result ->
                if (result.accepted) {
                    val replaced = atlasGpu.filter { it.owner == owner }
                    atlasGpu = atlasGpu.filter { it.owner != owner } + preparedAtlas
                    adopted = true
                    for (a in replaced) a.close()
                }
            }
        } finally {
            if (!adopted) for (a in preparedAtlas) a.close()
        }
    }

    fun diagnostics(): JSONObject = buildPacketDiagnostics(
        engine = engine,
        ownerSnapshot = owners?.snapshot().orEmpty(),
        geometry = geometry,
        textures = textures,
        surfaceEffectsEnabled = surfaceEffectsEnabled,
        surfaceOpticsEnabled = surfaceOpticsEnabled,
        nightReflectionsEnabled = nightReflectionsEnabled,
        fogEnabled = fogEnabled,
        projectedFog = projectedFog,
        cameraDistance = cameraDistance,
        fogProjectionUploads = fogProjectionUploads,
        nativeEnvironment = nativeEnvironment,
        runtimeCloudSeconds = runtimeCloudSeconds,
        runtimeWeatherElapsedMs = runtimeWeatherElapsedMs,
        clockUploads = clockUploads,
        hasAnimation = hasAnimation,
        skyPackets = skyPackets,
        stormRuntime = stormRuntime,
        stormVisible = stormVisible,
        stormUploads = stormUploads,
        stormPackets = stormPackets,
        stormLight = stormLight,
        stormFlash = stormFlash,
        stormFlashPeak = stormFlashPeak,
        cloudPackets = cloudPackets,
        instanceRowUploads = instanceRowUploads,
        weatherPackets = weatherPackets,
        weatherFrame = weatherFrame,
        weatherState = weatherState,
        animalRuntime = animalRuntime,
        animalUploadFrames = animalUploadFrames,
        animalBackpressure = animalBackpressure,
        atlasUploads = atlasUploads,
        atlasBackpressure = atlasBackpressure,
        atlasGpu = atlasGpu,
        coverage = coverage,
        metadata = if (this::metadata.isInitialized) metadata else null,
        lodSelector = lodSelector,
        footprint = footprint,
        vertexUploadChunks = gpu.vertexUploadChunks,
        peakVertexUploadBytes = gpu.peakVertexUploadBytes,
        loadedPackets = loadedPackets,
    ).put("largeUploadChunks", gpu.largeUploadChunks)
        .put("stagingDrains", gpu.stagingDrains)

    private fun createBakedPacket(
        baked: StaticVoxelBaker.BakedMesh,
        layer: Int = 1,
        castShadowOverride: Boolean? = null,
    ): PacketGpu {
        beforeBulkPacketCommand()
        val source = baked.sampleSource
        val sample = baked.samplePacket
        val key = "baked:${bakedGeometrySeq++}"
        val m = JSONObject(source.world.materials[sample.material])
        val textureId = if (m.isNull("texture")) null else m.getInt("texture")
        val textureKey = gpu.textureKey(source, textureId)
        val g = geometry.acquire(key) { gpu.createBakedGeometry(baked) }
        var acquiredTexture = false; var material: MaterialInstance? = null; var entity = 0
        try {
            val baseMap = textures.acquire(textureKey) { gpu.createTexture(source, textureId) }; acquiredTexture = true
            val environmentBinding = source.nativeBindings.getOrNull(sample.material)
            val projectedSurface = environmentBinding?.surface?.resolve(checkNotNull(source.nativeSurfaceState)) ?: source.surfaceCoverage[sample.material]
            val boundSurface = projectedSurface.copy(optics = projectedSurface.optics.copy(atlas = source.surfaceCoverage[sample.material].optics.atlas))
            val receivesWeather = receivesWeather(source, sample, m) && !boundSurface.optics.fluidSurface &&
                environmentBinding?.surface?.weatherWater != true && boundSurface.optics.cascade == null
            val shadowCache = directionalShadows
            val cachedReceiver = shadowCache != null && baked.key.receiveShadow && !source.nativeDirect
            val materialName = if (cachedReceiver) "lit-cached-shadow-opaque" else "lit-opaque"
            val instance = gpu.program(materialName).createInstance(); material = instance
            entity = EntityManager.get().create(); engine.transformManager.create(entity)
            instance.setParameter("constructionHeights", 0f, 0f, 0f, 0f)
            val nearest = TextureSampler(TextureSampler.MinFilter.NEAREST, TextureSampler.MagFilter.NEAREST, TextureSampler.WrapMode.CLAMP_TO_EDGE)
            instance.setParameter("instanceData", dummyInstanceTexture(), nearest)
            instance.setParameter("runtimeData", runtimeTexture(), nearest)
            instance.setParameter("baseMap", baseMap, gpu.sampler(source, textureId))
            instance.setParameter("atlasLookup", baseMap, nearest)
            instance.setParameter("atlasBlend", baseMap, nearest)
            val weatherField = weatherSurfaceField?.takeIf { receivesWeather }
            instance.setParameter("weatherGround", weatherField?.texture ?: baseMap, nearest)
            // Material base color was already multiplied into per-vertex COLOR.
            instance.setParameter("baseColor", 1f, 1f, 1f, 1f)
            val skyVisible = gpu.applySkyUniforms(
                instance, null, source.nativeSkyState, source.lighting.exposure, source.nativeDirect,
                baked.key.toneMapped, source.nativeSurfaceState?.weather ?: NativeSurfaceWeather.DRY, weatherField?.bounds,
                source.nativeSurfaceState?.season?.takeIf { sample.owner == "world" }, false,
                source.nativeSurfaceState?.nightFactor ?: 0f,
            )
            instance.setParameter("uvRowU", 1f, 0f, 0f)
            instance.setParameter("uvRowV", 0f, 1f, 0f)
            // Bit 2 = vertexColors, Bit 8 = identity normal, Bit 32 = frame surface lighting,
            // Bit 64 = IDENTITY_INSTANCE (0 texelFetches), Bit 128 = BAKED_CUBE_EDGE (UV-based edge).
            val vertexFlags = (if (baked.key.flipY) 1 else 0) or 2 or 8 or 64 or 128 or
                (if (shareSurfaceLighting && environmentBinding?.surface != null) NativeFrameLighting.SURFACE_FLAG else 0)
            instance.setParameter("vertexFlags", vertexFlags)
            instance.setParameter("alphaCutoff", 0f)
            instance.setParameter("billboardMode", 0)
            instance.setParameter("pointSize", 1f)
            instance.setParameter("billboardCenter", 0.5f, 0.5f)
            instance.setParameter("viewportSize", 720f, 960f)
            gpu.applySurfaceUniforms(instance, boundSurface)
            instance.setParameter("motionKind", 0)
            val zeroMotion = FloatArray(16).apply { this[1] = 1f; this[2] = 1f }
            instance.setParameter("motionData", MaterialInstance.FloatElement.MAT4, zeroMotion, 0, 1)
            if (!cachedReceiver) gpu.applyLambert(instance, null)
            instance.setParameter("stormFlash", stormFlash.position.x.toFloat(), stormFlash.position.y.toFloat(), stormFlash.position.z.toFloat(), stormFlash.intensity)
            instance.setParameter("skyBackdrop", 0)
            instance.setParameter("normalSign", 1f)
            instance.setParameter("fluidSurface", false)
            instance.setParameter("distanceOpacity", false)
            val fog = source.lighting.fog
            instance.setParameter("fogEnabled", fogEnabled && baked.key.fog && fog != null)
            val fogColor = fog?.color ?: listOf(0f, 0f, 0f)
            instance.setParameter("fogColor", fogColor[0], fogColor[1], fogColor[2])
            instance.setParameter("fogRange", fog?.near ?: 0f, fog?.far ?: 1f)
            val optics = if (surfaceOpticsEnabled) boundSurface.optics else SurfaceOptics.NONE
            val roughness = Float.fromBits(baked.key.roughnessBits)
            val metallic = Float.fromBits(baked.key.metalnessBits)
            instance.setParameter("roughness", optics.roughness(roughness))
            instance.setParameter("metallic", optics.metallic(metallic))
            val emR = Float.fromBits(baked.key.emissiveRBits)
            val emG = Float.fromBits(baked.key.emissiveGBits)
            val emB = Float.fromBits(baked.key.emissiveBBits)
            val fixedEm = Float.fromBits(baked.key.emissiveIntensityBits)
            val emStrength = source.nativeSurfaceState?.let { environmentBinding?.emission(it, fixedEm) } ?: fixedEm
            instance.setParameter("emissive", emR * emStrength, emG * emStrength, emB * emStrength)
            instance.setDoubleSided(false)
            instance.setCullingMode(Material.CullingMode.BACK)
            instance.setDepthWrite(true)
            instance.setColorWrite(true)
            instance.setDepthCulling(true)
            instance.setDepthFunc(when (reversedDepthComparison(baked.key.depthFunc)) {
                DepthComparison.LESS -> TextureSampler.CompareFunction.LESS
                DepthComparison.LESS_EQUAL -> TextureSampler.CompareFunction.LESS_EQUAL
                DepthComparison.GREATER_EQUAL -> TextureSampler.CompareFunction.GREATER_EQUAL
                DepthComparison.GREATER -> TextureSampler.CompareFunction.GREATER
                else -> TextureSampler.CompareFunction.GREATER_EQUAL
            })
            val b = baked.bounds
            val center = FloatArray(3) { (b.min[it] + b.max[it]) * .5f }
            val half = FloatArray(3) { max(.001f, (b.max[it] - b.min[it]) * .5f) }
            val casts = castShadowOverride ?: baked.key.castShadow
            val synthetic = sample.copy(count = 1, bounds = b, castShadow = casts)
            RenderableManager.Builder(1).geometry(0, RenderableManager.PrimitiveType.TRIANGLES, g.vertex, g.index).material(0, instance)
                .boundingBox(Box(center, half)).culling(cullingEnabled)
                .apply { if (layer != 1) layerMask(SettlementDraws.BANDS or 1, layer) }
                .priority(baked.key.priority).instances(1).castShadows(casts).receiveShadows(baked.key.receiveShadow).build(engine, entity)
            val staticCaster = shadowCache != null && casts
            if (cachedReceiver) checkNotNull(shadowCache).addReceiver(instance)
            return PacketGpu(
                synthetic, entity, null, instance, key, textureKey, null, null, 0,
                coverage = boundSurface, fog = baked.key.fog, environment = environmentBinding,
                emission = LinearRgb(emR, emG, emB), emissionStrength = fixedEm,
                roughness = roughness, metallic = metallic, lit = true,
                skyVisible = skyVisible, toneMapped = baked.key.toneMapped,
                staticCaster = staticCaster, casterDepthOverride = false,
                constructionMask = 0, receivesWeather = receivesWeather,
            )
        } catch (error: Throwable) {
            if (entity != 0) { engine.destroyEntity(entity); EntityManager.get().destroy(entity) }
            material?.let { directionalShadows?.removeReceiver(it); engine.destroyMaterialInstance(it) }
            if (acquiredTexture) textures.release(textureKey)
            geometry.release(key)
            throw error
        }
    }

    private fun createPacket(
        source: PacketSource,
        packet: DrawPacket,
        mergedRows: java.nio.ByteBuffer? = null,
        layer: Int = 1,
        overrideWhiteBaseColor: Boolean = false,
    ): PacketGpu {
        beforeBulkPacketCommand()
        val key = source.geometryKeys[packet.geometry]
        val m = JSONObject(source.world.materials[packet.material])
        if (source.world.geometries[packet.geometry].paper) return createPaperPacket(source, packet, key, m)
        val textureId = if (m.isNull("texture")) null else m.getInt("texture")
        val textureKey = gpu.textureKey(source, textureId)
        val weather = source.surfaceCoverage[packet.material].optics.precipitation
        val groundKey = weather?.let { gpu.textureKey(source, it.groundTexture) }
        val animalKind = if (packet.auxChannels == listOf("animalSlot")) source.world.section(packet.aux!!).getFloat(4).toInt() else null
        val g = geometry.acquire(key) { gpu.createGeometry(source, source.world.geometries[packet.geometry]) }
        var acquiredTexture = false; var acquiredGround = false; var material: MaterialInstance? = null; var data: Texture? = null; var entity = 0
        val atlasKeys = mutableListOf<String>()
        try {
            val baseMap = textures.acquire(textureKey) { gpu.createTexture(source, textureId) }; acquiredTexture = true
            val ground = if (weather != null) {
                textures.acquire(groundKey!!) { gpu.createTexture(source, weather.groundTexture) }.also { acquiredGround = true }
            } else baseMap
            // Route opaque animal packets (3 draws) to masked so *-opaque stays
            // completely free of discard (re-enabling Adreno Early-Z and LRZ).
            val blending = if (m.getBoolean("transparent")) {
                if (m.getInt("blending") == 2) "additive" else "transparent"
            } else if (m.getDouble("alphaTest") > 0 || animalKind != null) "masked" else "opaque"
            val environmentBinding = source.nativeBindings.getOrNull(packet.material)
            val projectedSurface = environmentBinding?.surface?.resolve(checkNotNull(source.nativeSurfaceState)) ?: source.surfaceCoverage[packet.material]
            val sourceSurface = projectedSurface.copy(optics = projectedSurface.optics.copy(atlas = source.surfaceCoverage[packet.material].optics.atlas))
            val boundSurface = if (environmentBinding?.sky == NativeSkyRole.DOME) sourceSurface.copy(optics = sourceSurface.optics.copy(night = checkNotNull(source.nativeSkyState).night.copy(gain = 1f))) else sourceSurface
            val originalOptics = boundSurface.optics
            val receivesWeather = receivesWeather(source, packet, m) && !originalOptics.fluidSurface &&
                environmentBinding?.surface?.weatherWater != true && originalOptics.cascade == null
            val optics = if (surfaceOpticsEnabled) originalOptics else SurfaceOptics.NONE.copy(atlas = originalOptics.atlas, fluidSurface = originalOptics.atlas?.let { !it.shape } ?: false)
            val atlas = optics.atlas
            val lookupTextures = if (atlas?.animated == true) listOf(atlas.lookup, atlas.blend).map { id ->
                val k = gpu.textureKey(source, id)
                textures.acquire(k) { gpu.createTexture(source, id) }.also { atlasKeys += k }
            } else listOf(baseMap, baseMap)
            val shading = if (m.getBoolean("unlit") || optics.cloud != null) "unlit" else "lit"
            val shadowCache = directionalShadows
            val cachedReceiver = shadowCache != null && packet.receiveShadow && shading == "lit" && weather == null && !source.nativeDirect
            val materialName = if (cachedReceiver) "lit-cached-shadow-$blending" else "$shading-$blending"
            val instance = gpu.program(materialName).createInstance(); material = instance
            entity = EntityManager.get().create(); engine.transformManager.create(entity)
            // One bounded staging buffer per packet, not an expanded world-sized array.
            val instanceRows = mergedRows ?: source.world.instanceRows(packet)
            val normalFlag = if (shading == "lit" && animalKind == null) instanceNormalFlag(instanceRows) else 0
            val construction = source.constructionSlices[packet.id]
            construction?.bindInstanceRows(instanceRows)
            val night = optics.night; val cloud = optics.cloud; val cascade = optics.cascade
            val motionKind = if (atlas != null) 6 else if (animalKind != null) 4 else if (weather != null) { if (weather.snow) 3 else 2 } else if (cloud != null) 1 else if (cascade != null) 5 else 0
            val identityInstance = packet.count == 1 && packet.aux == null && construction == null &&
                motionKind == 0 && m.getInt("billboard") == 0 && !optics.fluidSurface && !optics.sky &&
                environmentBinding?.sky == null && isExactIdentityRow(instanceRows)
            val precipIdentity = (motionKind == 2 || motionKind == 3) && isTranslationOnlyWhite(instanceRows)
            val nearest = TextureSampler(TextureSampler.MinFilter.NEAREST, TextureSampler.MagFilter.NEAREST, TextureSampler.WrapMode.CLAMP_TO_EDGE)
            if (identityInstance) {
                instance.setParameter("instanceData", dummyInstanceTexture(), nearest)
            } else {
                val rows = Texture.Builder().width(6).height(packet.count).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA32F).build(engine); data = rows
                rows.setImage(engine, 0, Texture.PixelBufferDescriptor(instanceRows, Texture.Format.RGBA, Texture.Type.FLOAT))
                instanceRowUploads++
                instance.setParameter("instanceData", rows, nearest)
            }
            instance.setParameter("constructionHeights", 0f,0f,0f,0f)
            instance.setParameter("runtimeData", runtimeTexture(), nearest)
            instance.setParameter("baseMap", baseMap, gpu.sampler(source, textureId))
            instance.setParameter("atlasLookup", lookupTextures[0], nearest)
            instance.setParameter("atlasBlend", lookupTextures[1], nearest)
            val weatherField = weatherSurfaceField?.takeIf { receivesWeather }
            instance.setParameter("weatherGround", weatherField?.texture ?: ground, nearest)
            val color = m.getJSONArray("color")
            val cloudColor = if (environmentBinding?.cloud == true) checkNotNull(source.nativeCloudColor) else null
            instance.setParameter(
                "baseColor",
                if (overrideWhiteBaseColor) 1f else cloudColor?.red ?: color.getDouble(0).toFloat(),
                if (overrideWhiteBaseColor) 1f else cloudColor?.green ?: color.getDouble(1).toFloat(),
                if (overrideWhiteBaseColor) 1f else cloudColor?.blue ?: color.getDouble(2).toFloat(),
                m.getDouble("opacity").toFloat(),
            )
            val skyVisible = gpu.applySkyUniforms(instance, environmentBinding?.sky, source.nativeSkyState, source.lighting.exposure, source.nativeDirect,
                m.optBoolean("toneMapped", true), source.nativeSurfaceState?.weather ?: NativeSurfaceWeather.DRY, weatherField?.bounds,
                source.nativeSurfaceState?.season?.takeIf { packet.owner == "world" }, environmentBinding?.surface?.weatherWater == true,
                source.nativeSurfaceState?.nightFactor ?: 0f)
            val uv = m.getJSONArray("uvTransform")
            instance.setParameter("uvRowU", if (atlas != null) 1f else uv.getDouble(0).toFloat(), if (atlas != null) 0f else uv.getDouble(3).toFloat(), if (atlas != null) 0f else uv.getDouble(6).toFloat())
            instance.setParameter("uvRowV", if (atlas != null) 0f else uv.getDouble(1).toFloat(), if (atlas != null) 1f else uv.getDouble(4).toFloat(), if (atlas != null) 0f else uv.getDouble(7).toFloat())
            val coverVoxelEdges = source.nativeLayer == NativePacketLayer.STATIC &&
                "instanceFaceOcclusion" in packet.auxChannels && blending == "opaque" && shading == "lit" &&
                !originalOptics.fluidSurface && m.getInt("side") == NativeFaceSide.FRONT.code && m.getInt("billboard") == 0
            // Keep in sync with instanced.mat.in. One uniform also saves a JNI call per packet.
            val vertexFlags = (if (m.getBoolean("flipY")) 1 else 0) or
                (if (m.getBoolean("vertexColors")) 2 else 0) or (if (coverVoxelEdges) 4 else 0) or normalFlag or
                (if (shareSurfaceLighting && environmentBinding?.surface != null) NativeFrameLighting.SURFACE_FLAG else 0) or
                (if (identityInstance) 64 else 0) or (if (precipIdentity) 256 else 0)
            instance.setParameter("vertexFlags", vertexFlags)
            instance.setParameter("alphaCutoff", m.getDouble("alphaTest").toFloat())
            instance.setParameter("billboardMode", m.getInt("billboard"))
            instance.setParameter("pointSize", m.getDouble("pointSize").toFloat())
            val billboardCenter = m.getJSONArray("billboardCenter")
            instance.setParameter("billboardCenter", billboardCenter.getDouble(0).toFloat(), billboardCenter.getDouble(1).toFloat())
            instance.setParameter("viewportSize", 720f, 960f)
            gpu.applySurfaceUniforms(instance, boundSurface)
            instance.setParameter("motionKind", motionKind)
            val motion = atlas?.motion(optics.clearSky ?: 1f) ?: weather?.motionData() ?: FloatArray(16).apply {
                this[0] = cloud?.elapsed ?: cascade?.elapsed ?: 0f
                this[1] = cloud?.span?.get(0) ?: 1f
                this[2] = cloud?.span?.get(1) ?: 1f
            }
            val cloudOrigin = if (source.nativeLayer == NativePacketLayer.CLOUDS) runtimeCloudSeconds else null
            if (cloudOrigin != null) motion[0] -= cloudOrigin
            val weatherOrigin = if (source.nativeLayer == NativePacketLayer.PRECIPITATION) runtimeWeatherElapsedMs else null
            if (weatherOrigin != null) motion[0] -= weatherOrigin
            instance.setParameter("motionData", MaterialInstance.FloatElement.MAT4, motion, 0, 1)
            val lambert = cloud?.let { SourceLambert.read(source.lighting, packet.bounds) }
            if (!cachedReceiver) gpu.applyLambert(instance, lambert)
            instance.setParameter("stormFlash", stormFlash.position.x.toFloat(), stormFlash.position.y.toFloat(), stormFlash.position.z.toFloat(), stormFlash.intensity)
            if (cloud != null || night.stars > 0f || weather != null || animalKind != null || cascade != null || atlas?.animated == true) hasAnimation = true
            instance.setParameter("skyBackdrop", if (!optics.sky) 0 else if (optics.floatingSky) 2 else 1)
            instance.setParameter("normalSign", if (m.getInt("side") == 1) -1f else 1f)
            instance.setParameter("fluidSurface", optics.fluidSurface)
            instance.setParameter("distanceOpacity", optics.distanceOpacity)
            val fog = source.lighting.fog
            instance.setParameter("fogEnabled", fogEnabled && m.getBoolean("fog") && fog != null)
            val fogColor = fog?.color ?: listOf(0f, 0f, 0f)
            instance.setParameter("fogColor", fogColor[0], fogColor[1], fogColor[2])
            instance.setParameter("fogRange", fog?.near ?: 0f, fog?.far ?: 1f)
            if (shading == "lit") {
                instance.setParameter("roughness", optics.roughness(m.getDouble("roughness").toFloat()))
                instance.setParameter("metallic", optics.metallic(m.getDouble("metalness").toFloat()))
                val emission = m.getJSONArray("emissive")
                val fixed = m.getDouble("emissiveIntensity").toFloat()
                val strength = source.nativeSurfaceState?.let { environmentBinding?.emission(it, fixed) } ?: fixed
                instance.setParameter("emissive", emission.getDouble(0).toFloat() * strength, emission.getDouble(1).toFloat() * strength, emission.getDouble(2).toFloat() * strength)
            }
            instance.setDoubleSided(m.getInt("side") == 2)
            instance.setCullingMode(when (m.getInt("side")) {
                2 -> Material.CullingMode.NONE
                1 -> Material.CullingMode.FRONT
                0 -> Material.CullingMode.BACK
                else -> error("Unsupported side")
            })
            instance.setDepthWrite(m.getBoolean("depthWrite"))
            instance.setColorWrite(m.getBoolean("colorWrite"))
            instance.setDepthCulling(m.getBoolean("depthTest"))
            instance.setDepthFunc(when (reversedDepthComparison(m.getInt("depthFunc"))) {
                DepthComparison.NEVER -> TextureSampler.CompareFunction.NEVER
                DepthComparison.ALWAYS -> TextureSampler.CompareFunction.ALWAYS
                DepthComparison.LESS -> TextureSampler.CompareFunction.LESS
                DepthComparison.LESS_EQUAL -> TextureSampler.CompareFunction.LESS_EQUAL
                DepthComparison.EQUAL -> TextureSampler.CompareFunction.EQUAL
                DepthComparison.GREATER_EQUAL -> TextureSampler.CompareFunction.GREATER_EQUAL
                DepthComparison.GREATER -> TextureSampler.CompareFunction.GREATER
                DepthComparison.NOT_EQUAL -> TextureSampler.CompareFunction.NOT_EQUAL
            })
            val b = packet.bounds
            val center = FloatArray(3) { (b.min[it] + b.max[it]) * .5f }
            val half = FloatArray(3) { max(.001f, (b.max[it] - b.min[it]) * .5f) }
            val renderCastShadow = packet.castShadow && !(shadowCache != null && packet.owner == PacketOwners.INTERIOR)
            RenderableManager.Builder(1).geometry(0, RenderableManager.PrimitiveType.TRIANGLES, g.vertex, g.index).material(0, instance)
                .boundingBox(Box(center, half)).culling(cullingEnabled && packet.layer !in setOf("sky", "clouds", "precipitation", "animals") && m.getInt("billboard") == 0)
                .apply { if (layer != 1) layerMask(SettlementDraws.BANDS or 1, layer) }.priority(packet.priority).instances(packet.count).castShadows(renderCastShadow).receiveShadows(packet.receiveShadow).build(engine, entity)
            val minimum = if (weather != null) source.world.section(packet.aux!!).let { a -> (0 until packet.count).minOf { a.getFloat(it * 16 + 12).toInt() } } else 0
            if (animalKind != null) {
                val aux = source.world.section(packet.aux!!)
                animalSlots[entity] = animalKind to IntArray(packet.count) { aux.getFloat(it * 16).toInt() }
                animalUploads[entity] = AnimalRowUploads(packet.count)
            }
            if (boundSurface.optics.lightning) stormUploads[entity] = InstanceRowUploads(packet.count)
            val emission = m.getJSONArray("emissive")
            val staticCaster = shadowCache != null && renderCastShadow && blending != "additive" &&
                m.getBoolean("depthTest") && m.getInt("depthFunc") in 2..3 &&
                m.getInt("billboard") == 0 && !optics.distanceOpacity && weather == null && cloud == null &&
                cascade == null && animalKind == null && packet.layer != "sky" &&
                !(m.getDouble("alphaTest") > 0.0 && atlas?.animated == true && gpu.hasMovingShadow(source, packet.geometry, atlas, textureId))
            if (cachedReceiver) checkNotNull(shadowCache).addReceiver(instance)
            return PacketGpu(
                packet, entity, data, instance, key, textureKey, groundKey, weather, minimum,
                atlasKeys = atlasKeys.toList(), coverage = boundSurface, fog = m.getBoolean("fog"),
                environment = environmentBinding,
                emission = LinearRgb(emission.getDouble(0).toFloat(), emission.getDouble(1).toFloat(), emission.getDouble(2).toFloat()),
                emissionStrength = m.getDouble("emissiveIntensity").toFloat(),
                roughness = m.getDouble("roughness").toFloat(),
                metallic = m.getDouble("metalness").toFloat(),
                lit = shading == "lit",
                cloudOriginSeconds = cloudOrigin,
                weatherOriginMs = weatherOrigin,
                skyVisible = skyVisible,
                toneMapped = m.optBoolean("toneMapped", true),
                staticCaster = staticCaster,
                casterDepthOverride = staticCaster && !m.getBoolean("depthWrite"),
                constructionMask = construction?.mask ?: 0,
                receivesWeather = receivesWeather,
            )
        } catch (error: Throwable) {
            animalUploads.remove(entity)?.close(); animalSlots.remove(entity); stormUploads.remove(entity)?.close()
            if (entity != 0) { engine.destroyEntity(entity); EntityManager.get().destroy(entity) }
            material?.let { directionalShadows?.removeReceiver(it); engine.destroyMaterialInstance(it) }
            data?.let { engine.destroyTexture(it) }
            for (k in atlasKeys.asReversed()) textures.release(k)
            if (acquiredGround) textures.release(groundKey!!)
            if (acquiredTexture) textures.release(textureKey)
            geometry.release(key)
            throw error
        }
    }

    private fun createPaperPacket(source: PacketSource, packet: DrawPacket, key: String, material: JSONObject): PacketGpu {
        require(
            packet.layer == "static" && packet.count == 1 && packet.aux == null &&
                !packet.castShadow && !packet.receiveShadow && material.getBoolean("unlit") &&
                material.getBoolean("vertexColors") && material.isNull("texture"),
        )
        val matrix = source.world.section(packet.instances)
        require((0..15).all { matrix.getFloat(it * 4) == if (it % 5 == 0) 1f else 0f })
        val g = geometry.acquire(key) { gpu.createGeometry(source, source.world.geometries[packet.geometry]) }
        var instance: MaterialInstance? = null
        var entity = 0
        try {
            val program = gpu.program(if (material.getBoolean("transparent")) "paper-fade" else "paper-opaque").createInstance()
            instance = program
            val construction = source.constructionSlices[packet.id]
            program.setParameter("constructionPigment", construction != null)
            program.setParameter("constructionHeights", 0f,0f,0f,0f)
            program.setParameter("opacity", material.getDouble("opacity").toFloat())
            val receivesWeather = receivesWeather(source, packet, material)
            bindSeason(program, source.nativeSurfaceState?.season?.takeIf { packet.owner == "world" }, packet.owner == "world" && !receivesWeather)
            bindPaperWeather(program, source.nativeSurfaceState?.weather?.takeIf { receivesWeather })
            gpu.paperUniforms(program, source.lighting, source.nativeSurfaceState, source.nativeThunderstorm, projectedFog)
            entity = EntityManager.get().create()
            engine.transformManager.create(entity)
            val b = packet.bounds
            val center = FloatArray(3) { (b.min[it] + b.max[it]) * .5f }
            val half = FloatArray(3) { max(.001f, (b.max[it] - b.min[it]) * .5f) }
            RenderableManager.Builder(1).geometry(0, RenderableManager.PrimitiveType.TRIANGLES, g.vertex, g.index).material(0, program)
                .boundingBox(Box(center, half)).culling(cullingEnabled).priority(packet.priority)
                .castShadows(false).receiveShadows(false).build(engine, entity)
            return PacketGpu(
                packet, entity, null, program, key, null,
                coverage = source.surfaceCoverage[packet.material],
                fog = material.getBoolean("fog"), lit = false, paper = true, receivesWeather = receivesWeather, constructionMask = construction?.mask ?: 0,
            )
        } catch (error: Throwable) {
            if (entity != 0) { engine.destroyEntity(entity); EntityManager.get().destroy(entity) }
            instance?.let(engine::destroyMaterialInstance)
            geometry.release(key)
            throw error
        }
    }

    // Filament uses the same Vulkan command ring for the staged scene and the
    // previous scene's retirement. A full edit can enqueue several thousand
    // native calls without another frame to flush them. Submit bounded chunks
    // on the owner thread without a GPU wait or any intermediate presented frame.
    private var batchingVulkanCommands = false
    private var bulkPacketCommands = 0

    private inline fun withVulkanBulkCommands(enabled: Boolean, work: () -> Unit) {
        if (!enabled || batchingVulkanCommands || engine.backend != Engine.Backend.VULKAN) {
            work()
            return
        }
        flushVulkanBulkCommands()
        batchingVulkanCommands = true
        try {
            work()
        } finally {
            batchingVulkanCommands = false
            flushVulkanBulkCommands()
        }
    }

    private fun beforeBulkPacketCommand() {
        if (batchingVulkanCommands && ++bulkPacketCommands >= 192) flushVulkanBulkCommands()
    }

    private fun flushVulkanBulkCommands() {
        android.os.Trace.beginSection("blockcolc-vulkan-bulk-submit")
        try {
            engine.flush()
            bulkPacketCommands = 0
        } finally {
            android.os.Trace.endSection()
        }
    }

    private fun destroyPacket(draw: PacketGpu) {
        beforeBulkPacketCommand()
        var failure: Throwable? = null
        fun step(work: () -> Unit) {
            try { work() } catch (error: Throwable) { if (failure == null) failure = error else failure!!.addSuppressed(error) }
        }
        step { attach(draw, false) }
        step { engine.destroyEntity(draw.entity) }
        step { EntityManager.get().destroy(draw.entity) }
        step { animalUploads.remove(draw.entity)?.close() }
        animalSlots.remove(draw.entity)
        step { stormUploads.remove(draw.entity)?.close() }
        step { directionalShadows?.removeReceiver(draw.material) }
        step { engine.destroyMaterialInstance(draw.material) }
        draw.data?.let { tex -> step { engine.destroyTexture(tex) } }
        step { geometry.release(draw.geometryKey) }
        draw.textureKey?.let { k -> step { textures.release(k) } }
        draw.groundKey?.let { k -> step { textures.release(k) } }
        for (k in draw.atlasKeys) step { textures.release(k) }
        failure?.let { throw it }
    }

    fun close() {
        if (!closed) withVulkanBulkCommands(enabled = true) { closePackets() }
    }

    private fun closePackets() {
        closed = true
        var failure: Throwable? = null
        fun step(work: () -> Unit) {
            try { work() } catch (error: Throwable) { if (failure == null) failure = error else failure!!.addSuppressed(error) }
        }
        step { clearConstruction() }
        step { retirePanorama() }
        var errors = 0
        step { errors = owners?.close() ?: 0 }; owners = null
        weatherSurfaceField?.let { field -> step { textures.release(field.key) } }; weatherSurfaceField = null
        skyPackets = emptyList()
        lodPackets = emptyMap(); lodSelector = null
        runtimeData?.let { tex -> step { engine.destroyTexture(tex) } }; runtimeData = null
        dummyInstanceData?.let { tex -> step { engine.destroyTexture(tex) } }; dummyInstanceData = null
        hasAnimation = false
        for (a in atlasGpu) step { a.close() }; atlasGpu = emptyList()
        footprint = null
        nativeEnvironment = null
        nativeInventory = null
        weatherPackets = emptyList(); weatherContext = null; weatherState = null; weatherFrame = null
        paperPackets = emptyList()
        neighbours = emptyList()
        step { animalRuntime?.close() }; animalRuntime = null; nativeAnimalPrepared = null; nativeAnimalPicking = null; animalPackets = emptyList(); animalSlots.clear()
        for (upload in animalUploads.values) step { upload.close() }; animalUploads.clear()
        step { stormRuntime?.close() }; stormRuntime = null; stormWeather = null; stormPackets = emptyList()
        for (upload in stormUploads.values) step { upload.close() }; stormUploads.clear(); stormVisible = false
        if (stormLight != 0) {
            val entity = stormLight; stormLight = 0
            step { scene.removeEntity(entity) }
            step { engine.destroyEntity(entity) }
            step { EntityManager.get().destroy(entity) }
        }
        stormFlash = NativeStormFlash.NONE; cloudPackets = emptyList()
        gpu.closePrograms(::step)
        if (failure != null) throw failure!!
        check(errors == 0 && geometry.snapshot().isEmpty() && textures.snapshot().isEmpty()) { "Native world retirement incomplete: $errors" }
    }

    private fun isExactIdentityRow(rows: java.nio.ByteBuffer): Boolean {
        if (rows.remaining() != 96) return false
        val at = rows.position()
        for (i in 0..15) {
            val expected = if (i % 5 == 0) 1f else 0f
            if (kotlin.math.abs(rows.getFloat(at + i * 4) - expected) > 1e-6f) return false
        }
        for (i in 16..19) {
            if (kotlin.math.abs(rows.getFloat(at + i * 4) - 1f) > 1e-6f) return false
        }
        return true
    }

    private fun isTranslationOnlyWhite(rows: java.nio.ByteBuffer): Boolean {
        val count = rows.remaining() / 96
        if (count <= 0) return false
        val base = rows.position()
        for (i in 0 until count) {
            val at = base + i * 96
            if (rows.getFloat(at) != 1f || rows.getFloat(at + 4) != 0f || rows.getFloat(at + 8) != 0f || rows.getFloat(at + 12) != 0f ||
                rows.getFloat(at + 16) != 0f || rows.getFloat(at + 20) != 1f || rows.getFloat(at + 24) != 0f || rows.getFloat(at + 28) != 0f ||
                rows.getFloat(at + 32) != 0f || rows.getFloat(at + 36) != 0f || rows.getFloat(at + 40) != 1f || rows.getFloat(at + 44) != 0f ||
                rows.getFloat(at + 60) != 1f ||
                rows.getFloat(at + 64) != 1f || rows.getFloat(at + 68) != 1f || rows.getFloat(at + 72) != 1f || rows.getFloat(at + 76) != 1f) {
                return false
            }
        }
        return true
    }

    /** Inspect immutable 3x3 instance bases before handing instanceRows to JNI.
     * Bit 8 = identity 3x3; bit 16 = orthonormal rotation; 0 = general inverse-transpose. */
    private fun instanceNormalFlag(rows: java.nio.ByteBuffer): Int {
        val count = rows.remaining() / 96
        if (count <= 0) return 0
        val base = rows.position()
        var allIdentity = true
        for (i in 0 until count) {
            val at = base + i * 96
            val m0 = rows.getFloat(at); val m1 = rows.getFloat(at + 4); val m2 = rows.getFloat(at + 8)
            val m4 = rows.getFloat(at + 16); val m5 = rows.getFloat(at + 20); val m6 = rows.getFloat(at + 24)
            val m8 = rows.getFloat(at + 32); val m9 = rows.getFloat(at + 36); val m10 = rows.getFloat(at + 40)
            if (allIdentity && (
                kotlin.math.abs(m0 - 1f) > 1e-5f || kotlin.math.abs(m1) > 1e-5f || kotlin.math.abs(m2) > 1e-5f ||
                kotlin.math.abs(m4) > 1e-5f || kotlin.math.abs(m5 - 1f) > 1e-5f || kotlin.math.abs(m6) > 1e-5f ||
                kotlin.math.abs(m8) > 1e-5f || kotlin.math.abs(m9) > 1e-5f || kotlin.math.abs(m10 - 1f) > 1e-5f
            )) allIdentity = false
            if (!allIdentity) {
                val l0 = m0 * m0 + m1 * m1 + m2 * m2
                val l1 = m4 * m4 + m5 * m5 + m6 * m6
                val l2 = m8 * m8 + m9 * m9 + m10 * m10
                val d01 = m0 * m4 + m1 * m5 + m2 * m6
                val d12 = m4 * m8 + m5 * m9 + m6 * m10
                val d20 = m8 * m0 + m9 * m1 + m10 * m2
                if (kotlin.math.abs(l0 - 1f) > 1e-4f || kotlin.math.abs(l1 - 1f) > 1e-4f || kotlin.math.abs(l2 - 1f) > 1e-4f ||
                    kotlin.math.abs(d01) > 1e-4f || kotlin.math.abs(d12) > 1e-4f || kotlin.math.abs(d20) > 1e-4f) {
                    return 0
                }
            }
        }
        return if (allIdentity) 8 else 16
    }
}
