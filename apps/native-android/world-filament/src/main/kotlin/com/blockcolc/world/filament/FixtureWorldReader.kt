package com.blockcolc.world.filament

import android.content.res.AssetManager
import com.blockcolc.world.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

internal data class PacketSource(
    val metadata: JSONObject,
    val world: WorldPackets,
    val geometryKeys: List<String>,
    val surfaceCoverage: List<SurfaceCoverage>,
    val lighting: SourceLighting,
    val footprint: GpuFootprint,
    val weather: SourceWeatherContext?,
    val groundImages: Map<Int, GroundHeights>,
    val animalInput: AnimalHabitatInput?,
    val animalInitial: AnimalInitialState?,
    val animalScale: Double,
    val atlasTimelines: List<AtlasTimeline>,
    val nativePixels: Map<Int, NativePixelTexture> = emptyMap(),
    val nativeBindings: List<NativeMaterialBinding?> = emptyList(),
    val nativeSurfaceState: NativeSurfaceState? = null,
    val nativeCloudColor: LinearRgb? = null,
    val nativeLayer: NativePacketLayer? = null,
    val nativeGround: NativeGroundTexture? = null,
    val nativeSkyState: NativeSkyState? = null,
    val nativeDirect: Boolean = false,
    val nativeOwner: String? = null,
    val nativePaper: Boolean = false,
    val nativeThunderstorm: Boolean = false,
    val constructionSlices: Map<Int, NativeConstructionSlice> = emptyMap(),
) {
    val animatedShadowGeometry by lazy(LazyThreadSafetyMode.NONE) { mutableMapOf<Pair<Int, Int>, Boolean>() }
    val shadowMasks by lazy(LazyThreadSafetyMode.NONE) { atlasTimelines.associate { it.texture to ShadowAtlasMask(it) } }
}

