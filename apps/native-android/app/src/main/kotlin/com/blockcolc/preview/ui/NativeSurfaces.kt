package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch

internal val LocalNativeSettingsActions=staticCompositionLocalOf{false}

@Composable internal fun Modifier.nativePressMotion(interaction:MutableInteractionSource,enabled:Boolean=true):Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val reduce=LocalNativeUi.current.reduceMotion
    val progress=animateFloatAsState(if(pressed&&enabled&&!reduce)1f else 0f,
        tween(if(reduce)0 else if(pressed)65 else 120,easing=FastOutSlowInEasing),label="press-motion")
    return graphicsLayer{
        translationY=1.dp.toPx()*progress.value
    }
}

@Composable fun NativeAction(label:String,onClick:()->Unit,modifier:Modifier=Modifier,pending:Boolean=false,enabled:Boolean=true,icon:String="check",primary:Boolean=true,danger:Boolean=false,tag:String?=null,holdAccent:Boolean=false,goalReached:Boolean=false,leading:(@Composable ()->Unit)?=null){
    val colors=MaterialTheme.colorScheme
    val ui=LocalNativeUi.current
    val reduce=ui.reduceMotion
    val interaction=remember{MutableInteractionSource()}
    val pressed by interaction.collectIsPressedAsState()
    val active=LocalNativePageActive.current
    val settings=LocalNativeSettingsActions.current
    var motion by remember{mutableIntStateOf(0)}
    var acknowledged by remember{mutableIntStateOf(0)}
    val sweep=remember{Animatable(0f)}
    val lockedAccent=primary&&!danger&&(pending||holdAccent)
    val showSweep=primary&&!danger&&(enabled||lockedAccent)
    LaunchedEffect(pressed,motion,lockedAccent,showSweep,reduce,active){
        val clicked=acknowledged!=motion
        acknowledged=motion
        when {
            lockedAccent->sweep.snapTo(1f)
            !showSweep||!active->sweep.snapTo(0f)
            reduce->sweep.snapTo(if(pressed)1f else 0f)
            pressed->sweep.animateTo(1f,tween(280,easing=CubicBezierEasing(.16f,1f,.3f,1f)))
            else->{
                if(clicked){
                    sweep.animateTo(1f,tween(220,easing=CubicBezierEasing(.16f,1f,.3f,1f)))
                    kotlinx.coroutines.delay(140)
                }
                if(sweep.value>0f)sweep.animateTo(0f,tween(260,easing=FastOutSlowInEasing))
            }
        }
    }
    val visualEnabled=enabled||lockedAccent
    val gold=goalReached&&primary&&!danger
    val baseInk=if(gold)NativePalette.onGoalGold else if(primary)if(danger)colors.onError else colors.inverseOnSurface else if(danger)colors.error else colors.onSurface
    val filled by remember(showSweep,lockedAccent){derivedStateOf{showSweep&&(lockedAccent||sweep.value>.42f)}}
    val ink=if(filled&&!gold)colors.onPrimary else baseInk
    val background=when{
        gold->NativePalette.goalGold(colors.surface.luminance()<.5f)
        !primary->Color.Transparent
        danger->colors.error
        else->colors.inverseSurface
    }
    val sweepColor=if(gold)lerp(background,Color(0xff6b5c3b),.16f)else colors.primary
    val goldPhase=rememberGildedPhase(gold&&visualEnabled)
    Box(
        modifier
            .heightIn(min=if(tag!=null)50.dp else 48.dp)
            .clickable(interactionSource=interaction,indication=null,enabled=enabled&&!pending,role=Role.Button,onClick={
                motion++
                onClick()
            })
            .graphicsLayer{
                if(pressed&&enabled&&!pending&&!reduce){scaleX=0.988f;scaleY=0.988f}
            }
            .then(if(!primary)Modifier.border(1.dp,if(danger)colors.error else colors.outline)else Modifier)
            .background(if(visualEnabled)background else colors.surfaceVariant)
            .semantics{
                if(pending)stateDescription=label
                else if(gold&&enabled)stateDescription=ui.text("今日目标已达成")
            },
    ){
        if(showSweep){
            Canvas(Modifier.matchParentSize()){
                val fraction=if(lockedAccent)1f else sweep.value
                if(fraction>0f)drawRect(sweepColor,Offset.Zero,Size(size.width*fraction,size.height))
                if(gold){
                    val base=lerp(background,sweepColor,fraction)
                    val topH=2.5.dp.toPx()
                    val bottom=3.dp.toPx()
                    val edge=1.dp.toPx()
                    val corner=3.dp.toPx()
                    drawRect(lerp(base,Color(0xfffaf5e6),.48f),size=Size(size.width,topH))
                    drawRect(lerp(base,Color(0xff6b5c3b),.34f),topLeft=Offset(0f,size.height-bottom),size=Size(size.width,bottom))
                    // Subtle milled-champagne vertical framing hairlines & corner glints (leaves interior fill pure)
                    drawRect(lerp(base,Color(0xfffaf5e6),.30f),Offset.Zero,Size(edge,size.height-bottom))
                    drawRect(lerp(base,Color(0xff6b5c3b),.20f),Offset(size.width-edge,0f),Size(edge,size.height))
                    val cornerBright=Color(0xfffbf7eb).copy(alpha=0.58f+0.26f*gildedPulse(goldPhase.value))
                    drawRect(cornerBright,Offset(edge,topH),Size(corner,edge))
                    drawRect(cornerBright,Offset(size.width-edge-corner,topH),Size(corner,edge))
                    val glint=gildedSweepFraction(goldPhase.value)
                    if(glint!=null){
                        val glintW=size.width*0.32f
                        val cx=-glintW+(size.width+glintW*2f)*glint
                        drawRect(
                            Brush.horizontalGradient(listOf(Color.Transparent,Color(0xfffcf9ef).copy(alpha=0.90f),Color.Transparent),cx-glintW,cx+glintW),
                            Offset.Zero,
                            Size(size.width,topH),
                        )
                    }
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min=if(tag!=null)50.dp else 48.dp)
                .padding(horizontal=if(settings)12.dp else 18.dp,vertical=if(settings)8.dp else 12.dp),
            horizontalArrangement=if(tag!=null)Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
            verticalAlignment=Alignment.CenterVertically,
        ){
            CompositionLocalProvider(LocalContentColor provides if(visualEnabled)ink else colors.onSurfaceVariant){
                Row(
                    Modifier.weight(1f,fill=tag!=null),
                    horizontalArrangement=if(tag!=null)Arrangement.spacedBy(8.dp,Alignment.Start)else Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
                    verticalAlignment=Alignment.CenterVertically,
                ){
                    if(pending&&icon=="reset")NativeRefreshingGlyph()
                    else if(pending)NativeBusy(Modifier.size(20.dp))
                    else if(leading!=null)leading()
                    else if(icon.isNotEmpty())NativeMotionGlyph(icon,motion,Modifier.size(18.dp))
                    Text(label,Modifier.weight(1f,fill=false),style=if(settings)MaterialTheme.typography.bodyMedium else MaterialTheme.typography.labelLarge)
                }
                if(tag!=null){
                    Text(tag,style=MaterialTheme.typography.labelSmall,color=(if(visualEnabled)ink else colors.onSurfaceVariant).copy(alpha=0.74f),maxLines=1)
                }
            }
        }
    }
}

@Composable internal fun NativeRefreshingGlyph(){
    if(LocalNativeUi.current.reduceMotion){PixelGlyph("reset",Modifier.size(20.dp));return}
    val transition=rememberInfiniteTransition(label="refresh")
    val rotation=transition.animateFloat(0f,360f,infiniteRepeatable(tween(900,easing=LinearEasing)),label="rotation")
    PixelGlyph("reset",Modifier.size(20.dp).graphicsLayer{rotationZ=rotation.value})
}

@Composable internal fun NativeInlineAction(
    title:String,onClick:()->Unit,icon:String,action:String?=null,
    enabled:Boolean=true,pending:Boolean=false,checked:Boolean?=null,
    description:(@Composable ColumnScope.()->Unit)?=null,
){
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val interaction=remember{MutableInteractionSource()}
    var motion by remember{mutableIntStateOf(0)}
    val actionColor=if(enabled||pending)colors.primary else colors.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min=NativeSettingsRowHeight)
            .clickable(enabled=enabled&&!pending,role=Role.Button,interactionSource=interaction,indication=null){
                motion++;onClick()
            }.semantics{
                if(pending)stateDescription=ui.text("处理中")
                if(checked!=null)selected=checked
            }.nativePressMotion(interaction,enabled&&!pending).padding(vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp),
    ){
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(title,style=MaterialTheme.typography.bodyLarge)
            description?.invoke(this)
        }
        Row(
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(NativeSettingActionGap),
        ){
            if(action!=null)Text(action,color=actionColor,style=MaterialTheme.typography.bodyMedium)
            CompositionLocalProvider(LocalContentColor provides actionColor){
                when{
                    pending&&icon=="reset"->NativeRefreshingGlyph()
                    pending->NativeBusy(Modifier.size(20.dp))
                    else->NativeMotionGlyph(icon,motion,Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable fun NativeIconAction(title:String,icon:String,onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,pending:Boolean=false,iconRotation:Float=0f){
    var motion by remember{mutableIntStateOf(0)}
    val interaction=remember{MutableInteractionSource()}
    val target=if(LocalNativeSettingsActions.current)48.dp else 44.dp
    Box(modifier.sizeIn(minWidth=target,minHeight=target).clickable(enabled=enabled&&!pending,role=Role.Button,interactionSource=interaction,indication=null){
        motion++;onClick()
    }.semantics{contentDescription=title;if(pending)stateDescription=title}.nativePressMotion(interaction,enabled&&!pending).padding(10.dp),contentAlignment=Alignment.Center){
        val tint=if(enabled)LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.45f)
        CompositionLocalProvider(LocalContentColor provides tint) {
            if(pending&&icon=="reset") NativeRefreshingGlyph()
            else if(pending) NativeBusy(Modifier.size(20.dp))
            else {
                val glyph=Modifier.size(20.dp)
                NativeMotionGlyph(icon,motion,if(iconRotation==0f) glyph else glyph.graphicsLayer { rotationZ=iconRotation },tint)
            }
        }
    }
}

/** Holds the outgoing model until the exit finishes. No ancestor of the
 * world or page is transformed, and all exits share the same dismissal. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun <T:Any> NativeSheet(model:T?,title:(T)->String,onClose:()->Unit,dismissible:Boolean=true,onHidden:()->Unit={},heading:(@Composable RowScope.(T)->Unit)?=null,blurBackground:Boolean=true,initiallyExpanded:Boolean=false,contentSpacing:Dp=12.dp,contentScroll:ScrollState?=null,content:@Composable ColumnScope.(T)->Unit){
    val ui=LocalNativeUi.current
    val pageActive=LocalNativePageActive.current
    val drafts=rememberSaveableStateHolder()
    var shown by remember{mutableStateOf(model)}
    var dismissed by remember{mutableStateOf<T?>(null)}
    var closing by remember{mutableStateOf(false)}
    var draftKey by rememberSaveable{mutableStateOf(java.util.UUID.randomUUID().toString())}
    fun resetDraft(){
        val old=draftKey
        drafts.removeState(old)
        draftKey=java.util.UUID.randomUUID().toString()
    }
    val currentModel by rememberUpdatedState(model)
    val canDismiss by rememberUpdatedState(dismissible)
    val closeCallback by rememberUpdatedState(onClose)
    val hiddenCallback by rememberUpdatedState(onHidden)
    val scope=rememberCoroutineScope()
    val confirmChange:(SheetValue)->Boolean={it!=SheetValue.Hidden||canDismiss||currentModel==null}
    val openOnMount=remember{initiallyExpanded&&model!=null}
    val sheetState=if(openOnMount){
        val density=androidx.compose.ui.platform.LocalDensity.current
        remember(density){SheetState(skipPartiallyExpanded=true,density=density,initialValue=SheetValue.Expanded,confirmValueChange=confirmChange)}
    }else rememberModalBottomSheetState(skipPartiallyExpanded=true,confirmValueChange=confirmChange)
    LaunchedEffect(model,pageActive,closing){
        if(model==null){
            dismissed=null
            if(shown!=null&&!closing){closing=true;try{if(pageActive&&sheetState.isVisible)sheetState.hide()}finally{shown=null;resetDraft();closing=false;hiddenCallback()}}
        }else if(model!=dismissed&&!closing){
            if(shown!=null&&shown!=model)resetDraft()
            shown=model
        }
    }
    fun close(){
        if(!canDismiss||closing)return
        closing=true;val outgoing=shown;val outgoingClose=closeCallback
        scope.launch{
            try{if(sheetState.isVisible)sheetState.hide()}finally{
                val sameModel=currentModel==outgoing
                if(shown==outgoing){
                    if(sameModel)dismissed=outgoing
                    shown=null
                    resetDraft()
                    hiddenCallback()
                }
                closing=false
                if(sameModel)outgoingClose()
            }
        }
    }
    val held=shown?:return
    // A Dialog is an independent window: not placing a page is insufficient.
    // Retain its model and saveable form state; hiding is not user dismissal.
    if(!pageActive)return
    val subPageHost=LocalNativeSubPageHost.current
    DisposableEffect(subPageHost){
        if(subPageHost!=null){
            subPageHost.activeSheets+=1
            onDispose{subPageHost.activeSheets=(subPageHost.activeSheets-1).coerceAtLeast(0)}
        }else onDispose{}
    }
    val colors=MaterialTheme.colorScheme
    val sheetMaxWidth=LocalNativeWindowLayout.current.sheetMaxWidth
    val boundedSheet=sheetMaxWidth!=Dp.Unspecified
    // Compose UI 1.7.5's generic full-width Dialog fixes its height from
    // screenHeightDp. On the measured edge-to-edge OnePlus window this placed
    // a 2779px child at y=140, below the physical display. Material's sheet
    // owns a MATCH_PARENT window and derives IME/safe-area bounds there; never
    // compensate for a misplaced window with per-page or device px offsets.
    var sheetCoversStatusBar by remember{mutableStateOf(false)}
    ModalBottomSheet(onDismissRequest={close()},sheetState=sheetState,
        sheetMaxWidth=sheetMaxWidth,shape=RectangleShape,dragHandle=null,
        containerColor=androidx.compose.ui.graphics.Color.Transparent,contentColor=colors.onSurface,
        // The window drawable uses the sheet's physical travel for both
        // shade and blur, including a drag or a nested dialog's dismissal.
        scrimColor=androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets={WindowInsets(0)},
        properties=ModalBottomSheetProperties(shouldDismissOnBackPress=dismissible)){
        NativeWindowAppearance(sheetCoversStatusBar=sheetCoversStatusBar)
        val density=LocalDensity.current
        val topInsetPx=WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall).getTop(density)
        val bottomAndSides=if(boundedSheet)WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) else WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom+WindowInsetsSides.Horizontal)
        val placedTopOffset=remember{intArrayOf(0)}
        val topBorderColor=colors.outlineVariant
        drafts.SaveableStateProvider(draftKey){NativeFixedSheetGlass(Modifier.fillMaxWidth(),blurBackground,onStatusBarCoverageChanged={sheetCoversStatusBar=it}){
            Layout(
                modifier=Modifier.fillMaxWidth().drawWithContent{
                    drawContent()
                    val stroke=1.dp.toPx()
                    if(placedTopOffset[0]==0){
                        drawLine(topBorderColor,Offset(0f,stroke/2f),Offset(size.width,stroke/2f),stroke)
                    }
                    if(boundedSheet){
                        drawLine(topBorderColor,Offset(stroke/2f,0f),Offset(stroke/2f,size.height),stroke)
                        drawLine(topBorderColor,Offset(size.width-stroke/2f,0f),Offset(size.width-stroke/2f,size.height),stroke)
                    }
                },
                content={
                    Column(
                        Modifier.fillMaxWidth()
                            .windowInsetsPadding(bottomAndSides)
                            .padding(start=24.dp,end=24.dp,top=12.dp,bottom=24.dp),
                        verticalArrangement=Arrangement.spacedBy(16.dp),
                    ){
                        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                            Box(Modifier.size(width=28.dp,height=2.dp).background(colors.outlineVariant.copy(alpha=0.80f)))
                        }
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            if(heading==null){
                                Text(title(held),Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,color=colors.onBackground)
                            }else heading(held)
                            NativeIconAction(ui.text("返回"),"close",{ close() },Modifier.offset(x=10.dp),enabled=dismissible&&!closing)
                        }
                        Column(Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(contentScroll?:rememberScrollState()),verticalArrangement=Arrangement.spacedBy(contentSpacing)){content(held)}
                    }
                },
            ){measurables,constraints->
                val bounded=constraints.hasBoundedHeight
                val maxInner=if(bounded)(constraints.maxHeight-topInsetPx).coerceAtLeast(0)else constraints.maxHeight
                val placeable=measurables.single().measure(constraints.copy(minHeight=0,maxHeight=maxInner))
                val fillTop=bounded&&topInsetPx>0&&placeable.height>=maxInner
                val offsetY=if(fillTop)topInsetPx else 0
                placedTopOffset[0]=offsetY
                layout(placeable.width,if(fillTop)constraints.maxHeight else placeable.height){
                    placeable.placeRelative(0,offsetY)
                }
            }
        }}
    }
}

internal class NativeSubPagePayload(
    val locals:CompositionLocalContext,
    val title:String,
    val dismissible:Boolean,
    val contentSpacing:Dp,
    val contentScroll:ScrollState?,
    val onClose:()->Unit,
    val actions:(@Composable RowScope.()->Unit)?,
    val body:@Composable ColumnScope.()->Unit,
)

internal class NativeSubPageEntry(val id:String){
    var payload by mutableStateOf<NativeSubPagePayload?>(null)
}

internal class NativeSubPageHostState{
    val entries=mutableStateListOf<NativeSubPageEntry>()
    var activeSheets by mutableIntStateOf(0)
    val hasOpenPages:Boolean get()=entries.isNotEmpty()
}

internal val LocalNativeSubPageHost=staticCompositionLocalOf<NativeSubPageHostState?>{null}

/** Hosts full-screen editorial secondary pages directly inside the main window,
 * matching Tasks / Statistics / Settings without modal sheet chrome or separate
 * Dialog window offsets. Nested lightweight NativeSheets naturally float above. */
@Composable internal fun NativeSubPageHost(content:@Composable ()->Unit){
    val host=remember{NativeSubPageHostState()}
    val saveable=rememberSaveableStateHolder()
    CompositionLocalProvider(LocalNativeSubPageHost provides host){
        Box(Modifier.fillMaxSize()){
            Box(Modifier.fillMaxSize().then(if(host.hasOpenPages)Modifier.clearAndSetSemantics{}else Modifier)){
                content()
            }
            host.entries.forEachIndexed{index,entry->
                val isTop=index==host.entries.lastIndex
                val obscured=!isTop||host.activeSheets>0
                key(entry.id){
                    val payload=entry.payload
                    if(payload!=null){
                        CompositionLocalProvider(payload.locals){
                            saveable.SaveableStateProvider(entry.id){
                                NativeSubPageSurface(payload,isTop=isTop,obscured=obscured)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun NativeSubPageSurface(
    payload:NativeSubPagePayload,
    isTop:Boolean,
    obscured:Boolean,
){
    val ui=LocalNativeUi.current
    val colors=MaterialTheme.colorScheme
    val layout=LocalNativeWindowLayout.current
    val maxW=layout.maxSingleColumnWidth
    val enter=remember{Animatable(if(ui.reduceMotion)1f else 0f)}
    LaunchedEffect(Unit){
        if(enter.value<1f)enter.animateTo(1f,tween(160,easing=FastOutSlowInEasing))
    }
    BackHandler(enabled=isTop&&!obscured){
        if(payload.dismissible)payload.onClose()
    }
    val scroll=payload.contentScroll?:rememberScrollState()
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer{
                alpha=enter.value
                translationX=(1f-enter.value)*18.dp.toPx()
            }
            .background(colors.background)
            .pointerInput(Unit){}
            .then(if(obscured)Modifier.clearAndSetSemantics{}else Modifier),
    ){
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ){
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if(maxW!=Dp.Unspecified)Modifier.widthIn(max=maxW)else Modifier)
                        .heightIn(min=56.dp)
                        .padding(horizontal=layout.pageHorizontalPadding,vertical=6.dp),
                    verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(4.dp),
                ){
                    NativeIconAction(
                        ui.text("返回"),
                        "back",
                        { if(payload.dismissible)payload.onClose() },
                        Modifier.offset(x=(-10).dp),
                        enabled=payload.dismissible,
                    )
                    Text(
                        payload.title,
                        Modifier.weight(1f),
                        style=MaterialTheme.typography.titleLarge,
                        color=colors.onBackground,
                        maxLines=1,
                        overflow=TextOverflow.Ellipsis,
                    )
                    payload.actions?.invoke(this)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha=0.55f)))
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll),
                contentAlignment=Alignment.TopCenter,
            ){
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(if(maxW!=Dp.Unspecified)Modifier.widthIn(max=maxW)else Modifier)
                        .padding(start=layout.pageHorizontalPadding,end=layout.pageHorizontalPadding,top=16.dp,bottom=40.dp),
                    verticalArrangement=Arrangement.spacedBy(payload.contentSpacing),
                ){
                    payload.body(this)
                }
            }
        }
    }
}

/** Full-screen ordinary secondary page for rich modules (Friends, Account,
 * Achievements, Trophy Cabinet, Monuments, Planner, Blueprints, About). */
@Composable fun <T:Any> NativeSubPage(
    model:T?,
    title:(T)->String,
    onClose:()->Unit,
    dismissible:Boolean=true,
    onHidden:()->Unit={},
    actions:(@Composable RowScope.(T)->Unit)?=null,
    contentSpacing:Dp=16.dp,
    contentScroll:ScrollState?=null,
    content:@Composable ColumnScope.(T)->Unit,
){
    val pageActive=LocalNativePageActive.current
    val host=LocalNativeSubPageHost.current
    val latestClose by rememberUpdatedState(onClose)
    val latestHidden by rememberUpdatedState(onHidden)
    var wasOpen by remember{mutableStateOf(false)}
    LaunchedEffect(model){
        if(model!=null)wasOpen=true
        else if(wasOpen){wasOpen=false;latestHidden()}
    }
    val visible=model!=null&&pageActive
    val currentTitle=if(visible)title(model)else ""
    val payload=if(visible)NativeSubPagePayload(
        locals=currentCompositionLocalContext,
        title=currentTitle,
        dismissible=dismissible,
        contentSpacing=contentSpacing,
        contentScroll=contentScroll,
        onClose={latestClose()},
        actions=actions?.let{act-> { act(model) }},
        body={ content(model) },
    )else null
    if(host!=null){
        val entryId=rememberSaveable{java.util.UUID.randomUUID().toString()}
        val entry=remember(entryId){NativeSubPageEntry(entryId)}
        SideEffect{ if(visible&&payload!=null)entry.payload=payload }
        DisposableEffect(host,entry,visible){
            if(visible){
                entry.payload=payload
                if(entry !in host.entries)host.entries.add(entry)
                onDispose{
                    host.entries.remove(entry)
                    entry.payload=null
                }
            }else onDispose{}
        }
    }else if(payload!=null){
        NativeSubPageSurface(payload,isTop=true,obscured=false)
    }
}

/** Quiet editorial left-rule callout for notices and destructive warnings,
 * keeping Blockcolc's frameless gallery-paper aesthetic without heavy borders. */
@Composable internal fun NativeSheetCallout(
    text:String,
    modifier:Modifier=Modifier,
    icon:String="info",
    danger:Boolean=false,
    accent:Boolean=false,
){
    val colors=MaterialTheme.colorScheme
    val tone=when{
        danger->colors.error
        accent->colors.primary
        else->colors.outline
    }
    Row(
        modifier
            .fillMaxWidth()
            .drawWithContent{
                drawContent()
                drawRect(tone.copy(alpha=if(danger||accent)0.82f else 0.55f),Offset.Zero,Size(2.dp.toPx(),size.height))
            }
            .padding(start=12.dp,top=2.dp,bottom=2.dp),
        verticalAlignment=Alignment.Top,
        horizontalArrangement=Arrangement.spacedBy(8.dp),
    ){
        if(icon.isNotEmpty()&&(danger||accent)){
            Box(Modifier.padding(top=2.dp)){PixelGlyph(icon,Modifier.size(14.dp),tone)}
        }
        Text(
            text,
            Modifier.weight(1f),
            style=MaterialTheme.typography.bodySmall,
            color=if(danger)colors.onSurface else colors.onSurfaceVariant,
        )
    }
}

@Composable fun PixelProgress(value:Int,modifier:Modifier=Modifier,max:Int=10000){
    val foreground=MaterialTheme.colorScheme.primary;val background=MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(12.dp).semantics{progressBarRangeInfo=ProgressBarRangeInfo(value.toFloat().coerceIn(0f,max.coerceAtLeast(1).toFloat()),0f..max.coerceAtLeast(1).toFloat())}){
        val n=24;val gap=2.dp.toPx();val width=maxOf(1f,(size.width-(n-1)*gap)/n);val filled=if(max<=0)0 else kotlin.math.ceil(value.toDouble()/max*n).toInt().coerceIn(0,n)
        repeat(n){drawRect(if(it<filled)foreground else background,Offset(it*(width+gap),0f),Size(width,size.height))}
    }
}

@Composable fun NativeHeading(title:String,subtitle:String?=null,modifier:Modifier=Modifier){
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)){NativeText(title,NativeTextRole.TITLE);if(!subtitle.isNullOrBlank())NativeText(subtitle,NativeTextRole.BODY,color=MaterialTheme.colorScheme.onSurfaceVariant)}
}

@Composable internal fun NativePageTitle(title:String,actions:@Composable RowScope.()->Unit={}){
    Row(Modifier.fillMaxWidth().heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically){
        NativeHeading(title,modifier=Modifier.weight(1f))
        actions()
    }
}
