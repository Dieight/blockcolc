package com.blockcolc.preview.world

import com.blockcolc.world.NativeConstructionArrival
import com.blockcolc.world.NativePacketBuilder
import com.blockcolc.world.NativeStructurePlacement
import com.blockcolc.world.PacketOwners
import com.blockcolc.world.generation.RenderVoxel
import java.util.concurrent.CancellationException

/** Sample the new work in bounded waves, using the same geometry and materials
 * as the solid building that takes over when the final wave touches down. */
internal class NativeConstructionFeedback {
    private data class Building(val sourceId: String, val completion: Int, val geometry: String, val placement: NativeStructurePlacement)
    private data class Frame(val request: WorldRequestIdentity, val view: String, val buildings: Map<Long, Building>)
    private data class WavePart(val building: PreparedBuilding, val pose: NativeStructurePlacement, val voxels: List<RenderVoxel>)
    private var previous: Frame? = null

    fun earlierSingleProject(request: WorldRequestIdentity, view: String): String? =
        compatibleFrame(request, view)?.buildings?.values?.singleOrNull()?.sourceId

    private fun compatibleFrame(request: WorldRequestIdentity, view: String): Frame? = previous?.takeIf {
        it.view == view && it.request.database == request.database &&
            it.request.replacementGeneration == request.replacementGeneration && it.request.revision < request.revision
    }

    fun prepare(
        request: WorldRequestIdentity,
        view: String,
        buildings: List<Pair<PreparedBuilding, NativeStructurePlacement>>,
        retiredPlot: Long? = null,
        cancelled: () -> Boolean,
        append: (NativePacketBuilder, PreparedBuilding, NativeStructurePlacement, List<RenderVoxel>, String) -> Unit,
    ): NativeConstructionArrival? {
        val result = compatibleFrame(request, view)?.let { arrival(it, buildings, cancelled, append) }
        val present = buildings.filterNot { (building, _) -> building.fact.settlementIndex == retiredPlot }
        previous = Frame(request, view, present.associate { (building, pose) ->
            building.fact.settlementIndex to Building(building.fact.id, building.fact.completion, building.blueprint.geometrySha, pose)
        })
        return result
    }

    private fun arrival(
        before: Frame,
        buildings: List<Pair<PreparedBuilding, NativeStructurePlacement>>,
        cancelled: () -> Boolean,
        append: (NativePacketBuilder, PreparedBuilding, NativeStructurePlacement, List<RenderVoxel>, String) -> Unit,
    ): NativeConstructionArrival? {
        val changes = buildings.mapNotNull { (building, pose) ->
            val old = before.buildings[building.fact.settlementIndex] ?: return@mapNotNull null
            val id = building.fact.id
            val sameOwner = old.sourceId == id || building.fact.cycleNumber?.let { id == "habit-building:${old.sourceId}:$it" } == true
            if (!sameOwner || old.placement != pose || old.geometry != building.blueprint.geometrySha ||
                building.fact.completion <= old.completion) null else Triple(building, pose, old.completion)
        }.take(NativeConstructionArrival.MAX_WAVES)
        if (changes.isEmpty()) return null

        val waves = List(NativeConstructionArrival.MAX_WAVES) { ArrayList<WavePart>() }
        val perBuilding = NativeConstructionArrival.MAX_BLOCKS / changes.size
        for ((building, pose, progress) in changes) {
            val voxels = building.recipe.intact
            val count = voxels.count { it.buildOrder > progress }
            if (count == 0) continue
            val stride = (count + perBuilding - 1) / perBuilding
            val selected = ArrayList<RenderVoxel>(perBuilding)
            var eligible = 0
            for ((position, voxel) in voxels.withIndex()) {
                if (position % 256 == 0 && cancelled()) throw CancellationException("Construction effect superseded")
                if (voxel.buildOrder > progress && eligible++ % stride == 0) selected += voxel
            }
            // Start near ground level and let the upper work land later.
            val ordered = selected.sortedWith(compareBy(RenderVoxel::y, RenderVoxel::buildOrder))
            val waveSize = (ordered.size + waves.lastIndex) / waves.size
            for ((index, group) in ordered.chunked(waveSize).withIndex()) waves[index] += WavePart(building, pose, group)
        }

        val packets = waves.mapIndexedNotNull { wave, parts ->
            if (parts.isEmpty()) return@mapIndexedNotNull null
            NativePacketBuilder(PacketOwners.CONSTRUCTION_WAVE).apply {
                for ((building, pose, voxels) in parts) {
                    append(this, building, pose, voxels, "${building.recipe.key}:arrival:$wave:${before.request.revision}")
                }
            }.build(cancelled).takeIf { it.world != null }
        }
        return if (packets.isEmpty()) null else NativeConstructionArrival(before.request.revision, packets)
    }
}
