package com.blockcolc.preview.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import com.blockcolc.storage.PlanMode
import kotlinx.coroutines.delay
import java.util.UUID

data class PlanEditorModel(val token:String=UUID.randomUUID().toString(),val projectId:String?,val taskId:String?,val mode:PlanMode=PlanMode.ROUNDS,
    val rounds:Int=1,val endAt:Long?=null,val replacingPlanId:String?=null)

internal enum class FocusExitVisibility { HIDDEN, HINT, ACTION }

@Stable internal class FocusExitControls {
    var visibility by mutableStateOf(FocusExitVisibility.HINT)
        private set
    var hintRequests by mutableIntStateOf(0)
        private set

    fun showHint() {
        if (visibility != FocusExitVisibility.ACTION) {
            hintRequests++
            visibility = FocusExitVisibility.HINT
        }
    }

    fun toggleAction() {
        visibility = if (visibility == FocusExitVisibility.ACTION) FocusExitVisibility.HIDDEN else FocusExitVisibility.ACTION
    }

    fun hide() { visibility = FocusExitVisibility.HIDDEN }
}

@Composable internal fun rememberFocusExitControls(): FocusExitControls {
    val controls = remember { FocusExitControls() }
    LaunchedEffect(controls.visibility, controls.hintRequests) {
        val timeout = when (controls.visibility) {
            FocusExitVisibility.HIDDEN -> return@LaunchedEffect
            FocusExitVisibility.HINT -> if (controls.hintRequests == 0) 3800L else 3000L
            FocusExitVisibility.ACTION -> 5000L
        }
        delay(timeout)
        controls.hide()
    }
    return controls
}

internal fun Modifier.focusExitGestures(controls: FocusExitControls, enabled: Boolean): Modifier =
    pointerInput(controls, enabled) {
        if (enabled) detectTapGestures(onDoubleTap = { controls.toggleAction() }, onTap = { controls.showHint() })
    }

@Composable fun NativeFocusExitControl(enabled: Boolean, onEnd: () -> Unit) {
    val controls = rememberFocusExitControls()
    NativeFocusExitControl(controls, enabled, onEnd, Modifier.focusExitGestures(controls, enabled))
}

/** The panel owns the blank-area gestures. The button consumes its own
 * taps and uses the same visibility state for its double-tap action. */
@Composable internal fun NativeFocusExitControl(controls:FocusExitControls,enabled:Boolean,onEnd:()->Unit,modifier:Modifier=Modifier){
    val ui=LocalNativeUi.current
    val revealed = controls.visibility == FocusExitVisibility.ACTION
    val drawReceipt=if(BuildConfig.BUILD_TYPE=="benchmark"&&enabled){
        val reported=remember{booleanArrayOf(false)}
        Modifier.drawWithContent{
            drawContent()
            if(!reported[0]){
                reported[0]=true
                NativeStartupTrace.point("focus-controls-drawn")
            }
        }
    }else Modifier
    Box(modifier.fillMaxWidth().heightIn(min=48.dp)
        .then(drawReceipt)
        .onKeyEvent{event->if(enabled&&event.type==KeyEventType.KeyDown&&event.key in listOf(Key.Enter,Key.Spacebar)){controls.toggleAction();true}else false}
        .semantics{
            contentDescription=ui.text("专注操作区")
            customActions=listOf(CustomAccessibilityAction(ui.text(if(revealed)"隐藏结束操作"else"显示结束操作")){if(enabled){controls.toggleAction();true}else false})
        }.focusable(enabled),contentAlignment=Alignment.Center){
        if(revealed)FormalGlassAction(ui.text("结束本次专注"),{controls.hide();onEnd()},enabled=enabled,danger=true,onDoubleClick=controls::toggleAction)
        else if(controls.visibility == FocusExitVisibility.HINT){
            val colors=MaterialTheme.colorScheme
            NativeText(ui.text("双击下方空白处唤出结束按钮"),NativeTextRole.CAPTION,
                Modifier.padding(horizontal=8.dp).background(colors.surface.copy(alpha=0.80f)).border(1.dp,colors.outlineVariant).padding(horizontal=10.dp,vertical=5.dp),
                color=colors.onSurfaceVariant)
        }
    }
}

