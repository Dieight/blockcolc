package com.blockcolc.preview.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.HabitAllocation
import com.blockcolc.presentation.ReportDraft
import com.blockcolc.presentation.ReportPool
import com.blockcolc.presentation.ReportTarget
import com.blockcolc.presentation.TaskAllocation
import com.blockcolc.preview.BuildConfig
import com.blockcolc.preview.NativeStartupTrace
import com.blockcolc.storage.PlanMode

@OptIn(ExperimentalLayoutApi::class)
@Composable fun NativeReportPanel(
    pool:ReportPool,
    pending:Boolean,
    delivered:Boolean,
    onSubmit:(ReportDraft)->Unit,
    onPartialHabit:(String,Int,String)->Unit={_,_,_->},
    onNextBlueprint:(String)->Unit={},
    partialPending:Boolean=false,
    reportNoteEnabled:Boolean=true,
){
    val ui=LocalNativeUi.current
    val reportColors=MaterialTheme.colorScheme.readingSurface(LocalNativeGlassLightInk.current)
    val busy=pending||partialPending
    val feedbackDraw = if (BuildConfig.BUILD_TYPE == "benchmark" && (pending || delivered)) {
        remember(pool.planId, pending, delivered) {
            var recorded = false
            Modifier.drawWithContent {
                drawContent()
                if (!recorded) {
                    recorded = true
                    NativeStartupTrace.point(if (delivered) "report-delivered-drawn" else "report-busy-drawn")
                }
            }
        }
    } else Modifier
    var draft by rememberNativePageState("report/active/draft",stateSaver=reportDraftSaver()){ReportDraft(pool.planId)}
    val poolSignature=remember(pool.planId,pool.sessions,pool.targets){
        val sessionsKey=pool.sessions.joinToString(","){it.id}
        val targetsKey=pool.targets.joinToString("|"){"${it.projectId}:${it.taskId.orEmpty()}:${it.progress}:${it.maxRounds}:${it.awaitingBuilding}"}
        "${pool.planId}#$sessionsKey#$targetsKey"
    }
    LaunchedEffect(poolSignature){
        if(draft.planId!=pool.planId){
            draft=ReportDraft(pool.planId)
            return@LaunchedEffect
        }
        val needsPrune=draft.allocated>pool.totalRounds||
            draft.habits.any{h->
                val t=pool.targets.find{it.projectId==h.projectId&&it.taskId==null}
                t==null||h.rounds<=0||h.rounds>t.maxRounds
            }||
            draft.tasks.any{taskAlloc->
                val t=pool.targets.find{it.projectId==taskAlloc.projectId&&it.taskId==taskAlloc.taskId}
                t==null||taskAlloc.rounds<0||taskAlloc.rounds>t.maxRounds||taskAlloc.progress<t.progress
            }
        if(needsPrune){
            val maxTotal=pool.totalRounds
            var used=0
            val keptHabits=draft.habits.mapNotNull{h->
                val target=pool.targets.find{it.projectId==h.projectId&&it.taskId==null}?:return@mapNotNull null
                val r=minOf(h.rounds,target.maxRounds,(maxTotal-used).coerceAtLeast(0))
                if(r>0){used+=r;h.copy(rounds=r)}else null
            }
            val keptTasks=draft.tasks.mapNotNull{t->
                val target=pool.targets.find{it.projectId==t.projectId&&it.taskId==t.taskId}?:return@mapNotNull null
                val r=minOf(t.rounds,target.maxRounds,(maxTotal-used).coerceAtLeast(0))
                used+=r
                val prog=t.progress.coerceIn(target.progress,10000)
                t.copy(rounds=r,progress=prog)
            }
            val cleaned=ReportDraft(pool.planId,keptTasks,keptHabits,draft.allocationOrder,
                draft.nextSteps.filterKeys { step ->
                    pool.targets.any { t -> t.noteKey() == step }
                })
            draft=cleaned.copy(allocationOrder=cleaned.resolvedOrder())
        }
    }
    val ordinary=pool.mode==PlanMode.ROUNDS
    val valid=runCatching{draft.validate(pool)}.isSuccess
    val assigned=remember(draft,pool){
        val roundBearing=draft.copy(tasks=draft.tasks.filter{it.rounds>0})
        val normalized=roundBearing.copy(allocationOrder=roundBearing.resolvedOrder())
        runCatching{normalized.assignedDurations(pool)}.getOrDefault(emptyMap())
    }
    @Composable fun assignedTime(key:String):String{
        val ms=assigned[key]?:0L
        return if(ms%60_000L==0L)formatDuration(ms)else formalClock(ms,countUp=true)
    }
    @Composable fun stepEditor(target: ReportTarget) {
        if (!reportNoteEnabled) return
        val id = target.noteKey()
        key(pool.planId, id) {
            ReportStepEditor(draft.nextSteps[id].orEmpty(), !busy && !delivered) { next ->
                draft = draft.copy(nextSteps = if (next.isBlank()) draft.nextSteps - id else draft.nextSteps + (id to next))
            }
        }
    }
    if(ordinary){
        val target=pool.targets.singleOrNull()?:return
        var selectedPlan by rememberNativePageState<String?>("report/active/selectedPlan"){null}
        var selected by rememberNativePageState<Int?>("report/active/selected"){null}
        if(selectedPlan!=pool.planId){selectedPlan=pool.planId;selected=null}
        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)){
            PixelGlyph("check",Modifier.size(32.dp),reportColors.primary)
            val rounds=if(pool.totalRounds==1)ui.text("本轮已记录")else "${pool.totalRounds} ${ui.text("轮专注已结束")}"
            val summary=if(pool.partialExtensionMs>0)"$rounds · ${formalClock(pool.totalDurationMs,countUp=true)}"else rounds
            NativeText(summary,NativeTextRole.CAPTION,color=reportColors.primary)
            Text(ui.text("这次工作推进到哪里？"),style=MaterialTheme.typography.titleLarge,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            Column(Modifier.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally){NativeText(target.title,NativeTextRole.BODY);NativeText(ui.text("当前")+" ${target.progress/100}%",NativeTextRole.CAPTION)}
            stepEditor(target)
            for(value in listOf(target.progress,2500,5000,7500,10000).distinct().filter{it>=target.progress}){
                val rowSelected=selected==value
                val rowDelivered=rowSelected&&delivered
                val rowPending=rowSelected&&pending
                val label=if(rowDelivered)ui.text("材料已送达！")else if(rowPending)ui.text("正在保存…")else if(value==target.progress)ui.text("保持 {0}%",value/100)else if(value==10000)ui.text("完成小任务")else ui.text("推进至 {0}%",value/100)
                val enabled=!busy&&!delivered
                val dimmed=(pending||delivered)&&selected!=null&&!rowSelected
                FormalReportSubmitButton(
                    label=label,
                    onClick={
                        selected=value
                        onSubmit(ReportDraft(pool.planId,listOf(TaskAllocation(target.projectId,target.taskId!!,value,pool.totalRounds)),nextSteps=if(reportNoteEnabled)draft.nextSteps else emptyMap()))
                    },
                    modifier=(if(rowSelected)feedbackDraw else Modifier).semantics{
                        if(rowPending||rowDelivered)liveRegion=LiveRegionMode.Polite
                    },
                    pending=rowPending,
                    delivered=rowDelivered,
                    enabled=enabled,
                    emphasized=value==10000,
                    dimmed=dimmed,
                )
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
        val rounds=if(pool.totalRounds==1)ui.text("本轮已记录")else "${pool.totalRounds} ${ui.text("轮专注已结束")}"
        NativeText(rounds,NativeTextRole.CAPTION,color=reportColors.primary)
        val duration=if(pool.partialExtensionMs>0)formalClock(pool.totalDurationMs,countUp=true)else formatDuration(pool.totalDurationMs)
        NativeText(duration,NativeTextRole.NUMBER,accent=true)
    }
    Row(Modifier.fillMaxWidth().heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically){
        NativeText(ui.text("轮次如何记录"),NativeTextRole.CAPTION,Modifier.weight(1f))
        NativeInfoAction(ui.text("轮次如何记录"),ui.text("每轮只计入一个目标。前面轮次按整轮计时，不足一轮的剩余时长仅在最后一轮分配；保持进度也可计入轮次。"))
    }
    fun progress(target:ReportTarget,value:Int){
        val existing=draft.tasks.find{it.taskId==target.taskId}
        val remaining=draft.tasks.filterNot{it.taskId==target.taskId}
        val togglingOff=existing?.progress==value
        val nextTasks=if(togglingOff)remaining else remaining+TaskAllocation(target.projectId,target.taskId!!,value,existing?.rounds?:0)
        val nextOrder=if(togglingOff)draft.withOrderAdjusted("task:${target.taskId}",0)else draft.allocationOrder
        draft=draft.copy(tasks=nextTasks,allocationOrder=nextOrder)
    }
    for((project,targets) in pool.targets.groupBy{it.projectId}.entries.sortedBy{if(it.value.first().taskId==null)0 else 1}){
        key(project){
            var expandedPlan by rememberNativePageState<String?>("report/active/project/$project/plan"){null}
            var expanded by rememberNativePageState("report/active/project/$project"){false}
            if(expandedPlan!=pool.planId){expandedPlan=pool.planId;expanded=false}
            val head=targets.first();val habit=head.taskId==null
            val description=when{
                habit&&head.awaitingBuilding&&(head.habitCompleted?:0)>0->ui.text("习惯 · 第")+" ${head.habitCycle?:1} "+ui.text("座建筑 ·")+" "+ui.text("已暂存 {0} 轮",head.habitCompleted?:0)
                habit&&head.awaitingBuilding->ui.text("习惯 · 第")+" ${head.habitCycle?:1} "+ui.text("座建筑 ·")+" "+ui.text("等待下一座建筑")
                habit->ui.text("习惯 · 第")+" ${head.habitCycle?:1} "+ui.text("座建筑 ·")+" ${head.habitCompleted?:0} / ${head.habitTarget?:head.maxRounds} "+ui.text("轮")
                else->"${(head.projectProgress+50)/100}"+ui.text("% 总进度")
            }
            NativeSeparator()
            NativeDisclosure(head.projectTitle,description,expanded,{expanded=it},titleStyle=MaterialTheme.typography.bodyLarge,indicator={NativeText(ui.text(if(expanded)"收起"else if(habit)"计入轮数"else"展开"),NativeTextRole.CAPTION,Modifier.padding(start=8.dp))}){
                for(target in targets){key(target.taskId?:target.projectId){
                    if(target.taskId==null){
                        val current=draft.habits.find{it.projectId==project}?.rounds?:0
                        val maximum=minOf(target.maxRounds,pool.totalRounds-(draft.allocated-current).toInt()).coerceAtLeast(0)
                        val bankedBefore=if(target.awaitingBuilding)target.habitCompleted?:0 else 0
                        val buildingRemaining=if(target.awaitingBuilding)0 else ((target.habitTarget?:0)-(target.habitCompleted?:0)).coerceAtLeast(0)
                        val overflowRounds=if(target.awaitingBuilding)current else (current-buildingRemaining).coerceAtLeast(0)
                        FormalRoundStepper(ui.text("计入轮数"),current,0,maximum,!busy&&!delivered){next->
                            draft=draft.copy(
                                habits=draft.habits.filterNot{it.projectId==project}+if(next==0)emptyList()else listOf(HabitAllocation(project,next)),
                                allocationOrder=draft.withOrderAdjusted("habit:$project",next),
                            )
                        }
                        NativeText((if(current>0)ui.text("预计实际投入 {0}",assignedTime("habit:$project"))else ui.text("默认 0 轮；展开不会自动分配"))+" · "+if(draft.allocated>=pool.totalRounds)ui.text("全部轮次已分配")else ui.text("还剩 {0} 轮",pool.totalRounds-draft.allocated),NativeTextRole.CAPTION)
                        when{
                            target.awaitingBuilding&&current>0->NativeText(
                                if(bankedBefore>0)ui.text("将暂存 {0} 轮（累计 {1} 轮），选定下一栋建筑后自动计入",current,bankedBefore+current)
                                else ui.text("将暂存 {0} 轮，选定下一栋建筑后自动计入",current),
                                NativeTextRole.CAPTION,color=reportColors.primary,
                            )
                            target.awaitingBuilding&&bankedBefore>0->NativeText(
                                ui.text("已暂存 {0} 轮，提交后可在外选择下一栋建筑并自动计入",bankedBefore),
                                NativeTextRole.CAPTION,color=reportColors.primary,
                            )
                            target.awaitingBuilding->NativeText(
                                ui.text("当前等待下一栋建筑；计入的轮次会先暂存，选定蓝图后自动计入"),
                                NativeTextRole.CAPTION,
                            )
                            overflowRounds>0->NativeText(
                                ui.text("将落成当前建筑，并暂存超出 {0} 轮（选定下一栋后自动计入）",overflowRounds),
                                NativeTextRole.CAPTION,color=reportColors.primary,
                            )
                            current>0&&buildingRemaining>0&&current==buildingRemaining->NativeText(
                                ui.text("将落成当前建筑，提交后可在外选择下一栋建筑"),
                                NativeTextRole.CAPTION,color=reportColors.primary,
                            )
                        }
                        if(current>0) stepEditor(target)
                    }else{
                        NativeSeparator();NativeText(target.title,NativeTextRole.BODY);NativeText(ui.text("当前")+" ${target.progress/100}%（"+ui.text(if(target.progress==0)"尚未推进"else"已有建筑进度")+"）",NativeTextRole.CAPTION)
                        val allocation=draft.tasks.find{it.taskId==target.taskId}
                        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp),maxItemsInEachRow=3){
                            for(value in listOf(target.progress,2500,5000,7500,10000).distinct().filter{it>=target.progress}){
                                val label=if(value==target.progress)ui.text("保持 {0}%",value/100)else if(value==10000)ui.text("完成小任务")else ui.text("推进至 {0}%",value/100)
                                val interaction=remember{MutableInteractionSource()}
                                val chosen=allocation?.progress==value
                                Row(Modifier.heightIn(min=44.dp).clickable(enabled=!busy&&!delivered,role=Role.Button,interactionSource=interaction,indication=null){progress(target,value)}
                                    .nativePressMotion(interaction,!busy&&!delivered).semantics{selected=chosen}
                                    .border(1.dp,if(chosen)reportColors.primary else reportColors.outlineVariant)
                                    .background(if(chosen)reportColors.surfaceVariant else reportColors.surface)
                                    .padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    if(chosen)PixelGlyph("check",Modifier.size(16.dp),reportColors.primary)
                                    Text(label,style=MaterialTheme.typography.bodyLarge,color=if(chosen)reportColors.primary else reportColors.onSurface)
                                }
                            }
                        }
                        if(allocation!=null){
                            FormalRoundStepper(ui.text("计入轮数"),allocation.rounds,0,(pool.totalRounds-draft.allocated+allocation.rounds).toInt().coerceAtLeast(0),!busy&&!delivered){next->
                                val dropAdvancingZero=next==0&&allocation.progress>target.progress
                                draft=draft.copy(
                                    tasks=if(dropAdvancingZero)draft.tasks.filterNot{it.taskId==target.taskId}
                                        else draft.tasks.map{if(it.taskId==target.taskId)it.copy(rounds=next)else it},
                                    allocationOrder=draft.withOrderAdjusted("task:${target.taskId}",next),
                                )
                            }
                            if(allocation.rounds>0) stepEditor(target)
                            if(allocation.rounds>0)NativeText(ui.text("预计实际投入 {0}",assignedTime("task:${target.taskId}")),NativeTextRole.CAPTION)
                        }
                    }
                }}
            }
        }
    }
    NativeSeparator()
    val allAssigned=valid&&draft.allocated==pool.totalRounds.toLong()
    val pipInk by animateColorAsState(
        targetValue=if(allAssigned||delivered)reportColors.primary else LocalContentColor.current,
        animationSpec=tween(if(ui.reduceMotion)0 else 200),
        label="report-pip-ink",
    )
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FormalRoundPips(pool.totalRounds,draft.allocated.toInt(),cell=10.dp)
        Text(ui.text("已分配 {0} / {1} 轮",draft.allocated,pool.totalRounds),style=MaterialTheme.typography.bodySmall,color=pipInk)
    }
    FormalReportSubmitButton(
        label=ui.text(if(delivered)"材料已送达！" else if(pending)"正在保存…" else "一次提交本次推进"),
        onClick={onSubmit(if(reportNoteEnabled)draft else draft.copy(nextSteps=emptyMap()))},
        modifier=feedbackDraw.semantics{liveRegion=LiveRegionMode.Polite},
        pending=pending,
        delivered=delivered,
        enabled=valid&&!busy&&!delivered,
        emphasized=valid,
        primaryReady=true,
    )
}

