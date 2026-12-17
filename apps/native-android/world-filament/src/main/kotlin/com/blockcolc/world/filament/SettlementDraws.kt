package com.blockcolc.world.filament

import com.blockcolc.world.*
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Draw small, identical opaque batches of neighbouring buildings together.
 * The pick/collision models still use the original, independent CPU packets.
 * On an edit we rebuild only the affected cohorts, atomically replacing
 * their draw groups together with the corresponding GPU resources.
 */
internal object SettlementDraws {
    // Don't trade away near culling on large models. The uploaded instance
    // texture never exceeds the same 1024-row limit as individual packets.
    private const val GROUP = 8
    private const val MAX_MEMBER_ROWS = 256
    private const val MAX_ROWS = 1024

    private data class Key(
        val geometry: String, val material: String, val sampler: String?,
        val coverage: SurfaceCoverage, val environment: NativeMaterialBinding?,
        val casts: Boolean, val receives: Boolean, val priority: Int,
        // Face occlusion also selects the opaque voxel edge shader variant.
        val auxChannels: List<String>,
    )

    private fun key(source: PacketSource, draw: DrawPacket, panorama: Boolean = false): Key? {
        if (draw.count > MAX_MEMBER_ROWS || draw.lod != null || draw.layer != "static" ||
            source.world.geometries[draw.geometry].vertexPreparation != null) return null
        val surface = source.surfaceCoverage[draw.material]
        val optics = surface.optics
        val binding = source.nativeBindings[draw.material]
        if (optics.atlas != null || optics.fluidSurface || optics.distanceOpacity ||
            optics.cascade != null || optics.sky || optics.cloud != null || optics.precipitation != null ||
            optics.lightning || binding?.sky != null || binding?.cloud == true) return null
        val material = source.world.materials[draw.material]
        val m = JSONObject(material)
        if (m.getBoolean("transparent") || !m.getBoolean("depthWrite") || !m.getBoolean("colorWrite") ||
            !m.getBoolean("depthTest") || m.getInt("billboard") != 0 || m.getDouble("alphaTest") != 0.0) return null
        val texture = if (m.isNull("texture")) null else {
            val image = source.nativePixels[m.getInt("texture")] ?: return null
            if (image.dynamicIdentity != null) return null
            image.samplingIdentity
        }
        val state = if (panorama) {
            if (m.getInt("side") != 0 || m.getBoolean("unlit") || m.getInt("depthFunc") !in 2..3) return null
            // Owner-local ordinals are not renderer state. Pixels + sampling
            // are still checked by samplingIdentity, including filter and wrap.
            // Fold static base color into per-instance tint during upload so
            // differently painted shapes sharing texture & PBR state merge.
            m.remove("id")
            m.remove("texture")
            m.remove("color")
            m.toString()
        } else material
        return Key(source.geometryKeys[draw.geometry], state, texture, surface, binding,
            draw.castShadow, draw.receiveShadow, draw.priority, draw.auxChannels)
    }

    internal data class Part(val source: PacketSource, val draw: DrawPacket)

    internal class Batch(first: Part) {
        val parts = mutableListOf(first)
        var rows = first.draw.count
            private set
        var bounds = first.draw.bounds
            private set

        fun append(part: Part, panorama: Boolean = false): Boolean {
            val box = part.draw.bounds
            if (rows + part.draw.count > MAX_ROWS) return false
            val low = Point3(minOf(bounds.min.x, box.min.x), minOf(bounds.min.y, box.min.y), minOf(bounds.min.z, box.min.z))
            val high = Point3(maxOf(bounds.max.x, box.max.x), maxOf(bounds.max.y, box.max.y), maxOf(bounds.max.z, box.max.z))
            if (!panorama && (high.x - low.x > 64f || high.z - low.z > 64f)) return false
            bounds = Bounds(low, high)
            rows += part.draw.count
            parts += part
            return true
        }

