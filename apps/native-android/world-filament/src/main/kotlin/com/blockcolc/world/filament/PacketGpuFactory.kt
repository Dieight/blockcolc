package com.blockcolc.world.filament

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import com.blockcolc.world.*
import com.google.android.filament.*
import com.google.android.filament.android.TextureHelper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

internal data class GeometryGpu(val vertex: VertexBuffer, val index: IndexBuffer)

internal data class PacketGpu(
    val packet: DrawPacket,
    val entity: Int,
    val data: Texture?,
    val material: MaterialInstance,
    val geometryKey: String,
    val textureKey: String?,
    val groundKey: String? = null,
    val weather: SourcePrecipitation? = null,
    val weatherMinimumIndex: Int = 0,
    var attached: Boolean = false,
    val atlasKeys: List<String> = emptyList(),
    var coverage: SurfaceCoverage,
    val fog: Boolean,
    val environment: NativeMaterialBinding? = null,
    val emission: LinearRgb = LinearRgb.BLACK,
    val emissionStrength: Float = 0f,
    val roughness: Float = .9f,
    val metallic: Float = 0f,
    val lit: Boolean = true,
    val cloudOriginSeconds: Float? = null,
    val weatherOriginMs: Float? = null,
    var skyVisible: Boolean = true,
    val toneMapped: Boolean = true,
    val paper: Boolean = false,
    val staticCaster: Boolean = false,
    val casterDepthOverride: Boolean = false,
    val receivesWeather: Boolean = false,
    val constructionMask: Int = 0,
)

internal class AtlasGpu(
    val timeline: AtlasTimeline,
    val framesKey: String,
    val blendKey: String,
    val owner: String? = null,
) {
    val frames = AtlasByteUploads(timeline.pixels.size)
    val blends = AtlasByteUploads(timeline.blendPixels.size)
    fun close() {
        frames.close()
        blends.close()
    }
}

