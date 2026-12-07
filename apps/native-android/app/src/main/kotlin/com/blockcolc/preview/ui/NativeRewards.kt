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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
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
    val confettiTimeline=remember{CelebrationTimeline()}
    val confettiElapsed=remember{mutableLongStateOf(0L)}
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
                dragOffset.snapTo(0f)
                if(ui.reduceMotion)unfold.snapTo(1f)
                else unfold.animateTo(1f,tween(360,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
            }
            else->{
                unfold.snapTo(0f)
                dragOffset.snapTo(0f)
            }
        }
    }
    if(!visible&&!dismissing)return

    BackHandler(enabled=visible&&!dismissing){dismissing=true}

    val swipeThresholdPx=with(density){36.dp.toPx()}
    val maxDragPx=swipeThresholdPx*2.8f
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
                timeline=confettiTimeline,
                elapsedState=confettiElapsed,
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
                    var dragY=0f
                    detectVerticalDragGestures(
                        onDragStart={dragY=dragOffset.value},
                        onVerticalDrag={_,dragAmount->
                            dragY=(dragY+dragAmount).coerceIn(-maxDragPx,0f)
                            val targetY=dragY
                            scope.launch{dragOffset.snapTo(targetY)}
                        },
                        onDragEnd={
                            if(-dragY>=swipeThresholdPx){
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
                style=if(goal)CelebrationPlateStyle.GOAL else CelebrationPlateStyle.BUILDING,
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

private enum class CelebrationPlateStyle { BUILDING, GOAL, ACHIEVEMENT }

private const val ACHIEVEMENT_CELEBRATION_DURATION_MS = 3800L

@Composable private fun CelebrationTopPlate(
    minimal:Boolean,
    style:CelebrationPlateStyle,
    title:String,
    subtitle:String,
    glassTransparency:Int,
    active:Boolean,
    eyebrow:String? = null,
    detailLine:String? = null,
    sealLabel:String? = null,
    target:DailyTarget? = null,
    completionBadge:String? = null,
    actionLabel:String? = null,
    actionPending:Boolean = false,
    onAction:(()->Unit)? = null,
    errorMessage:String? = null,
    secondaryActionLabel:String? = null,
    onSecondaryAction:(()->Unit)? = null,
){
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.5f
    val backdrop=LocalNativeBackdrop.current
    val useGlass=minimal&&backdrop!=null&&!ui.reduceTransparency
    val goal=style==CelebrationPlateStyle.GOAL
    val achievement=style==CelebrationPlateStyle.ACHIEVEMENT
    val phase=rememberGildedPhase((goal||achievement)&&active)

    @Composable fun plateContent(onGlass:Boolean){
        val lightInk=if(onGlass)(LocalNativeGlassLightInk.current?:dark)else dark
        val liveGlass=onGlass&&LocalNativeGlassLive.current
        val accentInk=when{
            goal&&onGlass->gildedLiveGlassInk(lightInk,liveGlass)
            goal->NativePalette.goalText(dark)
            achievement&&onGlass->if(lightInk||liveGlass)NativePalette.achievementGlassInk(true)else NativePalette.achievementGlassInk(false)
            achievement->NativePalette.achievementInk(dark)
            onGlass->if(lightInk)Color(0xff84e0a8)else Color(0xff256244)
            else->colors.primary
        }
        val frameBorder=when{
            goal&&onGlass->NativePalette.goalGlassBorder(lightInk||liveGlass)
            goal->NativePalette.goalBorder(dark)
            achievement&&onGlass->NativePalette.achievementGlassBorder(lightInk||liveGlass)
            achievement->NativePalette.achievementBorder(dark)
            onGlass->if(lightInk)Color(0x52ffffff)else Color(0x44151715)
            else->colors.outlineVariant
        }
        val bracketColor=when{
            goal->if(onGlass&&(lightInk||liveGlass))NativePalette.goalGoldBright(true)else NativePalette.goalGoldDeep(dark)
            achievement->if(onGlass&&(lightInk||liveGlass))NativePalette.achievementBright(true)else NativePalette.achievementDeep(dark)
            else->accentInk
        }
        val starStudColor=if(onGlass&&(lightInk||liveGlass))NativePalette.goalGoldBright(true)else NativePalette.goalGoldDeep(dark)
        val badgeBg=when{
            goal&&onGlass->NativePalette.goalGlassTint(lightInk||liveGlass)
            goal->NativePalette.goalTint(dark)
            achievement&&onGlass->NativePalette.achievementGlassTint(lightInk||liveGlass)
            achievement->NativePalette.achievementTint(dark)
            onGlass->accentInk.copy(alpha=if(lightInk)0.16f else 0.10f)
            else->colors.primary.copy(alpha=if(dark)0.16f else 0.10f)
        }
        val primaryInk=if(onGlass)LocalContentColor.current else colors.onBackground
        val secondaryInk=if(onGlass)LocalContentColor.current.copy(alpha=0.78f)else colors.onSurfaceVariant
        val errorInk=if(onGlass&&lightInk)Color(0xffffb4ab)else colors.error

        Box(Modifier.fillMaxWidth().border(1.dp,frameBorder)){
            // Crisp 4-corner architectural brackets echoing Gallery framing;
            // achievements add stepped inner antique-gold studs & a center-out starlight rim sweep.
            Canvas(Modifier.matchParentSize()){
                val len=(if(achievement)6.dp else 5.dp).toPx()
                val t=1.5.dp.toPx()
                val col=bracketColor.copy(alpha=0.88f)
                drawRect(col,Offset.Zero,Size(len,t))
                drawRect(col,Offset.Zero,Size(t,len))
                drawRect(col,Offset(size.width-len,0f),Size(len,t))
                drawRect(col,Offset(size.width-t,0f),Size(t,len))
                drawRect(col,Offset(0f,size.height-t),Size(len,t))
                drawRect(col,Offset(0f,size.height-len),Size(t,len))
                drawRect(col,Offset(size.width-len,size.height-t),Size(len,t))
                drawRect(col,Offset(size.width-t,size.height-len),Size(t,len))
                if(achievement){
                    val inset=3.5.dp.toPx()
                    val stud=2.dp.toPx()
                    val studAlpha=if(!ui.reduceMotion&&active)0.45f+0.45f*gildedPulse(phase.value)else 0.72f
                    val studPaint=starStudColor.copy(alpha=studAlpha)
                    drawRect(studPaint,Offset(inset,inset),Size(stud,stud))
                    drawRect(studPaint,Offset(size.width-inset-stud,inset),Size(stud,stud))
                    drawRect(studPaint,Offset(inset,size.height-inset-stud),Size(stud,stud))
                    drawRect(studPaint,Offset(size.width-inset-stud,size.height-inset-stud),Size(stud,stud))
                    // Subtle center-out porcelain-azure & ivory starlight rim sweep
                    val halfW=size.width*0.5f
                    val sweepFrac=if(!ui.reduceMotion&&active)gildedSweepFraction(phase.value)else 0.55f
                    if(sweepFrac!=null){
                        val reach=(halfW*0.18f+halfW*0.82f*sweepFrac).coerceAtLeast(1f)
                        val crestAlpha=if(!ui.reduceMotion&&active)(sin(sweepFrac*PI).toFloat().coerceIn(0f,1f)*0.78f)else 0.32f
                        val rimPeak=if(dark||lightInk)Color(0xffedf6fc)else NativePalette.achievementInk(false)
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent,rimPeak.copy(alpha=crestAlpha),NativePalette.goalGoldBright(dark).copy(alpha=crestAlpha),rimPeak.copy(alpha=crestAlpha),Color.Transparent),
                                startX=halfW-reach,
                                endX=halfW+reach,
                            ),
                            topLeft=Offset.Zero,
                            size=Size(size.width,t),
                        )
                    }
                }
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
                            .border(1.dp,accentInk.copy(alpha=0.56f)),
                        contentAlignment=Alignment.Center,
                    ){
                        if(achievement){
                            Canvas(Modifier.matchParentSize()){
                                val dot=1.5.dp.toPx()
                                val pad=2.5.dp.toPx()
                                val pulseA=if(!ui.reduceMotion&&active)gildedPulse(phase.value)else 0.65f
                                val pulseB=1f-pulseA*0.65f
                                val cA=starStudColor.copy(alpha=0.28f+0.62f*pulseA)
                                val cB=accentInk.copy(alpha=0.28f+0.55f*pulseB)
                                drawRect(cA,Offset(pad,pad),Size(dot,dot))
                                drawRect(cA,Offset(size.width-pad-dot,size.height-pad-dot),Size(dot,dot))
                                drawRect(cB,Offset(size.width-pad-dot,pad),Size(dot,dot))
                                drawRect(cB,Offset(pad,size.height-pad-dot),Size(dot,dot))
                            }
                            PixelGlyph("trophy",Modifier.size(18.dp),accentInk)
                        }else if(goal){
                            PixelSparkleGlyph(Modifier.size(18.dp),accentInk,phase.value,!ui.reduceMotion)
                        }else{
                            PixelGlyph("cube",Modifier.size(18.dp),accentInk)
                        }
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                        if(eyebrow!=null){
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                Text(
                                    eyebrow,
                                    style=MaterialTheme.typography.labelSmall,
                                    color=accentInk,
                                    maxLines=1,
                                    overflow=TextOverflow.Ellipsis,
                                )
                                if(sealLabel!=null){
                                    Box(
                                        Modifier
                                            .background(badgeBg)
                                            .border(1.dp,accentInk.copy(alpha=0.45f))
                                            .padding(horizontal=5.dp,vertical=1.dp),
                                    ){
                                        Text(sealLabel,style=MaterialTheme.typography.labelSmall,color=accentInk,maxLines=1)
                                    }
                                }
                            }
                        }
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
                        if(subtitle.isNotEmpty()){
                            Text(
                                subtitle,
                                style=MaterialTheme.typography.bodySmall,
                                color=secondaryInk,
                                maxLines=2,
                                overflow=TextOverflow.Ellipsis,
                            )
                        }
                        if(detailLine!=null){
                            Row(
                                modifier=Modifier.padding(top=2.dp),
                                verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(5.dp),
                            ){
                                Canvas(Modifier.size(6.dp)){
                                    val c=size.minDimension/2f
                                    val p=size.minDimension/3f
                                    drawRect(starStudColor,Offset(c-p*0.5f,0f),Size(p,size.minDimension))
                                    drawRect(starStudColor,Offset(0f,c-p*0.5f),Size(size.minDimension,p))
                                }
                                Text(
                                    detailLine,
                                    style=MaterialTheme.typography.labelSmall,
                                    color=accentInk,
                                    maxLines=1,
                                    overflow=TextOverflow.Ellipsis,
                                )
                            }
                        }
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
                                .clickable(enabled=!actionPending,role=Role.Button,onClick=onAction)
                                .padding(horizontal=10.dp,vertical=6.dp),
                            contentAlignment=Alignment.Center,
                        ){
                            if(actionPending)NativeBusy(Modifier.size(14.dp))
                            else NativeText(actionLabel,NativeTextRole.CAPTION,color=accentInk,accent=true,maxLines=1)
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
                if(errorMessage!=null){
                    Row(
                        Modifier.fillMaxWidth().padding(top=2.dp),
                        verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(10.dp),
                    ){
                        Text(errorMessage,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=errorInk)
                        if(secondaryActionLabel!=null&&onSecondaryAction!=null&&!actionPending){
                            Box(
                                Modifier
                                    .border(1.dp,frameBorder)
                                    .clickable(role=Role.Button,onClick=onSecondaryAction)
                                    .padding(horizontal=8.dp,vertical=4.dp),
                            ){
                                NativeText(secondaryActionLabel,NativeTextRole.CAPTION,color=secondaryInk,accent=true,maxLines=1)
                            }
                        }
                    }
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

private data class StarburstSpec(
    val delaySec:Double,
    val cx:Float,
    val cy:Float,
    val radiusDp:Float,
    val rays:Int,
    val innerRays:Int,
    val primaryColor:Int,
    val secondaryColor:Int,
    val innerColor:Int,
    val rotOffset:Double,
)

private val ACHIEVEMENT_STARBURSTS = listOf(
    StarburstSpec(0.04, 0.24f, 0.27f, 118f, 18, 10, 0, 2, 3, 0.15),
    StarburstSpec(0.36, 0.76f, 0.24f, 110f, 16, 10, 1, 5, 4, 0.42),
    StarburstSpec(0.72, 0.50f, 0.36f, 142f, 22, 12, 1, 3, 5, 0.08),
    StarburstSpec(1.18, 0.33f, 0.43f, 78f, 12, 0, 3, 5, 3, 0.28),
    StarburstSpec(1.44, 0.69f, 0.40f, 74f, 12, 0, 0, 4, 2, 0.55),
)

/** Distinct crisp voxel starburst fireworks + expanding pixel diamond halo rings
 * + floating 4-point constellation glints for Achievement unlocks. */
private fun DrawScope.drawAchievementFireworks(elapsedMs:Long,dark:Boolean){
    if(elapsedMs<0L||elapsedMs>ACHIEVEMENT_CELEBRATION_DURATION_MS||size.width<=0f||size.height<=0f)return
    val palette=if(dark){
        listOf(
            Color(0xff5b99bf), // deep celadon azure
            Color(0xff8bc8ec), // bright sky porcelain
            Color(0xffcde8f8), // pale ice starlight
            Color(0xffe6d8b3), // matte champagne gold
            Color(0xffe0a184), // muted terracotta copper
            Color(0xfffaf7ee), // crisp ivory spark
        )
    }else{
        listOf(
            Color(0xff2b5978), // kiln porcelain indigo
            Color(0xff4680a6), // glazed slate blue
            Color(0xff84b8d8), // morning azure tint
            Color(0xffb89c5e), // antique champagne bronze
            Color(0xffc97d5e), // muted terracotta rose
            Color(0xfff7f3e8), // gallery ivory glint
        )
    }
    val d=density
    val unit=maxOf(1f,floor(d))
    fun snap(v:Float)=floor(v/unit)*unit
    fun pixelSquare(cx:Float,cy:Float,sideDp:Float,color:Color,alpha:Float){
        if(alpha<=0.02f)return
        val s=maxOf(unit,snap(sideDp*d))
        val half=s*0.5f
        val x=snap(cx-half);val y=snap(cy-half)
        if(x+s<0f||x>size.width||y+s<0f||y>size.height)return
        drawRect(color.copy(alpha=alpha.coerceIn(0f,1f)),Offset(x,y),Size(s,s))
    }
    fun pixelCross(cx:Float,cy:Float,armDp:Float,thickDp:Float,color:Color,alpha:Float){
        if(alpha<=0.02f)return
        val arm=maxOf(unit*2f,snap(armDp*d))
        val th=maxOf(unit,snap(thickDp*d))
        val col=color.copy(alpha=alpha.coerceIn(0f,1f))
        drawRect(col,Offset(snap(cx-th*0.5f),snap(cy-arm)),Size(th,arm*2f))
        drawRect(col,Offset(snap(cx-arm),snap(cy-th*0.5f)),Size(arm*2f,th))
    }

    val sec=elapsedMs/1000.0
    val scaleFit=(minOf(size.width,size.height)/(390f*d)).coerceIn(0.68f,1.25f)

    // 1. Staggered radial voxel starburst shells with drag, comet trails & diamond halo rings
    ACHIEVEMENT_STARBURSTS.forEachIndexed{burstIdx,spec->
        val dt=sec-spec.delaySec
        if(dt<0.0||dt>2.18)return@forEachIndexed
        val ox=size.width*spec.cx
        val oy=size.height*spec.cy
        val maxR=spec.radiusDp*scaleFit*d

        // Core ignition 4-point star flash
        if(dt<0.24){
            val fp=(dt/0.24).toFloat()
            val flashArm=(15f*(1f-fp*0.65f))*scaleFit
            val flashAlpha=(1f-fp).pow(1.4f)*0.92f
            pixelCross(ox,oy,flashArm,2.4f,palette[5],flashAlpha)
            pixelSquare(ox,oy,5.5f*(1f-fp*0.4f),palette[spec.innerColor],flashAlpha)
        }

        // Expanding pixel-stepped diamond shock ring (|dx| + |dy| = ringR)
        if(dt<0.74){
            val rp=(dt/0.74).toFloat()
            val ease=1f-(1f-rp).pow(3f)
            val ringR=maxR*(0.16f+0.78f*ease)
            val ringAlpha=(1f-rp).pow(1.5f)*0.78f
            val ticks=if(spec.rays>=18)24 else 16
            val ringCol=palette[spec.primaryColor]
            for(k in 0 until ticks){
                val u=k.toFloat()/ticks.toFloat()*4f
                val side=u.toInt().coerceIn(0,3)
                val f=u-side
                val dx=when(side){0->f;1->1f-f;2->-f;else->f-1f}
                val dy=when(side){0->f-1f;1->f;2->1f-f;else->-f}
                pixelSquare(ox+dx*ringR,oy+dy*ringR,if(k%2==0)3.4f else 2.5f,if(k%4==0)palette[5]else ringCol,ringAlpha)
            }
        }

        // Outer radial voxel rays with exponential air-drag deceleration & 3-segment fading trails
        val baseFade=when{
            dt<0.12->(dt/0.12).toFloat()
            dt<1.05->1f
            else->(1.0-(dt-1.05)/1.08).toFloat().coerceIn(0f,1f).pow(1.45f)
        }
        val stepAngle=2.0*PI/spec.rays
        for(i in 0 until spec.rays){
            val hash=((i*19+burstIdx*31+7)%13)/12.0
            val angle=spec.rotOffset+i*stepAngle+(hash-0.5)*0.09
            val speedScale=(0.84+hash*0.30).toFloat()
            val ca=cos(angle).toFloat();val sa=sin(angle).toFloat()
            val col=palette[if(i%3==0)spec.secondaryColor else spec.primaryColor]
            val twinkle=if(dt>0.92)(0.58+0.42*cos(dt*18.0+i*2.3+burstIdx)).toFloat()else 1f
            val headAlpha=baseFade*twinkle

            // Comet tail (3 shrinking voxel cubes tracing the exact drag + gravity curve)
            for(step in 3 downTo 1){
                val td=dt-step*0.052
                if(td<=0.0)continue
                val tDrag=(1.0-exp(-2.85*td)).toFloat()
                val tGrav=(32.0*td*td).toFloat()*d
                val tx=ox+ca*maxR*speedScale*tDrag
                val ty=oy+sa*maxR*speedScale*tDrag+tGrav
                val tSize=when(step){1->3.2f;2->2.3f;else->1.6f}
                val tAlpha=headAlpha*(0.52f-step*0.13f)
                pixelSquare(tx,ty,tSize,col,tAlpha)
            }
            val drag=(1.0-exp(-2.85*dt)).toFloat()
            val grav=(32.0*dt*dt).toFloat()*d
            val hx=ox+ca*maxR*speedScale*drag
            val hy=oy+sa*maxR*speedScale*drag+grav
            val headSize=if(i%4==0)5.6f else 4.5f
            pixelSquare(hx,hy,headSize,col,headAlpha)
            if(dt<0.78&&i%3==0){
                pixelSquare(hx,hy,2.5f,palette[5],headAlpha*0.86f)
            }
        }

        // Inner counter-phase champagne / terracotta chrysanthemum crown
        if(spec.innerRays>0&&dt<1.68){
            val iFade=when{
                dt<0.10->(dt/0.10).toFloat()
                dt<0.78->1f
                else->(1.0-(dt-0.78)/0.90).toFloat().coerceIn(0f,1f).pow(1.4f)
            }
            val iStep=2.0*PI/spec.innerRays
            val iMaxR=maxR*0.54f
            val iDrag=(1.0-exp(-3.45*dt)).toFloat()
            val iGrav=(22.0*dt*dt).toFloat()*d
            for(j in 0 until spec.innerRays){
                val ang=spec.rotOffset+iStep*(j+0.5)
                val jitter=0.90f+((j*11+burstIdx*5)%7)/35f
                val ix=ox+cos(ang).toFloat()*iMaxR*jitter*iDrag
                val iy=oy+sin(ang).toFloat()*iMaxR*jitter*iDrag+iGrav
                val tw=(0.65+0.35*sin(dt*22.0+j*1.9)).toFloat()
                pixelSquare(ix,iy,if(j%2==0)3.4f else 2.6f,palette[if(j%3==0)5 else spec.innerColor],iFade*tw)
            }
        }
    }

    // 2. Floating 4-point pixel constellation glints gently drifting upward
    for(g in 0 until 18){
        val seedA=((g*48271+1013)%9973)/9973.0f
        val seedB=((g*16807+5381)%9973)/9973.0f
        val startSec=0.18+seedA*1.75
        val life=1.35+(g%3)*0.22
        val gt=sec-startSec
        if(gt<0.0||gt>life)continue
        val norm=(gt/life).toFloat()
        val env=sin(norm*PI).toFloat().coerceIn(0f,1f)
        val blink=(0.55f+0.45f*abs(cos(norm*PI*2.5)).toFloat())
        val gx=size.width*(0.08f+seedB*0.84f)
        val gy=size.height*(0.14f+((g*29+13)%41)/100f)-(14f*norm*d)
        val arm=(4.5f+(g%3)*1.8f)*scaleFit*(0.7f+0.3f*env)
        val col=palette[when(g%4){0->3;1->1;2->5;else->0}]
        pixelCross(gx,gy,arm,1.7f,col,env*blink*0.82f)
    }
}

@Composable private fun NativeCelebrationBurst(
    burst:CelebrationBurst,
    active:Boolean,
    banner:Boolean=true,
    minimal:Boolean=false,
    glassTransparency:Int=100,
    timeline:CelebrationTimeline=remember(burst.serial){CelebrationTimeline()},
    elapsedState:MutableLongState=remember(burst.serial){mutableLongStateOf(0L)},
    onFinished:()->Unit,
){
    val ui=LocalNativeUi.current;val kind=burst.kind
    val context=LocalContext.current
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val isGoal=kind==CelebrationKind.GOAL||kind==CelebrationKind.GOAL_PREVIEW
    val isAchievement=kind==CelebrationKind.ACHIEVEMENT||kind==CelebrationKind.ACHIEVEMENT_PREVIEW
    val confettiDuration=when{
        ui.reduceMotion->if(isAchievement)1400L else 1200L
        isAchievement->ACHIEVEMENT_CELEBRATION_DURATION_MS
        else->CelebrationFrames.DURATION_MS.toLong()
    }
    val showTopBanner=banner&&kind!=CelebrationKind.ACHIEVEMENT
    val exitDuration=if(showTopBanner&&!ui.reduceMotion)300L else 0L
    val totalDuration=confettiDuration+exitDuration
    var sounded by remember(burst.serial){mutableStateOf(false)}
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(burst.serial,active){
        if(active&&!sounded&&banner&&kind in setOf(CelebrationKind.BUILDING,CelebrationKind.GOAL,CelebrationKind.BIRTHDAY,CelebrationKind.ACHIEVEMENT,CelebrationKind.ACHIEVEMENT_PREVIEW)){
            sounded=true
            when{
                isAchievement->NativeTactileAudio.achievementChime(context)
                isGoal->NativeTactileAudio.goalChime(context)
                else->NativeTactileAudio.chime(context)
            }
        }
    }
    LaunchedEffect(active,totalDuration,ui.reduceMotion){
        if(active){
            if(ui.reduceMotion){
                val remaining=(totalDuration-elapsedState.longValue).coerceAtLeast(0L)
                if(remaining>0L)kotlinx.coroutines.delay(remaining)
                elapsedState.longValue=totalDuration
                finish()
            }else{
                try{
                    while(elapsedState.longValue<totalDuration)withFrameNanos{elapsedState.longValue=timeline.frame(it)}
                    finish()
                }finally{timeline.pause()}
            }
        }
    }
    if(!active)return
    val announcement=ui.text(when(kind){
        CelebrationKind.BIRTHDAY->"生日快乐！小蛋糕已送到聚落。"
        CelebrationKind.BUILDING->"建筑落成！"
        CelebrationKind.GOAL->"今日目标达成！"
        CelebrationKind.ACHIEVEMENT,CelebrationKind.ACHIEVEMENT_PREVIEW->"新的成就！"
        else->"彩纸预览"
    })
    val subtitle=ui.text(when(kind){
        CelebrationKind.BIRTHDAY->"一份温暖的小蛋糕已送达"
        CelebrationKind.BUILDING->"已在聚落留下完整建筑记录"
        CelebrationKind.GOAL->"今日专注节律圆满达成"
        CelebrationKind.ACHIEVEMENT->"新陈设已自动摆放入书房"
        CelebrationKind.ACHIEVEMENT_PREVIEW->"成就解锁 · 星印烟花预览"
        else->"体素庆祝效果预览"
    })
    val safeTopInsets=WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall)
    val showParticles by remember(ui.reduceMotion,confettiDuration){derivedStateOf{!ui.reduceMotion&&elapsedState.longValue<=confettiDuration}}
    val enterEasing=remember{CubicBezierEasing(0.16f,1f,0.3f,1f)}
    fun currentReveal():Float=if(ui.reduceMotion)1f else{
        val t=elapsedState.longValue
        when{
            t<360L->enterEasing.transform((t/360f).coerceIn(0f,1f))
            t>confettiDuration->1f-FastOutSlowInEasing.transform(((t-confettiDuration)/exitDuration.coerceAtLeast(1L).toFloat()).coerceIn(0f,1f))
            else->1f
        }
    }
    Box(Modifier.fillMaxSize().semantics{contentDescription=announcement;liveRegion=LiveRegionMode.Polite}){
        if(showParticles){
            if(isAchievement){
                Canvas(Modifier.fillMaxSize().testTag("achievement-fireworks-canvas")){
                    drawAchievementFireworks(elapsedState.longValue,dark)
                }
            }else{
                val confettiColors=remember(isGoal){
                    if(isGoal)listOf(0xffdccba0L,0xffeadec0L,0xffb59f68L,0xff6fce96L,0xff256244L,0xfffaf6e8L).map(::Color)
                    else listOf(0xff256244L,0xff6fce96L,0xffdccba0L,0xffd46b5cL,0xff73b2c8L,0xfff6f5f1L).map(::Color)
                }
                Canvas(Modifier.fillMaxSize()){
                    CelebrationFrames.frame(kind,elapsedState.longValue,size.width/density,size.height/density).forEach{pixel->
                        val w=if(pixel.turn%2==0)pixel.width else pixel.height;val h=if(pixel.turn%2==0)pixel.height else pixel.width
                        drawRect(confettiColors[pixel.color],Offset(pixel.x*density,pixel.y*density),Size(w*density,h*density))
                    }
                }
            }
        }
        // Top-only celebration plate: top-to-bottom unfold on enter, bottom-to-top fold after effect completes
        if(showTopBanner){
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(safeTopInsets)
                    .padding(horizontal=16.dp,vertical=10.dp)
                    .widthIn(max=420.dp)
                    .fillMaxWidth()
                    .graphicsLayer{alpha=currentReveal()}
                    .clipToBounds()
                    .layout{measurable,constraints->
                        val placeable=measurable.measure(constraints)
                        val shown=(placeable.height*currentReveal()).roundToInt().coerceAtLeast(0)
                        layout(placeable.width,shown){
                            placeable.place(0,shown-placeable.height)
                        }
                    },
            ){
                CelebrationTopPlate(
                    minimal=minimal,
                    style=when{
                        isAchievement->CelebrationPlateStyle.ACHIEVEMENT
                        isGoal->CelebrationPlateStyle.GOAL
                        else->CelebrationPlateStyle.BUILDING
                    },
                    eyebrow=if(isAchievement)ui.text("新的成就")else null,
                    title=if(isAchievement)ui.text("新的成就！")else announcement,
                    subtitle=subtitle,
                    glassTransparency=glassTransparency,
                    active=active,
                )
            }
        }
    }
}

/** Non-modal top celebration banner for achievement unlocks, matching the Daily
 * Goal & Building Completion plaque with a distinct porcelain-indigo starburst
 * fireworks celebration. Local durable receipts still gate acknowledgement: a
 * failed write keeps the banner visible and retryable with no silent drop. */
@Composable fun NativeAchievementUnlock(
    entries:List<AchievementProgress>,
    runtime:AchievementReceiptActions,
    canPresent:Boolean=true,
    includeHistorical:Boolean=true,
    eligible:Set<String> = emptySet(),
    minimal:Boolean=false,
    glassTransparency:Int=100,
){
    val ui=LocalNativeUi.current
    val context=LocalContext.current
    val density=LocalDensity.current
    val scope=rememberCoroutineScope()
    var seen by remember(runtime){mutableStateOf<Set<String>?>(null)}
    var loading by remember(runtime){mutableStateOf(false)};var saving by remember(runtime){mutableStateOf(false)}
    var error by remember(runtime){mutableStateOf(false)}
    var deferredIds by remember(runtime){mutableStateOf<Set<String>>(emptySet())}
    var heldBatch by remember(runtime){mutableStateOf<List<AchievementProgress>>(emptyList())}
    var foldingOut by remember(runtime){mutableStateOf(false)}
    val unfold=remember(runtime){Animatable(if(ui.reduceMotion)1f else 0f)}
    val dragOffset=remember(runtime){Animatable(0f)}
    val alive=remember(runtime){java.util.concurrent.atomic.AtomicBoolean(true)}
    DisposableEffect(runtime){onDispose{alive.set(false)}}
    fun read(){if(loading)return;loading=true;error=false;runtime.readAchievementReceipts{value,failed->if(alive.get()){loading=false;seen=value;error=failed||value==null}}}
    LaunchedEffect(runtime){read()}
    val pending=seen?.let{known->entries.filter{it.unlocked&&it.definition.id !in known&&(includeHistorical||it.definition.id in eligible)}}.orEmpty()
    val deferred=pending.isNotEmpty()&&pending.all{it.definition.id in deferredIds}
    val liveBatch=if(canPresent&&pending.isNotEmpty()&&!deferred)pending else emptyList()

    LaunchedEffect(error){
        if(error&&dragOffset.value!=0f){
            dragOffset.animateTo(0f,spring(dampingRatio=0.75f,stiffness=520f))
        }
    }

    // Keep the outgoing batch mounted briefly during bottom-to-top fold exit
    // after a verified receipt write; snap away immediately when tab/host hides.
    LaunchedEffect(canPresent,liveBatch,ui.reduceMotion){
        if(!canPresent){
            foldingOut=false
            heldBatch=emptyList()
            unfold.snapTo(0f)
            dragOffset.snapTo(0f)
        }else if(liveBatch.isNotEmpty()){
            foldingOut=false
            heldBatch=liveBatch
            dragOffset.snapTo(0f)
            if(ui.reduceMotion)unfold.snapTo(1f)
            else unfold.animateTo(1f,tween(360,easing=CubicBezierEasing(0.16f,1f,0.3f,1f)))
        }else if(heldBatch.isNotEmpty()){
            foldingOut=true
            if(!ui.reduceMotion)unfold.animateTo(0f,tween(280,easing=FastOutSlowInEasing))
            heldBatch=emptyList()
            foldingOut=false
            dragOffset.snapTo(0f)
        }
    }

    val safeTopInsets=WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall)

    if(includeHistorical&&canPresent&&error&&(seen==null||deferred)&&heldBatch.isEmpty()){
        Box(Modifier.fillMaxSize()){
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(safeTopInsets)
                    .padding(horizontal=16.dp,vertical=10.dp)
                    .widthIn(max=420.dp)
                    .fillMaxWidth(),
            ){
                CelebrationTopPlate(
                    minimal=minimal,
                    style=CelebrationPlateStyle.ACHIEVEMENT,
                    eyebrow=ui.text("新的成就"),
                    title=ui.text(if(seen==null)"成就展示回执读取失败，请重试。" else "展示回执未保存，请重试。"),
                    subtitle="",
                    glassTransparency=glassTransparency,
                    active=false,
                    actionLabel=ui.text("重试"),
                    actionPending=loading,
                    onAction={if(seen==null)read()else deferredIds=emptySet()},
                )
            }
        }
        return
    }

    val batch=heldBatch.takeIf{it.isNotEmpty()}?:return
    val batchKey=batch.joinToString("|"){it.definition.id}
    val hasFreshUnlock=batch.any{it.definition.id in eligible}
    val autoAckAllowed=batch.all{it.definition.id in eligible}
    val deferBatch={ deferredIds=deferredIds+batch.map{it.definition.id} }

    fun acknowledge(){
        if(saving||foldingOut||batch.isEmpty())return
        saving=true;error=false
        val ids=batch.map{it.definition.id}
        runtime.acknowledgeAchievements(ids){value,failed->
            if(alive.get()){
                saving=false
                if(!failed&&value!=null){seen=value;deferredIds=deferredIds-ids.toSet()}
                error=failed||value==null
            }
        }
    }

    val currentAcknowledge by rememberUpdatedState(::acknowledge)
    val currentDefer by rememberUpdatedState(deferBatch)

    var fireworksFinished by remember(batchKey){mutableStateOf(false)}
    var autoAckRequested by remember(batchKey){mutableStateOf(false)}
    var sounded by remember(batchKey){mutableStateOf(false)}
    val fireworksTimeline=remember(batchKey){CelebrationTimeline()}
    val fireworksElapsed=remember(batchKey){mutableLongStateOf(0L)}

    LaunchedEffect(batchKey,canPresent,hasFreshUnlock){
        if(canPresent&&hasFreshUnlock&&!sounded){
            NativeTactileAudio.achievementChime(context)
            sounded=true
        }
    }
    LaunchedEffect(batchKey,fireworksFinished,autoAckAllowed,canPresent,error){
        if(canPresent&&autoAckAllowed&&fireworksFinished&&!autoAckRequested&&!error&&!foldingOut){
            autoAckRequested=true
            acknowledge()
        }
    }

    BackHandler(enabled=canPresent&&!foldingOut&&!saving){
        if(error)deferBatch() else acknowledge()
    }

    val first=batch.first()
    val firstTitle=ui.text(first.definition.title)
    val firstFurnishing=RoomPresentationProjection.items.firstOrNull{it.achievementId==first.definition.id}
    val furnishingLine=firstFurnishing?.let{item->
        ui.text("解锁摆设：{0}",if(ui.language=="en")item.englishTitle else item.title)
    }
    val subtitle=if(batch.size==1)ui.text(first.definition.description)
        else ui.text("另有 {0} 项已同步解锁",batch.size-1)
    val detailLine=if(batch.size==1)furnishingLine
        else furnishingLine?:ui.text(first.definition.description)
    val sealLabel=if(batch.size>1)ui.text("{0} 项成就",batch.size)else null
    val swipeThresholdPx=with(density){36.dp.toPx()}
    val maxDragPx=swipeThresholdPx*2.8f

    Box(Modifier.fillMaxSize()){
        // 1. Distinct full-viewport voxel starburst fireworks for newly earned achievements
        if(hasFreshUnlock&&!fireworksFinished&&!foldingOut){
            key(batchKey){
                NativeCelebrationBurst(
                    burst=CelebrationBurst(1,CelebrationKind.ACHIEVEMENT),
                    active=canPresent&&!foldingOut,
                    banner=false,
                    minimal=minimal,
                    glassTransparency=glassTransparency,
                    timeline=fireworksTimeline,
                    elapsedState=fireworksElapsed,
                ){
                    fireworksFinished=true
                }
            }
        }

        // 2. Non-modal top floating plaque (touches below pass through unobstructed)
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(safeTopInsets)
                .padding(horizontal=16.dp,vertical=10.dp)
                .widthIn(max=420.dp)
                .fillMaxWidth()
                .testTag("achievement-celebration-plaque")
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
                .clickable(
                    interactionSource=remember{MutableInteractionSource()},
                    indication=null,
                    enabled=!saving&&!foldingOut&&!error,
                ){
                    acknowledge()
                }
                .pointerInput(saving,foldingOut,error){
                    if(saving||foldingOut)return@pointerInput
                    var dragY=0f
                    detectVerticalDragGestures(
                        onDragStart={dragY=dragOffset.value},
                        onVerticalDrag={_,dragAmount->
                            dragY=(dragY+dragAmount).coerceIn(-maxDragPx,0f)
                            val targetY=dragY
                            scope.launch{dragOffset.snapTo(targetY)}
                        },
                        onDragEnd={
                            if(-dragY>=swipeThresholdPx){
                                if(error)currentDefer() else currentAcknowledge()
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
                style=CelebrationPlateStyle.ACHIEVEMENT,
                eyebrow=ui.text("新的成就"),
                title=firstTitle,
                subtitle=subtitle,
                detailLine=detailLine,
                sealLabel=sealLabel,
                glassTransparency=glassTransparency,
                active=canPresent&&!foldingOut&&hasFreshUnlock&&!error,
                actionLabel=when{
                    error->ui.text("重试")
                    !autoAckAllowed||saving->ui.text("全部关闭")
                    else->null
                },
                actionPending=saving,
                onAction=if(error||!autoAckAllowed||saving)::acknowledge else null,
                errorMessage=if(error)ui.text("展示回执未保存，请重试。")else null,
                secondaryActionLabel=if(error)ui.text("稍后再试")else null,
                onSecondaryAction=if(error)deferBatch else null,
            )
        }
    }
}
