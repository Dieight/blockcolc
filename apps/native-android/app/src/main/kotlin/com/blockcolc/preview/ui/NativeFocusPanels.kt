package com.blockcolc.preview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.ClockSelection
import com.blockcolc.presentation.DraftSchedule
import com.blockcolc.presentation.EndTimeSchedule
import com.blockcolc.presentation.FocusDraft
import com.blockcolc.presentation.WorkspaceActions
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.storage.PlanMode
import java.util.UUID

data class PlanEditorModel(val token:String=UUID.randomUUID().toString(),val projectId:String?,val taskId:String?,val mode:PlanMode=PlanMode.ROUNDS,
    val rounds:Int=1,val endAt:Long?=null,val replacingPlanId:String?=null)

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
    Row(Modifier.fillMaxWidth().heightIn(min=NativeSettingsRowHeight).drawBehind{if(selected&&!habit)drawRect(ink,Offset.Zero,Size(2.dp.toPx(),size.height))}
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
        .background(if(selected)colors.surfaceVariant else Color.Transparent).padding(NativeOptionSpacing),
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

@Composable fun formatDuration(ms:Long):String {
    val ui=LocalNativeUi.current;val minutes=(ms/60000.0+.5).toLong()
    return if(minutes<60)ui.text("{0} 分钟",minutes)else if(minutes%60==0L)ui.text("{0} 小时",minutes/60)else ui.text("{0} 小时 {1} 分钟",minutes/60,minutes%60)
}
