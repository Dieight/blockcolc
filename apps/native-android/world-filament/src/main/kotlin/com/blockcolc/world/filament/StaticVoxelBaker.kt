package com.blockcolc.world.filament

import com.blockcolc.world.*
import com.blockcolc.world.generation.CuboidGeometry
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/**
 * Bakes static opaque unit-cube packets into exposed-face-only, world-space,
 * color-unified, USHORT-indexed meshes at GPU upload time.
 *
 * Eliminates hidden interior faces before vertex shading, removes per-vertex
 * RGBA32F instanceData fetches (via vertexFlags bit 64), and merges cubes that
 * differ only by base pigment (folding baseColor * instanceAO into vertex RGB).
 * Original CPU packets remain untouched for picking and owner replacement.
 */
internal object StaticVoxelBaker {
    // 16,383 faces * 4 vertices = 65,532 vertices <= 65,535 (fits USHORT indices).
    const val MAX_FACES_PER_MESH = 16383
    const val MAX_VERTICES_PER_MESH = MAX_FACES_PER_MESH * 4
    // Cap optional duplicate panorama meshes to ~24.5 MiB VRAM so huge archives
    // never double-allocate direct buffers / VRAM on top of owner meshes.
    const val MAX_PANORAMA_FACES = 96_000
    private const val CUBE_MASK_BASE = 524288f
    private const val CUBE_MASK_LIMIT = 786432f
    private const val ALL_FACES = 63

    // Derive exact 6-face unit-cube layout directly from CuboidGeometry.create()
    // so positions, normals, UVs, and triangle winding are guaranteed bit-exact.
    // Face order: 0:+X, 1:-X, 2:+Y, 3:-Y, 4:+Z, 5:-Z; corners [0,1,2,4] -> indices 0,1,2, 1,3,2.
    private val FACE_NORMALS: Array<FloatArray>
    private val FACE_CORNERS: Array<FloatArray>

    init {
        val cube = CuboidGeometry.create()
        val pos = cube.positions()
        val norm = cube.normals()
        val uv = checkNotNull(cube.textureCoordinates())
        val corners = intArrayOf(0, 1, 2, 4)
        FACE_NORMALS = Array(6) { f ->
            val v = f * 6
            floatArrayOf(norm.get(v * 3), norm.get(v * 3 + 1), norm.get(v * 3 + 2))
        }
        FACE_CORNERS = Array(6) { f ->
            FloatArray(20) { slot ->
                val c = slot / 5
                val comp = slot % 5
                val v = f * 6 + corners[c]
                if (comp < 3) pos.get(v * 3 + comp) else uv.get(v * 2 + (comp - 3))
            }
        }
    }

    internal data class Key(
        val textureSamplingIdentity: String?,
        val roughnessBits: Int,
        val metalnessBits: Int,
        val emissiveRBits: Int,
        val emissiveGBits: Int,
        val emissiveBBits: Int,
        val emissiveIntensityBits: Int,
        val flipY: Boolean,
        val fog: Boolean,
        val toneMapped: Boolean,
        val depthFunc: Int,
        val coverage: SurfaceCoverage,
        val environment: NativeMaterialBinding?,
        val castShadow: Boolean,
        val receiveShadow: Boolean,
        val priority: Int,
        val quadrant: Int,
    )

    internal data class BakedMesh(
        val owner: String,
        val sampleSource: PacketSource,
        val samplePacket: DrawPacket,
        val key: Key,
        val faceCount: Int,
        val vertexData: ByteBuffer, // direct buffer, 64 bytes/vertex (NativeVertexUploads layout)
        val indexData: ByteBuffer,  // direct buffer, 2 bytes/index (USHORT)
        val bounds: Bounds,
        val sourcePackets: List<DrawPacket>,
    ) {
        val vertexCount get() = faceCount * 4
        val indexCount get() = faceCount * 6
    }

    internal data class OwnerBakeResult(
        val consumed: java.util.IdentityHashMap<DrawPacket, Boolean>,
        val meshes: List<BakedMesh>,
    )

