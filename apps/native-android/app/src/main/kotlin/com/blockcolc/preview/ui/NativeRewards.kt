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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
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
            onClose=finish,
        )
        else NativeCelebrationBurst(
            burst=burst,
            active=foreground&&(worldReady||burst.preview),
            glassTransparency=glassTransparency,
            onFinished=finish,
        )
    }
}

/** Immersive in-world Liquid Glass celebration plaque: leaves the live 3D
 * Filament world fully unobstructed and interactive above while blooming
 * full-viewport voxel confetti across the sky. Zero dimmed modal sheet. */
@Composable private fun NativeMilestone(
    burst:CelebrationBurst,
    visible:Boolean,
    minimal:Boolean,
    target:DailyTarget?,
    glassTransparency:Int,
    onClose:()->Unit,
){
    val ui=LocalNativeUi.current
    val context=LocalContext.current
    val density=LocalDensity.current
    val scope=rememberCoroutineScope()
    val goal=burst.kind==CelebrationKind.GOAL
    val title=ui.text(when{
        goal->"今日目标达成"
        burst.completion?.habit==true->"习惯建筑落成"
        else->"主体建筑完成"
    })
    val subtitle=ui.text(when{
        goal->"今日专注节律圆满达成"
        burst.completion?.habit==true->"先选择下一栋建筑，再继续这项习惯。"
        else->"已在聚落留下完整建筑记录"
    })
    val action=ui.text(when{
        goal->"完成"
        minimal->"留在此刻"
        else->"回到聚落"
    })
    var confettiFinished by remember{mutableStateOf(false)}
    var dismissing by remember{mutableStateOf(false)}
    var sounded by remember{mutableStateOf(false)}
    val progress=remember{Animatable(if(ui.reduceMotion)1f else 0f)}
    val dragOffset=remember{Animatable(0f)}

    LaunchedEffect(visible){
        if(visible&&!sounded){
            if(goal)NativeTactileAudio.goalChime(context)else NativeTactileAudio.chime(context)
            sounded=true
        }
    }
    LaunchedEffect(visible,dismissing,ui.reduceMotion){
        when{
            dismissing->{
                if(!ui.reduceMotion)progress.animateTo(0f,tween(200,easing=FastOutSlowInEasing))
                onClose()
            }
            visible->{
                if(ui.reduceMotion)progress.snapTo(1f)
                else progress.animateTo(1f,tween(340,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            else->progress.snapTo(0f)
        }
    }
    if(!visible&&!dismissing)return

    BackHandler(enabled=visible&&!dismissing){dismissing=true}

    val swipeThresholdPx=with(density){52.dp.toPx()}
    val safeBottomInsets=WindowInsets.displayCutout.union(WindowInsets.waterfall).union(WindowInsets.navigationBars)

    Box(Modifier.fillMaxSize()){
        // 1. Full-viewport voxel confetti blooming freely across the live 3D world
        if(!confettiFinished){
            NativeCelebrationBurst(burst,visible&&!dismissing,banner=false,glassTransparency=glassTransparency){
                confettiFinished=true
            }
        }

        // 2. Floating in-world Liquid Glass Celebration Plaque anchored gently at bottom
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(safeBottomInsets)
                .padding(horizontal=16.dp,vertical=14.dp)
                .widthIn(max=420.dp)
                .fillMaxWidth()
                .testTag("milestone-celebration-plaque")
                .semantics{liveRegion=LiveRegionMode.Polite}
                .graphicsLayer{
                    val p=progress.value
                    val drag=dragOffset.value
                    val dragFade=(1f-drag/(swipeThresholdPx*2.6f)).coerceIn(0.35f,1f)
                    alpha=p*dragFade
                    translationY=(1f-p)*28.dp.toPx()+drag
                    val s=0.97f+0.03f*p
                    scaleX=s;scaleY=s
                }
                .pointerInput(dismissing){
                    if(dismissing)return@pointerInput
                    detectVerticalDragGestures(
                        onVerticalDrag={_,dragAmount->
                            val next=(dragOffset.value+dragAmount).coerceAtLeast(0f)
                            scope.launch{dragOffset.snapTo(next)}
                        },
                        onDragEnd={
                            if(dragOffset.value>=swipeThresholdPx){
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
            NativeGlass(
                transparency=glassTransparency,
                modifier=Modifier.fillMaxWidth(),
                weatherEnabled=false,
                gpuSampling=true,
                goalReached=goal,
            ){
                val colors=MaterialTheme.colorScheme
                val dark=colors.background.luminance()<.5f
                val lightGlassInk=LocalNativeGlassLightInk.current?:dark
                val liveGlass=LocalNativeGlassLive.current
                val phase=rememberGildedPhase(visible&&!dismissing)
                val accentInk=if(goal)gildedLiveGlassInk(lightGlassInk,liveGlass)else if(lightGlassInk)Color(0xff84e0a8)else Color(0xff256244)
                val frameBorder=if(goal)NativePalette.goalGlassBorder(lightGlassInk||liveGlass)else if(lightGlassInk)Color(0x52ffffff)else Color(0x44151715)
                val bracketColor=if(goal)(if(lightGlassInk||liveGlass)NativePalette.goalGoldBright(true)else NativePalette.goalGoldDeep(false))else accentInk
                val badgeBg=if(goal)NativePalette.goalGlassTint(lightGlassInk||liveGlass)else accentInk.copy(alpha=if(lightGlassInk)0.16f else 0.10f)

                Box(Modifier.fillMaxWidth().border(1.dp,frameBorder)){
                    // Architectural 4-corner voxel brackets echoing Gallery framing
                    Canvas(Modifier.matchParentSize()){
                        val len=6.dp.toPx()
                        val t=1.5.dp.toPx()
                        val col=bracketColor.copy(alpha=0.82f)
                        // Top-left
                        drawRect(col,Offset.Zero,Size(len,t))
                        drawRect(col,Offset.Zero,Size(t,len))
                        // Top-right
                        drawRect(col,Offset(size.width-len,0f),Size(len,t))
                        drawRect(col,Offset(size.width-t,0f),Size(t,len))
                        // Bottom-left
                        drawRect(col,Offset(0f,size.height-t),Size(len,t))
                        drawRect(col,Offset(0f,size.height-len),Size(t,len))
                        // Bottom-right
                        drawRect(col,Offset(size.width-len,size.height-t),Size(len,t))
                        drawRect(col,Offset(size.width-t,size.height-len),Size(t,len))
                    }

                    Column(
                        Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=14.dp),
                        verticalArrangement=Arrangement.spacedBy(12.dp),
                    ){
                        // Quiet centered swipe indicator hairline
                        Box(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .size(width=28.dp,height=2.dp)
                                .background(LocalContentColor.current.copy(alpha=0.26f)),
                        )

                        // Header: Pixel Emblem + Editorial Title & Subtitle + Metric Seal
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp),
                        ){
                            Box(
                                Modifier
                                    .size(42.dp)
                                    .background(badgeBg)
                                    .border(1.dp,accentInk.copy(alpha=0.55f)),
                                contentAlignment=Alignment.Center,
                            ){
                                if(goal){
                                    PixelSparkleGlyph(Modifier.size(22.dp),accentInk,phase.value,!ui.reduceMotion)
                                }else{
                                    PixelGlyph("cube",Modifier.size(22.dp),accentInk)
                                }
                            }
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                if(goal){
                                    val brush=gildedTextBrush(phase.value,dark,onGlass=true,lightGlassInk=lightGlassInk,animated=!ui.reduceMotion,widthPx=440f,liveGlass=liveGlass)
                                    Text(
                                        title,
                                        style=MaterialTheme.typography.titleLarge.copy(brush=brush,shadow=gildedTextShadow(true,lightGlassInk,liveGlass)),
                                        maxLines=1,
                                        overflow=TextOverflow.Ellipsis,
                                    )
                                }else{
                                    Text(
                                        title,
                                        style=MaterialTheme.typography.titleLarge,
                                        color=LocalContentColor.current,
                                        maxLines=1,
                                        overflow=TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    subtitle,
                                    style=MaterialTheme.typography.bodySmall,
                                    color=LocalContentColor.current.copy(alpha=0.78f),
                                    maxLines=2,
                                )
                            }
                            if(goal&&target!=null&&target.target>0){
                                GildedGoalSeal(
                                    label=ui.text("{0} / {1} 轮",target.completed,target.target),
                                    dark=dark,
                                    onGlass=true,
                                    lightGlassInk=lightGlassInk,
                                    phase=phase.value,
                                    animated=!ui.reduceMotion,
                                )
                            }
                        }

                        // Body: Goal gilded progress bar OR completed building nameplate
                        if(goal&&target!=null&&target.target>0){
                            FormalProgress(
                                value=target.completed,
                                max=target.target,
                                segments=target.target.coerceIn(1,20),
                                height=4.dp,
                                fill=if(lightGlassInk)NativePalette.goalGold(true)else NativePalette.goalGoldDeep(false),
                                gilded=true,
                            )
                        }
                        burst.completion?.let{completed->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(LocalContentColor.current.copy(alpha=if(lightGlassInk)0.08f else 0.05f))
                                    .border(1.dp,LocalContentColor.current.copy(alpha=0.14f))
                                    .padding(horizontal=12.dp,vertical=9.dp),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(8.dp),
                            ){
                                PixelGlyph(if(completed.habit)"repeat"else"flag",Modifier.size(15.dp),accentInk)
                                Text(
                                    completed.title,
                                    Modifier.weight(1f),
                                    style=MaterialTheme.typography.titleMedium,
                                    color=LocalContentColor.current,
                                    maxLines=1,
                                    overflow=TextOverflow.Ellipsis,
                                )
                                NativeText("100%",NativeTextRole.CAPTION,color=accentInk,accent=true)
                            }
                        }

                        // Action CTA harmonized with Liquid Glass
                        if(goal){
                            NativeAction(
                                label=action,
                                onClick={dismissing=true},
                                modifier=Modifier.fillMaxWidth(),
                                icon="check",
                                tag="DAILY GOAL",
                                goalReached=true,
                            )
                        }else{
                            FormalGlassAction(
                                label=action,
                                onClick={dismissing=true},
                                modifier=Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun NativeCelebrationBurst(
    burst:CelebrationBurst,
    active:Boolean,
    banner:Boolean=true,
    glassTransparency:Int=100,
    onFinished:()->Unit,
){
    val ui=LocalNativeUi.current;val kind=burst.kind
    val context=LocalContext.current
    val isGoal=kind==CelebrationKind.GOAL||kind==CelebrationKind.GOAL_PREVIEW
    val duration=if(ui.reduceMotion)1200 else CelebrationFrames.DURATION_MS
    val timeline=remember{CelebrationTimeline()}
    var elapsed by remember{mutableLongStateOf(0L)}
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(burst.serial,active){
        if(active&&banner&&kind in setOf(CelebrationKind.BUILDING,CelebrationKind.GOAL,CelebrationKind.BIRTHDAY,CelebrationKind.ACHIEVEMENT)){
            if(isGoal)NativeTactileAudio.goalChime(context)else NativeTactileAudio.chime(context)
        }
    }
    LaunchedEffect(active,duration){
        if(active){
            try{
                while(elapsed<duration)withFrameNanos{elapsed=timeline.frame(it)}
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
    val colorsScheme=MaterialTheme.colorScheme
    val backdrop=LocalNativeBackdrop.current
    val useGlassBanner=backdrop!=null&&!ui.reduceTransparency
    Box(Modifier.fillMaxSize().semantics{contentDescription=announcement;liveRegion=LiveRegionMode.Polite}){
        if(!ui.reduceMotion){
            val confettiColors=remember(isGoal){
                if(isGoal)listOf(0xffe9bc62L,0xffffdc85L,0xffc99330L,0xff6fce96L,0xff256244L,0xfffff4cfL).map(::Color)
                else listOf(0xff256244L,0xff6fce96L,0xffe9bc62L,0xffd46b5cL,0xff73b2c8L,0xfff6f5f1L).map(::Color)
            }
            Canvas(Modifier.fillMaxSize()){
                CelebrationFrames.frame(kind,elapsed,size.width/density,size.height/density).forEach{pixel->
                    val w=if(pixel.turn%2==0)pixel.width else pixel.height;val h=if(pixel.turn%2==0)pixel.height else pixel.width
                    drawRect(confettiColors[pixel.color],Offset(pixel.x*density,pixel.y*density),Size(w*density,h*density))
                }
            }
        }
        // Floating top celebration plate (Liquid Glass over 3D world; Gallery plate fallback)
        if(banner&&kind!=CelebrationKind.ACHIEVEMENT){
            val enterFrac=(elapsed/360f).coerceIn(0f,1f)
            val exitFrac=((duration-elapsed)/360f).coerceIn(0f,1f)
            val toastAlpha=if(ui.reduceMotion)1f else minOf(enterFrac,exitFrac)
            val toastHolder=Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal=20.dp,vertical=12.dp)
                .widthIn(max=420.dp)
                .fillMaxWidth()
                .graphicsLayer{alpha=toastAlpha}
            if(useGlassBanner){
                NativeGlass(
                    transparency=glassTransparency,
                    modifier=toastHolder,
                    weatherEnabled=false,
                    gpuSampling=true,
                    goalReached=isGoal,
                ){
                    val lightInk=LocalNativeGlassLightInk.current?:(colorsScheme.background.luminance()<.5f)
                    val accent=if(isGoal)NativePalette.goalGlassInk(lightInk)else if(lightInk)Color(0xff84e0a8)else Color(0xff256244)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp,if(isGoal)NativePalette.goalGlassBorder(lightInk)else LocalContentColor.current.copy(alpha=0.22f))
                            .padding(horizontal=16.dp,vertical=12.dp),
                        verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp),
                    ){
                        if(isGoal)PixelSparkleGlyph(Modifier.size(16.dp),accent)
                        else Box(Modifier.size(7.dp).background(accent))
                        Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
                            Text(announcement,style=MaterialTheme.typography.bodyMedium,color=LocalContentColor.current)
                            Text(subtitle,style=MaterialTheme.typography.bodySmall,color=LocalContentColor.current.copy(alpha=0.76f))
                        }
                    }
                }
            }else{
                Row(
                    toastHolder
                        .background(colorsScheme.inverseSurface.copy(alpha=0.95f))
                        .padding(horizontal=16.dp,vertical=12.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp),
                ){
                    if(isGoal)PixelSparkleGlyph(Modifier.size(14.dp),NativePalette.goalGold(true))
                    else Box(Modifier.size(7.dp).background(colorsScheme.primary))
                    Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
                        Text(announcement,style=MaterialTheme.typography.bodyMedium,color=colorsScheme.inverseOnSurface)
                        Text(subtitle,style=MaterialTheme.typography.bodySmall,color=colorsScheme.inverseOnSurface.copy(alpha=0.72f))
                    }
                }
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
