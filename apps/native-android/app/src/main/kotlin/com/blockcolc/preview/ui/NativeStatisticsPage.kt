package com.blockcolc.preview.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.drawText
import com.blockcolc.presentation.*
import com.blockcolc.preview.WorkspaceUiState
import java.time.LocalDate

@OptIn(ExperimentalFoundationApi::class)
@Composable fun NativeStatisticsPage(s:WorkspaceUiState,runtime:WorkspaceActions,onViewMonument:(String)->Unit={}){
    val ui=LocalNativeUi.current;val workspace=s.workspace?:return
    val context=androidx.compose.ui.platform.LocalContext.current
    val view=androidx.compose.ui.platform.LocalView.current
    val colors=MaterialTheme.colorScheme
    var first by rememberNativePageState("statistics/first"){workspace.today};var last by rememberNativePageState("statistics/last"){workspace.today}
    var seenToday by rememberNativePageState("statistics/seenToday"){workspace.today}
    LaunchedEffect(workspace.today){
        if(workspace.today!=seenToday){
            if(first==seenToday&&last==seenToday){first=workspace.today;last=workspace.today}
            seenToday=workspace.today
        }
    }
    val summary=remember(workspace,first,last){workspace.range(first,last)}
    val label=if(summary.start==summary.end)if(summary.end==workspace.today)ui.text("今天")else summary.end.replace('-','.')else "${summary.start.replace('-','.')} — ${summary.end.replace('-','.')}"
    val dark=colors.background.luminance()<.5f
    val selectionGoalReached=remember(workspace,summary){
        if(summary.start==summary.end){
            val target=workspace.dailyTargets.find{it.date==summary.end}
            if(target!=null)target.isComplete else summary.goal>0L&&summary.completed>=summary.goal
        }else summary.goal>0L&&summary.completed>=summary.goal
    }
    val goalAccent=NativePalette.goalText(dark)
    val gildedPhase=rememberGildedPhase(selectionGoalReached)
    var achievementsOpen by rememberSaveable{mutableStateOf(false)}
    var monumentsOpen by rememberSaveable{mutableStateOf(false)}
    var trophiesOpen by rememberSaveable{mutableStateOf(false)}
    val onDiscovery=LocalDiscoveryAction.current
    val layout=LocalNativeWindowLayout.current
    val twoPane=layout.useTwoPaneContent
    val compactLandscape=layout.windowClass==NativeWindowClass.PHONE_LANDSCAPE

    val heroAndHeatmap:@Composable ColumnScope.()->Unit={
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(if(compactLandscape)8.dp else 12.dp)){
            Row(Modifier.fillMaxWidth().heightIn(min=28.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                var winding by remember{mutableIntStateOf(0)}
                val clockInteraction=remember{MutableInteractionSource()}
                Box(
                    Modifier
                        .size(36.dp)
                        .clickable(role=Role.Button,interactionSource=clockInteraction,indication=null){
                            winding++
                            NativeTactileAudio.easterEgg(context,"clock")
                            NativeHaptics.clockTick(view)
                            if(winding>=3){
                                NativeHaptics.confirm(view)
                                onDiscovery("egg-stats-clock")
                            }
                        }
                        .semantics{contentDescription=ui.text("统计时钟")},
                    contentAlignment=Alignment.Center,
                ){
                    NativePixelSecretMark(NativePixelSecret.STATISTICS_CLOCK,winding,
                        Modifier.size(15.dp),if(selectionGoalReached)goalAccent else colors.primary)
                }
                NativeText(ui.text("{0}的投入",label),NativeTextRole.CAPTION,Modifier.weight(1f),if(selectionGoalReached)goalAccent else colors.onSurfaceVariant,maxLines=1)
                if(selectionGoalReached){
                    GildedGoalSeal(
                        label=ui.text(if(summary.start==summary.end)"已达每日目标"else"区间目标已达成"),
                        dark=dark,
                        phaseProvider={gildedPhase.value},
                        animated=!ui.reduceMotion,
                        modifier=Modifier.testTag("statistics-goal-seal"),
                    )
                }
                NativeOccasionEmblems(
                    date=workspace.today,
                    slot=2,
                    birthday=workspace.settings.birthday,
                    rewards=workspace.memories.rewards,
                    onInspectReward=onViewMonument,
                )
            }
            FormalStatisticDuration(summary.durationMs,gilded=selectionGoalReached)
            Row(Modifier.fillMaxWidth().padding(bottom=4.dp),horizontalArrangement=Arrangement.spacedBy(20.dp)){
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    if(selectionGoalReached)PixelSparkleGlyph(Modifier.size(14.dp),goalAccent,{gildedPhase.value},!ui.reduceMotion)
                    else PixelGlyph("flag",Modifier.size(14.dp),colors.primary)
                    NativeText(if(summary.goal>0L)"${summary.completed} / ${summary.goal}"else "${summary.completed}",NativeTextRole.BODY,color=if(selectionGoalReached)goalAccent else colors.onBackground,accent=true)
                    NativeText(ui.text("轮"),NativeTextRole.CAPTION,color=if(selectionGoalReached)goalAccent.copy(alpha=0.82f)else colors.onSurfaceVariant)
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    NativeText("${summary.activeDays}",NativeTextRole.BODY,color=if(selectionGoalReached)goalAccent else colors.onBackground,accent=true)
                    NativeText(ui.text("活跃日"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
                }
            }
            NativeHeatmap(workspace,first,last,selectionGoalReached,onViewReward=onViewMonument){a,b->first=a;last=b}
        }
    }

    val detailBreakdown:@Composable ColumnScope.()->Unit={
        if(workspace.details!=WorkspaceDetails.READY){
            FormalCard{NativeHistoryDetailsStatus(s,runtime)}
        }else{
            // Frameless L14 Golden-Angle Constellation
            FormalCard(padding=if(compactLandscape)12.dp else 16.dp){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    NativeText(ui.text("时间花在了哪里"),NativeTextRole.CAPTION,Modifier.weight(1f),color=if(selectionGoalReached)goalAccent else colors.onSurfaceVariant)
                    NativeInfoAction(ui.text("时间花在了哪里"),ui.text("每个像素约占 1%；文字为实际投入。"))
                }
                val groups=summary.targets.groupBy{it.projectId}.values.map{items->items.first() to items.sumOf{it.durationMs}}.sortedWith(compareBy<Pair<TimeTarget,Long>>{it.first.unknown}.thenByDescending{it.second})
                if(groups.isEmpty())NativeText(ui.text("开始一次专注，投入会在这里留下记录。"),NativeTextRole.CAPTION,Modifier.padding(vertical=12.dp),colors.onSurfaceVariant)
                else {
                    val visible=if(groups.size<=6)groups else {
                        val unknown=groups.filter{it.first.unknown};val known=groups.filterNot{it.first.unknown};val limit=if(unknown.isEmpty())5 else 4
                        val rest=known.drop(limit)
                        known.take(limit)+if(rest.isEmpty())emptyList()else listOf(rest.first().first.copy(key="other",projectId="other",projectTitle=ui.text("其他 {0} 项任务",rest.size)) to rest.sumOf{it.second})+unknown
                    }
                    NativeAllocationField(visible,goalReached=selectionGoalReached)
                }
            }

            // Two Frameless Bottom Exhibition Plates (Achievements & Monuments)
            FormalCard(padding=if(compactLandscape)12.dp else 16.dp){
                val unlockedCount=workspace.achievements.count{it.unlocked}
                val totalCount=workspace.achievements.size
                val achInteraction=remember{MutableInteractionSource()}
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role=Role.Button,interactionSource=achInteraction,indication=null){achievementsOpen=true}
                        .nativePressMotion(achInteraction)
                        .padding(vertical=6.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp),
                ){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        PixelGlyph("medal",Modifier.size(20.dp),colors.primary)
                        NativeText(ui.text("成就与书房陈设"),NativeTextRole.SECTION,Modifier.weight(1f))
                        NativeText("$unlockedCount / $totalCount",NativeTextRole.BODY,color=colors.primary,accent=true)
                        PixelGlyph("chevron",Modifier.size(16.dp).graphicsLayer{rotationZ=-90f},colors.onSurfaceVariant)
                    }
                    if(totalCount>0){
                        Canvas(Modifier.fillMaxWidth().height(5.dp).clearAndSetSemantics{}){
                            val gap=(if(totalCount>24)1.5.dp else 3.dp).toPx()
                            val cell=((size.width-gap*(totalCount-1))/totalCount).coerceAtLeast(1f)
                            workspace.achievements.forEachIndexed{i,entry->
                                drawRect(if(entry.unlocked)colors.primary else colors.outlineVariant,Offset(i*(cell+gap),0f),Size(cell,size.height))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                NativeSeparator()
                Spacer(Modifier.height(10.dp))
                val monInteraction=remember{MutableInteractionSource()}
                var knock by remember{mutableIntStateOf(0)}
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min=48.dp)
                        .testTag("monuments-open")
                        .combinedClickable(role=Role.Button,interactionSource=monInteraction,indication=null,
                            onLongClickLabel=if(ui.language=="en")"Knock on the chest"else"敲敲箱盖",
                            onLongClick={
                                knock++
                                NativeTactileAudio.easterEgg(context,"chest")
                                NativeHaptics.confirm(view)
                                onDiscovery("egg-monument-chest")
                            },onClick={monumentsOpen=true})
                        .nativePressMotion(monInteraction)
                        .padding(vertical=6.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(10.dp),
                ){
                    NativeMonumentChest(knock,Modifier.size(20.dp),colors.primary)
                    NativeText(ui.text("纪念建筑"),NativeTextRole.SECTION,Modifier.weight(1f))
                    NativeText(ui.text("{0} 座已完成",workspace.memories.archives.size+(com.blockcolc.preview.LocalDurationConstruction.current?.buildings?.size?:0)),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
                    PixelGlyph("chevron",Modifier.size(16.dp).graphicsLayer{rotationZ=-90f},colors.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                NativeSeparator()
                Spacer(Modifier.height(10.dp))
                val trophyInteraction=remember{MutableInteractionSource()}
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min=48.dp)
                        .testTag("trophies-open")
                        .clickable(role=Role.Button,interactionSource=trophyInteraction,indication=null){trophiesOpen=true}
                        .nativePressMotion(trophyInteraction)
                        .padding(vertical=6.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(10.dp),
                ){
                    PixelGlyph("trophy",Modifier.size(20.dp),colors.primary)
                    NativeText(ui.text("倒计时奖杯柜"),NativeTextRole.SECTION,Modifier.weight(1f))
                    NativeText(ui.text("{0} 座奖杯",workspace.countdownTrophies.size),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
                    PixelGlyph("chevron",Modifier.size(16.dp).graphicsLayer{rotationZ=-90f},colors.onSurfaceVariant)
                }
            }
        }
    }

    if(twoPane){
        val leftScroll=LocalNativePageScroll.current?:rememberScrollState()
        val rightScroll=rememberScrollState()
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
            Column(
                Modifier.fillMaxSize().widthIn(max=layout.maxTwoPaneWidth)
                    .padding(start=layout.pageHorizontalPadding,end=layout.pageHorizontalPadding,top=6.dp),
                verticalArrangement=Arrangement.spacedBy(if(compactLandscape)10.dp else 16.dp),
            ){
                NativePageTitle(ui.text("统计"))
                Row(Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(if(compactLandscape)20.dp else 28.dp)){
                    Column(
                        Modifier.weight(1.18f).fillMaxHeight().verticalScroll(leftScroll).padding(bottom=28.dp),
                        verticalArrangement=Arrangement.spacedBy(if(compactLandscape)12.dp else 18.dp),
                        content=heroAndHeatmap,
                    )
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rightScroll).padding(bottom=28.dp),
                        verticalArrangement=Arrangement.spacedBy(if(compactLandscape)12.dp else 18.dp),
                        content=detailBreakdown,
                    )
                }
            }
        }
    }else{
        NativePageScroll{
            NativePageTitle(ui.text("统计"))
            heroAndHeatmap()
            detailBreakdown()
        }
    }

    // Redesigned Gallery Achievements Sheet
    NativeSheet(Unit.takeIf{achievementsOpen},{ui.text("成就与书房陈设")},{achievementsOpen=false},initiallyExpanded=true,contentSpacing=0.dp){
        var filter by rememberSaveable{mutableStateOf("all")}
        val unlockedCount=workspace.achievements.count{it.unlocked}
        val totalCount=workspace.achievements.size
        Row(Modifier.fillMaxWidth().padding(bottom=12.dp),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Text("$unlockedCount",style=MaterialTheme.typography.displayMedium,color=colors.primary,maxLines=1)
            NativeText("/ $totalCount",NativeTextRole.TITLE,Modifier.padding(bottom=6.dp),color=colors.onSurfaceVariant,accent=true)
        }
        NativeSegments(
            listOf("all" to ui.text("全部"),"unlocked" to ui.text("已解锁"),"locked" to ui.text("未解锁"),"hidden" to ui.text("隐藏")),
            filter,
            {filter=it},
        )
        Spacer(Modifier.height(8.dp))
        val hiddenAll=workspace.achievements.filter{it.definition.hidden}
        val hiddenUnlocked=hiddenAll.count{it.unlocked}
        if(filter=="hidden"){
            Row(
                Modifier.fillMaxWidth().border(1.dp,NativePalette.achievementBorder(dark)).background(NativePalette.achievementTint(dark)).padding(horizontal=12.dp,vertical=8.dp).testTag("achievements-hidden-summary"),
                verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp),
            ){
                NativeText(ui.text("已发现 {0} / {1} 项隐藏成就",hiddenUnlocked,hiddenAll.size),NativeTextRole.CAPTION,Modifier.weight(1f),color=NativePalette.achievementInk(dark),accent=true)
                NativeText(ui.text("已解锁置顶"),NativeTextRole.CAPTION,color=colors.onSurfaceVariant,maxLines=1)
            }
            Spacer(Modifier.height(6.dp))
        }
        val filtered=workspace.achievements.filter{
            when(filter){
                "unlocked"->it.unlocked
                "locked"->!it.unlocked
                "hidden"->it.definition.hidden
                else->true
            }
        }.let{list->if(filter=="hidden")list.sortedByDescending{it.unlocked}else list}
        if(filtered.isEmpty()){
            Box(Modifier.fillMaxWidth().padding(vertical=24.dp),contentAlignment=Alignment.Center){
                NativeText(
                    ui.text(if(filter=="unlocked")"尚未解锁成就" else "当前分类暂无成就"),
                    NativeTextRole.CAPTION,
                    color=colors.onSurfaceVariant,
                )
            }
        }
        for((idx,achievement) in filtered.withIndex())key(achievement.definition.id){
            if(idx>0)NativeSeparator()
            val mystery=achievement.definition.hidden&&!achievement.unlocked
            Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                if(mystery){
                    Box(
                        Modifier.size(24.dp).border(1.dp,colors.outlineVariant).background(colors.surfaceVariant.copy(alpha=0.5f)),
                        contentAlignment=Alignment.Center,
                    ){
                        NativeText("?",NativeTextRole.BODY,color=colors.onSurfaceVariant,accent=true)
                    }
                }else{
                    val iconName=when(achievement.definition.metric){
                        "focus-minutes","max-session-minutes","night-owl","early-bird","midnight-crossing"->"clock"
                        "buildings","habit-buildings","distinct-blueprints"->"cube"
                        "goal-days","max-day-rounds","max-streak-days"->"target"
                        "countdown-trophies"->"medal"
                        "holiday-focus-days","birthday-focus","year-end-flame","weekend-builder"->"flag"
                        else->"trophy"
                    }
                    Box(Modifier.size(24.dp),contentAlignment=Alignment.Center){
                        PixelGlyph(iconName,Modifier.size(20.dp),if(achievement.unlocked)if(achievement.definition.hidden)NativePalette.achievementInk(dark) else colors.primary else colors.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    if(mystery){
                        NativeText(ui.text("隐藏成就")+" · ???",NativeTextRole.BODY,color=colors.onSurfaceVariant)
                        NativeText(ui.text(achievement.definition.hint),NativeTextRole.CAPTION,color=colors.onSurfaceVariant.copy(alpha=0.82f))
                    }else{
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            NativeText(ui.text(achievement.definition.title),NativeTextRole.BODY,Modifier.weight(1f,fill=false))
                            if(achievement.definition.hidden){
                                Box(Modifier.border(1.dp,NativePalette.achievementBorder(dark)).background(NativePalette.achievementTint(dark)).padding(horizontal=5.dp,vertical=1.dp)){
                                    NativeText(ui.text("隐藏"),NativeTextRole.CAPTION,color=NativePalette.achievementInk(dark))
                                }
                            }
                        }
                        NativeText(ui.text(achievement.definition.description),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
                        RoomPresentationProjection.items.firstOrNull{it.achievementId==achievement.definition.id}?.let{item->
                            NativeText(ui.text("解锁摆设：{0}",if(ui.language=="en")item.englishTitle else item.title),NativeTextRole.CAPTION,color=colors.primary)
                        }
                        if(achievement.unlocked){
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                PixelGlyph("check",Modifier.size(14.dp),colors.primary)
                                NativeText(achievement.unlockedAt?.let{sourceDisplayDate(it,workspace.settings.timeZone,ui.language)}?:ui.text("已解锁"),NativeTextRole.CAPTION,color=colors.primary)
                            }
                        }else{
                            Column(Modifier.widthIn(max=220.dp).fillMaxWidth().padding(top=2.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                FormalProgress(achievement.progress,max=achievement.definition.target,height=3.dp)
                                NativeText("${achievement.progress} / ${achievement.definition.target} "+ui.text(achievement.definition.unit),NativeTextRole.CAPTION,color=colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    // Countdown Stage Trophy Cabinet Sheet
    NativeCountdownTrophyCabinet(
        open=trophiesOpen,
        s=s,
        runtime=runtime,
        onClose={trophiesOpen=false},
    )

    // Timeline Stele Forest Monuments Sheet with interactive 3D preview & settlement jump
    NativeMonumentsSheet(
        open=monumentsOpen,
        first=first,
        last=last,
        s=s,
        workspace=workspace,
        runtime=runtime,
        onClose={monumentsOpen=false},
        onViewMonument=onViewMonument,
    )
}

@Composable internal fun NativeHistoryDetailsStatus(s:WorkspaceUiState,runtime:WorkspaceActions){
    val ui=LocalNativeUi.current
    if(s.workspace?.details==WorkspaceDetails.FAILED){
        val retry=rememberNativeRequest(s)
        NativeText(ui.text("统计明细暂不可用"),NativeTextRole.CAPTION)
        NativeAction(ui.text("重试"),{retry.submit{runtime.refreshWorkspace(it)}},pending=retry.busy,enabled=!s.busy,primary=false)
        NativeRequestError(retry)
    }else NativeText(ui.text("正在整理统计明细"),NativeTextRole.CAPTION)
}

@Composable internal fun NativeStatisticsAchievements(entries:List<AchievementProgress>,runtime:AchievementReceiptActions){
    if(LocalNativePageActive.current)NativeAchievementUnlock(entries,runtime)
}

/** Same 26-week calendar as the formal page, rendered framelessly on canvas. */
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun NativeHeatmap(
    workspace:WorkspaceProjection,
    first:String,
    last:String,
    selectionGoalReached:Boolean=false,
    onViewReward:((String)->Unit)?=null,
    onSelection:(String,String)->Unit,
){
    val ui=LocalNativeUi.current;val today=LocalDate.parse(workspace.today)
    val start=remember(today){today.minusDays((today.dayOfWeek.value-1).toLong()+25*7)}
    val dates=remember(start){List(26*7){start.plusDays(it.toLong()).toString()}}
    val days=remember(workspace){workspace.days.associateBy{it.date}}
    val festiveRewardsByDate=remember(workspace){
        workspace.memories.rewards
            .filter{it.kind==WorldAssetKind.HOLIDAY||it.kind==WorldAssetKind.BIRTHDAY}
            .groupBy{it.date}
    }
    val goalReachedDates=remember(workspace,dates){
        val byDate=workspace.dailyTargets.associateBy{it.date}
        dates.filterTo(HashSet()){d->
            if(d>workspace.today)false
            else{
                val explicit=byDate[d]
                if(explicit!=null)explicit.isComplete
                else days[d]?.let{it.goal>0&&it.completed>=it.goal}==true
            }
        }
    }
    var band by rememberNativePageState<Int?>("statistics/band"){null};var cursor by rememberNativePageState("statistics/cursor"){workspace.today};var keyboardAnchor by rememberNativePageState<String?>("statistics/keyboard-anchor"){null}
    var width by remember{mutableFloatStateOf(1f)}
    val progress=remember{Animatable(if(ui.reduceMotion)26f else 0f)};val active=LocalNativePageActive.current
    LaunchedEffect(active,ui.reduceMotion){if(active)progress.animateTo(26f,tween(if(ui.reduceMotion)0 else ((26f-progress.value).coerceAtLeast(0f)/26f*900).toInt(),easing=LinearEasing))}
    val palette=nativeFocusHeatmapColors()
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val goalJewel=NativePalette.goalHeatmapJewel(dark)
    val longest=days.values.filter{it.date<=workspace.today}.maxByOrNull{it.durationMs}?.date
    fun move(offset:Int,extend:Boolean):Boolean{
        val next=LocalDate.parse(cursor).plusDays(offset.toLong()).coerceIn(start,today).toString()
        if(extend){if(keyboardAnchor==null)keyboardAnchor=cursor;onSelection(keyboardAnchor!!,next)}else{keyboardAnchor=null;onSelection(next,next)};cursor=next;return true
    }
    val ink=MaterialTheme.colorScheme.onSurface;val muted=MaterialTheme.colorScheme.onSurfaceVariant
    val todayMark=if(workspace.todayGoal.isComplete)goalJewel else MaterialTheme.colorScheme.primary
    val selectionInk=if(selectionGoalReached)NativePalette.goalGoldDeep(dark)else ink
    val selectedFrom=minOf(first,last);val selectedTo=maxOf(first,last)
    val text=androidx.compose.ui.text.rememberTextMeasurer();val textStyle=MaterialTheme.typography.bodySmall
    val density=androidx.compose.ui.platform.LocalDensity.current
    val weekdays=listOf("一","二","三","四","五","六","日").map{ui.text(it)}
    val labels=weekdays.map{text.measure(it,textStyle)}
    val left=labels.maxOf{it.size.width}.toFloat()+with(density){8.dp.toPx()}
    val top=labels.maxOf{it.size.height}.toFloat()+with(density){8.dp.toPx()}
    val rowHeight=labels.maxOf{it.size.height}.toFloat()+with(density){4.dp.toPx()}
    val chartHeight=with(density){(top+rowHeight*7).toDp()}
    val monthMarks=remember(dates){dates.mapIndexedNotNull{i,date->if(i==0||date.endsWith("-01"))i/7 to date.substring(5,7).toInt()else null}}
    fun hit(point:Offset,outside:Boolean=false):String?{
        val cell=(width-left).coerceAtLeast(1f)/26
        val column=kotlin.math.floor((point.x-left)/cell).toInt();val row=kotlin.math.floor((point.y-top)/rowHeight).toInt()
        if(!outside&&(column !in 0..25||row !in 0..6))return null
        return dates[column.coerceIn(0,25)*7+row.coerceIn(0,6)].coerceAtMost(workspace.today)
    }
    val dayFormat=remember(ui.language){java.time.format.DateTimeFormatter.ofPattern(ui.text("M月d日"),if(ui.language=="en")java.util.Locale.ENGLISH else java.util.Locale.SIMPLIFIED_CHINESE)}
    val from=LocalDate.parse(selectedFrom);val to=LocalDate.parse(selectedTo)
    val selection=if(from==to)from.format(dayFormat)+(if(selectedTo==workspace.today)" · "+ui.text("今天")else "")
        else ui.text("{0} – {1} · 共 {2} 天",from.format(dayFormat),to.format(dayFormat),java.time.temporal.ChronoUnit.DAYS.between(from,to)+1)
    val isTodaySelected=selectedFrom==workspace.today&&selectedTo==workspace.today
    Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically){
        NativeIconAction(ui.text("前一天"),"chevron",{move(-1,false)},Modifier.graphicsLayer{rotationZ=90f},enabled=cursor>start.toString())
        Box(Modifier.weight(1f),contentAlignment=Alignment.Center){NativeText(selection,NativeTextRole.BODY,maxLines=1)}
        NativeIconAction(ui.text("后一天"),"chevron",{move(1,false)},Modifier.graphicsLayer{rotationZ=-90f},enabled=cursor<workspace.today)
        Box(Modifier.widthIn(min=56.dp),contentAlignment=Alignment.CenterEnd){
            if(!isTodaySelected)FormalTextAction(ui.text("今天"),"",{keyboardAnchor=null;cursor=workspace.today;onSelection(workspace.today,workspace.today)})
        }
    }
    Canvas(Modifier.fillMaxWidth().height(chartHeight).onSizeChanged{width=it.width.toFloat()}.semantics{
        contentDescription=ui.text("专注日历");stateDescription=if(first==last)first else "$first — $last"
        progressBarRangeInfo=ProgressBarRangeInfo(dates.indexOf(cursor).coerceAtLeast(0).toFloat(),0f..dates.indexOf(workspace.today).toFloat())
        setProgress{index->dates.getOrNull(index.toInt())?.takeIf{it<=workspace.today}?.let{cursor=it;onSelection(it,it);true}?:false}
        customActions=listOf(CustomAccessibilityAction(ui.text("前一天")){move(-1,false)},CustomAccessibilityAction(ui.text("后一天")){move(1,false)},CustomAccessibilityAction(ui.text("向前扩展一天")){move(-1,true)},CustomAccessibilityAction(ui.text("向后扩展一天")){move(1,true)})
    }.onKeyEvent{e->if(e.type!=KeyEventType.KeyDown)false else when(e.key){Key.DirectionLeft->move(-7,e.isShiftPressed);Key.DirectionRight->move(7,e.isShiftPressed);Key.DirectionUp->move(-1,e.isShiftPressed);Key.DirectionDown->move(1,e.isShiftPressed);Key.Escape,Key.Enter,Key.MoveEnd->{cursor=workspace.today;onSelection(cursor,cursor);true};Key.MoveHome->{cursor=start.toString();onSelection(cursor,cursor);true};else->false}}.focusable().pointerInput(start,workspace.today,left,top,rowHeight){
        awaitEachGesture{
            val down=awaitFirstDown();val anchor=hit(down.position)?:return@awaitEachGesture;down.consume();keyboardAnchor=null;cursor=anchor;onSelection(anchor,anchor)
            while(true){val event=awaitPointerEvent().changes.find{it.id==down.id}?:break;if(event.isConsumed)break;event.consume();hit(event.position,true)?.let{onSelection(anchor,it);cursor=it};if(!event.pressed)break}
        }
    }){
        val step=(size.width-left).coerceAtLeast(1f)/26
        var previousEnd=-1f
        for((index,mark)in monthMarks.withIndex()){
            val (column,month)=mark
            val label=if(ui.language=="en")java.time.Month.of(month).getDisplayName(java.time.format.TextStyle.SHORT,java.util.Locale.ENGLISH)else ui.text("{0}月",month)
            val layout=text.measure(label,textStyle.copy(color=muted));val x=left+column*step
            val span=((monthMarks.getOrNull(index+1)?.first?:26)-column)*step
            if(layout.size.width<=span&&x>=previousEnd&&x+layout.size.width<=size.width){drawText(layout,topLeft=Offset(x,0f));previousEnd=x+layout.size.width+4.dp.toPx()}
        }
        labels.forEachIndexed{index,layout->drawText(layout,color=muted,topLeft=Offset(left-8.dp.toPx()-layout.size.width,top+rowHeight*index+(rowHeight-layout.size.height)/2))}
        val side=minOf(11.dp.toPx(),step*.72f,rowHeight*.72f)
        val clearance=minOf(step,rowHeight)-side
        val selectionStroke=minOf(1.5.dp.toPx(),clearance/2)
        val selectionInset=minOf(2.dp.toPx(),(clearance-selectionStroke)/2)
        val tickHeight=minOf(2.dp.toPx(),(rowHeight-side)/4)
        val tickWidth=minOf(3.dp.toPx(),side)
        for((index,date)in dates.withIndex()){
            if(date>workspace.today)continue
            val column=index/7;val row=index%7;val actual=heatmapBand(days[date]?.durationMs?:0)
            val origin=Offset(left+column*step+(step-side)/2,top+row*rowHeight+(rowHeight-side)/2)
            val opacity=if(band==null||band==actual)1f else .18f
            if(column<progress.value){
                drawFocusHeatmapCell(palette,actual,origin,side,opacity)
                if(date in goalReachedDates&&actual>0){
                    val cap=maxOf(1.5f,side*0.24f)
                    val jewel=maxOf(2.2f,side*0.36f)
                    drawRect(goalJewel.copy(alpha=0.95f*opacity),origin,Size(side,cap))
                    drawRect(NativePalette.goalGoldBright(dark).copy(alpha=0.92f*opacity),Offset(origin.x+side-jewel,origin.y),Size(jewel,jewel))
                }
                if(date in festiveRewardsByDate){
                    val mark=maxOf(2.4f,side*0.34f)
                    val festiveDot=if(dark)androidx.compose.ui.graphics.Color(0xffe96e5a)else androidx.compose.ui.graphics.Color(0xffc94538)
                    drawRect(festiveDot.copy(alpha=0.94f*opacity),Offset(origin.x,origin.y+side-mark),Size(mark,mark))
                }
            }
            if(date in selectedFrom..selectedTo){
                val edge=side+2*selectionInset
                drawRect(selectionInk,origin-Offset(selectionInset,selectionInset),Size(edge,edge),
                    style=androidx.compose.ui.graphics.drawscope.Stroke(selectionStroke))
            }
            if(date==workspace.today)drawRect(todayMark,Offset(origin.x+(side-tickWidth)/2,top+(row+1)*rowHeight-tickHeight),Size(tickWidth,tickHeight))
            if(band==4&&date==longest&&actual==4){val path=androidx.compose.ui.graphics.Path().apply{moveTo(origin.x,origin.y-2.dp.toPx());lineTo(origin.x+side,origin.y-2.dp.toPx());lineTo(origin.x+side/2,origin.y-side/2-2.dp.toPx());close()};drawPath(path,ink)}
        }
    }
    NativeFocusHeatmapLegend(palette,band,{value->band=if(band==value)null else value}){
        NativeInfoAction(ui.text("专注日历"),ui.text("按住拖动，可选多天；金标为达成目标，红标为节日或生日纪念"))
    }
    val selectedFestiveRewards=remember(selectedFrom,selectedTo,festiveRewardsByDate){
        if(selectedFrom==selectedTo)festiveRewardsByDate[selectedFrom].orEmpty() else emptyList()
    }
    val selectedOccasions=remember(selectedFrom,selectedTo,workspace.settings.birthday){
        if(selectedFrom==selectedTo)HolidayEmblems.at(selectedFrom,0,workspace.settings.birthday) else emptyList()
    }
    if(selectedFestiveRewards.isNotEmpty()){
        val reward=selectedFestiveRewards.first()
        val holidayKey=if(reward.kind==WorldAssetKind.BIRTHDAY)"birthday" else reward.holidayId
        val emblem=holidayKey?.let(HolidayEmblems::primaryEmblem)
        val festiveAccent=if(dark)androidx.compose.ui.graphics.Color(0xffe8b66c)else androidx.compose.ui.graphics.Color(0xffb84336)
        val buildingTitle=reward.title?:HolidayEmblems.buildingName(holidayKey)?.let(ui::text)?:ui.text("节日奖励")
        val holidayLabel=holidayKey?.let(HolidayEmblems::name)?.let(ui::text)
        Row(
            Modifier
                .fillMaxWidth()
                .border(1.dp,festiveAccent.copy(alpha=0.4f))
                .background(festiveAccent.copy(alpha=if(dark)0.12f else 0.06f))
                .padding(horizontal=10.dp,vertical=6.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp),
        ){
            if(emblem!=null)NativeHolidayPixelIcon(emblem,Modifier.size(20.dp))
            NativeText(
                listOfNotNull(holidayLabel,ui.text("获得「{0}」",buildingTitle)).joinToString(" · "),
                NativeTextRole.CAPTION,
                Modifier.weight(1f),
                color=festiveAccent,
                maxLines=1,
            )
            if(onViewReward!=null){
                FormalTextAction(ui.text("前往查看"),"compass",{onViewReward(reward.id)})
            }
        }
    }else if(selectedOccasions.isNotEmpty()){
        val occ=selectedOccasions.first()
        val festiveAccent=if(dark)androidx.compose.ui.graphics.Color(0xffe8b66c)else androidx.compose.ui.graphics.Color(0xffb84336)
        Row(
            Modifier.fillMaxWidth().padding(vertical=2.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(6.dp),
        ){
            NativeHolidayPixelIcon(occ.emblem,Modifier.size(18.dp))
            NativeText(ui.text(occ.name)+" · "+ui.text(occ.description),NativeTextRole.CAPTION,Modifier.weight(1f),color=festiveAccent,maxLines=1)
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(min=18.dp),contentAlignment=Alignment.CenterStart){
        if(band==4&&longest!=null)NativeText(ui.text("最长一天 ·")+longest,NativeTextRole.CAPTION,maxLines=1)
    }
}

private fun sourceDisplayDate(value:String,zone:String,language:String):String {
    val date=runCatching{if(value.length>10)java.time.Instant.parse(value).atZone(java.time.ZoneId.of(zone)).toLocalDate()else LocalDate.parse(value)}.getOrNull()?:return value.take(10)
    return if(language=="en")"${date.monthValue}/${date.dayOfMonth}/${date.year}"else "${date.year}/${date.monthValue}/${date.dayOfMonth}"
}