    internal fun isEligibleUnitCube(source: PacketSource, draw: DrawPacket): Boolean {
        if (source.nativePaper || source.constructionSlices.isNotEmpty() || source.atlasTimelines.isNotEmpty()) return false
        if (draw.layer != "static" || draw.lod != null) return false
        if (draw.auxChannels != listOf("instanceFaceOcclusion", "instanceMaterialResponse")) return false
        val g = source.world.geometries[draw.geometry]
        if (g.vertexPreparation != null) return false
        if (!((g.vertexCount == 24 && g.indexCount == 36) || (g.vertexCount == 36 && g.indexCount == 36))) return false
        val b = g.bounds
        if (abs(b.min.x + 0.5f) > 1e-4f || abs(b.min.y + 0.5f) > 1e-4f || abs(b.min.z + 0.5f) > 1e-4f ||
            abs(b.max.x - 0.5f) > 1e-4f || abs(b.max.y - 0.5f) > 1e-4f || abs(b.max.z - 0.5f) > 1e-4f) return false
        val surface = source.surfaceCoverage[draw.material]
        val optics = surface.optics
        val binding = source.nativeBindings[draw.material]
        if (optics.atlas != null || optics.fluidSurface || optics.distanceOpacity || optics.cascade != null ||
            optics.sky || optics.cloud != null || optics.precipitation != null || optics.lightning ||
            binding?.sky != null || binding?.cloud == true) return false
        val m = JSONObject(source.world.materials[draw.material])
        if (m.getBoolean("transparent") || m.getBoolean("unlit") || m.getBoolean("vertexColors") ||
            !m.getBoolean("depthWrite") || !m.getBoolean("colorWrite") || !m.getBoolean("depthTest") ||
            m.getInt("side") != 0 || m.getInt("billboard") != 0 || m.getDouble("alphaTest") != 0.0 ||
            m.getDouble("opacity") != 1.0 || m.getInt("depthFunc") !in 2..3) return false
        val uv = m.getJSONArray("uvTransform")
        if (uv.getDouble(0) != 1.0 || uv.getDouble(1) != 0.0 || uv.getDouble(3) != 0.0 ||
            uv.getDouble(4) != 1.0 || uv.getDouble(6) != 0.0 || uv.getDouble(7) != 0.0) return false
        if (!m.isNull("texture")) {
            val image = source.nativePixels[m.getInt("texture")] ?: return false
            if (image.dynamicIdentity != null) return false
        }
        // Verify positive-determinant orthonormal (or uniform positive scale) 3x3 for all rows
        // so normals rotate cleanly without mirror winding flips.
        val rows = source.world.instanceRows(draw)
        val base = rows.position()
        for (i in 0 until draw.count) {
            val at = base + i * 96
            val m0 = rows.getFloat(at); val m1 = rows.getFloat(at + 4); val m2 = rows.getFloat(at + 8)
            val m4 = rows.getFloat(at + 16); val m5 = rows.getFloat(at + 20); val m6 = rows.getFloat(at + 24)
            val m8 = rows.getFloat(at + 32); val m9 = rows.getFloat(at + 36); val m10 = rows.getFloat(at + 40)
            val det = m0 * (m5 * m10 - m6 * m9) - m4 * (m1 * m10 - m2 * m9) + m8 * (m1 * m6 - m2 * m5)
            if (!det.isFinite() || det <= 1e-4f) return false
            val l0 = m0 * m0 + m1 * m1 + m2 * m2
            val l1 = m4 * m4 + m5 * m5 + m6 * m6
            val l2 = m8 * m8 + m9 * m9 + m10 * m10
            val d01 = m0 * m4 + m1 * m5 + m2 * m6
            val d12 = m4 * m8 + m5 * m9 + m6 * m10
            val d20 = m8 * m0 + m9 * m1 + m10 * m2
            if (abs(l0 - l1) > 1e-3f * max(1f, l0) || abs(l0 - l2) > 1e-3f * max(1f, l0) ||
                abs(d01) > 1e-3f * max(1f, l0) || abs(d12) > 1e-3f * max(1f, l0) || abs(d20) > 1e-3f * max(1f, l0)) return false
        }
        return true
    }

