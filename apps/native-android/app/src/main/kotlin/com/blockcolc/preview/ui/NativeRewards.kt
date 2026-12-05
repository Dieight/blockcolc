package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.*
import com.blockcolc.preview.NativeCelebrations
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable fun NativeOccasionEmblems(date:String,slot:Int,birthday:BirthdaySettings?=null){
    val entries=remember(date,slot,birthday){HolidayEmblems.at(date,slot,birthday)}
    var open by remember(date,slot,birthday){mutableStateOf<String?>(null)}
    Row(verticalAlignment=Alignment.CenterVertically){entries.forEach{entry->key(entry.id,entry.emblem){
        NativeOccasion(entry,open==entry.id,{open=if(open==entry.id)null else entry.id},{open=null},slot==1)
    }}}
}

@Composable private fun NativeOccasion(entry:HolidayEmblemEntry,open:Boolean,onToggle:()->Unit,onClose:()->Unit,goal:Boolean){
    val ui=LocalNativeUi.current
    val glyph=remember(entry.emblem){HolidayPixels.glyph(entry.emblem)}
    val label=ui.text(entry.name)+" · "+ui.text(entry.emblem)
    Box{
        val interaction=remember{MutableInteractionSource()}
        Box(Modifier.size(if(goal)76.dp else 44.dp).clickable(role=Role.Button,interactionSource=interaction,indication=null,onClick=onToggle)
            .nativePressMotion(interaction).semantics{contentDescription=label},contentAlignment=Alignment.Center){
            Canvas(Modifier.size(if(goal)64.dp else 32.dp)){
                val cell=size.minDimension/12f
                glyph.rows.forEachIndexed{y,row->row.forEachIndexed{x,ch->
                    if(ch in 'a'..'c')drawRect(Color(glyph.colors[ch-'a']),Offset((x+.5f)*cell,(y+(12-glyph.rows.size)/2f)*cell),Size(cell,cell))
                }}
            }
        }
        DropdownMenu(expanded=open,onDismissRequest=onClose,modifier=Modifier.widthIn(max=290.dp).background(MaterialTheme.colorScheme.surface)){
            Column(Modifier.padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){Text(ui.text(entry.name),Modifier.weight(1f),style=MaterialTheme.typography.titleMedium);NativeIconAction(ui.text("关闭节日介绍"),"close",onClose)}
                Text(ui.text(entry.description),color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Runs on Compose's frame clock only while its host and visible world are
 * active. Canvas reads the elapsed value in draw, not in the world tree. */
@Composable fun NativeCelebrationOverlay(
    queue:NativeCelebrations,
    foreground:Boolean,
    worldReady:Boolean,
    allowMilestone:Boolean=worldReady,
    minimal:Boolean=false,
    dailyTargets:List<DailyTarget> = emptyList(),
    glassTransparency:Int=100,
    onSelectNextHabit:((String)->Unit)?=null,
){
    val current=queue.presenting
    val version=queue.version
    LaunchedEffect(queue,version,foreground,worldReady,allowMilestone,current){
        if(current==null&&foreground)queue.present(worldReady,allowMilestone)
    }
    val burst=current?:return
    key(burst.serial){
        val finish={queue.finish(burst.serial)}
        if(burst.milestone)NativeMilestone(
            burst=burst,
            visible=foreground&&allowMilestone,
            minimal=minimal,
            target=dailyTargets.firstOrNull{it.date==burst.goalDate},
            glassTransparency=glassTransparency,
            onSelectNextHabit=onSelectNextHabit,
            onClose=finish,
        )
        else NativeCelebrationBurst(
            burst=burst,
            active=foreground&&(worldReady||burst.preview),
            minimal=minimal,
            glassTransparency=glassTransparency,
            onFinished=finish,
        )
    }
}

/** Top-only architectural celebration banner with top-to-bottom unfold entrance
 * and automatic bottom-to-top fold exit once confetti finishes. Minimal mode
 * renders real GPU Liquid Glass; Normal mode renders matte Gallery paper/ink. */
@Composable private fun NativeMilestone(
    burst:CelebrationBurst,
    visible:Boolean,
    minimal:Boolean,
    target:DailyTarget?,
    glassTransparency:Int,
    onSelectNextHabit:((String)->Unit)?=null,
    onClose:()->Unit,
){
    val ui=LocalNativeUi.current
    val context=LocalContext.current
    val density=LocalDensity.current
    val scope=rememberCoroutineScope()
    val goal=burst.kind==CelebrationKind.GOAL
    val completion=burst.completion
    val title=ui.text(when{
        goal->"今日目标达成"
        completion?.habit==true->"习惯建筑落成"
        else->"主体建筑完成"
    })
    val subtitle=when{
        goal->ui.text("今日专注节律圆满达成")
        completion!=null->{
            val detail=if(completion.habit)ui.text("先选择下一栋建筑，再继续这项习惯。")else ui.text("已在聚落留下完整建筑记录")
            "${completion.title} · $detail"
        }
        else->ui.text("已在聚落留下完整建筑记录")
    }
    var confettiFinished by remember{mutableStateOf(false)}
    var dismissing by remember{mutableStateOf(false)}
    var sounded by remember{mutableStateOf(false)}
    val unfold=remember{Animatable(if(ui.reduceMotion)1f else 0f)}
    val dragOffset=remember{Animatable(0f)}

    LaunchedEffect(visible){
        if(visible&&!sounded){
            if(goal)NativeTactileAudio.goalChime(context)else NativeTactileAudio.chime(context)
            sounded=true
        }
    }
    LaunchedEffect(confettiFinished){
        if(confettiFinished)dismissing=true
    }
    LaunchedEffect(visible,dismissing,ui.reduceMotion){
        when{
            dismissing->{
                if(!ui.reduceMotion)unfold.animateTo(0f,tween(300,easing=FastOutSlowInEasing))
                onClose()
            }
            visible->{
                if(ui.reduceMotion)unfold.snapTo(1f)
                else unfold.animateTo(1f,tween(360,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            else->unfold.snapTo(0f)
        }
    }
    if(!visible&&!dismissing)return

    BackHandler(enabled=visible&&!dismissing){dismissing=true}

    val swipeThresholdPx=with(density){36.dp.toPx()}
    val safeTopInsets=WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall)

    Box(Modifier.fillMaxSize()){
        // 1. Full-viewport voxel confetti blooming freely across the live 3D world
        if(!confettiFinished){
            NativeCelebrationBurst(
                burst=burst,
                active=visible&&!dismissing,
                banner=false,
                minimal=minimal,
                glassTransparency=glassTransparency,
            ){
                confettiFinished=true
            }
        }

        // 2. Top-only expanding/collapsing celebration banner (mode-native material)
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(safeTopInsets)
                .padding(horizontal=16.dp,vertical=10.dp)
                .widthIn(max=420.dp)
                .fillMaxWidth()
                .testTag("milestone-celebration-plaque")
                .semantics{liveRegion=LiveRegionMode.Polite}
                .graphicsLayer{
                    val drag=dragOffset.value
                    translationY=drag
                    alpha=unfold.value.coerceIn(0f,1f)*(1f+(-drag/(swipeThresholdPx*2.4f))).coerceIn(0.35f,1f)
                }
                .clipToBounds()
                .layout{measurable,constraints->
                    val placeable=measurable.measure(constraints)
                    val shown=(placeable.height*unfold.value.coerceIn(0f,1f)).roundToInt().coerceAtLeast(0)
                    layout(placeable.width,shown){
                        placeable.place(0,shown-placeable.height)
                    }
                }
                .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,enabled=!dismissing){
                    dismissing=true
                }
                .pointerInput(dismissing){
                    if(dismissing)return@pointerInput
                    detectVerticalDragGestures(
                        onVerticalDrag={_,dragAmount->
                            val next=(dragOffset.value+dragAmount).coerceAtMost(0f)
                            scope.launch{dragOffset.snapTo(next)}
                        },
                        onDragEnd={
                            if(-dragOffset.value>=swipeThresholdPx){
                                dismissing=true
                            }else{
                                scope.launch{dragOffset.animateTo(0f,spring(dampingRatio=0.75f,stiffness=520f))}
                            }
                        },
                        onDragCancel={
                            scope.launch{dragOffset.animateTo(0f,spring(dampingRatio=0.75f,stiffness=520f))}
                        },
                    )
                },
        ){
            CelebrationTopPlate(
                minimal=minimal,
                goal=goal,
                title=title,
                subtitle=subtitle,
                glassTransparency=glassTransparency,
                active=visible&&!dismissing,
                target=if(goal)target else null,
                completionBadge=burst.completion?.takeUnless{it.habit&&onSelectNextHabit!=null}?.let{"100%"},
                actionLabel=if(!goal&&completion?.habit==true&&onSelectNextHabit!=null)ui.text("选择下一栋")else null,
                onAction=if(!goal&&completion?.habit==true&&onSelectNextHabit!=null){{dismissing=true;onSelectNextHabit(completion.projectId)}}else null,
            )
        }
    }
}

@Composable private fun CelebrationTopPlate(
    minimal:Boolean,
    goal:Boolean,
    title:String,
    subtitle:String,
    glassTransparency:Int,
    active:Boolean,
    target:DailyTarget? = null,
    completionBadge:String? = null,
    actionLabel:String? = null,
    onAction:(()->Unit)? = null,
){
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.5f
    val backdrop=LocalNativeBackdrop.current
    val useGlass=minimal&&backdrop!=null&&!ui.reduceTransparency
    val phase=rememberGildedPhase(goal&&active)

    @Composable fun plateContent(onGlass:Boolean){
        val lightInk=if(onGlass)(LocalNativeGlassLightInk.current?:dark)else dark
        val liveGlass=onGlass&&LocalNativeGlassLive.current
        val accentInk=when{
            goal&&onGlass->gildedLiveGlassInk(lightInk,liveGlass)
            goal->NativePalette.goalText(dark)
            onGlass->if(lightInk)Color(0xff84e0a8)else Color(0xff256244)
            else->colors.primary
        }
        val frameBorder=when{
            goal&&onGlass->NativePalette.goalGlassBorder(lightInk||liveGlass)
            goal->NativePalette.goalBorder(dark)
            onGlass->if(lightInk)Color(0x52ffffff)else Color(0x44151715)
            else->colors.outlineVariant
        }
        val bracketColor=when{
            goal->if(onGlass&&(lightInk||liveGlass))NativePalette.goalGoldBright(true)else NativePalette.goalGoldDeep(dark)
            else->accentInk
        }
        val badgeBg=when{
            goal&&onGlass->NativePalette.goalGlassTint(lightInk||liveGlass)
            goal->NativePalette.goalTint(dark)
            onGlass->accentInk.copy(alpha=if(lightInk)0.16f else 0.10f)
            else->colors.primary.copy(alpha=if(dark)0.16f else 0.10f)
        }
        val primaryInk=if(onGlass)LocalContentColor.current else colors.onBackground
        val secondaryInk=if(onGlass)LocalContentColor.current.copy(alpha=0.78f)else colors.onSurfaceVariant

        Box(Modifier.fillMaxWidth().border(1.dp,frameBorder)){
            // Crisp 4-corner architectural brackets echoing Gallery framing
            Canvas(Modifier.matchParentSize()){
                val len=5.dp.toPx()
                val t=1.5.dp.toPx()
                val col=bracketColor.copy(alpha=0.84f)
                drawRect(col,Offset.Zero,Size(len,t))
                drawRect(col,Offset.Zero,Size(t,len))
                drawRect(col,Offset(size.width-len,0f),Size(len,t))
                drawRect(col,Offset(size.width-t,0f),Size(t,len))
                drawRect(col,Offset(0f,size.height-t),Size(len,t))
                drawRect(col,Offset(0f,size.height-len),Size(t,len))
                drawRect(col,Offset(size.width-len,size.height-t),Size(len,t))
                drawRect(col,Offset(size.width-t,size.height-len),Size(t,len))
            }

            Column(
                Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp),
            ){
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp),
                ){
                    Box(
                        Modifier
                            .size(34.dp)
                            .background(badgeBg)
                            .border(1.dp,accentInk.copy(alpha=0.52f)),
                        contentAlignment=Alignment.Center,
                    ){
                        if(goal){
                            PixelSparkleGlyph(Modifier.size(18.dp),accentInk,phase.value,!ui.reduceMotion)
                        }else{
                            PixelGlyph("cube",Modifier.size(18.dp),accentInk)
                        }
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                        if(goal){
                            val brush=gildedTextBrush(phase.value,dark,onGlass=onGlass,lightGlassInk=lightInk,animated=!ui.reduceMotion,widthPx=420f,liveGlass=liveGlass)
                            Text(
                                title,
                                style=MaterialTheme.typography.titleMedium.copy(brush=brush,shadow=gildedTextShadow(onGlass,lightInk,liveGlass)),
                                maxLines=1,
                                overflow=TextOverflow.Ellipsis,
                            )
                        }else{
                            Text(
                                title,
                                style=MaterialTheme.typography.titleMedium,
                                color=primaryInk,
                                maxLines=1,
                                overflow=TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            subtitle,
                            style=MaterialTheme.typography.bodySmall,
                            color=secondaryInk,
                            maxLines=2,
                            overflow=TextOverflow.Ellipsis,
                        )
                    }
                    if(goal&&target!=null&&target.target>0){
                        GildedGoalSeal(
                            label=ui.text("{0} / {1} 轮",target.completed,target.target),
                            dark=dark,
                            onGlass=onGlass,
                            lightGlassInk=lightInk,
                            phase=phase.value,
                            animated=!ui.reduceMotion,
                        )
                    }else if(actionLabel!=null&&onAction!=null){
                        Box(
                            Modifier
                                .border(1.dp,accentInk.copy(alpha=0.72f))
                                .background(badgeBg)
                                .clickable(role=Role.Button,onClick=onAction)
                                .padding(horizontal=10.dp,vertical=6.dp),
                        ){
                            NativeText(actionLabel,NativeTextRole.CAPTION,color=accentInk,accent=true,maxLines=1)
                        }
                    }else if(completionBadge!=null){
                        NativeText(completionBadge,NativeTextRole.CAPTION,color=accentInk,accent=true)
                    }
                }
                if(goal&&target!=null&&target.target>0){
                    FormalProgress(
                        value=target.completed,
                        max=target.target,
                        segments=target.target.coerceIn(1,20),
                        height=3.dp,
                        fill=if(onGlass&&lightInk)NativePalette.goalGold(true)else NativePalette.goalGoldDeep(dark),
                        gilded=true,
                    )
                }
            }
        }
    }

    if(useGlass){
        NativeGlass(
            transparency=glassTransparency,
            modifier=Modifier.fillMaxWidth(),
            weatherEnabled=false,
            gpuSampling=true,
            goalReached=false,
        ){
            plateContent(onGlass=true)
        }
    }else{
        val paperSurface=if(dark)colors.surfaceContainer else colors.surface
        Box(
            Modifier
                .fillMaxWidth()
                .shadow(elevation=6.dp)
                .background(paperSurface),
        ){
            plateContent(onGlass=false)
        }
    }
}

@Composable private fun NativeCelebrationBurst(
    burst:CelebrationBurst,
    active:Boolean,
    banner:Boolean=true,
    minimal:Boolean=false,
    glassTransparency:Int=100,
    onFinished:()->Unit,
){
    val ui=LocalNativeUi.current;val kind=burst.kind
    val context=LocalContext.current
    val isGoal=kind==CelebrationKind.GOAL||kind==CelebrationKind.GOAL_PREVIEW
    val confettiDuration=if(ui.reduceMotion)1200L else CelebrationFrames.DURATION_MS.toLong()
    val exitDuration=if(banner&&kind!=CelebrationKind.ACHIEVEMENT&&!ui.reduceMotion)300L else 0L
    val totalDuration=confettiDuration+exitDuration
    val timeline=remember{CelebrationTimeline()}
    var elapsed by remember{mutableLongStateOf(0L)}
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(burst.serial,active){
        if(active&&banner&&kind in setOf(CelebrationKind.BUILDING,CelebrationKind.GOAL,CelebrationKind.BIRTHDAY,CelebrationKind.ACHIEVEMENT)){
            if(isGoal)NativeTactileAudio.goalChime(context)else NativeTactileAudio.chime(context)
        }
    }
    LaunchedEffect(active,totalDuration){
        if(active){
            try{
                while(elapsed<totalDuration)withFrameNanos{elapsed=timeline.frame(it)}
                finish()
            }finally{timeline.pause()}
        }
    }
    if(!active)return
    val announcement=ui.text(when(kind){
        CelebrationKind.BIRTHDAY->"生日快乐！小蛋糕已送到聚落。"
        CelebrationKind.BUILDING->"建筑落成！"
        CelebrationKind.GOAL->"今日目标达成！"
        CelebrationKind.ACHIEVEMENT->"新的成就！"
        else->"彩纸预览"
    })
    val subtitle=ui.text(when(kind){
        CelebrationKind.BIRTHDAY->"一份温暖的小蛋糕已送达"
        CelebrationKind.BUILDING->"已在聚落留下完整建筑记录"
        CelebrationKind.GOAL->"今日专注节律圆满达成"
        CelebrationKind.ACHIEVEMENT->"新陈设已自动摆放入书房"
        else->"体素庆祝效果预览"
    })
    val safeTopInsets=WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall)
    Box(Modifier.fillMaxSize().semantics{contentDescription=announcement;liveRegion=LiveRegionMode.Polite}){
        if(!ui.reduceMotion&&elapsed<=confettiDuration){
            val confettiColors=remember(isGoal){
                if(isGoal)listOf(0xffdccba0L,0xffeadec0L,0xffb59f68L,0xff6fce96L,0xff256244L,0xfffaf6e8L).map(::Color)
                else listOf(0xff256244L,0xff6fce96L,0xffdccba0L,0xffd46b5cL,0xff73b2c8L,0xfff6f5f1L).map(::Color)
            }
            Canvas(Modifier.fillMaxSize()){
                CelebrationFrames.frame(kind,elapsed,size.width/density,size.height/density).forEach{pixel->
                    val w=if(pixel.turn%2==0)pixel.width else pixel.height;val h=if(pixel.turn%2==0)pixel.height else pixel.width
                    drawRect(confettiColors[pixel.color],Offset(pixel.x*density,pixel.y*density),Size(w*density,h*density))
                }
            }
        }
        // Top-only celebration plate: top-to-bottom unfold on enter, bottom-to-top fold after confetti completes
        if(banner&&kind!=CelebrationKind.ACHIEVEMENT){
            val revealFrac=if(ui.reduceMotion)1f else when{
                elapsed<360L->CubicBezierEasing(0.16f,1f,0.3f,1f).transform((elapsed/360f).coerceIn(0f,1f))
                elapsed>confettiDuration->1f-FastOutSlowInEasing.transform(((elapsed-confettiDuration)/exitDuration.toFloat()).coerceIn(0f,1f))
                else->1f
            }
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(safeTopInsets)
                    .padding(horizontal=16.dp,vertical=10.dp)
                    .widthIn(max=420.dp)
                    .fillMaxWidth()
                    .graphicsLayer{alpha=revealFrac}
                    .clipToBounds()
                    .layout{measurable,constraints->
                        val placeable=measurable.measure(constraints)
                        val shown=(placeable.height*revealFrac).roundToInt().coerceAtLeast(0)
                        layout(placeable.width,shown){
                            placeable.place(0,shown-placeable.height)
                        }
                    },
            ){
                CelebrationTopPlate(
                    minimal=minimal,
                    goal=isGoal,
                    title=announcement,
                    subtitle=subtitle,
                    glassTransparency=glassTransparency,
                    active=active,
                )
            }
        }
    }
}

