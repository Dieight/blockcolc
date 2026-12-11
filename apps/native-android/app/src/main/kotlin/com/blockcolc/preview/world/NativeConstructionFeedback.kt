package com.blockcolc.preview.world

import com.blockcolc.world.NativeConstructionArrival
import com.blockcolc.world.NativePacketSource
import com.blockcolc.world.NativeStructurePlacement
import java.util.concurrent.CancellationException

/** Selects newly built members, not a sample of replacement voxels. Wave tags
 * accompany the final owner while it is compiled with all its neighbours,
 * materials and entity admission rules intact. */
internal class NativeConstructionFeedback {
    private data class Building(val sourceId: String, val completion: Int, val geometry: String, val placement: NativeStructurePlacement)
    private data class Frame(val request: WorldRequestIdentity, val view: String, val buildings: Map<Long, Building>)
    private var previous: Frame? = null
    private var staged: Frame? = null

    class Selection(private val revision: Long, private val groups: Map<Long, (Int) -> Int>) {
        fun forBuilding(building: PreparedBuilding?) = building?.let { groups[it.fact.settlementIndex] }
        fun arrival(sources: List<NativePacketSource>) = NativeConstructionArrival.forSources(revision, sources)
    }

    fun earlierSingleProject(request: WorldRequestIdentity, view: String): String? =
        compatibleFrame(request, view)?.buildings?.values?.singleOrNull()?.sourceId

    private fun compatibleFrame(request: WorldRequestIdentity, view: String): Frame? = previous?.takeIf {
        it.view == view && it.request.database == request.database &&
            it.request.replacementGeneration == request.replacementGeneration && it.request.revision < request.revision
    }

    fun finish() { staged?.let { previous = it }; staged = null }
    fun discard() { staged = null }
    fun reset() { previous = null; staged = null }

    fun prepare(request: WorldRequestIdentity, view: String,
        buildings: List<Pair<PreparedBuilding, NativeStructurePlacement>>,
        retiredPlot: Long? = null, cancelled: () -> Boolean): Selection? {
        val before = compatibleFrame(request, view)
        val groups = LinkedHashMap<Long, (Int) -> Int>()
        val next = LinkedHashMap<Long, Building>()
        for ((building, pose) in buildings) {
            val fact = building.fact
            val plot = fact.settlementIndex
            val geometry = building.blueprint.geometrySha
            if (plot != retiredPlot) next[plot] = Building(fact.id, fact.completion, geometry, pose)
            val old = before?.buildings?.get(plot) ?: continue
            val sameOwner = old.sourceId == fact.id || fact.cycleNumber?.let { fact.id == "habit-building:${old.sourceId}:$it" } == true
            if (!sameOwner || old.placement != pose || old.geometry != geometry || fact.completion <= old.completion) continue
            val voxels = building.recipe.intact
            var first = Int.MAX_VALUE
            var last = Int.MIN_VALUE
            for ((i, voxel) in voxels.withIndex()) {
                if (i % 256 == 0 && cancelled()) throw CancellationException("Construction superseded")
                if (voxel.buildOrder > old.completion) {
                    first = minOf(first, voxel.buildOrder)
                    last = maxOf(last, voxel.buildOrder)
                }
            }
            if (first > last) continue
            val low = first
            val count = last - first + 1
            groups[plot] = { index ->
                val order = voxels[index].buildOrder
                if (order < low) 0 else 1 + (order - low) * NativeConstructionArrival.MAX_WAVES / count
            }
        }
        staged = Frame(request, view, next)
        return if (groups.isEmpty()) null else Selection(checkNotNull(before).request.revision, groups)
    }
}