/** Allocates Filament geometry, textures, material programs, and populates shared shader uniforms. */
internal class PacketGpuFactory(
    private val engine: Engine,
    private val assets: AssetManager,
    private val surfaceEffectsEnabled: Boolean,
    private val surfaceOpticsEnabled: Boolean,
    private val nightReflectionsEnabled: Boolean,
    private val fogEnabled: Boolean,
) {
    private val programs = mutableMapOf<String, Material>()
    private val largeVertices = DriverStaging(NativeVertexUploads.STRIDE * NativeVertexUploads.CHUNK_VERTICES, 2)
    var largeUploadChunks = 0L
        private set
    var stagingDrains = 0L
        private set
    fun retireStaging() = largeVertices.retire()

    var vertexUploadChunks = 0L
        private set
    var peakVertexUploadBytes = 0
        private set

    fun createBakedGeometry(baked: StaticVoxelBaker.BakedMesh): GeometryGpu {
        val vb = VertexBuffer.Builder().vertexCount(baked.vertexCount).bufferCount(1)
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 64)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.FLOAT4, 12, 64)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 28, 64)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.FLOAT4, 36, 64)
            .attribute(VertexBuffer.VertexAttribute.CUSTOM0, 0, VertexBuffer.AttributeType.FLOAT3, 52, 64).build(engine)
        var ib: IndexBuffer? = null
        try {
            ib = IndexBuffer.Builder().indexCount(baked.indexCount).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
            val verts = baked.vertexData.duplicate().order(ByteOrder.nativeOrder())
            peakVertexUploadBytes = maxOf(peakVertexUploadBytes, verts.remaining())
            vertexUploadChunks++
            vb.setBufferAt(engine, 0, verts)
            ib.setBuffer(engine, baked.indexData.duplicate().order(ByteOrder.nativeOrder()))
            return GeometryGpu(vb, ib)
        } catch (error: Throwable) {
            try { engine.destroyVertexBuffer(vb) } finally { ib?.let { engine.destroyIndexBuffer(it) } }
            throw error
        }
    }

    private fun compactNonIndexed(vertices: ByteBuffer, indices: ByteBuffer, count: Int): Pair<ByteBuffer, IntArray>? {
        val idx = indices.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        for (i in 0 until count) if (idx.get(i) != i) return null
        val ints = vertices.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val remap = IntArray(count)
        val unique = IntArray(count)
        // Open-addressed hash table over exact 12-int (48-byte) vertex bits.
        var cap = 16
        while (cap < count * 2) cap = cap shl 1
        val table = IntArray(cap) { -1 }
        val mask = cap - 1
        var used = 0
        for (v in 0 until count) {
            val base = v * 12
            var h = 0x811c9dc5.toInt()
            for (k in 0 until 12) {
                h = (h xor ints.get(base + k)) * 0x01000193
            }
            var slot = h and mask
            var found = -1
            while (true) {
                val entry = table[slot]
                if (entry == -1) break
                val eBase = unique[entry] * 12
                var equal = true
                for (k in 0 until 12) {
                    if (ints.get(base + k) != ints.get(eBase + k)) { equal = false; break }
                }
                if (equal) { found = entry; break }
                slot = (slot + 1) and mask
            }
            if (found == -1) {
                found = used++
                unique[found] = v
                table[slot] = found
            }
            remap[v] = found
        }
        if (used >= count) return null
        val compactVerts = ByteBuffer.allocateDirect(used * 48).order(ByteOrder.LITTLE_ENDIAN)
        val dst = compactVerts.asIntBuffer()
        for (i in 0 until used) {
            val srcBase = unique[i] * 12
            for (k in 0 until 12) dst.put(ints.get(srcBase + k))
        }
        compactVerts.position(0).limit(used * 48)
        return compactVerts to remap
    }

    fun createGeometry(source: PacketSource, g: Geometry): GeometryGpu {
        val rawVerts = source.world.section(g.vertex)
        val rawIdx = source.world.section(g.index)
        val compacted = if (!g.paper && g.vertexCount == g.indexCount && g.vertexCount in 6..4096) {
            compactNonIndexed(rawVerts, rawIdx, g.vertexCount)
        } else null
        val vertexCount = compacted?.first?.remaining()?.div(48) ?: g.vertexCount
        val useShortIndices = vertexCount <= 65535
        val layout = VertexBuffer.Builder().vertexCount(vertexCount).bufferCount(1)
        val vb = if (g.paper) layout
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, g.vertexStride)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.UBYTE4, 12, g.vertexStride)
            .normalized(VertexBuffer.VertexAttribute.COLOR).build(engine)
        else layout
            .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 64)
            .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.FLOAT4, 12, 64)
            .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 28, 64)
            .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.FLOAT4, 36, 64)
            .attribute(VertexBuffer.VertexAttribute.CUSTOM0, 0, VertexBuffer.AttributeType.FLOAT3, 52, 64).build(engine)
        var ib: IndexBuffer? = null
        try {
            ib = IndexBuffer.Builder().indexCount(g.indexCount)
                .bufferType(if (useShortIndices) IndexBuffer.Builder.IndexType.USHORT else IndexBuffer.Builder.IndexType.UINT).build(engine)
            if (g.paper) {
                peakVertexUploadBytes = maxOf(peakVertexUploadBytes, rawVerts.remaining())
                vertexUploadChunks++
                vb.setBufferAt(engine, 0, rawVerts)
            } else NativeVertexUploads.upload((compacted?.first ?: rawVerts).asFloatBuffer(), vertexCount,
                largeVertices, { stagingDrains++; engine.flushAndWait() }) { offset, data, completion ->
                if (completion != null) largeUploadChunks++
                peakVertexUploadBytes = maxOf(peakVertexUploadBytes, data.remaining())
                vertexUploadChunks++
                vb.setBufferAt(engine, 0, data, offset, data.remaining(),
                    if (completion == null) null else DriverStaging.onDriver, completion)
            }
            if (useShortIndices) {
                val shortBuf = ByteBuffer.allocateDirect(g.indexCount * 2).order(ByteOrder.nativeOrder())
                val sb = shortBuf.asShortBuffer()
                if (compacted != null) {
                    val remap = compacted.second
                    for (i in 0 until g.indexCount) sb.put(remap[i].toShort())
                } else {
                    val srcIdx = rawIdx.asIntBuffer()
                    for (i in 0 until g.indexCount) sb.put(srcIdx.get(i).toShort())
                }
                shortBuf.position(0).limit(g.indexCount * 2)
                ib.setBuffer(engine, shortBuf)
            } else {
                ib.setBuffer(engine, rawIdx)
            }
            return GeometryGpu(vb, ib)
        } catch (error: Throwable) {
            try { engine.destroyVertexBuffer(vb) } finally { ib?.let { engine.destroyIndexBuffer(it) } }
            throw error
        }
    }

    fun textureKey(source: PacketSource, id: Int?): String = if (id == null) "white"
    else source.nativePixels[id]?.identity ?: source.nativeGround?.takeIf { id == 0 }?.identity
        ?: source.metadata.getJSONArray("textures").getJSONObject(id).let {
            it.optString("encoding", "png") + ":" + it.getString("image") + ":" +
                it.getString("colorSpace") + ":" + it.optString("animationIdentity") + ":" + it.optString("animationRole")
        }

    fun createTexture(source: PacketSource, id: Int?): Texture {
        if (id == null) {
            val texture = Texture.Builder().width(1).height(1).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8).build(engine)
            try {
                texture.setImage(engine, 0, Texture.PixelBufferDescriptor(ByteBuffer.allocateDirect(4).putInt(-1).flip(), Texture.Format.RGBA, Texture.Type.UBYTE))
                return texture
            } catch (error: Throwable) {
                engine.destroyTexture(texture)
                throw error
            }
        }
        val item = source.metadata.getJSONArray("textures").getJSONObject(id)
        val hash = item.getString("image")
        source.nativePixels[id]?.let { image ->
            val texture = Texture.Builder()
                .width(image.width)
                .height(image.height)
                .levels(if (image.manualMipmaps.isNotEmpty()) image.manualMipmaps.size + 1 else if (image.mipmaps) 0xff else 1)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(if (image.srgb) Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8)
                .build(engine)
            try {
                val pixels = image.pixels()
                val data = ByteBuffer.allocateDirect(pixels.remaining()).put(pixels)
                data.flip()
                texture.setImage(engine, 0, Texture.PixelBufferDescriptor(data, Texture.Format.RGBA, Texture.Type.UBYTE))
                for ((level, pixelsAt) in image.manualMipmaps.withIndex()) {
                    // Filament 1.56's Java byte-buffer JNI shifts the supplied mip height
                    // a second time. The Android bitmap entry passes its actual level size.
                    val bitmap = NativeBitmapUploads.rgba(pixelsAt.width, pixelsAt.height, pixelsAt.pixels())
                    var handedOff = false
                    try {
                        TextureHelper.setBitmap(engine, texture, level + 1, bitmap, null, Runnable { bitmap.recycle() })
                        handedOff = true
                    } finally {
                        if (!handedOff) bitmap.recycle()
                    }
                }
                if (image.mipmaps && image.manualMipmaps.isEmpty()) texture.generateMipmaps(engine)
                return texture
            } catch (error: Throwable) {
                engine.destroyTexture(texture)
                throw error
            }
        }
        if (item.optString("encoding") == "r32f-le") {
            val ground = source.groundImages.getValue(id)
            val texture = Texture.Builder().width(ground.width).height(ground.height).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.R32F).build(engine)
            try {
                val data = ByteBuffer.allocateDirect(ground.width * ground.height * 4).order(ByteOrder.LITTLE_ENDIAN).put(ground.bytes())
                data.flip()
                texture.setImage(engine, 0, Texture.PixelBufferDescriptor(data, Texture.Format.R, Texture.Type.FLOAT))
                return texture
            } catch (error: Throwable) {
                engine.destroyTexture(texture)
                throw error
            }
        }
        val encoded = assets.open("images/$hash.png").use { stream ->
            require(stream.available() <= 32 * 1024 * 1024)
            stream.readBytes().also { require(it.size <= 32 * 1024 * 1024) }
        }
        require(sha256Hex(ByteBuffer.wrap(encoded)) == hash) { "Texture content differs" }
        val timeline = source.atlasTimelines.firstOrNull { it.texture == id || it.blendTexture == id }
        if (timeline != null) {
            val pixels = if (timeline.texture == id) timeline.pixels else timeline.blendPixels
            val texture = Texture.Builder().width(timeline.width).height(timeline.height).levels(1).sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8).build(engine)
            try {
                val data = ByteBuffer.allocateDirect(pixels.size).put(pixels)
                data.flip()
                texture.setImage(engine, 0, Texture.PixelBufferDescriptor(data, Texture.Format.RGBA, Texture.Type.UBYTE))
                return texture
            } catch (error: Throwable) {
                engine.destroyTexture(texture)
                throw error
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, options)
        require(options.outWidth == item.getInt("width") && options.outHeight == item.getInt("height"))
        val bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.size) ?: error("Invalid PNG")
        var texture: Texture? = null
        var handedOff = false
        try {
            val gpu = Texture.Builder()
                .width(bitmap.width)
                .height(bitmap.height)
                .levels(0xff)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(if (item.getString("colorSpace") == "srgb") Texture.InternalFormat.SRGB8_A8 else Texture.InternalFormat.RGBA8)
                .build(engine)
            texture = gpu
            TextureHelper.setBitmap(engine, gpu, 0, bitmap, null, Runnable { bitmap.recycle() })
            handedOff = true
            gpu.generateMipmaps(engine)
            return gpu
        } catch (error: Throwable) {
            texture?.let { engine.destroyTexture(it) }
            throw error
        } finally {
            if (!handedOff) bitmap.recycle()
        }
    }

    fun program(key: String): Material = programs.getOrPut(key) {
        val bytes = assets.open("$key.filamat").use { it.readBytes() }
        val data = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        data.flip()
        Material.Builder().payload(data, data.remaining()).build(engine)
    }

    fun sampler(source: PacketSource, texture: Int?): TextureSampler {
        if (texture == null) return TextureSampler(TextureSampler.MinFilter.NEAREST, TextureSampler.MagFilter.NEAREST, TextureSampler.WrapMode.CLAMP_TO_EDGE)
        val item = source.metadata.getJSONArray("textures").getJSONObject(texture)
        val min = when (item.getInt("minFilter")) {
            1003 -> TextureSampler.MinFilter.NEAREST
            1004 -> TextureSampler.MinFilter.NEAREST_MIPMAP_NEAREST
            1005 -> TextureSampler.MinFilter.NEAREST_MIPMAP_LINEAR
            1006 -> TextureSampler.MinFilter.LINEAR
            1007 -> TextureSampler.MinFilter.LINEAR_MIPMAP_NEAREST
            1008 -> TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR
            else -> error("Unsupported sampler")
        }
        val mag = when (item.getInt("magFilter")) {
            1003 -> TextureSampler.MagFilter.NEAREST
            1006 -> TextureSampler.MagFilter.LINEAR
            else -> error("Unsupported mag filter")
        }
        return TextureSampler(min, mag, wrap(item.getInt("wrapS"))).apply {
            setWrapModeT(wrap(item.getInt("wrapT")))
            setAnisotropy(item.optDouble("anisotropy", 1.0).toFloat().coerceIn(1f, 4f))
        }
    }

    private fun wrap(value: Int) = when (value) {
        1000 -> TextureSampler.WrapMode.REPEAT
        1002 -> TextureSampler.WrapMode.MIRRORED_REPEAT
        1001 -> TextureSampler.WrapMode.CLAMP_TO_EDGE
        else -> error("Unsupported wrap mode")
    }

    fun hasMovingShadow(source: PacketSource, geometryIndex: Int, atlas: SourceAtlas, textureId: Int?): Boolean {
        return source.animatedShadowGeometry.getOrPut(atlas.lookup to geometryIndex) {
            val mask = source.shadowMasks[atlas.lookup] ?: return@getOrPut false
            val color = source.nativePixels[textureId]
            val geometry = source.world.geometries[geometryIndex]
            val vertices = source.world.section(geometry.vertex)
            repeat(geometry.vertexCount) { index ->
                // Packed source UV0 follows position and normal. Match the
                // atlas tile lookup in materialVertex, before its Y flip.
                val uv = index * geometry.vertexStride + 24
                val column = floor(vertices.getFloat(uv) * atlas.size[0] / atlas.cell).toInt()
                val row = floor(vertices.getFloat(uv + 4) * atlas.size[1] / atlas.cell).toInt()
                if (mask.varies(column + row * atlas.columns.toInt(), atlas, color)) return@getOrPut true
            }
            false
        }
    }

    fun applySurfaceUniforms(material: MaterialInstance, coverage: SurfaceCoverage) {
        fun vector(name: String, value: List<Float>) {
            material.setParameter(name, value[0], value[1], value[2])
        }
        val effects = if (surfaceEffectsEnabled) coverage.effects else SurfaceEffects.NONE
        vector("effectDirection", effects.direction)
        vector("effectLightTint", effects.lightTint)
        vector("effectShadowTint", effects.shadowTint)
        material.setParameter("effectStrength", effects.strength)
        material.setParameter("effectEdgeStrength", effects.edgeStrength)
        val optics = if (surfaceOpticsEnabled) coverage.optics else SurfaceOptics.NONE
        val night = optics.night
        material.setParameter("skyStars", night.stars)
        material.setParameter("skyGalaxy", night.galaxy)
        material.setParameter("skyAurora", night.aurora)
        material.setParameter("skyTime", night.time)
        material.setParameter("skyDensity", night.density)
        material.setParameter("skyMeteor", night.meteor)
        material.setParameter("skyGain", if (nightReflectionsEnabled) night.gain else 0f)
        vector("skyColdDirection", night.coldDirection)
        vector("skyGalaxyNormal", night.galaxyNormal)
    }

    fun applySkyUniforms(
        material: MaterialInstance,
        role: NativeSkyRole?,
        sky: NativeSkyState?,
        exposure: Float,
        direct: Boolean,
        toneMapped: Boolean,
        weather: NativeSurfaceWeather = NativeSurfaceWeather.DRY,
        weatherBounds: List<Double>? = null,
        season: SeasonalPalette? = null,
        terrainWater: Boolean = false,
        nightFactor: Float = 0f,
    ): Boolean {
        val data = NativeMaterialUniforms.pack(role, sky, exposure, direct, toneMapped, weather, weatherBounds, season, terrainWater, nightFactor)
        material.setParameter("nativeSkyData", MaterialInstance.FloatElement.MAT4, data, 0, 1)
        if (role != null) {
            val color = when (role) {
                NativeSkyRole.DOME -> LinearRgb.WHITE
                NativeSkyRole.SUN -> checkNotNull(sky).sunColor
                NativeSkyRole.MOON -> checkNotNull(sky).moonColor
            }
            material.setParameter("baseColor", color.red, color.green, color.blue, if (role == NativeSkyRole.DOME) 1f else checkNotNull(sky).opacity)
        }
        return when (role) {
            NativeSkyRole.SUN -> checkNotNull(sky).sunVisible
            NativeSkyRole.MOON -> checkNotNull(sky).moonVisible
            else -> true
        }
    }

    fun applyLambert(material: MaterialInstance, lighting: SourceLambert?) {
        val hemi = FloatArray(16) { index -> if (index % 4 < 3) lighting?.hemisphere?.get(index / 4 * 3 + index % 4) ?: 0f else 0f }
        material.setParameter("lambertHemisphere", MaterialInstance.FloatElement.MAT4, hemi, 0, 1)
        val direction = lighting?.direction ?: listOf(0f, 1f, 0f)
        val direct = lighting?.direct ?: listOf(0f, 0f, 0f)
        material.setParameter("lambertDirection", direction[0], direction[1], direction[2])
        material.setParameter("lambertDirect", direct[0], direct[1], direct[2])
    }

    fun paperUniforms(
        material: MaterialInstance,
        lighting: SourceLighting,
        state: NativeSurfaceState?,
        storm: Boolean,
        projectedFog: NativeFogRange?,
    ) {
        val night = state?.nightFactor ?: 0f
        val directional = lighting.lights.firstOrNull { it.type == "DirectionalLight" }
        val sun = directional?.color ?: listOf(1f, 1f, 1f)
        val cover = if (storm) .70f else if (state?.clearSky == 1f) 1f else .90f
        val moon = (directional?.intensity ?: 0f).coerceIn(0f, .55f)
        val day = 1f - night
        // Paper bypasses the normal lighting/exposure path. Dim its pigment
        // independently, retaining the cool edge fill on the darkest cutouts.
        val floor = night * (1f + moon * .26f) * (1f - .30f * NativeMaterialUniforms.nightPhase(night))
        material.setParameter(
            "tint",
            cover * (day * (.98f + .09f * sun[0]) + floor * .34f),
            cover * (day * (.93f + .08f * sun[1]) + floor * .43f),
            cover * (day * (.88f + .10f * sun[2]) + floor * .57f),
        )
        // A small cool fill keeps the cutout edges visible over the darker sky.
        material.setParameter("nightFill", night * cover * .014f, night * cover * .019f, night * cover * .032f)
        val fog = lighting.fog
        val sky = fog?.color ?: lighting.clearColor
        material.setParameter("mist", sky[0], sky[1], sky[2])
        applyPaperFog(material, projectedFog ?: fog?.let { NativeFogRange(it.near.toDouble(), it.far.toDouble()) })
    }

    fun applyPaperFog(material: MaterialInstance, range: NativeFogRange?) {
        val visible = range?.takeIf { fogEnabled }
        material.setParameter("fogRange", visible?.near?.toFloat() ?: 1e6f, visible?.far?.toFloat() ?: 1e6f + 1)
    }

    fun closePrograms(step: (() -> Unit) -> Unit) {
        for (material in programs.values) step { engine.destroyMaterial(material) }
        programs.clear()
    }
}