@Composable fun NativePlanEditor(model:PlanEditorModel?,s:WorkspaceUiState,runtime:WorkspaceActions,clockNow:()->Long=System::currentTimeMillis,onPrepareEndTime:()->Unit={},onNextBlueprint:(String)->Unit={},onClose:()->Unit){
    val ui=LocalNativeUi.current;var pending by remember(model?.token){mutableStateOf<String?>(null)};var error by remember(model?.token){mutableStateOf<String?>(null)}
    var choosingTask by rememberSaveable(model?.token){mutableStateOf(false)}
    val currentClock by rememberUpdatedState(clockNow)
    var editorNow by remember(model?.token){mutableLongStateOf(clockNow())}
    LaunchedEffect(model?.token){
        if(model==null)return@LaunchedEffect
        while(true){
            val instant=currentClock()
            editorNow=instant
            val wait=(60_000L-Math.floorMod(instant,60_000L)).coerceAtLeast(50L)
            kotlinx.coroutines.delay(wait)
        }
    }
    LaunchedEffect(s.receipts,pending){pending?.let{id->s.receipts.find{it.id==id}?.let{result->
        pending=null
        if(result.saved)onClose()else error=result.reason?:"SAVE_FAILED"
    }}}
    NativeSheet(model,{ui.text("调整")},onClose,dismissible=pending==null,heading={
        if(choosingTask)NativeIconAction(ui.text("返回计划"),"back",{choosingTask=false})
        NativeText(ui.text(if(choosingTask)"本次专注"else"调整"),NativeTextRole.TITLE,Modifier.weight(1f))
    },contentSpacing=if(choosingTask)0.dp else 12.dp){entry->
        var project by rememberSaveable(entry.token){mutableStateOf(entry.projectId?:s.activeProject)}
        var task by rememberSaveable(entry.token){mutableStateOf(entry.taskId)}
        var mode by rememberSaveable(entry.token){mutableStateOf(entry.mode.name)}
        var rounds by rememberSaveable(entry.token){mutableIntStateOf(entry.rounds)}
        var end by rememberSaveable(entry.token){mutableStateOf(entry.endAt)}
        val owner=s.choices.find{it.id==project};val type=PlanMode.valueOf(mode)
        if(choosingTask){
            androidx.activity.compose.BackHandler{choosingTask=false}
            for((index,p) in s.choices.withIndex()){key(p.id){
                if(index>0)NativeSeparator()
                if(p.habit)FormalFocusChoice(p.title,if(p.canStart)null else ui.text("等待下一座建筑"),project==p.id,pending==null,habit=true){
                    if(p.canStart){project=p.id;task=null;choosingTask=false}
                    else{onClose();onNextBlueprint(p.id)}
                }
                else {
                    var expanded by rememberSaveable(entry.token,p.id){mutableStateOf(p.id==project)}
                    NativeDisclosure(p.title,null,expanded,{expanded=it},rowHeight=NativeSettingsRowHeight,contentSpacing=0.dp){
                        if(p.tasks.isNotEmpty())Column(Modifier.padding(start=12.dp)){
                            for(t in p.tasks){
                                NativeSeparator()
                                FormalFocusChoice(t.title,ui.text("进度 {0}%",(t.progress+50)/100),project==p.id&&task==t.id,pending==null){project=p.id;task=t.id;choosingTask=false}
                            }
                        }
                    }
                }
            }}
            return@NativeSheet
        }
        if(type!=PlanMode.MINIMAL){
            if(entry.replacingPlanId==null||entry.mode!=PlanMode.ROUNDS)NativeSegments(listOf(PlanMode.ROUNDS.name to ui.text("固定轮次"),PlanMode.MARATHON.name to ui.text("按结束时间")),mode,{mode=it},enabled=pending==null,icons=mapOf(PlanMode.ROUNDS.name to "flag",PlanMode.MARATHON.name to "clock"))
            if(type==PlanMode.ROUNDS){
                val interaction=remember{MutableInteractionSource()}
                Row(Modifier.fillMaxWidth().heightIn(min=NativeSettingsRowHeight).clickable(enabled=pending==null,role=Role.Button,interactionSource=interaction,indication=null){choosingTask=true}
                    .nativePressMotion(interaction,pending==null).semantics{contentDescription=ui.text("选择小任务")}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        NativeText(owner?.title?:ui.text("选择小任务"),NativeTextRole.CAPTION)
                        NativeText(if(owner?.habit==true)owner.title else owner?.tasks?.find{it.id==task}?.title?:ui.text("选择小任务"),NativeTextRole.BODY)
                    }
                    PixelGlyph("chevron",Modifier.size(20.dp).graphicsLayer{rotationZ=-90f})
                }
            }
        }
        val minutes=if(owner?.habit==true&&type==PlanMode.ROUNDS)s.preferences.habitFocusMinutes else s.preferences.focusMinutes
        val activeEnd=end?.takeIf{it>editorNow}
        val endSchedule=activeEnd?.let{EndTimeSchedule.forDuration(it-editorNow,minutes,s.preferences.breakMinutes,maxRounds=25)}
        val endTooLong=endSchedule!=null&&endSchedule.rounds>24
        if(type==PlanMode.ROUNDS)FormalRoundChoices(rounds,pending==null){rounds=it}
        else NativeClockPicker(activeEnd,editorNow,minutes,s.preferences.breakMinutes,enabled=pending==null,
            goalRemaining=s.workspace?.todayGoal?.let{ClockSelection.remainingGoalRounds(it.enabled,it.target,it.completed)},
            goalCompleted=s.workspace?.todayGoal?.isComplete==true,onChange={
                if(it!=null&&it!=end)onPrepareEndTime()
                end=it
            })
        NativeText(ui.text("每轮 {0} 分钟 · 休息 {1} 分钟",minutes,s.preferences.breakMinutes),NativeTextRole.CAPTION)
        if(type==PlanMode.ROUNDS){
            val totalMs=minutes*60000L*rounds+s.preferences.breakMinutes*60000L*(rounds-1)
            NativeText(ui.text("共 {0} · 预计 {1} 结束",formatDuration(totalMs),formalEndLabel(editorNow+totalMs,editorNow)),NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.primary)
        }else if(endTooLong){
            NativeText(if(ui.language=="en")"Max 24 rounds per plan" else "单次计划最多 24 轮",NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.error)
        }
        NativeRequestError(error?:if(owner?.habit==true&&!owner.canStart)"HABIT_BUILDING_SELECTION_REQUIRED"else null)
        if(owner?.habit==true&&!owner.canStart){
            FormalTextAction(ui.text("选择下一栋建筑"),"cube",{onClose();onNextBlueprint(owner.id)},Modifier.fillMaxWidth(),enabled=pending==null&&!s.busy)
        }
        val valid=owner!=null&&owner.canStart&&(owner.habit||type!=PlanMode.ROUNDS||owner.tasks.any{it.id==task})&&(type==PlanMode.ROUNDS||activeEnd!=null&&!endTooLong)
        NativeAction(ui.text(if(pending==null)"确认计划" else "保存中…"),{
            val target=project?:return@NativeAction
            val draft=FocusDraft(target,if(type==PlanMode.ROUNDS)task else null,type,if(type==PlanMode.ROUNDS)DraftSchedule.Rounds(rounds)else DraftSchedule.EndAt(activeEnd?:return@NativeAction))
            val request=UUID.randomUUID().toString();pending=request;error=null
            if(entry.replacingPlanId==null)runtime.confirmPlan(draft,request)else runtime.amendPlan(entry.replacingPlanId,draft,request)
        },Modifier.fillMaxWidth(),pending=pending!=null,enabled=valid,icon="check")
    }
}

