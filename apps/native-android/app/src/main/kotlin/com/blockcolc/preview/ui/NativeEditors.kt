package com.blockcolc.preview.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.blockcolc.presentation.*
import com.blockcolc.storage.PlanMode
import com.blockcolc.preview.*
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import java.util.UUID

data class ProjectEditor(val token:String=UUID.randomUUID().toString(),val nextHabit:Boolean=false,val initialHabit:Boolean=false,val nextHabitProject:String?=null)
data class TitleEditor(val token:String=UUID.randomUUID().toString(),val projectId:String,val taskId:String?,val initial:String,val add:Boolean=false)
private data class SubtaskDraft(val id:String,val value:TextFieldValue)

/** The original creation form is a page above the navigation, not a sheet. */
@Composable fun NativeProjectEditor(model:ProjectEditor?,s:WorkspaceUiState,runtime:WorkspaceActions,bottomInset:Boolean=true,onClose:()->Unit){
    val entry=model?:return;val ui=LocalNativeUi.current;val colors=MaterialTheme.colorScheme
    val layout=LocalNativeWindowLayout.current
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    val request=rememberNativeRequest(s,onClose)
    androidx.compose.runtime.key(entry.token){
      var habit by rememberSaveable(entry.token){mutableStateOf(entry.nextHabit||entry.initialHabit)}
      var title by rememberSaveable(entry.token,stateSaver=TextFieldValue.Saver){mutableStateOf(TextFieldValue(ui.text("我的第一座工坊")))}
      var blueprint by rememberSaveable(entry.token){mutableStateOf(if(entry.nextHabit)"" else NativeBlueprintLibrary.DEFAULT_PROJECT_BLUEPRINT_ID)}
      val canChooseSite = s.preferences.worldDisplayMode != "single" && LocalSettlementReader.current != null
      var choosingSite by rememberSaveable(entry.token, canChooseSite) { mutableStateOf(false) }
      var pinned by rememberSaveable(entry.token,blueprint,habit,canChooseSite) { mutableStateOf<IntArray?>(null) }
      val site = pinned?.takeIf { canChooseSite }?.let { com.blockcolc.domain.PlotSite(it[0],it[1],it[2],it.getOrElse(3){0}) }
      val defaultHabitRounds=s.preferences.habitTargetRounds.coerceIn(10,30)
      val inheritedHabitRounds=remember(entry.token,entry.nextHabit,entry.nextHabitProject,s.activeProject,s.workspace?.projects,defaultHabitRounds){
          val targetProjectId=entry.nextHabitProject?:s.activeProject
          val previous=if(entry.nextHabit&&targetProjectId!=null)s.workspace?.projects?.find{it.id==targetProjectId}?.habitTarget else null
          (previous?:defaultHabitRounds).coerceIn(10,30)
      }
      var customTarget by rememberSaveable(entry.token){mutableIntStateOf(defaultHabitRounds)}
      val effectiveTarget=if(entry.nextHabit)inheritedHabitRounds else customTarget.coerceIn(10,30)
      var adding by rememberSaveable(entry.token,stateSaver=TextFieldValue.Saver){mutableStateOf(TextFieldValue())}
      var tasks by rememberSaveable(entry.token,stateSaver=listSaver<List<SubtaskDraft>,Any>(
          save={list->list.flatMap{listOf<Any>(it.id,it.value.text,it.value.selection.start,it.value.selection.end)}},
          restore={values->values.chunked(4).map{SubtaskDraft(it[0] as String,TextFieldValue(it[1] as String,TextRange(it[2] as Int,it[3] as Int)))}})){
          mutableStateOf(listOf("确定目标","完成核心工作","检查并收尾").map{SubtaskDraft(UUID.randomUUID().toString(),TextFieldValue(ui.text(it)))})
      }
      androidx.activity.compose.BackHandler(enabled=true){if(!request.busy)onClose()}
      val valid=s.blueprints.items.any{it.id==blueprint&&it.selectable}&&(entry.nextHabit||title.text.isNotBlank())&&(habit||tasks.isNotEmpty()&&tasks.all{it.value.text.isNotBlank()})
      val formDetails:@Composable ColumnScope.()->Unit={
          if(!entry.nextHabit){
              NativeSegments(listOf(false to ui.text("普通大型任务"),true to ui.text("习惯任务")),habit,{habit=it},!request.busy,icons=mapOf(false to "cube",true to "repeat"),textStyle=MaterialTheme.typography.labelMedium)
              Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
                  NativeText(ui.text(if(habit)"习惯名称"else"大型任务"),NativeTextRole.CAPTION)
                  FormalProjectInput(ui.text("任务名称"),title,{title=it},!request.busy)
              }
          }
          if(!habit){
              Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
                  Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){NativeText(ui.text("拆成小任务"),NativeTextRole.CAPTION,Modifier.weight(1f));FormalTextAction(ui.text("清空"),"",{tasks=emptyList()},enabled=!request.busy)}
                  for((index,task) in tasks.withIndex())androidx.compose.runtime.key(task.id){
                      Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                          Box(Modifier.size(30.dp).background(colors.surfaceVariant),contentAlignment=androidx.compose.ui.Alignment.Center){NativeText((index+1).toString(),NativeTextRole.CAPTION,color=colors.primary)}
                          Box(Modifier.weight(1f)){FormalProjectInput(if(index==0)ui.text("小任务名称")else ui.text("小任务 {0}",index+1),task.value,{v->tasks=tasks.map{if(it.id==task.id)it.copy(value=v)else it}},!request.busy)}
                          NativeIconAction(ui.text("删除小任务 {0}",index+1),"close",{tasks=tasks.filterNot{it.id==task.id}},enabled=!request.busy)
                      }
                  }
                  Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                      Box(Modifier.weight(1f)){FormalProjectInput(ui.text("新增小任务"),adding,{adding=it},!request.busy,ui.text("例如：整理验证结果"),true)}
                      FormalTextAction(ui.text("添加"),"plus",{if(adding.composition==null&&adding.text.isNotBlank()){tasks=tasks+SubtaskDraft(UUID.randomUUID().toString(),adding);adding=TextFieldValue()}},enabled=!request.busy&&adding.text.isNotBlank())
                  }
              }
          }else if(!entry.nextHabit){
              // Creating a new habit: allow per-habit custom rounds (10..30) without altering global Settings default.
              Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                  Row(
                      Modifier.fillMaxWidth().heightIn(min=52.dp),
                      verticalAlignment=Alignment.CenterVertically,
                      horizontalArrangement=Arrangement.spacedBy(8.dp),
                  ){
                      NativeText(ui.text("每座建筑"),NativeTextRole.BODY,Modifier.weight(1f))
                      NativeIconAction(
                          ui.text("减少轮数"),
                          "minus",
                          {customTarget=(customTarget-1).coerceIn(10,30)},
                          Modifier.testTag("habit-target-rounds-minus"),
                          enabled=!request.busy&&customTarget>10,
                      )
                      Box(
                          Modifier.widthIn(min=56.dp).testTag("habit-target-rounds-value")
                              .semantics(mergeDescendants=true){stateDescription=ui.text("{0} 轮",customTarget)},
                          contentAlignment=Alignment.Center,
                      ){
                          NativeText(ui.text("{0} 轮",customTarget),NativeTextRole.TITLE,accent=true)
                      }
                      NativeIconAction(
                          ui.text("增加轮数"),
                          "plus",
                          {customTarget=(customTarget+1).coerceIn(10,30)},
                          Modifier.testTag("habit-target-rounds-plus"),
                          enabled=!request.busy&&customTarget<30,
                      )
                  }
                  Row(
                      Modifier.fillMaxWidth().heightIn(min=44.dp),
                      verticalAlignment=Alignment.CenterVertically,
                      horizontalArrangement=Arrangement.spacedBy(8.dp),
                  ){
                      Text(
                          if(customTarget==defaultHabitRounds)ui.text("默认沿用设置中的 {0} 轮，仅作用于当前习惯。",defaultHabitRounds)
                          else ui.text("当前习惯自定义为 {0} 轮（全局默认仍为 {1} 轮）。",customTarget,defaultHabitRounds),
                          modifier=Modifier.weight(1f),
                          style=MaterialTheme.typography.bodySmall,
                          color=colors.onSurfaceVariant,
                          minLines=2,
                          maxLines=2,
                          overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                      )
                      Box(Modifier.size(44.dp),contentAlignment=Alignment.Center){
                          if(customTarget!=defaultHabitRounds){
                              NativeIconAction(ui.text("恢复默认"),"reset",{customTarget=defaultHabitRounds},enabled=!request.busy)
                          }
                      }
                  }
              }
          }else Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
              val nextDetails=s.workspace?.projects?.find{it.id==(entry.nextHabitProject?:s.activeProject)}
              val bankedRounds=if(nextDetails?.awaitingBuilding==true)nextDetails.habitApplied else 0
              NativeText(ui.text("每座建筑"),NativeTextRole.CAPTION)
              NativeText("$effectiveTarget "+ui.text("轮专注"),NativeTextRole.TITLE,accent=true)
              if(bankedRounds>0){
                  val carryoverText=when{
                      bankedRounds<effectiveTarget->ui.text("已暂存 {0} 轮，选定后将自动计入新建筑（{0} / {1} 轮）",bankedRounds,effectiveTarget)
                      bankedRounds>effectiveTarget->ui.text("已暂存 {0} 轮，选定后将立即落成此建筑并继续暂存 {1} 轮",bankedRounds,bankedRounds-effectiveTarget)
                      else->ui.text("已暂存 {0} 轮，选定后将立即落成此建筑",bankedRounds)
                  }
                  NativeText(carryoverText,NativeTextRole.CAPTION,color=colors.primary)
              }
              NativeText(ui.text("沿用该习惯设定；选定蓝图后，本周期内不会改变。"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
          }
      }
      val blueprintSection:@Composable ColumnScope.()->Unit={
          Column(verticalArrangement=Arrangement.spacedBy(NativeOptionSpacing)){
              Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                  NativeText(ui.text("选择建筑蓝图"),NativeTextRole.BODY,Modifier.weight(1f))
                  if(canChooseSite){
                      val siteLabel=if(site==null) ui.text("自动选址") else buildString {
                          append("(${site.x}, ${site.z}) · ${site.turns*90}°")
                          if(site.elevation!=0) append(" · H${if(site.elevation>0)"+" else ""}${site.elevation}")
                      }
                      FormalTextAction(siteLabel,
                          "map",{ choosingSite=true },enabled=!request.busy&&blueprint.isNotEmpty())
                  }
              }
              val nextProjectRow=if(entry.nextHabit)s.projects.find{it.id==(entry.nextHabitProject?:s.activeProject)}else null
              val lastBlueprintId=listOfNotNull(s.lastSelectedBlueprintId,s.blueprints.lastUsedBlueprintId,nextProjectRow?.blueprint)
                  .firstOrNull{id->s.blueprints.items.any{it.id==id&&it.selectable}}
              NativeBlueprintPicker(s.blueprints,blueprint,!request.busy,previewHeight=if(layout.windowClass==NativeWindowClass.PHONE_LANDSCAPE)196.dp else 280.dp,lastSelectedId=lastBlueprintId){blueprint=it}
          }
      }
      if(canChooseSite){
          NativeVillagePlanner(choosingSite,s,runtime, NewBuildingSite(blueprint,habit,if(entry.nextHabit)entry.nextHabitProject?:s.activeProject else null,site),
              onClose={choosingSite=false},onPick={ pinned=it?.let { p->intArrayOf(p.x,p.z,p.turns,p.elevation) }; choosingSite=false })
      }
      Column(Modifier.fillMaxSize().background(colors.background).imePadding()){
        if(layout.useTwoPaneContent){
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.TopCenter){
                Column(
                    Modifier.fillMaxSize().widthIn(max=layout.maxTwoPaneWidth)
                        .padding(horizontal=layout.pageHorizontalPadding,vertical=10.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp),
                ){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        PixelGlyph("cube",Modifier.size(24.dp),colors.primary)
                        NativeText(ui.text(if(entry.nextHabit)"选择下一栋建筑"else"新增任务"),NativeTextRole.TITLE)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(24.dp)){
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom=16.dp),
                            verticalArrangement=Arrangement.spacedBy(16.dp),
                            content=formDetails,
                        )
                        Column(
                            Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom=16.dp),
                            verticalArrangement=Arrangement.spacedBy(12.dp),
                            content=blueprintSection,
                        )
                    }
                }
            }
        }else{
            NativePageScroll(Modifier.weight(1f)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    PixelGlyph("cube",Modifier.size(24.dp),colors.primary)
                    NativeText(ui.text(if(entry.nextHabit)"选择下一栋建筑"else"新增任务"),NativeTextRole.TITLE)
                }
                formDetails()
                blueprintSection()
            }
        }
        // Sticky bottom action bar: confirm immediately after picking any blueprint without scrolling past the full catalog
        Box(
            Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .drawBehind{drawLine(colors.outlineVariant,androidx.compose.ui.geometry.Offset.Zero,androidx.compose.ui.geometry.Offset(size.width,0f),1.dp.toPx())}
                .then(if(bottomInset)Modifier.navigationBarsPadding()else Modifier),
            contentAlignment=Alignment.Center,
        ){
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if(layout.useTwoPaneContent)Modifier.widthIn(max=layout.maxTwoPaneWidth) else if(layout.maxSingleColumnWidth!=Dp.Unspecified)Modifier.widthIn(max=layout.maxSingleColumnWidth) else Modifier)
                    .padding(horizontal=layout.pageHorizontalPadding,vertical=12.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp),
            ){
                NativeRequestError(request)
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    FormalTextAction(ui.text("取消"),"",onClose,Modifier.widthIn(min=64.dp),!request.busy)
                    NativeAction(ui.text(if(request.busy)"正在创建…"else if(entry.nextHabit)"确认选择"else"开始建造"),{
                        if(BuildConfig.NATIVE_DIAGNOSTICS)android.util.Log.i("BlockcolcEditor","explicit-create habit=$habit")
                        val cmd=if(entry.nextHabit)WorkspaceMutation.NextHabitBuilding(entry.nextHabitProject?:s.activeProject?:return@NativeAction,blueprint,effectiveTarget,site)
                            else if(habit)WorkspaceMutation.CreateHabit(UUID.randomUUID().toString(),title.text,blueprint,effectiveTarget,site)
                            else WorkspaceMutation.CreateProject(UUID.randomUUID().toString(),title.text,blueprint,tasks.map{WorkspaceMutation.NewSubtask(it.id,it.value.text)},site)
                        // An explicit save commits the visible composing text. IME
                        // candidate Enter is still not a submission action.
                        if(BuildConfig.NATIVE_DIAGNOSTICS&&(title.composition!=null||tasks.any{it.value.composition!=null}))android.util.Log.i("BlockcolcEditor","explicit-create-composition")
                        title=title.copy(composition=null);tasks=tasks.map{it.copy(value=it.value.copy(composition=null))};focus.clearFocus()
                        request.submit{runtime.dispatch(cmd,it)}
                    },Modifier.weight(1f),pending=request.busy,enabled=valid&&!s.busy,icon="hammer")
                }
            }
        }
      }
    }
}

