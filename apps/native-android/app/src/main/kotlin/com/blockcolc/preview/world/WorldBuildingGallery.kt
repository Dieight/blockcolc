package com.blockcolc.preview.world

import com.blockcolc.presentation.BuildingMemoryFact
import com.blockcolc.presentation.StatisticsRange
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.world.WorldInterfaceObject
import com.blockcolc.world.WorldInterfaceRole

internal fun WorldWorkspaceDraft.statisticsRange(s: WorkspaceUiState): StatisticsRange? {
    val workspace = s.workspace ?: return null
    val end = endDay ?: workspace.today
    return workspace.range(startDay ?: end, end)
}

/** Keep the source dates separate from the museum-wide tour, including on return. */
internal class WorldBuildingGallery(
    private val state: WorkspaceUiState,
    selectedId: String?,
    private val period: StatisticsRange? = null,
    private val includeFoundations: Boolean = false
) {
    private val english=state.preferences.language=="en"
    private fun tr(zh:String,en:String)=if(english)en else zh
    private fun complete(building:BuildingMemoryFact)=building.status=="monument"||building.progress>=10000
    private val contributions = period?.targets.orEmpty()
        .filter { !it.unknown && it.buildingId != null && it.durationMs > 0 }
        .groupBy { it.buildingId!! }.mapValues { (_, entries) -> entries.sumOf { it.durationMs } }
    // Stable within completion groups. Dates never fall back to all-time records.
    val buildings = state.workspace?.memories?.buildings.orEmpty()
        .filter { (includeFoundations || it.progress > 0 || complete(it)) && (period == null || !it.isDisplayCredit && it.id in contributions) }
        .sortedBy { if (complete(it)) 0 else 1 }
    private val index=buildings.indexOfFirst{it.id==selectedId}.coerceAtLeast(0)
    val current=buildings.getOrNull(index)
    fun adjacent(offset:Int)=buildings.getOrNull(index+offset)

    private fun durationLabel(ms: Long): String {
        val m = (ms + 30_000) / 60_000
        return when {
            ms <= 0 -> "0 min"
            m == 0L -> "<1 min"
            m < 60 -> "$m min"
            m % 60 == 0L -> "${m/60} h"
            else -> "${m/60} h ${m%60} min"
        }
    }
    fun objects(details: Boolean = false): List<WorldInterfaceObject> = buildList {
        val building=current
        if(building==null){
            add(WorldInterfaceObject("gallery/subject", WorldInterfaceRole.DISPLAY, tr("建筑", "Buildings"),
                if (period == null) tr("还没有已施工的建筑", "Your first building will appear here")
                else tr("这段时间没有对应的建筑", "No buildings for these dates"), action = "gallery/exit"))
        }else{
            val name=building.cycleNumber?.let{if(english)"${building.title} · No. $it"else"${building.title} · 第 ${it} 座"}?:building.title
            val status=if(complete(building))tr("已落成","Completed") else tr("已施工 ${building.progress/100}%","${building.progress/100}% built")
            val activeCycle = state.workspace?.projects?.firstOrNull { it.id == building.id && it.habitCycle != null }
            // The original project memory intentionally totals all cycles. In a
            // building tour its current house must not inherit archived hours.
            val ownDays = if (activeCycle != null) state.workspace?.days.orEmpty().mapNotNull { day ->
                val ms = day.targets.filter { !it.unknown && it.buildingId == building.id }.sumOf { it.durationMs }
                if (ms > 0L) day.date to ms else null
            } else emptyList()
            val duration = if (activeCycle == null) building.durationMs else ownDays.sumOf { it.second }
            val total = durationLabel(duration)
            val rounds = activeCycle?.habitApplied ?: building.completed
            val finished = state.workspace?.memories?.archives?.find { it.id == building.id }?.completedAt?.take(10)
            val lastDate = if (activeCycle == null) finished ?: building.lastFocusDate else ownDays.maxOfOrNull { it.first }
            val recorded=listOfNotNull(tr("$rounds 轮","$rounds rounds"),lastDate).joinToString(" · ")
            val selected = contributions[building.id]?.let { duration ->
                val amount = durationLabel(duration)
                val dates = checkNotNull(period)
                val label = if (dates.start == dates.end) dates.start
                    else "${dates.start.takeLast(5)} → ${dates.end.takeLast(5)}"
                "$label · $amount"
            }
            val value = if (details && building.isDisplayCredit)
                tr("外部专注 · 无日期记录", "External focus · no dated history")
                else if (details) tr("累计 $total · $recorded", "Total $total · $recorded")
                else selected ?: status
            add(WorldInterfaceObject("gallery/subject", WorldInterfaceRole.DISPLAY, name, value, action = "gallery/details"))
            if(buildings.size>1){
                add(WorldInterfaceObject("gallery/track", WorldInterfaceRole.ENTRY, "${index+1} / ${buildings.size}",
                    action="gallery/track", rangeStart=index==0, rangeEnd=index==buildings.lastIndex,
                    position=index, count=buildings.size))
            }
        }
        add(WorldInterfaceObject("gallery/exit", WorldInterfaceRole.ACTION,
            tr("返回", "Back"), action = "gallery/exit"))
    }
}