@Composable private fun FormalFocusChoice(title:String,detail:String?,selected:Boolean,enabled:Boolean,habit:Boolean=false,onClick:()->Unit){
    val ink=LocalContentColor.current
    val interaction=remember{MutableInteractionSource()}
    Row(Modifier.fillMaxWidth().heightIn(min=NativeSettingsRowHeight).drawBehind{if(selected&&!habit)drawRect(ink,Offset.Zero,androidx.compose.ui.geometry.Size(2.dp.toPx(),size.height))}
        .clickable(enabled=enabled,role=Role.RadioButton,interactionSource=interaction,indication=null,onClick=onClick)
        .nativePressMotion(interaction,enabled).semantics{this.selected=selected}.padding(horizontal=if(habit)0.dp else 10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
            if(habit)Text(title,style=MaterialTheme.typography.bodyLarge,color=if(enabled)ink else MaterialTheme.colorScheme.onSurfaceVariant)
            else NativeText(title,NativeTextRole.BODY,color=if(enabled)ink else MaterialTheme.colorScheme.onSurfaceVariant)
            if(detail!=null)NativeText(detail,NativeTextRole.CAPTION)
        }
        if(selected)PixelGlyph("check",Modifier.size(16.dp),ink)
    }
}
@Composable private fun FormalRoundChoices(value:Int,enabled:Boolean,onChange:(Int)->Unit){
    val ui=LocalNativeUi.current
    Row(Modifier.fillMaxWidth().heightIn(min=60.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        NativeText(ui.text("计划轮数"),NativeTextRole.BODY,Modifier.weight(1f))
        NativeIconAction(ui.text("减少轮数"),"minus",{onChange(value-1)},enabled=enabled&&value>1)
        Box(Modifier.widthIn(min=36.dp).semantics{stateDescription=ui.text("{0} 轮",value)},contentAlignment=Alignment.Center){
            NativeText(value.toString(),NativeTextRole.SECTION,accent=true)
        }
        NativeIconAction(ui.text("增加轮数"),"plus",{onChange(value+1)},enabled=enabled&&value<24)
    }
}

@Composable fun NativeChoice(title:String,selected:Boolean,enabled:Boolean=true,icon:String?=null,description:String?=null,onClick:()->Unit){
    val colors=MaterialTheme.colorScheme
    val interaction=remember{MutableInteractionSource()}
    Row(Modifier.fillMaxWidth().heightIn(min=NativeSettingsRowHeight)
        .clickable(enabled=enabled,interactionSource=interaction,indication=null,role=Role.RadioButton,onClick=onClick)
        .nativePressMotion(interaction,enabled).semantics{this.selected=selected}
        .background(if(selected)colors.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent).padding(NativeOptionSpacing),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(NativeOptionSpacing)){
        if(icon!=null)PixelGlyph(icon,color=colors.primary)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(title,style=MaterialTheme.typography.bodyLarge)
            if(description!=null)Text(description,style=MaterialTheme.typography.bodySmall)
        }
        if(selected)PixelGlyph("check",color=colors.primary)
    }
}