@Composable private fun FormalProjectInput(label:String,value:TextFieldValue,onValue:(TextFieldValue)->Unit,enabled:Boolean,placeholder:String?=null,dashed:Boolean=false){
    val colors=MaterialTheme.colorScheme
    androidx.compose.foundation.text.BasicTextField(value,onValue,enabled=enabled,singleLine=true,textStyle=MaterialTheme.typography.bodyLarge.copy(color=colors.onSurface),
        cursorBrush=androidx.compose.ui.graphics.SolidColor(colors.primary),modifier=Modifier.fillMaxWidth().heightIn(min=44.dp).semantics{contentDescription=label}
          .then(if(dashed)Modifier.drawBehind{drawRect(colors.outline,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(),pathEffect=androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx()))))}else Modifier.border(1.dp,colors.outline))
          .background(if(dashed)androidx.compose.ui.graphics.Color.Transparent else colors.surface).padding(horizontal=12.dp,vertical=10.dp),
        decorationBox={field->Box(contentAlignment=androidx.compose.ui.Alignment.CenterStart){if(value.text.isEmpty()&&placeholder!=null)NativeText(placeholder,NativeTextRole.BODY,color=colors.onSurfaceVariant.copy(alpha=.7f));field()}})
}

@Composable fun NativeTitleEditor(model:TitleEditor?,s:WorkspaceUiState,runtime:WorkspaceActions,onClose:()->Unit){
    val ui=LocalNativeUi.current;val request=rememberNativeRequest(s,onClose)
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    NativeSheet(model,{ui.text(if(it.add)"新增小任务" else "重命名")},onClose,!request.busy){entry->
        var input by rememberSaveable(entry.token,stateSaver=TextFieldValue.Saver){mutableStateOf(TextFieldValue(entry.initial))}
        NativeTextEntry(ui.text("名称"),input,{input=it},!request.busy)
        NativeRequestError(request)
        NativeAction(ui.text("保存"),{
            if(s.activeProject!=entry.projectId)return@NativeAction
            val cmd=when{entry.add->WorkspaceMutation.AddSubtask(entry.projectId,UUID.randomUUID().toString(),input.text)
                entry.taskId!=null->WorkspaceMutation.RenameSubtask(entry.projectId,entry.taskId,input.text)
                else->WorkspaceMutation.RenameProject(entry.projectId,input.text)}
            if(BuildConfig.NATIVE_DIAGNOSTICS&&input.composition!=null)android.util.Log.i("BlockcolcEditor","explicit-title-composition")
            input=input.copy(composition=null);focus.clearFocus()
            request.submit{runtime.dispatch(cmd,it)}
        },Modifier.fillMaxWidth(),pending=request.busy,enabled=input.text.isNotBlank()&&s.activeProject==entry.projectId&&!s.busy)
    }
}