    private fun makeKey(source: PacketSource, draw: DrawPacket, m: JSONObject, quadrant: Int): Key {
        val tex = if (m.isNull("texture")) null else source.nativePixels.getValue(m.getInt("texture")).samplingIdentity
        val em = m.getJSONArray("emissive")
        return Key(
            textureSamplingIdentity = tex,
            roughnessBits = m.getDouble("roughness").toFloat().toBits(),
            metalnessBits = m.getDouble("metalness").toFloat().toBits(),
            emissiveRBits = em.getDouble(0).toFloat().toBits(),
            emissiveGBits = em.getDouble(1).toFloat().toBits(),
            emissiveBBits = em.getDouble(2).toFloat().toBits(),
            emissiveIntensityBits = m.getDouble("emissiveIntensity").toFloat().toBits(),
            flipY = m.getBoolean("flipY"),
            fog = m.getBoolean("fog"),
            toneMapped = m.optBoolean("toneMapped", true),
            depthFunc = m.getInt("depthFunc"),
            coverage = source.surfaceCoverage[draw.material],
            environment = source.nativeBindings[draw.material],
            castShadow = draw.castShadow,
            receiveShadow = draw.receiveShadow,
            priority = draw.priority,
            quadrant = quadrant,
        )
    }

    private class Bucket(
        val owner: String,
        val sampleSource: PacketSource,
        val samplePacket: DrawPacket,
        val key: Key,
    ) {
        val sources = mutableListOf<DrawPacket>()
        var faceCount = 0
        // 64 bytes/vertex * 4 verts = 256 bytes/face = 64 floats/face.
        // Start compact (64 faces = 16 KiB) so diverse material buckets do not
        // over-allocate ART heap on large archives.
        private var floats = FloatArray(64 * 64)
        private var minX = Float.POSITIVE_INFINITY
        private var minY = Float.POSITIVE_INFINITY
        private var minZ = Float.POSITIVE_INFINITY
        private var maxX = Float.NEGATIVE_INFINITY
        private var maxY = Float.NEGATIVE_INFINITY
        private var maxZ = Float.NEGATIVE_INFINITY

        fun addFace(
            m0: Float, m1: Float, m2: Float,
            m4: Float, m5: Float, m6: Float,
            m8: Float, m9: Float, m10: Float,
            tx: Float, ty: Float, tz: Float,
            face: Int,
            cr: Float, cg: Float, cb: Float, ca: Float,
        ) {
            val need = (faceCount + 1) * 64
            if (need > floats.size) {
                floats = floats.copyOf(min(MAX_FACES_PER_MESH * 64, max(need, floats.size * 2)))
            }
            val srcN = FACE_NORMALS[face]
            val snx = srcN[0]; val sny = srcN[1]; val snz = srcN[2]
            var wnx = m0 * snx + m4 * sny + m8 * snz
            var wny = m1 * snx + m5 * sny + m9 * snz
            var wnz = m2 * snx + m6 * sny + m10 * snz
            val len = sqrt(wnx * wnx + wny * wny + wnz * wnz)
            if (len > 1e-8f) { wnx /= len; wny /= len; wnz /= len } else { wnx = 0f; wny = 1f; wnz = 0f }
            var qx = -wny
            var qy = wnx
            var qw = 1f + wnz
            if (qw < 1e-6f) { qx = 1f; qy = 0f; qw = 1e-6f }
            val qScale = 1f / sqrt(qx * qx + qy * qy + qw * qw)
            val tqx = qx * qScale
            val tqy = qy * qScale
            val tqw = qw * qScale

            val corners = FACE_CORNERS[face]
            var dst = faceCount * 64
            for (c in 0..3) {
                val ci = c * 5
                val lx = corners[ci]; val ly = corners[ci + 1]; val lz = corners[ci + 2]
                val u = corners[ci + 3]; val v = corners[ci + 4]
                val wx = m0 * lx + m4 * ly + m8 * lz + tx
                val wy = m1 * lx + m5 * ly + m9 * lz + ty
                val wz = m2 * lx + m6 * ly + m10 * lz + tz
                if (wx < minX) minX = wx; if (wx > maxX) maxX = wx
                if (wy < minY) minY = wy; if (wy > maxY) maxY = wy
                if (wz < minZ) minZ = wz; if (wz > maxZ) maxZ = wz
                // Exact 64-byte NativeVertexUploads layout:
                // POSITION(3), TANGENTS(4), UV0(2), COLOR(4), CUSTOM0(3)
                floats[dst] = wx; floats[dst + 1] = wy; floats[dst + 2] = wz
                floats[dst + 3] = tqx; floats[dst + 4] = tqy; floats[dst + 5] = 0f; floats[dst + 6] = tqw
                floats[dst + 7] = u; floats[dst + 8] = v
                floats[dst + 9] = cr; floats[dst + 10] = cg; floats[dst + 11] = cb; floats[dst + 12] = ca
                // CUSTOM0 holds object-space sourceNormal matching instanced.mat.in!
                floats[dst + 13] = snx; floats[dst + 14] = sny; floats[dst + 15] = snz
                dst += 16
            }
            faceCount++
        }

        fun finish(): BakedMesh {
            val vb = ByteBuffer.allocateDirect(faceCount * 256).order(ByteOrder.nativeOrder())
            vb.asFloatBuffer().put(floats, 0, faceCount * 64)
            vb.position(0).limit(faceCount * 256)
            val ib = ByteBuffer.allocateDirect(faceCount * 12).order(ByteOrder.nativeOrder())
            val shorts = ib.asShortBuffer()
            for (f in 0 until faceCount) {
                val base = f * 4
                shorts.put(base.toShort())
                shorts.put((base + 1).toShort())
                shorts.put((base + 2).toShort())
                shorts.put((base + 1).toShort())
                shorts.put((base + 3).toShort())
                shorts.put((base + 2).toShort())
            }
            ib.position(0).limit(faceCount * 12)
            val margin = 1e-4f
            return BakedMesh(
                owner = owner,
                sampleSource = sampleSource,
                samplePacket = samplePacket,
                key = key,
                faceCount = faceCount,
                vertexData = vb,
                indexData = ib,
                bounds = Bounds(
                    Point3(minX - margin, minY - margin, minZ - margin),
                    Point3(maxX + margin, maxY + margin, maxZ + margin),
                ),
                sourcePackets = sources.toList(),
            )
        }
    }