@Composable private fun FormalRoundStepper(label:String,value:Int,min:Int,max:Int,enabled:Boolean,onChange:(Int)->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        NativeText(label,NativeTextRole.CAPTION,Modifier.weight(1f))
        NativeIconAction(LocalNativeUi.current.text("减少轮数"),"minus",{onChange((value-1).coerceAtLeast(min))},enabled=enabled&&value>min)
        NativeText(value.toString(),NativeTextRole.BODY)
        NativeIconAction(LocalNativeUi.current.text("增加轮数"),"plus",{onChange((value+1).coerceAtMost(max))},enabled=enabled&&value<max)
    }
}

private fun reportDraftSaver()=androidx.compose.runtime.saveable.mapSaver(
    save={d:ReportDraft->mapOf("plan" to d.planId,
        "tasks" to ArrayList(d.tasks.flatMap{listOf<Any>(it.projectId,it.taskId,it.progress,it.rounds)}),
        "habits" to ArrayList(d.habits.flatMap{listOf<Any>(it.projectId,it.rounds)}),
        "order" to ArrayList(d.allocationOrder), "steps" to ArrayList(d.nextSteps.flatMap{listOf(it.key,it.value)}))},
    restore={raw->runCatching{ReportDraft(raw.getValue("plan") as String,
        (raw.getValue("tasks") as List<*>).chunked(4).map{TaskAllocation(it[0] as String,it[1] as String,it[2] as Int,it[3] as Int)},
        (raw.getValue("habits") as List<*>).chunked(2).map{HabitAllocation(it[0] as String,it[1] as Int)},
        (raw["order"] as? List<*>)?.filterIsInstance<String>().orEmpty(),
        (raw["steps"] as? List<*>)?.chunked(2)?.associate { (k,v) -> (k as String) to (v as String) }.orEmpty())}.getOrNull()})