@Composable fun NativeStepper(label:String,value:Int,min:Int,max:Int,enabled:Boolean=true,onChange:(Int)->Unit){
    val ui=LocalNativeUi.current
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
        NativeIconAction(ui.text("减少"),"minus",{onChange(value-1)},enabled=enabled&&value>min)
        Text(value.toString(),Modifier.widthIn(min=24.dp),style=MaterialTheme.typography.bodyLarge)
        NativeIconAction(ui.text("增加"),"plus",{onChange(value+1)},enabled=enabled&&value<max)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun NativeReportPanel(
    pool:ReportPool,
    pending:Boolean,
    delivered:Boolean,
    onSubmit:(ReportDraft)->Unit,
    onPartialHabit:(String,Int)->Unit={_,_->},
    onNextBlueprint:(String)->Unit={},
    partialPending:Boolean=false,
){
    val ui=LocalNativeUi.current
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
                val t=pool.targets.find{it.projectId==h.projectId&&it.taskId==null&&!it.awaitingBuilding}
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
                val target=pool.targets.find{it.projectId==h.projectId&&it.taskId==null&&!it.awaitingBuilding}?:return@mapNotNull null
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
            val cleaned=ReportDraft(pool.planId,keptTasks,keptHabits,draft.allocationOrder)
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
    if(ordinary){
        val target=pool.targets.singleOrNull()?:return
        var selectedPlan by rememberNativePageState<String?>("report/active/selectedPlan"){null}
        var selected by rememberNativePageState<Int?>("report/active/selected"){null}
        if(selectedPlan!=pool.planId){selectedPlan=pool.planId;selected=null}
        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)){
            PixelGlyph("check",Modifier.size(32.dp),MaterialTheme.colorScheme.primary)
            val rounds=if(pool.totalRounds==1)ui.text("本轮已记录")else "${pool.totalRounds} ${ui.text("轮专注已结束")}"
            val summary=if(pool.partialExtensionMs>0)"$rounds · ${formalClock(pool.totalDurationMs,countUp=true)}"else rounds
            NativeText(summary,NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.primary)
            Text(ui.text("这次工作推进到哪里？"),style=MaterialTheme.typography.titleLarge,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            Column(Modifier.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally){NativeText(target.title,NativeTextRole.BODY);NativeText(ui.text("当前")+" ${target.progress/100}%",NativeTextRole.CAPTION)}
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
                        onSubmit(ReportDraft(pool.planId,listOf(TaskAllocation(target.projectId,target.taskId!!,value,pool.totalRounds))))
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
        NativeText(rounds,NativeTextRole.CAPTION,color=MaterialTheme.colorScheme.primary)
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
                habit&&head.awaitingBuilding->ui.text("习惯 · 第")+" ${head.habitCycle?:1} "+ui.text("座建筑 ·")+" "+ui.text("等待下一座建筑")
                habit->ui.text("习惯 · 第")+" ${head.habitCycle?:1} "+ui.text("座建筑 ·")+" ${head.habitCompleted?:0} / ${head.habitTarget?:head.maxRounds} "+ui.text("轮")
                else->"${(head.projectProgress+50)/100}"+ui.text("% 总进度")
            }
            NativeSeparator()
            NativeDisclosure(head.projectTitle,description,expanded,{expanded=it},titleStyle=MaterialTheme.typography.bodyLarge,indicator={NativeText(ui.text(if(expanded)"收起"else if(habit&&head.awaitingBuilding)"选择蓝图"else if(habit)"计入轮数"else"展开"),NativeTextRole.CAPTION,Modifier.padding(start=8.dp))}){
                for(target in targets){key(target.taskId?:target.projectId){
                    if(target.taskId==null){
                        if(target.awaitingBuilding){
                            NativeText(ui.text("请先为这项习惯选择下一栋建筑"),NativeTextRole.CAPTION)
                            FormalTextAction(ui.text("选择下一栋建筑"),"cube",{onNextBlueprint(project)},Modifier.fillMaxWidth(),enabled=!busy&&!delivered)
                        }else{
                            val current=draft.habits.find{it.projectId==project}?.rounds?:0
                            val maximum=minOf(target.maxRounds,pool.totalRounds-(draft.allocated-current).toInt()).coerceAtLeast(0)
                            val buildingCap=(target.habitTarget?:0)-(target.habitCompleted?:0)
                            val reachedBuildingCap=current>0&&buildingCap>0&&current>=buildingCap
                            val remainingPoolAfterHabit=pool.totalRounds-current
                            FormalRoundStepper(ui.text("计入轮数"),current,0,maximum,!busy&&!delivered){next->
                                draft=draft.copy(
                                    habits=draft.habits.filterNot{it.projectId==project}+if(next==0)emptyList()else listOf(HabitAllocation(project,next)),
                                    allocationOrder=draft.withOrderAdjusted("habit:$project",next),
                                )
                            }
                            NativeText((if(current>0)ui.text("预计实际投入 {0}",assignedTime("habit:$project"))else ui.text("默认 0 轮；展开不会自动分配"))+" · "+if(draft.allocated>=pool.totalRounds)ui.text("全部轮次已分配")else ui.text("还剩 {0} 轮",pool.totalRounds-draft.allocated),NativeTextRole.CAPTION)
                            if(reachedBuildingCap&&draft.allocated<pool.totalRounds&&remainingPoolAfterHabit>0){
                                FormalTextAction(
                                    if(partialPending)ui.text("保存中…") else ui.text("落成并选下一栋，继续分配剩余 {0} 轮",remainingPoolAfterHabit),
                                    "cube",
                                    { onPartialHabit(project,current) },
                                    Modifier.fillMaxWidth().testTag("report-habit-continue-$project"),
                                    enabled=!busy&&!delivered,
                                )
                            }
                        }
                    }else{
                        NativeSeparator();NativeText(target.title,NativeTextRole.BODY);NativeText(ui.text("当前")+" ${target.progress/100}%（"+ui.text(if(target.progress==0)"尚未推进"else"已有建筑进度")+"）",NativeTextRole.CAPTION)
                        val allocation=draft.tasks.find{it.taskId==target.taskId}
                        val chipColors=MaterialTheme.colorScheme
                        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp),maxItemsInEachRow=3){
                            for(value in listOf(target.progress,2500,5000,7500,10000).distinct().filter{it>=target.progress}){
                                val label=if(value==target.progress)ui.text("保持 {0}%",value/100)else if(value==10000)ui.text("完成小任务")else ui.text("推进至 {0}%",value/100)
                                val interaction=remember{MutableInteractionSource()}
                                val chosen=allocation?.progress==value
                                Row(Modifier.heightIn(min=44.dp).clickable(enabled=!busy&&!delivered,role=Role.Button,interactionSource=interaction,indication=null){progress(target,value)}
                                    .nativePressMotion(interaction,!busy&&!delivered).semantics{selected=chosen}
                                    .border(1.dp,if(chosen)chipColors.primary else chipColors.outlineVariant)
                                    .background(if(chosen)chipColors.surfaceVariant else chipColors.surface.copy(alpha=.55f))
                                    .padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    if(chosen)PixelGlyph("check",Modifier.size(16.dp),chipColors.primary)
                                    Text(label,style=MaterialTheme.typography.bodyLarge,color=if(chosen)chipColors.primary else LocalContentColor.current)
                                }
                            }
                        }
                        if(allocation!=null){
                            FormalRoundStepper(ui.text("计入轮数"),allocation.rounds,0,(pool.totalRounds-draft.allocated+allocation.rounds).toInt().coerceAtLeast(0),!busy&&!delivered){next->
                                draft=draft.copy(
                                    tasks=draft.tasks.map{if(it.taskId==target.taskId)it.copy(rounds=next)else it},
                                    allocationOrder=draft.withOrderAdjusted("task:${target.taskId}",next),
                                )
                            }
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
        targetValue=if(allAssigned||delivered)MaterialTheme.colorScheme.primary else LocalContentColor.current,
        animationSpec=tween(if(ui.reduceMotion)0 else 200),
        label="report-pip-ink",
    )
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FormalRoundPips(pool.totalRounds,draft.allocated.toInt(),cell=10.dp)
        Text(ui.text("已分配 {0} / {1} 轮",draft.allocated,pool.totalRounds),style=MaterialTheme.typography.bodySmall,color=pipInk)
    }
    FormalReportSubmitButton(
        label=ui.text(if(delivered)"材料已送达！" else if(pending)"正在保存…" else "一次提交本次推进"),
        onClick={onSubmit(draft)},
        modifier=feedbackDraw.semantics{liveRegion=LiveRegionMode.Polite},
        pending=pending,
        delivered=delivered,
        enabled=valid&&!busy&&!delivered,
        emphasized=valid,
        primaryReady=true,
    )
}

/** Razor-sharp Gallery submit action for both ordinary progress rows and the
 * unified multi-round report button. Runs a left-to-right curtain sweep while
 * pressed/saving, pops a crisp pixel checkmark with a single specular sheen on
 * delivery, and settles to zero idle redraws. */
@Composable private fun FormalReportSubmitButton(
    label:String,
    onClick:()->Unit,
    modifier:Modifier=Modifier,
    pending:Boolean=false,
    delivered:Boolean=false,
    enabled:Boolean=true,
    emphasized:Boolean=false,
    dimmed:Boolean=false,
    primaryReady:Boolean=false,
){
    val ui=LocalNativeUi.current
    val reduce=ui.reduceMotion
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.5f
    val context=LocalContext.current
    val view=LocalView.current
    val interaction=remember{MutableInteractionSource()}
    val pressed by interaction.collectIsPressedAsState()

    val curtain=remember{Animatable(if(delivered)1f else if(pending)0.68f else 0f)}
    val sheen=remember{Animatable(-0.45f)}
    val pendingSweep=remember{Animatable(-0.35f)}
    val checkScale=remember{Animatable(if(delivered)1f else 0f)}
    val settleScale=remember{Animatable(1f)}
    val bracketExpand=remember{Animatable(if(delivered)1f else 0f)}
    var prevDelivered by remember{mutableStateOf(delivered)}

    LaunchedEffect(pressed,pending,delivered,enabled,reduce){
        when{
            delivered->{
                if(reduce)curtain.snapTo(1f)
                else curtain.animateTo(1f,tween(240,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            pending->{
                if(reduce)curtain.snapTo(1f)
                else curtain.animateTo(1f,tween(280,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            pressed&&enabled->{
                if(reduce)curtain.snapTo(0.96f)
                else curtain.animateTo(0.96f,tween(240,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            else->{
                if(reduce)curtain.snapTo(0f)
                else if(curtain.value>0f)curtain.animateTo(0f,tween(220,easing=FastOutSlowInEasing))
            }
        }
    }
    LaunchedEffect(pending,reduce){
        if(pending&&!reduce){
            while(true){
                pendingSweep.snapTo(-0.35f)
                pendingSweep.animateTo(1.35f,tween(960,easing=FastOutSlowInEasing))
                delay(180)
            }
        }else pendingSweep.snapTo(-0.35f)
    }
    LaunchedEffect(delivered,reduce){
        val rising=delivered&&!prevDelivered
        prevDelivered=delivered
        if(delivered){
            if(rising){
                NativeTactileAudio.tick(context,1480f)
                val haptic=if(android.os.Build.VERSION.SDK_INT>=30)android.view.HapticFeedbackConstants.CONFIRM
                    else android.view.HapticFeedbackConstants.KEYBOARD_TAP
                view.performHapticFeedback(haptic)
            }
            if(reduce){
                checkScale.snapTo(1f)
                bracketExpand.snapTo(1f)
                settleScale.snapTo(1f)
                sheen.snapTo(1.45f)
            }else{
                bracketExpand.snapTo(0f)
                bracketExpand.animateTo(1f,tween(220,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
        }else{
            checkScale.snapTo(0f)
            bracketExpand.snapTo(0f)
            sheen.snapTo(-0.45f)
        }
    }
    LaunchedEffect(delivered,reduce){
        if(delivered&&!reduce){
            checkScale.snapTo(0.45f)
            checkScale.animateTo(1f,spring(dampingRatio=0.52f,stiffness=560f))
        }
    }
    LaunchedEffect(delivered,reduce){
        if(delivered&&!reduce){
            settleScale.snapTo(0.985f)
            settleScale.animateTo(1.016f,tween(115,easing=FastOutSlowInEasing))
            settleScale.animateTo(1f,spring(dampingRatio=0.62f,stiffness=480f))
        }
    }
    LaunchedEffect(delivered,reduce){
        if(delivered&&!reduce){
            delay(70)
            sheen.snapTo(-0.40f)
            sheen.animateTo(1.40f,tween(540,easing=CubicBezierEasing(0.22f,1f,0.36f,1f)))
        }
    }

    val rowAlpha by animateFloatAsState(
        targetValue=when{
            dimmed->0.36f
            !enabled&&!pending&&!delivered->0.56f
            else->1f
        },
        animationSpec=tween(if(reduce)0 else 210,easing=FastOutSlowInEasing),
        label="report-row-alpha",
    )
    val pressScale by animateFloatAsState(
        targetValue=if(pressed&&enabled&&!reduce)0.984f else 1f,
        animationSpec=tween(if(reduce)0 else if(pressed)65 else 130,easing=FastOutSlowInEasing),
        label="report-press-scale",
    )
    val pineFill=if(dark)Color(0xff52b77d)else Color(0xff256244)
    val pineInk=if(dark)Color(0xff08120c)else Color.White
    val readyTint=if(dark)Color(0xff17291f).copy(alpha=0.92f)else Color(0xffe1eee6).copy(alpha=0.94f)
    val idleTint=if(primaryReady&&!enabled)colors.surface.copy(alpha=0.44f)
        else if(primaryReady||emphasized)readyTint
        else colors.surface.copy(alpha=if(dark)0.76f else 0.84f)
    val baseBg by animateColorAsState(
        targetValue=idleTint,
        animationSpec=tween(if(reduce)0 else 180),
        label="report-base-bg",
    )
    val borderColor by animateColorAsState(
        targetValue=when{
            delivered||pending->pineFill
            emphasized&&enabled->colors.primary.copy(alpha=0.88f)
            primaryReady&&enabled->colors.primary.copy(alpha=0.72f)
            else->colors.outlineVariant.copy(alpha=if(enabled)0.92f else 0.45f)
        },
        animationSpec=tween(if(reduce)0 else 180),
        label="report-border",
    )
    val idleInk by animateColorAsState(
        targetValue=if((emphasized||primaryReady)&&enabled)(if(dark)Color(0xff84e0a8)else Color(0xff1f573b))else colors.onSurface,
        animationSpec=tween(if(reduce)0 else 140),
        label="report-idle-ink",
    )

    @Composable fun ButtonContent(ink:Color,rowModifier:Modifier=Modifier){
        Row(
            rowModifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
        ){
            CompositionLocalProvider(LocalContentColor provides ink){
                when{
                    pending->NativeBusy(Modifier.size(18.dp))
                    delivered->PixelGlyph(
                        "check",
                        Modifier.size(18.dp).graphicsLayer{
                            val s=checkScale.value
                            scaleX=s;scaleY=s;alpha=s.coerceIn(0f,1f)
                        },
                        ink,
                    )
                    emphasized&&enabled->PixelGlyph("check",Modifier.size(16.dp),ink.copy(alpha=0.88f))
                }
                Text(label,color=ink,style=MaterialTheme.typography.bodyLarge,maxLines=1)
            }
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min=50.dp)
            .graphicsLayer{
                alpha=rowAlpha
                val s=pressScale*settleScale.value
                scaleX=s
                scaleY=s
                if(pressed&&enabled&&!reduce)translationY=1.dp.toPx()
            }
            .clickable(enabled=enabled&&!pending&&!delivered,role=Role.Button,interactionSource=interaction,indication=null){
                NativeTactileAudio.tick(context,1220f)
                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
            .border(1.dp,borderColor)
            .background(baseBg)
            .semantics{if(pending||delivered)stateDescription=label},
        contentAlignment=Alignment.Center,
    ){
        Canvas(Modifier.matchParentSize()){
            val c=curtain.value.coerceIn(0f,1f)
            if(c>0f){
                val fillW=size.width*c
                drawRect(pineFill,Offset.Zero,Size(fillW,size.height))
                // Crisp subtle top bevel hairline on active pine curtain
                drawRect(Color.White.copy(alpha=if(dark)0.24f else 0.18f),Offset.Zero,Size(fillW,1.2.dp.toPx()))
                // Leading vertical edge spark while curtain is sweeping
                if(c<0.995f){
                    val edgeW=2.dp.toPx()
                    drawRect(Color.White.copy(alpha=0.38f),Offset((fillW-edgeW).coerceAtLeast(0f),0f),Size(edgeW,size.height))
                }
            }
            if(pending&&!reduce&&c>0.05f){
                val band=size.width*0.30f
                val cx=size.width*c*pendingSweep.value
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent,Color.White.copy(alpha=0.18f),Color.Transparent),cx-band,cx+band),
                    Offset.Zero,
                    Size(size.width*c,size.height),
                )
            }
            if(delivered&&!reduce&&sheen.value in -0.39f..1.39f){
                val band=size.width*0.30f
                val cx=size.width*sheen.value
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent,Color.White.copy(alpha=if(dark)0.32f else 0.28f),Color.Transparent),cx-band,cx+band),
                )
            }
            val b=bracketExpand.value.coerceIn(0f,1f)
            if(b>0.01f){
                val len=6.dp.toPx()*b
                val t=1.5.dp.toPx()
                val col=pineInk.copy(alpha=0.72f*b)
                drawRect(col,Offset(2.dp.toPx(),2.dp.toPx()),Size(len,t))
                drawRect(col,Offset(2.dp.toPx(),2.dp.toPx()),Size(t,len))
                drawRect(col,Offset(size.width-2.dp.toPx()-len,2.dp.toPx()),Size(len,t))
                drawRect(col,Offset(size.width-2.dp.toPx()-t,2.dp.toPx()),Size(t,len))
                drawRect(col,Offset(2.dp.toPx(),size.height-2.dp.toPx()-t),Size(len,t))
                drawRect(col,Offset(2.dp.toPx(),size.height-2.dp.toPx()-len),Size(t,len))
                drawRect(col,Offset(size.width-2.dp.toPx()-len,size.height-2.dp.toPx()-t),Size(len,t))
                drawRect(col,Offset(size.width-2.dp.toPx()-t,size.height-2.dp.toPx()-len),Size(t,len))
            }
        }
        val isSplitting by remember{derivedStateOf{val f=curtain.value;f>0.001f&&f<0.999f}}
        val isFilled by remember{derivedStateOf{curtain.value>=0.999f}}
        // Keep one stable base slot identity and defer curtain.value reads to drawWithContent.
        ButtonContent(
            if(isFilled)pineInk else idleInk,
            if(isSplitting)Modifier.drawWithContent{
                val split=size.width*curtain.value.coerceIn(0f,1f)
                clipRect(left=split){this@drawWithContent.drawContent()}
            } else Modifier,
        )
        if(isSplitting){
            ButtonContent(
                pineInk,
                Modifier.clearAndSetSemantics{}.drawWithContent{
                    val split=size.width*curtain.value.coerceIn(0f,1f)
                    clipRect(right=split){this@drawWithContent.drawContent()}
                },
            )
        }
    }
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
        "order" to ArrayList(d.allocationOrder))},
    restore={raw->runCatching{ReportDraft(raw.getValue("plan") as String,
        (raw.getValue("tasks") as List<*>).chunked(4).map{TaskAllocation(it[0] as String,it[1] as String,it[2] as Int,it[3] as Int)},
        (raw.getValue("habits") as List<*>).chunked(2).map{HabitAllocation(it[0] as String,it[1] as Int)},
        (raw["order"] as? List<*>)?.filterIsInstance<String>().orEmpty())}.getOrNull()})

@Composable fun formatDuration(ms:Long):String {
    val ui=LocalNativeUi.current;val minutes=(ms/60000.0+.5).toLong()
    return if(minutes<60)ui.text("{0} 分钟",minutes)else if(minutes%60==0L)ui.text("{0} 小时",minutes/60)else ui.text("{0} 小时 {1} 分钟",minutes/60,minutes%60)
}