    /**
     * Bake eligible opaque unit-cube packets for a single owner (e.g. "world" with
     * 2x2 spatial quadrants, or a single "building:*" / "reward:*" owner).
     */
    fun bakeOwner(source: PacketSource, splitQuadrants: Boolean): OwnerBakeResult {
        val owner = source.nativeOwner ?: return OwnerBakeResult(java.util.IdentityHashMap(), emptyList())
        val eligible = source.world.packets.filter { isEligibleUnitCube(source, it) }
        if (eligible.isEmpty()) return OwnerBakeResult(java.util.IdentityHashMap(), emptyList())
        return bakePackets(owner, eligible.map { source to it }, splitQuadrants)
    }

    /**
     * Bake eligible opaque unit-cube packets across all static buildings into
     * merged panorama meshes for SettlementDraws.WIDE (no spatial quadrant split
     * since panorama is already gated by PanoramaBounds).
     */
    fun bakePanorama(sources: List<PacketSource>, maxFaces: Int = MAX_PANORAMA_FACES): OwnerBakeResult {
        val parts = mutableListOf<Pair<PacketSource, DrawPacket>>()
        var estimatedFaces = 0
        for (source in sources) {
            if (source.nativeOwner?.startsWith("building:") != true) continue
            for (draw in source.world.packets) {
                if (draw.priority == 4 && draw.castShadow && draw.receiveShadow && isEligibleUnitCube(source, draw)) {
                    val rows = source.world.instanceRows(draw)
                    val base = rows.position()
                    for (i in 0 until draw.count) {
                        val auxX = rows.getFloat(base + i * 96 + 80)
                        val mask = if (auxX >= CUBE_MASK_BASE && auxX < CUBE_MASK_LIMIT) {
                            ((auxX.toInt() - 524288) shr 12) and ALL_FACES
                        } else ALL_FACES
                        estimatedFaces += Integer.bitCount(mask)
                        if (estimatedFaces > maxFaces) {
                            return OwnerBakeResult(java.util.IdentityHashMap(), emptyList())
                        }
                    }
                    parts += source to draw
                }
            }
        }
        if (parts.size < 2) return OwnerBakeResult(java.util.IdentityHashMap(), emptyList())
        return bakePackets("panorama:buildings", parts, splitQuadrants = false)
    }