        fun upload(unifyColor: Boolean = false): ByteBuffer {
            val buffer = ByteBuffer.allocateDirect(rows * 96).order(ByteOrder.nativeOrder())
            for ((source, draw) in parts) {
                val src = source.world.instanceRows(draw)
                if (!unifyColor) {
                    buffer.put(src)
                } else {
                    val m = JSONObject(source.world.materials[draw.material])
                    val col = m.getJSONArray("color")
                    val cr = col.getDouble(0).toFloat()
                    val cg = col.getDouble(1).toFloat()
                    val cb = col.getDouble(2).toFloat()
                    if (cr == 1f && cg == 1f && cb == 1f) {
                        buffer.put(src)
                    } else {
                        val base = src.position()
                        val dstStart = buffer.position()
                        buffer.put(src)
                        for (i in 0 until draw.count) {
                            val o = dstStart + i * 96
                            buffer.putFloat(o + 64, buffer.getFloat(o + 64) * cr)
                            buffer.putFloat(o + 68, buffer.getFloat(o + 68) * cg)
                            buffer.putFloat(o + 72, buffer.getFloat(o + 72) * cb)
                        }
                        src.position(base)
                    }
                }
            }
            buffer.flip()
            return buffer
        }
    }

    // Changing one resident must not disband the remaining static houses.
    // Keep different update/animation domains in independent cohorts.
    private fun suitable(source: PacketSource): Boolean =
        !source.nativePaper && source.constructionSlices.isEmpty() && source.atlasTimelines.isEmpty()

    /** Planning data is temporary. Only owner names survive the upload. */
    class Plan {
        private val leaders = java.util.IdentityHashMap<DrawPacket, Batch>()
        private val followers = java.util.IdentityHashMap<DrawPacket, Boolean>()
        val groups = mutableMapOf<String, Set<String>>()
        fun isFollower(draw: DrawPacket) = followers.containsKey(draw)
        fun batch(draw: DrawPacket) = leaders[draw]

        fun plan(sources: List<PacketSource>, excluded: java.util.IdentityHashMap<DrawPacket, Boolean>? = null) {
            val buildings = sources.filter { it.nativeOwner?.startsWith("building:") == true && suitable(it) }
            if (buildings.size >= GROUP) cluster(buildings, excluded)
            // Keep reward decorations in their own independent cohorts so
            // editing a building never forces reward batches to rebuild.
            val rewards = sources.filter { it.nativeOwner?.startsWith("reward:") == true && suitable(it) }
            if (rewards.size >= 2) cluster(rewards, excluded)
        }

        /** The transaction includes all members of each affected old cohort.
         * Do not couple unrelated edits or reintroduce a deleted/animated
         * owner. Reuse the real new packet data, never an old upload buffer. */
        fun rebuild(
            previous: Map<String, Set<String>>,
            sources: List<PacketSource>,
            excluded: java.util.IdentityHashMap<DrawPacket, Boolean>? = null,
        ) {
            if (previous.isEmpty()) return
            val changed = sources.filter { it.nativeOwner?.let(previous::containsKey) == true && suitable(it) }
            if (changed.size < 2) return
            val groups = changed.groupBy { previous.getValue(checkNotNull(it.nativeOwner)) }
            for (members in groups.values) cluster(members, excluded)
        }

        private fun cluster(sources: List<PacketSource>, excluded: java.util.IdentityHashMap<DrawPacket, Boolean>? = null) {
            if (sources.size < 2) return
            for (neighbours in sources.chunked(GROUP)) {
                val latest = mutableMapOf<Key, Batch>()
                val owners = mutableSetOf<String>()
                for (source in neighbours) for (draw in source.world.packets) {
                    if (excluded?.containsKey(draw) == true) continue
                    val key = key(source, draw) ?: continue
                    val part = Part(source, draw)
                    val batch = latest[key]
                    if (batch == null || !batch.append(part)) {
                        latest[key] = Batch(part)
                    } else {
                        val leader = batch.parts.first().draw
                        leaders[leader] = batch
                        followers[draw] = true
                        owners += leader.owner
                        owners += draw.owner
                    }
                }
                if (owners.size > 1) for (owner in owners) groups[owner] = owners
            }
        }
    }

    const val NEAR = 2
    const val WIDE = 4
    const val BANDS = NEAR or WIDE
    const val MAX_PANORAMA_BYTES = 2 * 1024 * 1024
    const val MAX_PANORAMA_PACKETS = 224

    // Each extra packet costs one resident entity and its own instance
    // texture. Only spend the larger allowance on already dense scenes;
    // preserve the regular path near either scene limit.
    enum class Allowance(val bytes: Int, val packets: Int, val memberRows: Int, val minParts: Int) {
        REGULAR(MAX_PANORAMA_BYTES, MAX_PANORAMA_PACKETS, 128, 3),
        DENSE(3584 * 1024, 384, MAX_MEMBER_ROWS, 2),
    }

