package com.blockcolc.world.filament

import com.blockcolc.world.*
import com.google.android.filament.Engine
import org.json.JSONArray
import org.json.JSONObject

internal fun buildPacketDiagnostics(
    engine: Engine,
    ownerSnapshot: Map<String, List<PacketGpu>>,
    geometry: ResourcePool<String, GeometryGpu>,
    textures: ResourcePool<String, com.google.android.filament.Texture>,
    surfaceEffectsEnabled: Boolean,
    surfaceOpticsEnabled: Boolean,
    nightReflectionsEnabled: Boolean,
    fogEnabled: Boolean,
    projectedFog: NativeFogRange?,
    cameraDistance: Double,
    fogProjectionUploads: Int,
    nativeEnvironment: PacketRenderer.GeneratedEnvironment?,
    runtimeCloudSeconds: Float,
    runtimeWeatherElapsedMs: Float,
    clockUploads: Int,
    hasAnimation: Boolean,
    skyPackets: List<PacketGpu>,
    stormRuntime: NativeStormRuntime?,
    stormVisible: Boolean,
    stormUploads: Map<Int, InstanceRowUploads>,
    stormPackets: List<PacketGpu>,
    stormLight: Int,
    stormFlash: NativeStormFlash,
    stormFlashPeak: Float,
    cloudPackets: List<PacketGpu>,
    instanceRowUploads: Int,
    weatherPackets: List<PacketGpu>,
    weatherFrame: WeatherRenderFrame?,
    weatherState: WeatherFieldState?,
    animalRuntime: NativeAnimalRuntime?,
    animalUploadFrames: Int,
    animalBackpressure: Int,
    atlasUploads: Int,
    atlasBackpressure: Int,
    atlasGpu: List<AtlasGpu>,
    coverage: List<SurfaceCoverage>,
    metadata: JSONObject?,
    lodSelector: ScenerySelector?,
    footprint: GpuFootprint?,
    vertexUploadChunks: Long,
    peakVertexUploadBytes: Int,
    loadedPackets: Int,
): JSONObject {
    val entities = JSONObject()
    val allDraws = ownerSnapshot.values.flatten()
    for ((owner, draws) in ownerSnapshot) {
        entities.put(owner, JSONArray(draws.map { draw ->
            JSONObject()
                .put("entity", draw.entity)
                .put("geometry", draw.geometryKey)
                .put("texture", draw.textureKey)
                .put("instances", draw.packet.count)
        }))
    }
    fun resources(pool: Map<String, Pair<*, Int>>) = JSONObject().apply {
        for ((key, entry) in pool) {
            put(key, JSONObject().put("identity", System.identityHashCode(entry.first)).put("references", entry.second))
        }
    }
    return JSONObject()
        .put("owners", entities)
        .put("geometries", resources(geometry.snapshot()))
        .put("textures", resources(textures.snapshot()))
        .put("surfaceEffectsEnabled", surfaceEffectsEnabled)
        .put("surfaceOpticsEnabled", surfaceOpticsEnabled)
        .put("nightReflectionsEnabled", nightReflectionsEnabled)
        .put("fogEnabled", fogEnabled)
        .put("projectedFog", projectedFog?.let { JSONObject().put("near", it.near).put("far", it.far).put("distance", cameraDistance) })
        .put("fogProjectionUploads", fogProjectionUploads)
        .put("nativeUniforms", nativeEnvironment?.uniforms?.let { environment ->
            JSONObject()
                .put("exposure", environment.lighting.exposure.toDouble())
                .put("clearColor", JSONArray(environment.lighting.clearColor))
                .put("nightFactor", environment.surfaceState?.nightFactor?.toDouble())
                .put("clearSky", environment.surfaceState?.clearSky?.toDouble())
                .put("nightStars", environment.surfaceState?.night?.stars?.toDouble())
                .put("nightGalaxy", environment.surfaceState?.night?.galaxy?.toDouble())
                .put("cloudColor", environment.cloudColor?.let { JSONArray(listOf(it.red, it.green, it.blue)) })
                .put("sky", environment.sky?.let { sky ->
                    JSONObject()
                        .put("sunVisible", sky.sunVisible)
                        .put("moonVisible", sky.moonVisible)
                        .put("opacity", sky.opacity.toDouble())
                        .put("stars", sky.night.stars.toDouble())
                        .put("galaxy", sky.night.galaxy.toDouble())
                        .put("aurora", sky.night.aurora.toDouble())
                        .put("floating", sky.floating)
                        .put("sunDirection", JSONArray(listOf(sky.sunDirection.x, sky.sunDirection.y, sky.sunDirection.z)))
                        .put("moonDirection", JSONArray(listOf(sky.moonDirection.x, sky.moonDirection.y, sky.moonDirection.z)))
                })
                .put("boundMaterials", allDraws.count { it.environment != null })
        })
        .put("cloudInstances", allDraws.filter { it.packet.layer == "clouds" }.sumOf { it.packet.count })
        .put("cloudClockSeconds", runtimeCloudSeconds.toDouble())
        .put("nativeCloudOrigins", JSONArray(allDraws.mapNotNull { it.cloudOriginSeconds }.distinct()))
        .put("nativeWeatherOrigins", JSONArray(allDraws.mapNotNull { it.weatherOriginMs }.distinct()))
        .put("weatherClockElapsedMs", runtimeWeatherElapsedMs.toDouble())
        .put("runtimeClockUploads", clockUploads)
        .put("hasAnimation", hasAnimation)
        .put("skyPackets", skyPackets.size)
        .put("lightningStrikeCount", stormRuntime?.strikeCount ?: 0)
        .put("lightningActive", stormVisible)
        .put("lightningInstanceUploads", stormUploads.values.sumOf { it.uploads })
        .put("lightningPackets", stormPackets.size)
        .put("stormFlash", JSONObject()
            .put("entity", stormLight)
            .put("intensityCandela", stormFlash.intensity.toDouble())
            .put("peakCandela", stormFlashPeak.toDouble())
            .put("cloudBindings", cloudPackets.size)
            .put("actualIntensityCandela", if (stormLight == 0) 0.0 else engine.lightManager.getIntensity(engine.lightManager.getInstance(stormLight)).toDouble())
            .put("actualRange", if (stormLight == 0) 0.0 else engine.lightManager.getFalloff(engine.lightManager.getInstance(stormLight)).toDouble()))
        .put("nativeSkyVisible", JSONObject().apply { for (draw in skyPackets) draw.environment?.sky?.let { put(it.name, draw.attached) } })
        .put("instanceRowUploads", instanceRowUploads)
        .put("precipitationPackets", weatherPackets.size)
        .put("precipitationActiveCount", weatherFrame?.count ?: 0)
        .put("precipitationField", weatherFrame?.field?.json())
        .put("precipitationSize", weatherFrame?.size ?: 0)
        .put("precipitationFieldSyncs", weatherState?.syncs ?: 0)
        .put("nativeAnimals", animalRuntime?.diagnostics())
        .put("animalUploadFrames", animalUploadFrames)
        .put("animalBackpressure", animalBackpressure)
        .put("atlasUploadFrames", atlasUploads)
        .put("atlasBackpressure", atlasBackpressure)
        .put("atlasSequences", atlasGpu.sumOf { a -> a.timeline.sequences.count { it.index in a.timeline.active } })
        .put("atlasMaterials", coverage.count { it.optics.atlas != null })
        .put("atlasTimelineChanges", atlasGpu.sumOf { it.timeline.changes })
        .put("atlasRuntime", JSONArray(atlasGpu.map { a ->
            JSONObject()
                .put("owner", a.owner ?: JSONObject.NULL)
                .put("identity", a.timeline.identity)
                .put("frames", AtlasTimeline.hash(a.timeline.pixels))
                .put("blends", AtlasTimeline.hash(a.timeline.blendPixels))
                .put("active", JSONArray(a.timeline.active.sorted()))
        }))
        .put("resourcePack", metadata?.optJSONObject("resourcePack"))
        .put("lodTransitions", lodSelector?.transitions ?: 0)
        .put("lodLevels", JSONObject(lodSelector?.levels.orEmpty()))
        .put("lodProjectedPixels", JSONObject(lodSelector?.projectedPixels.orEmpty()))
        .put("attachedPackets", ownerSnapshot.values.sumOf { list -> list.count { it.attached } })
        .put("inputGpuEstimate", footprint?.json())
        .put("surfaceCoverage", JSONArray(coverage.map { JSONObject().put("applied", JSONArray(it.applied)).put("pending", JSONArray(it.pending)) }))
        .put("geometryCreated", geometry.created)
        .put("geometryDestroyed", geometry.destroyed)
        .put("vertexUploadChunks", vertexUploadChunks)
        .put("peakVertexUploadBytes", peakVertexUploadBytes)
        .put("textureCreated", textures.created)
        .put("textureDestroyed", textures.destroyed)
        .put("packets", loadedPackets)
}