@Composable fun NativeGoalEditor(open:Boolean,s:WorkspaceUiState,runtime:WorkspaceActions,onClose:()->Unit){
    val ui=LocalNativeUi.current;val request=rememberNativeRequest(s);val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.5f
    NativeSheet(if(open)s.workspace?.today else null,{ui.text("今日目标")},onClose,!request.busy){date->
        val saved=s.workspace?.todayGoal?:return@NativeSheet
        val savedTarget=if(saved.enabled)saved.target else 0
        var draft by rememberSaveable(date){mutableIntStateOf(savedTarget)}
        var preview by remember(date){mutableStateOf<Int?>(null)}
        var flight by remember(date){mutableStateOf<Int?>(null)}
        LaunchedEffect(savedTarget,request.busy){if(!request.busy)draft=savedTarget}
        val shown=preview?:flight?:draft
        val reached=shown>0&&saved.completed>=shown
        val goalInk=NativePalette.goalText(dark)
        NativeSheetCard(
            accentBorder=reached,
            accentColor=if(reached)goalInk else colors.primary,
            padding=PaddingValues(horizontal=14.dp,vertical=12.dp),
            contentSpacing=6.dp,
        ){
            Row(Modifier.fillMaxWidth().heightIn(min=26.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                NativeText(
                    if(preview!=null)ui.text("预计 {0}",if(shown==0)ui.text("关闭")else ui.rounds(shown))else ui.text("目标轮次"),
                    NativeTextRole.CAPTION,
                    color=if(reached)goalInk else if(preview!=null)colors.primary else colors.onSurfaceVariant,
                )
                if(reached)GildedGoalSeal(ui.text("今日已达标"),dark)
            }
            Row(verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                Text("$shown",style=MaterialTheme.typography.displaySmall,color=when{reached->goalInk;shown>0->colors.primary;else->colors.onSurfaceVariant},maxLines=1)
                NativeText(ui.text("轮"),NativeTextRole.BODY,Modifier.padding(bottom=6.dp),color=if(reached)goalInk else colors.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth().heightIn(min=20.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                NativeText(
                    when{
                        shown==0->ui.text("今日目标已关闭")
                        reached->ui.text("今日目标已达成")+" · "+ui.text("{0} / {1} 轮",saved.completed,shown)
                        else->ui.text("每日专注 {0} · 约 {1}",ui.rounds(shown),formatDuration(shown*s.preferences.focusMinutes*60_000L))
                    },
                    NativeTextRole.CAPTION,
                    Modifier.weight(1f),
                    color=if(reached)goalInk else colors.onSurfaceVariant,
                    maxLines=1,
                )
                if(request.busy)CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp,color=colors.primary)
            }
        }
        NativePhysicalSlider(
            label=ui.text("目标轮次"),
            value=draft,
            min=0,
            max=20,
            step=1,
            enabled=!request.busy&&!s.busy,
            onPreview={preview=it},
            onFlightValue={flight=it},
        ){value->
            draft=value
            if(value!=savedTarget){
                request.submit{runtime.dispatch(WorkspaceMutation.DailyGoal(date,value),it)}
            }
        }
        NativeRequestError(request)
    }
}

private data class ManualFocusSheet(val planId:String,val timer:TimerPresentation,val habit:Boolean){
    val resting get()=timer.surface==TimerSurface.REST
    val extending get()=timer.extensionStartedAt!=null
    val deferred get()=timer.mode==PlanMode.MINIMAL||(timer.mode==PlanMode.MARATHON&&!habit)
}

@Composable fun NativeManualEditor(open:Boolean,s:WorkspaceUiState,runtime:WorkspaceActions,overrideTimer:TimerPresentation?=null,onClose:()->Unit){
    val ui=LocalNativeUi.current;val request=rememberNativeRequest(s,onClose)
    val liveTimer=overrideTimer?:s.timer
    val livePlanId=overrideTimer?.planId?:s.planId
    var operation by rememberSaveable(open,livePlanId,liveTimer?.surface,liveTimer?.extensionStartedAt){mutableStateOf<String?>(null)}
    val liveEntry=remember(open,livePlanId,liveTimer?.surface,liveTimer?.extensionStartedAt,liveTimer?.completedRounds,liveTimer?.mayCancelRunning){
        val planId=livePlanId
        val timer=liveTimer
        if(open&&planId!=null&&timer!=null&&timer.surface in setOf(TimerSurface.FOCUS,TimerSurface.REST)){
            ManualFocusSheet(planId,timer,s.choices.any{it.id==timer.projectId&&it.habit})
        }else null
    }
    var frozenBusyEntry by remember{mutableStateOf<ManualFocusSheet?>(null)}
    if(request.busy){
        if(frozenBusyEntry==null)frozenBusyEntry=liveEntry
    }else{
        frozenBusyEntry=null
    }
    val entry=if(request.busy)frozenBusyEntry?:liveEntry else liveEntry
    val options=listOf("external-interruption" to "外部打扰","task-blocked" to "任务受阻","fatigue" to "需要休息","priority-changed" to "优先级变化","device-or-app" to "设备或应用问题","other" to "其他")
    NativeSheet(entry,{item->ui.text(when{
        item.extending->"加时专注"
        operation=="interrupt"->"这次为什么中断？"
        operation=="cancel"->"取消整个多轮计划？"
        item.resting->"结束休息"
        else->"如何结束这次专注？"
    })},{if(!request.busy)onClose()},!request.busy){item->
        val planId=item.planId
        val timer=item.timer
        val resting=item.resting
        val extending=item.extending
        val deferred=item.deferred
        val habit=item.habit
        var category by rememberSaveable(planId){mutableStateOf<String?>(null)}
        var submittedReason by rememberSaveable(planId){mutableStateOf<String?>(null)}
        var note by rememberSaveable(planId,stateSaver=TextFieldValue.Saver){mutableStateOf(TextFieldValue())}
        val enabled=!request.busy&&!s.busy
        if(extending){
            FormalGlassAction(ui.text("结束并完成本次专注"),{request.submit{runtime.decideFocus(FocusDecision.FinishExtension,it)}},
                pending=request.busy,enabled=enabled,reading=true)
        }else if(operation==null){
            NativeSheetCallout(
                text=if(deferred)ui.text("结束后统一分配") else timer?.taskTitle?:ui.text(if(habit)"习惯专注"else"本次专注"),
                icon=if(habit)"repeat" else "clock",
                accent=true,
            )
            if(!resting){
                FormalEndChoice(ui.text("中断本轮"),ui.text("保留已有任务进度，不计完整轮次")+if(timer.totalRounds>1)ui.text("；本轮计划继续")else"","stop",enabled){operation="interrupt"}
                val detail=when{
                    deferred->if((timer?.completedRounds?:0)+1>=(timer?.totalRounds?:1))"记录本轮，并进入本场统一汇报"else"记录本轮，并继续本场计划"
                    habit->"推进当前习惯建筑，并结束本轮计划"
                    else->"将当前小任务标为完成并结束本轮计划"
                }
                FormalEndChoice(ui.text(if(request.busy)"正在保存…"else if(deferred||habit)"提前完成本轮"else"提前完成任务"),ui.text(detail),"check",enabled,request.busy){request.submit{runtime.decideFocus(FocusDecision.CompleteEarly,it)}}
            }else FormalGlassAction(ui.text("结束休息"),{request.submit{runtime.decideFocus(FocusDecision.EndRest,it)}},pending=request.busy,enabled=enabled,reading=true)
            if(timer.mayCancelRunning)FormalEndChoice(ui.text("取消整个计划"),ui.text("结束后续轮次，保留已完成轮次"),"close",enabled){operation="cancel"}
        }else{
            val interrupting=operation=="interrupt"
            NativeSheetCallout(
                text=ui.text(if(interrupting)"选择一项便于以后复盘，也可以不记录。"else"已完成轮次会保留。当前未完成轮次会按中断记录。"),
                icon=if(interrupting)"info" else "stop",
                danger=!interrupting,
            )
            val reasons=if(interrupting)options+listOf(null to "不记录") else options
            for((id,label) in reasons){
                val submitting=request.busy&&submittedReason==id
                FormalGlassAction(ui.text(label),{
                    if(interrupting)request.submit{
                        submittedReason=id
                        runtime.decideFocus(FocusDecision.Interrupt(FocusEndReason.entries.find{it.key==id}),it)
                    }
                    else if(!request.busy)category=id
                },modifier=Modifier.alpha(if(request.busy&&!submitting).45f else 1f)
                    .semantics{if(submitting)progressBarRangeInfo=ProgressBarRangeInfo.Indeterminate},
                    pending=submitting,enabled=enabled,selected=!interrupting&&category==id,reading=true)
            }
            if(!interrupting){
                NativeTextEntry(ui.text("补充说明（可选）"),note,{if(!request.busy&&it.text.length<=200)note=it},enabled,singleLine=false)
                NativeText(ui.text("{0} / 200 字",note.text.length),NativeTextRole.CAPTION)
                FormalGlassAction(ui.text("确认取消整个计划"),{
                    val reason=FocusEndReason.entries.find{it.key==category}
                    if(note.composition==null&&reason!=null)request.submit{
                        submittedReason=reason.key
                        runtime.decideFocus(FocusDecision.Cancel(reason,note.text),it)
                    }
                },enabled=enabled&&category!=null,danger=true,reading=true)
            }
            FormalGlassAction(ui.text("返回"),{if(!request.busy)operation=null},enabled=enabled,reading=true)
        }
        NativeRequestError(request)
    }
}

@Composable private fun FormalEndChoice(title:String,detail:String,icon:String,enabled:Boolean,pending:Boolean=false,onClick:()->Unit){
    val ink=LocalContentColor.current
    val interaction=remember{androidx.compose.foundation.interaction.MutableInteractionSource()}
    var motion by remember{mutableIntStateOf(0)}
    Row(Modifier.fillMaxWidth().heightIn(min=72.dp).clickable(enabled=enabled&&!pending,role=Role.Button,
        interactionSource=interaction,indication=null){motion++;onClick()}.nativePressMotion(interaction,enabled&&!pending)
        .border(1.dp,ink.copy(alpha=.12f)).padding(12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Box(Modifier.width(30.dp),contentAlignment=Alignment.CenterStart){if(pending)NativeBusy()else NativeMotionGlyph(icon,motion,Modifier.size(23.dp),ink)}
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){NativeText(title,NativeTextRole.BODY);NativeText(detail,NativeTextRole.CAPTION)}
    }
}