    private fun bakePackets(
        owner: String,
        parts: List<Pair<PacketSource, DrawPacket>>,
        splitQuadrants: Boolean,
    ): OwnerBakeResult {
        val consumed = java.util.IdentityHashMap<DrawPacket, Boolean>()
        val active = LinkedHashMap<Key, Bucket>()
        val completed = mutableListOf<BakedMesh>()

        for ((source, draw) in parts) {
            consumed[draw] = true
            val m = JSONObject(source.world.materials[draw.material])
            val colorArr = m.getJSONArray("color")
            val matR = colorArr.getDouble(0).toFloat()
            val matG = colorArr.getDouble(1).toFloat()
            val matB = colorArr.getDouble(2).toFloat()
            val rows = source.world.instanceRows(draw)
            val base = rows.position()
            var cachedKey: Key? = null
            val quadrantKeys = if (splitQuadrants) arrayOfNulls<Key>(4) else null
            for (i in 0 until draw.count) {
                val at = base + i * 96
                val auxX = rows.getFloat(at + 80)
                val mask = if (auxX >= CUBE_MASK_BASE && auxX < CUBE_MASK_LIMIT) {
                    ((auxX.toInt() - 524288) shr 12) and ALL_FACES
                } else ALL_FACES
                if (mask == 0) continue
                val faceCount = Integer.bitCount(mask)
                val m0 = rows.getFloat(at); val m1 = rows.getFloat(at + 4); val m2 = rows.getFloat(at + 8)
                val m4 = rows.getFloat(at + 16); val m5 = rows.getFloat(at + 20); val m6 = rows.getFloat(at + 24)
                val m8 = rows.getFloat(at + 32); val m9 = rows.getFloat(at + 36); val m10 = rows.getFloat(at + 40)
                val tx = rows.getFloat(at + 48); val ty = rows.getFloat(at + 52); val tz = rows.getFloat(at + 56)
                val quadrant = if (splitQuadrants) (if (tz >= 0f) 2 else 0) + (if (tx >= 0f) 1 else 0) else 0
                val key = if (!splitQuadrants) {
                    cachedKey ?: makeKey(source, draw, m, 0).also { cachedKey = it }
                } else {
                    val qk = quadrantKeys!!
                    qk[quadrant] ?: makeKey(source, draw, m, quadrant).also { qk[quadrant] = it }
                }

                var bucket = active[key]
                if (bucket == null) {
                    bucket = Bucket(owner, source, draw, key)
                    active[key] = bucket
                } else if (bucket.faceCount + faceCount > MAX_FACES_PER_MESH) {
                    completed += bucket.finish()
                    bucket = Bucket(owner, source, draw, key)
                    active[key] = bucket
                }
                if (bucket.sources.lastOrNull() !== draw) bucket.sources += draw

                val cr = matR * rows.getFloat(at + 64)
                val cg = matG * rows.getFloat(at + 68)
                val cb = matB * rows.getFloat(at + 72)
                val ca = rows.getFloat(at + 76)
                for (f in 0..5) {
                    if ((mask and (1 shl f)) != 0) {
                        bucket.addFace(m0, m1, m2, m4, m5, m6, m8, m9, m10, tx, ty, tz, f, cr, cg, cb, ca)
                    }
                }
            }
        }
        for (bucket in active.values) {
            if (bucket.faceCount > 0) completed += bucket.finish()
        }
        return OwnerBakeResult(consumed, completed)
    }
}