internal fun sha256Hex(vararg buffers: ByteBuffer): String {
    val hash = MessageDigest.getInstance("SHA-256")
    for (buffer in buffers) hash.update(buffer.duplicate())
    return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Validates and decodes frozen fixture worlds and construction packs without touching GPU state. */
internal class FixtureWorldReader(
    private val assets: AssetManager,
    private val fogEnabled: Boolean,
) {
    private var constructionIndex: JSONObject? = null

    fun read(name: String, projectionOnly: Boolean, packed: JSONObject? = null): PacketSource {
        WorldFixtures.requireStem(name)
        val json = packed?.getJSONObject("metadata") ?: assets.open("$name.world.json").bufferedReader().use { reader ->
            val text = reader.readText()
            require(text.length <= 16 * 1024 * 1024)
            JSONObject(text)
        }
        require(json.optInt("exportSchema") in 7..10) { "Re-export complete source input with schema 7..10" }
        SourceCamera.read(json.getJSONObject("cameraVolume"))
        val source = packed?.getString("bytes")?.let { ByteBuffer.wrap(android.util.Base64.decode(it, android.util.Base64.DEFAULT)) }
            ?: assets.openFd("$name.bin").use { fd ->
                require(fd.length in 16..WorldPackets.MAX_BYTES.toLong())
                FileInputStream(fd.fileDescriptor).use { file -> file.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
            }
        require(sha256Hex(source) == json.getString("binarySha256")) { "World payload differs from frozen input" }
        val input = WorldPackets.read(json.toString(), source)
        // Check live environment and shader inputs before creating any GPU resources.
        val lighting = SourceLighting.read(json.getJSONObject("environment"))
        SourcePost.read(json.getJSONObject("environment").getJSONObject("pipeline"))
        require(!fogEnabled || lighting.fog == null || lighting.lights.any { it.type == "DirectionalLight" }) {
            "Ambient-only source linear fog is not yet supported by this pinned-engine adapter"
        }
        val images = json.getJSONArray("textures")
        require(images.length() <= 4096)
        val timelines = AtlasTimeline.readAll(json)
        for (t in timelines) for ((id, role) in listOf(t.texture to "frames", t.blendTexture to "blend")) {
            require(id in 0 until images.length())
            val image = images.getJSONObject(id)
            require(image.getString("animationIdentity") == t.identity && image.getString("animationRole") == role)
        }
        for (i in 0 until images.length()) {
            val item = images.getJSONObject(i)
            require(item.getInt("id") == i)
            require(item.getString("image").matches(Regex("[a-f0-9]{64}")))
            val width = item.getInt("width")
            val height = item.getInt("height")
            require(width in 1..8192 && height in 1..8192 && width.toLong() * height <= 32 * 1024 * 1024)
            require(item.getString("colorSpace") in setOf("srgb", "srgb-linear", ""))
            require(item.optString("encoding", "png") in setOf("png", "r32f-le"))
            if (item.optString("encoding") == "r32f-le") require(
                width <= 512 && height <= 512 && item.getString("colorSpace") == "" &&
                    item.getInt("minFilter") == 1003 && item.getInt("magFilter") == 1003 &&
                    item.getInt("wrapS") == 1001 && item.getInt("wrapT") == 1001,
            )
        }
        for (material in input.materials) {
            val value = JSONObject(material)
            require(value.get("fog") is Boolean)
            require(value.getInt("billboard") in 0..2)
            if (value.getBoolean("transparent")) require(value.getInt("blending") == 1 || value.getInt("blending") == 2 && value.getBoolean("unlit")) {
                "Unreviewed transparent blend mode"
            }
            if (!value.isNull("texture")) require(
                value.getInt("texture") in 0 until images.length() &&
                    images.getJSONObject(value.getInt("texture")).optString("encoding", "png") == "png",
            )
        }
        val keys = input.geometries.map { g -> g.vertexCount.toString() + ":" + g.indexCount + ":" + sha256Hex(input.section(g.vertex), input.section(g.index)) }
        val definitions = json.getJSONArray("programs")
        val audited = input.materials.map { raw ->
            val value = JSONObject(raw)
            val recipe = value.optJSONObject("recipe")
            ReviewedSurfacePrograms.resolve(recipe?.let { definitions.getJSONObject(it.getInt("program")) }, recipe?.getJSONObject("uniforms"))
        }
        val gaps = json.getJSONArray("unsupported")
        val structuralGap = (0 until gaps.length()).any { i ->
            val g = gaps.getJSONObject(i)
            when (g.getString("kind")) {
                "custom-program" -> false // Exact identity AND every closure are checked below.
                "unported-material-model" -> g.getString("name") != "MeshLambertMaterial" || input.materials.indices.any { k ->
                    JSONObject(input.materials[k]).getString("sourceType") == "MeshLambertMaterial" && audited[k].optics.cloud == null
                }
                else -> true
            }
        }
        require(projectionOnly || !structuralGap && audited.all { it.pending.isEmpty() }) {
            "Unported production programs; select explicit geometry-projection mode for diagnosis only"
        }
        for (packet in input.packets) if (audited[packet.material].optics.fluidSurface) {
            require(packet.auxChannels.containsAll(listOf("instanceFaceOcclusion", "instanceMaterialResponse"))) { "Fluid program has no packed surface input" }
        }
        for (packet in input.packets) {
            val atlas = audited[packet.material].optics.atlas
            require((input.geometries[packet.geometry].vertexPreparation == "atlas-static-v1") == (atlas != null)) { "Atlas vertex preparation / program mismatch" }
            if (atlas != null) {
                require(timelines.any { it.texture == atlas.lookup && it.blendTexture == atlas.blend }) { "Atlas lookup has no admitted timeline" }
                require(packet.auxChannels == listOf("instanceFaceOcclusion", "instanceMaterialResponse"))
                for (id in listOf(atlas.lookup, atlas.blend)) {
                    require(id in 0 until images.length())
                    val image = images.getJSONObject(id)
                    require(
                        image.optString("encoding", "png") == "png" && image.getString("colorSpace") == "" &&
                            image.getInt("width") == atlas.lookupSize[0].toInt() &&
                            image.getInt("height") == atlas.lookupSize[1].toInt() &&
                            image.getInt("minFilter") == 1003 && image.getInt("magFilter") == 1003,
                    )
                }
            }
        }
        for (packet in input.packets) if (audited[packet.material].optics.cloud != null) {
            require(packet.auxChannels == listOf("cloudCenter", "cloudVelocity")) { "Cloud program has no advection input" }
            SourceLambert.read(lighting, packet.bounds)
            val m = JSONObject(input.materials[packet.material])
            require(!m.getBoolean("transparent") && !packet.castShadow && !packet.receiveShadow)
            require((0..2).all { m.getJSONArray("emissive").getDouble(it) == 0.0 }) { "Unreviewed emissive cloud" }
        }
        val context = if (json.optInt("exportSchema") >= 8) SourceWeatherContext.read(json.getJSONObject("precipitation")) else null
        val groundImages = mutableMapOf<Int, GroundHeights>()
        val populations = mutableMapOf<String, BooleanArray>()
        for (packet in input.packets) audited[packet.material].optics.precipitation?.let { weather ->
            val ctx = requireNotNull(context) { "Precipitation context missing" }
            val kind = if (weather.snow) "snow" else "rain"
            val population = ctx.populations.single { it.kind == kind }
            val seen = populations.getOrPut(kind) { BooleanArray(population.capacity) }
            require(
                packet.layer == "precipitation" && packet.owner == "world" &&
                    packet.auxChannels == listOf("weatherPhase", "weatherOffset") &&
                    !packet.castShadow && !packet.receiveShadow && packet.lod == null,
            )
            val m = JSONObject(input.materials[packet.material])
            require(
                m.getBoolean("unlit") && m.getBoolean("transparent") && !m.getBoolean("fog") &&
                    m.isNull("texture") && !m.getBoolean("depthWrite") && m.getInt("billboard") == 0,
            )
            val aux = input.section(packet.aux!!)
            repeat(packet.count) { i ->
                val index = aux.getFloat(i * 16 + 12).toInt()
                require(index in seen.indices && !seen[index]) { "Incomplete or duplicate weather seeds" }
                seen[index] = true
            }
            val id = weather.groundTexture
            require(id in 0 until images.length())
            val image = images.getJSONObject(id)
            require(image.optString("encoding") == "r32f-le") { "Precipitation ground must remain float" }
            if (id !in groundImages) {
                val encoded = assets.open("images/${image.getString("image")}.f32").use {
                    require(it.available() == image.getInt("width") * image.getInt("height") * 4) { "Ground file size differs" }
                    it.readBytes()
                }
                require(encoded.size == image.getInt("width") * image.getInt("height") * 4 && sha256Hex(ByteBuffer.wrap(encoded)) == image.getString("image"))
                groundImages[id] = GroundHeights(image.getInt("width"), image.getInt("height"), ByteBuffer.wrap(encoded))
            }
        }
        if (input.packets.any { it.owner == "world" }) for (population in context?.populations.orEmpty()) {
            require(populations[population.kind]?.all { it } == true) { "Source weather capacity was truncated" }
        }
        var animalInput: AnimalHabitatInput? = null
        var animalInitial: AnimalInitialState? = null
        var animalScale = 1.0
        if (json.optInt("exportSchema") >= 9) {
            val descriptor = json.getJSONObject("animalRuntime")
            require(descriptor.getInt("schema") == 1 && descriptor.getString("file") == "$name.animals.bin")
            val hash = descriptor.getString("sha256")
            require(hash.matches(Regex("[a-f0-9]{64}")))
            val raw = packed?.getString("animals")?.let { ByteBuffer.wrap(android.util.Base64.decode(it, android.util.Base64.DEFAULT)) }
                ?: assets.openFd("$name.animals.bin").use { fd ->
                    require(fd.length in 32..(32L * 1024 * 1024))
                    FileInputStream(fd.fileDescriptor).use { f -> f.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length) }
                }
            require(sha256Hex(raw) == hash) { "Animal collision payload differs" }
            val ownerRows = descriptor.getJSONArray("owners")
            require(ownerRows.length() <= 4096)
            animalInput = AnimalHabitatInput.read(raw, List(ownerRows.length()) { ownerRows.getString(it) })
            require(animalInput.surfaces.size == descriptor.getInt("surfaceCount") && animalInput.solids.size == descriptor.getInt("solidCount"))
            val scale = descriptor.get("activityScale")
            require(scale is Number && scale.toDouble().isFinite() && scale.toDouble() in .25..1.0)
            animalScale = scale.toDouble()
            if (name.endsWith("-update")) {
                require(
                    descriptor.getString("scope") == "owner-update" && descriptor.getString("owner") == "building:complex-0" &&
                        animalInput.surfaces.isEmpty() && animalInput.solids.all { it.owner == descriptor.getString("owner") },
                )
            } else {
                animalInitial = AnimalInitialState.read(descriptor)
                val seen = AnimalRig.capacities.map { BooleanArray(it) }
                for (packet in input.packets.filter { it.layer == "animals" }) {
                    require(packet.owner == "world" && packet.auxChannels == listOf("animalSlot") && !packet.castShadow && packet.lod == null)
                    val aux = input.section(packet.aux!!)
                    val kind = aux.getFloat(4).toInt()
                    repeat(packet.count) { i ->
                        val slot = aux.getFloat(i * 16).toInt()
                        require(aux.getFloat(i * 16 + 4).toInt() == kind && slot in seen[kind].indices && !seen[kind][slot])
                        seen[kind][slot] = true
                    }
                }
                require(seen.all { kind -> kind.all { it } }) { "Incomplete native animal rig slots" }
            }
        } else {
            require(input.packets.none { it.auxChannels == listOf("animalSlot") }) { "Animal slots need collision / behavior input" }
        }
        return PacketSource(json, input, keys, audited, lighting, GpuFootprint.read(input, json), context, groundImages, animalInput, animalInitial, animalScale, timelines)
    }

    fun readConstructionUpdate(fixture: String, progress: Int, baseBinarySha: String, projectionOnly: Boolean): PacketSource {
        require(progress in 0..10000)
        val index = constructionIndex ?: assets.open("p2-construction.json").bufferedReader().use { JSONObject(it.readText()) }.also { constructionIndex = it }
        require(index.getInt("schema") == 1 && index.getBoolean("completed"))
        val item = index.getJSONObject("fixtures").getJSONObject(fixture)
        require(item.getString("baseBinary") == baseBinarySha) { "Construction cache belongs to a different world" }
        val rows = item.getJSONArray("rows")
        val chosen = (0 until rows.length()).map { rows.getJSONObject(it) }.last { it.getInt("progress") <= progress }
        val file = chosen.getString("file")
        require(file.matches(Regex("construction/(ocean|coast|valley|floating)-[0-9]{1,5}\\.p2pack")))
        val encoded = assets.open(file).use { input ->
            require(input.available() in 1..(4 * 1024 * 1024))
            input.readBytes()
        }
        require(sha256Hex(ByteBuffer.wrap(encoded)) == chosen.getString("sha256")) { "Construction cache checksum differs" }
        val decoded = GZIPInputStream(encoded.inputStream()).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            var size = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                size += n
                require(size <= 32 * 1024 * 1024) { "Construction expansion budget" }
                out.write(buffer, 0, n)
            }
            out.toString("UTF-8")
        }
        return read("$fixture-update", projectionOnly, JSONObject(decoded))
    }
}
