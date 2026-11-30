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
    fun objects():List<WorldInterfaceObject> = buildList{
        fun text(id:String,title:String,value:String)=WorldInterfaceObject(id,WorldInterfaceRole.DISPLAY,title,value)
        fun action(id:String,title:String,value:String="")=WorldInterfaceObject(id,WorldInterfaceRole.ACTION,title,value,action=id)
        val building=current
        if(building==null){
            add(text("gallery/subject",tr("建筑巡览","Architectural walk"),tr("还没有已施工的建筑","Your first building will appear here")))
        }else{
            val name=building.cycleNumber?.let{if(english)"${building.title} · No. $it"else"${building.title} · 第 ${it} 座"}?:building.title
            val status=if(complete(building))tr("已落成","Completed") else tr("已施工 ${building.progress/100}%","${building.progress/100}% built")
            add(text("gallery/subject",name,status))
            val minutes=building.durationMs/60_000L
            add(text("gallery/contribution",tr("专注投入","Focus time"),tr("${minutes} 分钟","${minutes} min")))
            val finished=state.workspace?.memories?.archives?.find{it.id==building.id}?.completedAt?.take(10)
            val recorded=listOfNotNull(tr("${building.completed} 轮","${building.completed} rounds"),finished?:building.lastFocusDate).joinToString(" · ")
            add(text("gallery/record",tr("施工记录","Construction history"),recorded))
            if(buildings.size>1){
                add(action("gallery/track",tr("滑动看建筑","Slide to explore"),"${index+1} / ${buildings.size}"))
                if(index>0)add(action("gallery/previous",tr("上一座","Previous")))
                if(index<buildings.lastIndex)add(action("gallery/next",tr("下一座","Next")))
            }
        }
        add(action("gallery/exit",tr("回到统计","Back to statistics")))
    }
}