/** Entering statistics reads local receipts. A failed write keeps the batch
 * visible and retryable; it is never treated as an acknowledgement. */
@Composable fun NativeAchievementUnlock(entries:List<AchievementProgress>,runtime:AchievementReceiptActions,canPresent:Boolean=true,includeHistorical:Boolean=true,eligible:Set<String> = emptySet()){
    val ui=LocalNativeUi.current
    var seen by remember{mutableStateOf<Set<String>?>(null)}
    var loading by remember{mutableStateOf(false)};var saving by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf(false)}
    var deferred by remember{mutableStateOf(false)}
    val alive=remember(runtime){java.util.concurrent.atomic.AtomicBoolean(true)}
    DisposableEffect(runtime){onDispose{alive.set(false)}}
    fun read(){if(loading)return;loading=true;error=false;runtime.readAchievementReceipts{value,failed->if(alive.get()){loading=false;seen=value;error=failed||value==null}}}
    LaunchedEffect(runtime){read()}
    val pending=seen?.let{known->entries.filter{it.unlocked&&it.definition.id !in known&&(includeHistorical||it.definition.id in eligible)}}.orEmpty()
    fun acknowledge(){if(saving||pending.isEmpty())return;saving=true;error=false
        runtime.acknowledgeAchievements(pending.map{it.definition.id}){value,failed->if(alive.get()){saving=false;if(!failed&&value!=null)seen=value;error=failed||value==null}}
    }
    if(includeHistorical&&canPresent&&error&&(seen==null||deferred))Column(Modifier.fillMaxWidth().padding(vertical=12.dp)){
        Text(ui.text(if(seen==null)"成就展示回执读取失败，请重试。" else "展示回执未保存，请重试。"),color=MaterialTheme.colorScheme.error)
        NativeAction(ui.text("重试"),{if(seen==null)read()else deferred=false},primary=false,pending=loading)
    }
    // The explicit batch button waits for the durable receipt before closing.
    // A failed write can be deferred openly, without adopting an in-memory
    // success or trapping the user behind a persistently failing disk.
    NativeSheet(pending.takeIf{canPresent&&it.isNotEmpty()&&!deferred},{ui.text("新的成就")},{},dismissible=false){batch->
        val colors=MaterialTheme.colorScheme
        val batchKey=batch.joinToString("|"){it.definition.id}
        key(batchKey){
            var finished by remember{mutableStateOf(false)}
            if(!finished&&batch.any{it.definition.id in eligible})Box(Modifier.fillMaxWidth().height(96.dp)){
                NativeCelebrationBurst(CelebrationBurst(1,CelebrationKind.ACHIEVEMENT),canPresent){finished=true}
            }
        }
        Text(ui.text("这些事实已经满足。关闭后只会在新的成就出现时再次提示。"),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        for((idx,entry) in batch.withIndex()){
            if(idx>0)NativeSeparator()
            Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                PixelGlyph("trophy",Modifier.padding(top=3.dp).size(20.dp),colors.primary)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text(ui.text(entry.definition.title),style=MaterialTheme.typography.titleMedium,color=colors.onBackground)
                    Text(ui.text(entry.definition.description),style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                    val dateLabel=entry.unlockedAt?.let{raw->raw.take(10).replace('-','/')}
                    Text(dateLabel?.let{ui.text("获得于 {0}",it)}?:ui.text("获得时间未知（历史记录无法推导）"),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                    RoomPresentationProjection.items.firstOrNull{it.achievementId==entry.definition.id}?.let{item->
                        Text(ui.text("解锁摆设：{0}",if(ui.language=="en")item.englishTitle else item.title),style=MaterialTheme.typography.labelMedium,color=colors.primary)
                    }
                }
            }
        }
        if(error)Text(ui.text("展示回执未保存，请重试。"),color=colors.error)
        NativeAction(ui.text(if(error)"重试" else "全部关闭"),::acknowledge,Modifier.fillMaxWidth(),pending=saving)
        if(error&&!saving)NativeAction(ui.text("稍后再试"),{deferred=true},Modifier.fillMaxWidth(),primary=false)
    }
}
