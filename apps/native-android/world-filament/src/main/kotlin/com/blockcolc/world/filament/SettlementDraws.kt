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

    private fun key(source: PacketSource, draw: DrawPacket): Key? {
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
        return Key(source.geometryKeys[draw.geometry], material, texture, surface, binding,
            draw.castShadow, draw.receiveShadow, draw.priority, draw.auxChannels)
    }

    internal data class Part(val source: PacketSource, val draw: DrawPacket)

    internal class Batch(first: Part) {
        val parts = mutableListOf(first)
        var rows = first.draw.count
            private set
        var bounds = first.draw.bounds
            private set

        fun append(part: Part): Boolean {
            val box = part.draw.bounds
            if (rows + part.draw.count > MAX_ROWS) return false
            val low = Point3(minOf(bounds.min.x, box.min.x), minOf(bounds.min.y, box.min.y), minOf(bounds.min.z, box.min.z))
            val high = Point3(maxOf(bounds.max.x, box.max.x), maxOf(bounds.max.y, box.max.y), maxOf(bounds.max.z, box.max.z))
            if (high.x - low.x > 64f || high.z - low.z > 64f) return false
            bounds = Bounds(low, high)
            rows += part.draw.count
            parts += part
            return true
        }

        fun upload(): ByteBuffer {
            val buffer = ByteBuffer.allocateDirect(rows * 96).order(ByteOrder.nativeOrder())
            for ((source, draw) in parts) buffer.put(source.world.instanceRows(draw))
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

        fun plan(sources: List<PacketSource>) {
            val buildings = sources.filter { it.nativeOwner?.startsWith("building:") == true && suitable(it) }
            if (buildings.size >= GROUP) cluster(buildings)
            // Keep reward decorations in their own independent cohorts so
            // editing a building never forces reward batches to rebuild.
            val rewards = sources.filter { it.nativeOwner?.startsWith("reward:") == true && suitable(it) }
            if (rewards.size >= 2) cluster(rewards)
        }

        /** The transaction includes all members of each affected old cohort.
         * Do not couple unrelated edits or reintroduce a deleted/animated
         * owner. Reuse the real new packet data, never an old upload buffer. */
        fun rebuild(previous: Map<String, Set<String>>, sources: List<PacketSource>) {
            if (previous.isEmpty()) return
            val changed = sources.filter { it.nativeOwner?.let(previous::containsKey) == true && suitable(it) }
            if (changed.size < 2) return
            val groups = changed.groupBy { previous.getValue(checkNotNull(it.nativeOwner)) }
            for (members in groups.values) cluster(members)
        }

        private fun cluster(sources: List<PacketSource>) {
            if (sources.size < 2) return
            for (neighbours in sources.chunked(GROUP)) {
                val latest = mutableMapOf<Key, Batch>()
                val owners = mutableSetOf<String>()
                for (source in neighbours) for (draw in source.world.packets) {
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

    fun expand(groups: Map<String, Set<String>>, changed: List<NativePacketSource>, all: List<NativePacketSource>): List<NativePacketSource> {
        if (groups.isEmpty() || changed.none { it.owner in groups }) return changed
        val required = changed.flatMapTo(mutableSetOf()) { groups[it.owner] ?: setOf(it.owner) }
        return all.filter { it.owner in required }.also { check(it.size == required.size) }
    }
}
