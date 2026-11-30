package com.blockcolc.preview.world

import com.blockcolc.presentation.BuildingMemoryFact
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.world.WorldInterfaceObject
import com.blockcolc.world.WorldInterfaceRole

/** Exhibits are the buildings from this workspace, in saved order within each completion group. */
internal class WorldBuildingGallery(private val state:WorkspaceUiState,selectedId:String?){
    private val english=state.preferences.language=="en"
    private fun tr(zh:String,en:String)=if(english)en else zh
    private fun complete(building:BuildingMemoryFact)=building.status=="monument"||building.progress>=10000
    val buildings=state.workspace?.memories?.buildings.orEmpty()
        .filter{it.progress>0||complete(it)}.sortedBy{if(complete(it))0 else 1}
    private val index=buildings.indexOfFirst{it.id==selectedId}.coerceAtLeast(0)
    val current=buildings.getOrNull(index)
    fun adjacent(offset:Int)=buildings.getOrNull(index+offset)
    fun objects(details: Boolean = false): List<WorldInterfaceObject> = buildList {
        val building=current
        if(building==null){
            add(WorldInterfaceObject("gallery/subject", WorldInterfaceRole.DISPLAY, tr("建筑", "Buildings"),
                tr("还没有已施工的建筑", "Your first building will appear here"), action = "gallery/exit"))
        }else{
            val name=building.cycleNumber?.let{if(english)"${building.title} · No. $it"else"${building.title} · 第 ${it} 座"}?:building.title
            val status=if(complete(building))tr("已落成","Completed") else tr("已施工 ${building.progress/100}%","${building.progress/100}% built")
            val minutes=building.durationMs/60_000L
            val finished=state.workspace?.memories?.archives?.find{it.id==building.id}?.completedAt?.take(10)
            val recorded=listOfNotNull(tr("${building.completed} 轮","${building.completed} rounds"),finished?:building.lastFocusDate).joinToString(" · ")
            add(WorldInterfaceObject("gallery/subject", WorldInterfaceRole.DISPLAY, name,
                if (details) "$minutes min · $recorded" else status, action = "gallery/details"))
            if(buildings.size>1){
                add(WorldInterfaceObject("gallery/track", WorldInterfaceRole.ENTRY, "${index+1} / ${buildings.size}", action="gallery/track"))
            }
        }
    }
}