private fun ReportTarget.noteKey() = if (taskId == null) "habit:$projectId" else "task:$taskId"

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable private fun ReportStepEditor(initial: String, enabled: Boolean, onChange: (String) -> Unit) {
    val ui = LocalNativeUi.current
    var open by remember { mutableStateOf(initial.isNotEmpty()) }
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initial)) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    if (open) {
        // BasicTextField reveals the caret, excluding the frame and its padding.
        val frame = remember { BringIntoViewRequester() }
        var focused by remember { mutableStateOf(false) }
        if (focused) {
            val imeHeight = WindowInsets.ime.getBottom(LocalDensity.current)
            LaunchedEffect(imeHeight) {
                if (imeHeight > 0) {
                    withFrameNanos {}
                    frame.bringIntoView()
                }
            }
        }
        Box(Modifier.testTag("report-note-frame").bringIntoViewRequester(frame).onFocusChanged { focused = it.hasFocus }) {
            NativeTextEntry(ui.text("下次从哪里继续？"), field, {
                if (it.text.length <= 160) {
                    field = it
                    onChange(it.text)
                }
            }, enabled = enabled, onDone = { focus.clearFocus() })
        }
    } else {
        FormalTextAction(ui.text("给下次留一句话"), "edit", { open = true },
            Modifier.testTag("report-leave-note"), enabled = enabled)
    }
}