    fun allowance(instanceBytes: Long, packetCount: Int): Allowance? {
        fun fits(tier: Allowance) =
            instanceBytes <= 64L * 1024 * 1024 - tier.bytes && packetCount <= 30_000 - tier.packets
        return when {
            packetCount >= 2048 && fits(Allowance.DENSE) -> Allowance.DENSE
            fits(Allowance.REGULAR) -> Allowance.REGULAR
            else -> null
        }
    }

    // Projected coverage is a performance gate, not a clipping plane.
    // Keep a margin between engaging and leaving the optional far layer.
    // Offscreen members retain identical transforms; the original GPU
    // frustum still clips their triangles. Near views use the local boxes.
    internal class PanoramaBounds(boxes: List<Bounds>) {
        private val low = DoubleArray(3) { i -> boxes.minOf { it.min[i] }.toDouble() }
        private val high = DoubleArray(3) { i -> boxes.maxOf { it.max[i] }.toDouble() }

        fun fits(target: DoubleArray, distance: Double, fov: Double, aspect: Double, near: Double, far: Double,
                 active: Boolean, denseOpening: Boolean = false): Boolean {
            val tangent = kotlin.math.tan(fov * kotlin.math.PI / 360.0) * minOf(1.0, aspect)
            val side = distance * tangent / kotlin.math.sqrt(1.0 + tangent * tangent)
            val margin = minOf(distance - near, far - distance, side)
            if (margin <= 0.0) return false
            var squared = 0.0
            for (axis in 0..2) {
                val span = maxOf(high[axis] - target[axis], target[axis] - low[axis])
                squared += span * span
            }
            // The opening crosses the densest zoom range in a few frames.
            // Retain an already active panorama until local frustum culling
            // has caught up. Ordinary zoom and entry keep the original gate.
            val threshold = when {
                !active -> .62
                denseOpening -> .36
                else -> .55
            }
            return squared * threshold * threshold < margin * margin
        }
    }

    /** Entirely supplemental; never rewrites near grouping, upload or picks.
     * Keep the same normal branch as each original packet and leave all old
     * cohorts alone. Keep tiny batches only when the result is worth storing. */
    fun panorama(
        plan: Plan,
        sources: List<PacketSource>,
        allowance: Allowance? = Allowance.REGULAR,
        excluded: java.util.IdentityHashMap<DrawPacket, Boolean>? = null,
        normalMode: (ByteBuffer) -> Int,
    ): List<Batch> {
        if (allowance == null) return emptyList()
        val buildings = sources.filter { it.nativeOwner?.startsWith("building:") == true && suitable(it) }
        if (buildings.size < GROUP || buildings.sumOf { it.world.packets.size } < 512) return emptyList()
        val current = linkedMapOf<Pair<Key, Int>, Batch>()
        val all = mutableListOf<Batch>()
        for (source in buildings) for (draw in source.world.packets) {
            if (excluded?.containsKey(draw) == true) continue
            if (draw.count > allowance.memberRows || draw.priority != 4 || !draw.castShadow || !draw.receiveShadow ||
                plan.isFollower(draw) || plan.batch(draw) != null) continue
            val base = key(source, draw, panorama = true) ?: continue
            val id = base to normalMode(source.world.instanceRows(draw))
            val part = Part(source, draw)
            val batch = current[id]
            if (batch == null || !batch.append(part, panorama = true)) {
                current[id] = Batch(part).also { all += it }
            }
        }
        var budget = allowance.bytes / 96
        val selected = mutableListOf<Batch>()
        for (batch in all.filter { it.parts.size >= allowance.minParts }.sortedByDescending { (it.parts.size - 1.0) / (it.rows + 192) }) {
            if (selected.size >= allowance.packets) break
            if (batch.rows <= budget) {
                budget -= batch.rows
                selected += batch
            }
        }
        return selected.takeIf { it.sumOf { b -> b.parts.size - 1 } >= 64 }.orEmpty()
    }

    fun expand(groups: Map<String, Set<String>>, changed: List<NativePacketSource>, all: List<NativePacketSource>): List<NativePacketSource> {
        if (groups.isEmpty() || changed.none { it.owner in groups }) return changed
        val required = changed.flatMapTo(mutableSetOf()) { groups[it.owner] ?: setOf(it.owner) }
        return all.filter { it.owner in required }.also { check(it.size == required.size) }
    }
}
