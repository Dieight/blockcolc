package com.blockcolc.preview.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.blockcolc.preview.CommittedWorldInput
import com.blockcolc.preview.BuildConfig
import com.blockcolc.preview.PreviewRuntime
import com.blockcolc.preview.resources.ResourceWorldSelection
import com.blockcolc.preview.ui.*
import com.blockcolc.world.NativeLightingQuality
import com.blockcolc.world.SourceWorldColor
import com.blockcolc.world.NativeGeneratedScene
import com.blockcolc.world.NativeSceneCamera
import com.blockcolc.world.ImmersiveCameraCue
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceSite
import com.blockcolc.world.WorldInterfaceCompiler
import com.blockcolc.world.WorldInterfaceAnchor
import com.blockcolc.world.WorldInterfacePackets
import com.blockcolc.world.ImmersiveShot
import com.blockcolc.world.NativeOrbitTarget
import com.blockcolc.world.NativeInteriorItem
import com.blockcolc.world.NativeInteriorScene
import com.blockcolc.world.NativeInteriorCompiler
import com.blockcolc.world.NativeEnvironmentContext
import com.blockcolc.world.NativeAtmosphereFacts
import com.blockcolc.world.NativeSceneEnvironment
import com.blockcolc.world.NativeCloudCompiler
import com.blockcolc.world.NativeCloudContext
import com.blockcolc.world.NativeCloudKey
import com.blockcolc.world.NativePrecipitationCompiler
import com.blockcolc.world.NativePrecipitationContext
import com.blockcolc.world.NativePrecipitationKey
import com.blockcolc.world.NativePrecipitationPrepared
import com.blockcolc.world.filament.NativeWorldView
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Stable composition-root host. The hidden surface only runs while it is
 * presenting a newly requested settlement or lighting quality. */
internal val LocalColdWorldCacheTag=staticCompositionLocalOf<String?>{null}

@Composable internal fun NativeWorldHost(runtime:PreviewRuntime,visible:Boolean,quality:String,modifier:Modifier=Modifier,worldColor:SourceWorldColor=SourceWorldColor(),atmosphere:NativeAtmosphereFacts?,buildingCondition:Int?=null,outlineVisibility:String="current",interaction:NativeWorldInteractionState=remember{NativeWorldInteractionState()},labels:Map<String,String> = emptyMap(),resourceSelection:ResourceWorldSelection?=ResourceWorldSelection(),onReady:(Boolean)->Unit={},room:com.blockcolc.presentation.RoomPresentation?=null,retainSurface:Boolean=false,coverVisible:Boolean=visible,worldDisplayMode:String="settlement",singleBuildingBackdrop:String="maquette",activeProjectId:String?=null,darkTheme:Boolean=false,showBuiltinHud:Boolean=false,holdConstructionUpdates:Boolean=false,immersiveCue:ImmersiveCameraCue?=null,interfaceScene:WorldInterfaceScene?=null,onInterfaceAction:(String)->Unit={},onInterfaceView:(NativeWorldView)->Unit={},onInterfaceFailure:()->Unit={},onBuildingPicked:(String)->Unit={},onInterfacePrepared:(Boolean)->Unit={},inputEnabled:Boolean=true,restoreOpeningPose:WorldOpeningArt?=null,rememberedOpening:WorldInterfaceScene?=null) {
    val context=LocalContext.current;val ui=LocalNativeUi.current
    val cacheTag=LocalColdWorldCacheTag.current
    val usesWorldPreference=interfaceScene==null || interfaceScene.site==WorldInterfaceSite.SETTINGS ||
        interfaceScene.site==WorldInterfaceSite.REPORT ||
        interfaceScene.site==WorldInterfaceSite.CLOCK && interfaceScene.shot!=com.blockcolc.world.WorldInterfaceShot.OVERVIEW
    val narrative=if(usesWorldPreference)WorldDisplayNarrative.fromWire(worldDisplayMode) else WorldDisplayNarrative.SETTLEMENT
    val singleBackdrop=if(narrative==WorldDisplayNarrative.SINGLE)SingleBuildingBackdrop.fromWire(singleBuildingBackdrop)
        else SingleBuildingBackdrop.MAQUETTE
    val singleOwnerId=if(narrative==WorldDisplayNarrative.SINGLE)interfaceScene?.buildingId?:activeProjectId else null
    val owner=remember(context,interaction,cacheTag){NativeWorldHostOwner(context,interaction,cacheTag)}
    val pickedCallback by rememberUpdatedState(onBuildingPicked)
    val effectiveQuality=if(quality=="auto")remember(context){automaticQuality(context)}else quality
    val backdrop=LocalNativeBackdrop.current
    val nativeView=androidx.compose.ui.platform.LocalView.current
    var measuredBounds by remember{mutableStateOf(Rect.Zero)}
    val worldBounds=measuredBounds
    var latestWorld by remember(runtime){mutableStateOf(runtime.committedWorld)}
    var heldWorld by remember(runtime){mutableStateOf(runtime.committedWorld)}
    val canHold=holdConstructionUpdates&&heldWorld!=null&&
        latestWorld?.identity?.database==heldWorld?.identity?.database&&
        latestWorld?.identity?.replacementGeneration==heldWorld?.identity?.replacementGeneration
    LaunchedEffect(latestWorld,holdConstructionUpdates){
        if(!holdConstructionUpdates||heldWorld==null||
            latestWorld?.identity?.database!=heldWorld?.identity?.database||
            latestWorld?.identity?.replacementGeneration!=heldWorld?.identity?.replacementGeneration){
            heldWorld=latestWorld
        }
    }
    val input=if(canHold)heldWorld else latestWorld
    val lifecycle=remember(context){generateSequence(context){(it as? android.content.ContextWrapper)?.baseContext}.filterIsInstance<androidx.lifecycle.LifecycleOwner>().firstOrNull()?.lifecycle}
    var started by remember{mutableStateOf(lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)?:true)}
    val districtCue=immersiveCue ?: interfaceScene?.let { district ->
        val clock=district.objects.firstOrNull{it.role==com.blockcolc.world.WorldInterfaceRole.DISPLAY}?.id
        val shot=when(district.site){
            com.blockcolc.world.WorldInterfaceSite.CLOCK->if(clock in setOf("clock/focus","clock/extension","clock/rest"))ImmersiveShot.FOCUS else ImmersiveShot.TIMER
            com.blockcolc.world.WorldInterfaceSite.TASKS->if(interaction.selected!=null)ImmersiveShot.BUILDING else ImmersiveShot.TASKS
            com.blockcolc.world.WorldInterfaceSite.STATISTICS,com.blockcolc.world.WorldInterfaceSite.FRIENDS,com.blockcolc.world.WorldInterfaceSite.SETTINGS->ImmersiveShot.PANORAMA
            com.blockcolc.world.WorldInterfaceSite.STUDY->ImmersiveShot.STUDY
            com.blockcolc.world.WorldInterfaceSite.REPORT->ImmersiveShot.REPORT
        }
        val subject=district.buildingId ?: if(district.site==com.blockcolc.world.WorldInterfaceSite.TASKS)interaction.selected?:activeProjectId else activeProjectId
        ImmersiveCameraCue(shot,subject,detailOpen=district.objects.any{it.action=="back"},
            celebrationKey=district.objects.firstOrNull{it.id.startsWith("celebration/")}?.id
                ?:if(shot==ImmersiveShot.REPORT)runtime.latest.reportPool?.planId else null)
    }
    val immersiveStage = districtCue != null
    val immersiveNow by rememberUpdatedState(immersiveStage)
    var wakeRevision by remember(owner) { mutableIntStateOf(0) }
    val power = remember(context) { context.getSystemService(android.os.PowerManager::class.java) }
    fun systemMotionLimited()=power?.isPowerSaveMode==true || runCatching{
        android.provider.Settings.Global.getFloat(context.contentResolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)<=0f
    }.getOrDefault(false)
    var platformStill by remember(context,immersiveStage){mutableStateOf(immersiveStage&&systemMotionLimited())}
    var screenOn by remember(context, immersiveStage) { mutableStateOf(!immersiveStage || power?.isInteractive != false) }
    DisposableEffect(context, immersiveStage) {
        if (!immersiveStage) onDispose {}
        else {
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: android.content.Intent) {
                    if(intent.action==android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED){
                        platformStill=systemMotionLimited()
                        return
                    }
                    platformStill=systemMotionLimited()
                    screenOn = intent.action != android.content.Intent.ACTION_SCREEN_OFF && power?.isInteractive != false
                    if (screenOn) wakeRevision++ else owner.pausePresentation()
                }
            }
            val filter = android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF).apply {
                addAction(android.content.Intent.ACTION_SCREEN_ON)
                addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            androidx.core.content.ContextCompat.registerReceiver(context, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            val observer=object:android.database.ContentObserver(Handler(Looper.getMainLooper())){
                override fun onChange(selfChange:Boolean){platformStill=systemMotionLimited()}
            }
            context.contentResolver.registerContentObserver(android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ANIMATOR_DURATION_SCALE),false,observer)
            screenOn = power?.isInteractive != false
            platformStill=systemMotionLimited()
            onDispose { context.unregisterReceiver(receiver);context.contentResolver.unregisterContentObserver(observer) }
        }
    }
    val foreground = started && screenOn
    val captureRequested=backdrop?.requested==true
    val clipBottom=if(interfaceScene!=null)null else backdrop?.clipBottom
    val projectionHeight=if(interfaceScene!=null)measuredBounds.height.toInt() else backdrop?.projectionHeight?:measuredBounds.height.toInt()
    val projectionTop=if(interfaceScene!=null)0 else backdrop?.projectionTop?:0
    val density=androidx.compose.ui.platform.LocalDensity.current
    val preparingHidden=retainSurface&&foreground&&(owner.settlementChanging||owner.qualityChanging)&&!owner.error
    val wantedSettlement=backdrop?.requestedSettlement?:input?.environmentStyle
    val wantedQuality=backdrop?.requestedQuality?:effectiveQuality
    val wantedNarrative=if(usesWorldPreference)WorldDisplayNarrative.fromWire(backdrop?.requestedNarrative?:worldDisplayMode)
        else WorldDisplayNarrative.SETTLEMENT
    val wantedBackdrop=SingleBuildingBackdrop.fromWire(backdrop?.requestedBackdrop?:singleBuildingBackdrop)
    val appearanceReady=owner.presentedAppearance(wantedSettlement,wantedQuality,wantedNarrative,wantedBackdrop)
    LaunchedEffect(narrative,singleBackdrop,singleOwnerId){
        if(narrative==WorldDisplayNarrative.SINGLE)interaction.exitInterior()
        interaction.clearCameraMoved()
    }
    var lastSettlementProject by remember(owner){mutableStateOf<String?>(null)}
    LaunchedEffect(activeProjectId,narrative,owner.hasScene,owner.opening,interaction.indoors,owner.targetIds){
        if(narrative!=WorldDisplayNarrative.SETTLEMENT){
            lastSettlementProject=null
            return@LaunchedEffect
        }
        if(activeProjectId==null)return@LaunchedEffect
        if(lastSettlementProject==null){
            if(owner.hasScene&&!owner.opening)lastSettlementProject=activeProjectId
            return@LaunchedEffect
        }
        if(activeProjectId!=lastSettlementProject&&owner.hasScene&&!owner.opening&&!interaction.indoors&&activeProjectId in owner.targetIds){
            lastSettlementProject=activeProjectId
            if(interaction.memory==null&&interaction.selected!=activeProjectId){
                interaction.focusWithoutMemory(activeProjectId)
            }
        }
    }
    SideEffect{
        owner.onInterfaceAction=onInterfaceAction
        owner.onInterfaceFailure=onInterfaceFailure
        owner.restoreOpeningPose=restoreOpeningPose
        owner.rememberedOpening=rememberedOpening
        owner.rememberedOpeningLook=WorldOpeningLook.from(worldDisplayMode,singleBuildingBackdrop)
        owner.interfaceScene(interfaceScene,districtCue?.buildingId,runtime.latest.preferences.fontStyle)
        owner.direct(districtCue, ui.reduceMotion||platformStill)
        owner.onBuildingPicked={pickedCallback(it)}
        backdrop?.ready=owner.hasScene&&!owner.loading&&!owner.error&&appearanceReady
        backdrop?.opening=owner.opening
        backdrop?.failed=owner.error
        backdrop?.preparingSettlement=owner.settlementChanging&&!owner.error
        backdrop?.preparingQuality=owner.qualityChanging&&!owner.error
        backdrop?.replacingWorld=owner.settlementChanging||owner.qualityChanging||owner.singleSwitching
        backdrop?.worldSettingFailed=owner.error&&(owner.settlementChanging||owner.qualityChanging)
        backdrop?.retryWorld=if(owner.roomError)owner::retryRoom else owner::retry
        if(appearanceReady&&backdrop!=null){
            if(input?.environmentStyle==backdrop.requestedSettlement)backdrop.requestedSettlement=null
            if(effectiveQuality==backdrop.requestedQuality)backdrop.requestedQuality=null
            if(worldDisplayMode==backdrop.requestedNarrative)backdrop.requestedNarrative=null
            if(singleBuildingBackdrop==backdrop.requestedBackdrop)backdrop.requestedBackdrop=null
        }
        val current=runtime.latest
        owner.openingTarget=if(backdrop?.immersive==true||narrative==WorldDisplayNarrative.SINGLE)null else current.activeProject?.takeIf{id->
            current.projects.any{it.id==id&&it.status!="deleted"}&&current.workspace?.projects?.find{it.id==id}?.awaitingBuilding!=true
        }
        owner.projectionWindow(projectionHeight,projectionTop,backdrop)
        owner.clip(clipBottom)
        owner.backdrop(backdrop,visible&&foreground&&captureRequested,worldBounds)
    }
    DisposableEffect(runtime,owner){val unsubscribe=runtime.subscribeWorld{latestWorld=it};onDispose{unsubscribe();backdrop?.retryWorld={};owner.close()}}
    DisposableEffect(lifecycle){val observer=androidx.lifecycle.LifecycleEventObserver{_,event->
        if(event==androidx.lifecycle.Lifecycle.Event.ON_START){
            started=true
            if(immersiveNow)wakeRevision++
        }else if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP){
            started=false
            if(immersiveNow)owner.pausePresentation()
        }
    };lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(observer)}}
    LaunchedEffect(owner.roomError,interfaceScene?.site){
        if(owner.roomError && interfaceScene?.site==WorldInterfaceSite.STUDY)owner.onInterfaceFailure()
    }
    val scenePresented=owner.hasScene&&!owner.loading&&!owner.roomLoading&&!owner.error&&!owner.singleSwitching&&appearanceReady
    val ready=visible&&foreground&&scenePresented&&(interfaceScene==null||owner.interfaceReady)
    val interfacePrepared=interfaceScene!=null&&owner.interfacePrepared&&!owner.error
    LaunchedEffect(interfacePrepared){onInterfacePrepared(interfacePrepared)}
    val readyCallback by rememberUpdatedState(onReady)
    LaunchedEffect(ready){readyCallback(ready)}
    DisposableEffect(owner){onDispose{readyCallback(false)}}
    val prepareWorld=interfaceScene!=null||backdrop?.corePresented!=false
    var heldByOtherPage by remember(owner){mutableStateOf(false)}
    var resumeRetainedWorld by remember(owner){mutableStateOf(true)}
    LaunchedEffect(visible,retainSurface){
        if(!visible&&retainSurface&&owner.hasScene){
            heldByOtherPage=true
            resumeRetainedWorld=false
        }else if(visible){
            // Keep the displayed buffer while the window compositor drains
            // the tail of the page animation. There is no world rebuild here.
            if(heldByOtherPage&&owner.hasScene&&appearanceReady&&!owner.loading)delay(150)
            heldByOtherPage=false
            resumeRetainedWorld=true
        }
    }
    val renderVisible=visible&&foreground&&resumeRetainedWorld
    val shot = interfaceScene?.shot
    val architecturalDaylight = effectiveQuality == "cinematic" && !interaction.indoors && when (shot) {
        com.blockcolc.world.WorldInterfaceShot.QUICK, com.blockcolc.world.WorldInterfaceShot.ARMED,
        com.blockcolc.world.WorldInterfaceShot.FOCUS, com.blockcolc.world.WorldInterfaceShot.REST,
        com.blockcolc.world.WorldInterfaceShot.OVERVIEW -> true
        else -> false
    }
    val worldAtmosphere = remember(atmosphere, shot == com.blockcolc.world.WorldInterfaceShot.OVERVIEW, architecturalDaylight) {
        atmosphere?.let {
            val live = shot?.atmosphere(it) ?: it
            if (architecturalDaylight) com.blockcolc.world.NativeSky.forArchitecturalView(live) else live
        }
    }
    val sceneOutlines=if(interfaceScene!=null)"off" else outlineVisibility
    LaunchedEffect(input,renderVisible,projectionHeight,effectiveQuality,worldAtmosphere,buildingCondition,sceneOutlines,interfaceScene!=null,resourceSelection,prepareWorld,retainSurface,foreground,preparingHidden,narrative,singleBackdrop,singleOwnerId,darkTheme,wakeRevision){
        owner.atmosphere(worldAtmosphere)
        owner.request(input,renderVisible,effectiveQuality,buildingCondition,sceneOutlines,resourceSelection,prepareWorld,retainSurface&&foreground,narrative,singleBackdrop,singleOwnerId,darkTheme)
    }
    LaunchedEffect(worldColor){owner.color(worldColor)}
    val furniture=remember(room){room?.placed?.map{p->NativeInteriorItem(p.owned.item.id,p.slot.x,p.slot.y,p.slot.z,p.slot.mount==com.blockcolc.presentation.RoomMount.WALL,p.slot.quarterTurns)}.orEmpty()}
    LaunchedEffect(interaction.indoors,furniture,interaction.selected,interaction.resetVersion,narrative){
        // Leave the room before focusing an outdoor owner. The render queue
        // otherwise rejects that focus while its indoor camera is still live.
        owner.interior(interaction.indoors&&narrative==WorldDisplayNarrative.SETTLEMENT,furniture)
        owner.navigate(if(narrative==WorldDisplayNarrative.SINGLE)null else interaction.selected,interaction.resetVersion,animate=narrative==WorldDisplayNarrative.SETTLEMENT)
    }
    var slowRoomTransition by remember(owner){mutableStateOf(false)}
    LaunchedEffect(owner.roomLoading){
        if(owner.roomLoading){delay(180);slowRoomTransition=true}
        else slowRoomTransition=false
    }
    Box(modifier.pointerInput(visible,inputEnabled){
        if(visible&&inputEnabled)awaitPointerEventScope{
            while(true){
                val event=awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if(event.changes.any{it.pressed&&!it.previousPressed})resumeRetainedWorld=true
            }
        }
    }.then(if(visible)Modifier.semantics{
        contentDescription=ui.text("聚落世界")
        stateDescription=ui.text(if(appearanceReady&&owner.currentScene(input,effectiveQuality,buildingCondition,sceneOutlines,resourceSelection,narrative,singleBackdrop,singleOwnerId,darkTheme))"世界已就绪" else "正在建造世界")
        if(appearanceReady&&inputEnabled)customActions=owner.targetIds.map{id->CustomAccessibilityAction(ui.text("查看 {0}",labels[id]?:id)){interaction.pick(id);pickedCallback(id);true}}
    }else Modifier.clearAndSetSemantics{}).onGloballyPositioned{measuredBounds=it.nativeScreenBounds(nativeView)}.onSizeChanged{owner.resize(it.width,it.height)}){
        // Create the SurfaceView hierarchy inside AndroidView's factory. Adding
        // it later to an already measured, otherwise empty native container can
        // leave Compose with no created Surface despite an attached/sized view.
        owner.viewKey?.let{viewKey->key(viewKey){
            AndroidView(factory={owner.createView(it,viewKey).also(onInterfaceView)},modifier=Modifier.fillMaxSize(),
                update={
                    if(interfaceScene!=null)onInterfaceView(it)
                    it.visibility=if(visible||preparingHidden||retainSurface&&owner.hasScene&&!owner.error)View.VISIBLE else View.INVISIBLE
                    it.isEnabled=visible&&inputEnabled&&(appearanceReady||interfaceScene!=null)
                    it.importantForAccessibility=if(visible&&inputEnabled)View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                })
        }}
        val singleVeilAlpha by androidx.compose.animation.core.animateFloatAsState(
            targetValue=if(owner.singleSwitching&&narrative==WorldDisplayNarrative.SINGLE&&!ui.reduceMotion)0.76f else 0f,
            animationSpec=androidx.compose.animation.core.tween(if(owner.singleSwitching)110 else 280,easing=androidx.compose.animation.core.FastOutSlowInEasing),
            label="single-building-switch-veil",
        )
        if(interfaceScene==null&&visible&&singleVeilAlpha>0.005f&&owner.hasScene&&!owner.loading&&appearanceReady){
            Box(Modifier.fillMaxWidth().padding(top=with(density){projectionTop.toDp()}).height(with(density){projectionHeight.coerceAtLeast(1).toDp()}).background(MaterialTheme.colorScheme.background.copy(alpha=singleVeilAlpha)))
        }
        if(interfaceScene==null&&coverVisible&&(!appearanceReady||owner.loading||!owner.hasScene||owner.roomLoading&&slowRoomTransition||owner.roomError||owner.error))Box(Modifier.fillMaxWidth().padding(top=with(density){projectionTop.toDp()}).height(with(density){projectionHeight.coerceAtLeast(1).toDp()}).background(MaterialTheme.colorScheme.background.copy(alpha=if(owner.hasScene&&appearanceReady).88f else 1f)),contentAlignment=Alignment.Center){
            Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
                if(owner.error){Text(ui.text("世界暂未准备好"));NativeAction(ui.text("重试"),owner::retry,primary=false,icon="reset")}
                else if(owner.roomError){Text(ui.text("书房暂未准备好"));NativeAction(ui.text("重试"),owner::retryRoom,primary=false,icon="reset")}
                else NativeLoadingScene(ui.text("正在建造世界"),Modifier.fillMaxSize(),embedded=true,progress=owner.loadProgress)
            }
        }
        val hudReady=interfaceScene==null&&showBuiltinHud&&visible&&foreground&&owner.hasScene&&!owner.loading&&!owner.error&&appearanceReady
        val immersive=backdrop?.immersive==true
        var showedColdControls by remember{mutableStateOf(false)}
        var show by remember{mutableStateOf(false)};var lastReveal by remember{mutableLongStateOf(0)}
        var revealSequence by remember{mutableIntStateOf(0)}
        LaunchedEffect(hudReady,immersive){
            val initial=hudReady&&!showedColdControls
            if(initial)showedColdControls=true
            show=initial&&!immersive
            lastReveal=0
            if(show)revealSequence++
        }
        LaunchedEffect(revealSequence){if(revealSequence>0&&show){delay(5000);show=false}}
        if(hudReady&&!immersive){
            val alpha by androidx.compose.animation.core.animateFloatAsState(if(show)1f else 0f,androidx.compose.animation.core.tween(if(ui.reduceMotion)0 else 180),label="world-hud")
            val top=maxOf(12.dp+with(density){projectionTop.toDp()},WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
            val sides=WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
            Box(Modifier.align(Alignment.TopEnd).windowInsetsPadding(sides).padding(top=top).size(112.dp,88.dp).clickable(interactionSource=remember{androidx.compose.foundation.interaction.MutableInteractionSource()},indication=null){
                if(show)show=false else{show=true;lastReveal=android.os.SystemClock.uptimeMillis();revealSequence++}
            }.semantics{contentDescription=ui.text("显示世界操作")})
            if(alpha>0f)Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).windowInsetsPadding(sides).padding(start=12.dp,end=12.dp,top=top).graphicsLayer{this.alpha=alpha},verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                val settlement=ui.text(when(runtime.latest.workspace?.settings?.environment){"natural-valley"->"山谷";"ocean-island"->"海岛";"mosaic-coast"->"海岸";else->"空岛"})
                val title=interaction.selected?.let{labels[it]}
                Box(Modifier.weight(1f)){NativeText(if(title!=null)ui.text("正在查看 · {0}",title)else ui.text("{0}聚落 · {1} 栋",settlement,owner.targetIds.size),NativeTextRole.CAPTION,Modifier.background(androidx.compose.ui.graphics.Color(0xe6141d19)).padding(horizontal=10.dp,vertical=7.dp),androidx.compose.ui.graphics.Color.White,maxLines=2)}
                fun run(action:()->Unit){if(show&&(lastReveal==0L||android.os.SystemClock.uptimeMillis()-lastReveal>=400))action()}
                if(room!=null&&narrative==WorldDisplayNarrative.SETTLEMENT)FormalWorldAction(ui.text(if(interaction.indoors)"返回聚落"else"室内视角"),if(interaction.indoors)"map"else"study",{run(interaction::toggleInterior)})
                if(!interaction.indoors&&interaction.selected!=null)FormalWorldAction(ui.text("重置地图"),"map",{run(interaction::resetMap)})
                FormalWorldAction(ui.text("重置视角"),"reset",{run(interaction::resetView)})
            }
        }

    }
}

/** UI-thread controller; immutable facts cross to the worker, GPU ownership
 * stays in NativeWorldView. A failed build keeps the prior rendered world. */
internal class NativeWorldHostOwner(context:Context,private val interaction:NativeWorldInteractionState=NativeWorldInteractionState(),coldCacheTag:String?=null):AutoCloseable {
    private val main=Handler(Looper.getMainLooper())
    private val compactGeometry = BuildConfig.BUILD_TYPE != "benchmark" ||
        (context as? android.app.Activity)?.intent?.getBooleanExtra("p4UncompactedGeometry", false) != true
    private val session=NativeWorldSession(context,{main.post(it)},java.io.File(context.cacheDir,
        if(coldCacheTag!=null)"p4-cold-"+coldCacheTag else "native-world"),compactGeometry=compactGeometry)
    private var view:NativeWorldView?=null;private var database:String?=null;private var spatial:String?=null
    private var closed=false;private var active=false;private var target:CommittedWorldInput?=null;private var quality="cinematic"
    private var visible=false
    private var keepPreparingHidden=false
    var settlementChanging by mutableStateOf(false);private set
    var qualityChanging by mutableStateOf(false);private set
    private var preparationAllowed=true
    private var worldColor=SourceWorldColor()
    private var selected:String?=null;private var resetVersion=0L
    private val appContext=context.applicationContext
    private var labelFont="system"
    private var cachedLabelCompiler:Pair<String,WorldInterfaceCompiler>?=null
    private val districtWorker=java.util.concurrent.Executors.newSingleThreadExecutor{task->Thread(task,"blockcolc-district")}
    private var districtTask:java.util.concurrent.Future<*>?=null
    private var districtEpoch=0L
    private var placingDistrict=false
    private var pendingReadout=false
    private fun cancelDistrictPlacement(){
        districtEpoch++;districtTask?.cancel(true);districtTask=null;placingDistrict=false;pendingReadout=false
    }
    private var districtScene:WorldInterfaceScene?=null
    private var districtPick=com.blockcolc.world.NativeWorldPickIndex.EMPTY
    private var placedViewport=0 to 0
    private var placedMeshes=listOf<com.blockcolc.world.NativePacketSource>()
    private var placedPick:com.blockcolc.world.NativeWorldPickIndex?=null
    private var districtLivestock=listOf<com.blockcolc.world.AnimalPoint>()
    private data class FacadeSurvey(val index:com.blockcolc.world.NativeWorldPickIndex,val building:String,val aspect:Double,val meshes:List<com.blockcolc.world.NativePacketSource>)
    @Volatile private var cachedFacade:Pair<FacadeSurvey,Double>?=null
    private var studyLandscape:Pair<com.blockcolc.world.NativePrecipitationGround?,com.blockcolc.world.NativePacketSource?>?=null
    private var districtSun:com.blockcolc.world.generation.BlockPoint?=null
    private var districtMeshes=listOf<com.blockcolc.world.NativePacketSource>()
    private data class InkPreparation(val camera:com.blockcolc.world.NativeSceneCamera,val width:Int,val height:Int,
        val picking:com.blockcolc.world.NativeWorldPickIndex,val room:com.blockcolc.world.NativePacketSource?,
        val pose:com.blockcolc.world.NativeInteriorPose?,val ground:com.blockcolc.world.NativePrecipitationGround?,
        val meshes:List<com.blockcolc.world.NativePacketSource>,val lightSky:Boolean)
    private var cachedInk:Pair<InkPreparation,com.blockcolc.world.WorldInkPlacement>?=null
    private var districtLightSky:Boolean?=null
    private var districtBuilding:String?=null
    private var arrivalBearing:Double?=null
    private var statisticsBearing:Double?=null
    private var districtAnchor:WorldInterfaceAnchor?=null
    private var districtPaper:Boolean?=null
    private var districtGround:com.blockcolc.world.NativePrecipitationGround?=null
    private var districtRoom:com.blockcolc.world.NativePacketSource?=null
    private val roomPickCompiler=com.blockcolc.world.NativeWorldPickCompiler()
    private var districtPackets:WorldInterfacePackets?=null
    var restoreOpeningPose:WorldOpeningArt?=null
    var rememberedOpening:WorldInterfaceScene?=null
    var rememberedOpeningLook=WorldOpeningLook.SETTLEMENT
    private var districtOpeningStamp:WorldOpeningStamp?=null
    private var districtWorldIdentity:WorldRequestIdentity?=null
    private var districtOpeningLook=WorldOpeningLook.SETTLEMENT
    private var districtOpeningQuality="cinematic"
    var onInterfaceAction:(String)->Unit={}
    var onInterfaceFailure:()->Unit={}
    var interfaceReady by mutableStateOf(false);private set
    var interfacePrepared by mutableStateOf(false);private set
    fun interfaceScene(value:WorldInterfaceScene?,buildingId:String?,font:String){
        if(closed||value==districtScene&&buildingId==districtBuilding&&labelFont==font)return
        labelFont=font
        if(value==null || value.site!=districtScene?.site){
            interfaceReady=false
            interfacePrepared=false
        }
        if(value==null || districtScene==null)arrivalBearing=null
        val old=districtScene
        val gallery=com.blockcolc.world.WorldInterfaceShot.GALLERY
        val exhibitChanged=value?.shot==gallery && old?.buildingId!=value.buildingId
        if(value!=null && old!=null && (value.site!=old.site || value.shot!=old.shot || exhibitChanged)){
            val incoming = view?.outdoorUserBearing ?: districtPackets?.layout?.framing?.anchor?.bearing ?: arrivalBearing
            if (value.shot == gallery && old.shot != gallery) statisticsBearing = incoming
            arrivalBearing=when{
                old.shot==gallery && value.shot!=gallery -> statisticsBearing
                value.shot==gallery -> incoming ?: Math.toRadians(52.0)
                // An index above the overview must not turn the valley behind the reader.
                old.shot == com.blockcolc.world.WorldInterfaceShot.OVERVIEW && value.site == WorldInterfaceSite.STATISTICS -> incoming
                old.site == WorldInterfaceSite.STATISTICS && value.shot == com.blockcolc.world.WorldInterfaceShot.OVERVIEW -> incoming
                else -> view?.outdoorUserBearing
            }
            cancelDistrictPlacement();view?.beginInterfaceTravel(value.shot)
        }
        districtScene=value;districtBuilding=buildingId
        if(value==null){
            cancelDistrictPlacement();districtPackets=null;districtAnchor=null;view?.worldInterface(null)
        }else prepareDistrict(force=true)
    }
    private fun prepareDistrict(force:Boolean=false){
        if(!active||closed)return
        val value=districtScene?:return
        if((value.site==WorldInterfaceSite.STUDY)!=(roomScene!=null))return
        val camera=roomCamera?:return
        val building=if(value.shot==com.blockcolc.world.WorldInterfaceShot.GALLERY)
            roomTargets.firstOrNull{it.id==value.buildingId && !it.id.startsWith("reward:")}
            else com.blockcolc.world.WorldDistrictTour.building(value.site,districtBuilding,roomTargets)?.let { selected ->
                if(value.shot in setOf(com.blockcolc.world.WorldInterfaceShot.QUICK,com.blockcolc.world.WorldInterfaceShot.ARMED,
                        com.blockcolc.world.WorldInterfaceShot.FOCUS)) com.blockcolc.world.WorldDistrictTour.constructed(selected,districtPick) else selected
            }
        // A start or deadline update may reuse the exact geometry while
        // changing the committed timer and its startup shot.
        val frameStamp=target?.takeIf{it.sceneIdentity==districtWorldIdentity}?.let{
            WorldOpeningStamp(it.identity.database,it.identity.replacementGeneration,it.document.sha256)
        }?:districtOpeningStamp
        val frameQuality=districtOpeningQuality
        val frameLook=districtOpeningLook
        val resume=rememberedOpening?.takeIf{it.shot.isOpeningShot()&&rememberedOpeningLook==frameLook}
        val openingBearing=restoreOpeningPose?.takeIf{
            it.belongsTo(frameStamp)&&it.view.matches(value,frameQuality,frameLook)&&it.fits(width.toFloat(),projectionHeight.toFloat())&&
                it.view.physicalBuilding==WorldOpeningView.buildingKey(building?.id)
        }?.view?.bearing
        val manual=arrivalBearing?:openingBearing
        val grazers=districtLivestock
        val meshes=districtMeshes
        val preferred=com.blockcolc.world.WorldDistrictTour.anchor(value.site,camera,building,roomTargets,roomScene?.pose,value.shot,manual)
        val ground=if(roomScene==null)precipitationContext?.ground else null
        val anchor=com.blockcolc.world.WorldDistrictTour.visibleOverview(value,preferred,camera,roomTargets,width.toDouble()/projectionHeight.coerceAtLeast(1),ground)
        val roomSource=roomScene?.source
        val viewport=width to projectionHeight
        val realWorld=districtPick
        val pose=roomScene?.pose
        val town=roomTargets
        val font=labelFont
        val lightSky=value.shot==com.blockcolc.world.WorldInterfaceShot.OVERVIEW || com.blockcolc.world.WorldInkPlacement.lightSky(atmosphere)
        val samePlacement=placedMeshes==meshes && placedViewport==viewport && placedPick===realWorld && districtAnchor==anchor && districtPaper==camera.paper && ground===districtGround && roomSource===districtRoom && districtLightSky==lightSky
        if(placingDistrict && samePlacement){
            pendingReadout=pendingReadout||force
            return
        }
        if(!force && samePlacement)return
        placedViewport=viewport;placedPick=realWorld;placedMeshes=meshes
        districtGround=ground;districtRoom=roomSource;districtLightSky=lightSky
        districtAnchor=anchor;districtPaper=camera.paper
        // A gallery may need to lift over the preceding roof. Do not first commit an
        // unsurveyed pose, especially with animations disabled.
        if(districtPackets!=null && value.shot!=com.blockcolc.world.WorldInterfaceShot.GALLERY){
            val ratio=viewport.first.toDouble()/viewport.second.coerceAtLeast(1)
            val known=building?.let{b->cachedFacade?.takeIf{it.first==FacadeSurvey(realWorld,b.id,ratio,meshes)}?.second}
            val preview=if(manual==null && value.site==WorldInterfaceSite.CLOCK && known!=null)
                com.blockcolc.world.WorldDistrictTour.anchor(value.site,camera,building,town,pose,value.shot,known) else anchor
            view?.aimInterface(com.blockcolc.world.WorldInterfaceArchitecture.layout(value,preview).framing)
        }
        val ticket=++districtEpoch
        districtTask?.cancel(true)
        placingDistrict=true;pendingReadout=false
        // Lighting can be sampled while terrain and the GPU upload are in flight.
        // Survey a fresh camera against the light the user will actually see.
        // A cached or manually chosen view remains stable throughout the shot.
        val sun = atmosphere?.sun?.sunPosition?.let { p ->
            val length = kotlin.math.sqrt(p.x*p.x + p.y*p.y + p.z*p.z)
            if (length > 1e-6) com.blockcolc.world.generation.BlockPoint(p.x/length,p.y/length,p.z/length) else null
        } ?: districtSun
        val queuedAt=System.nanoTime()
        districtTask=districtWorker.submit{
            val started=System.nanoTime()
            runCatching{
                val roomPick=roomSource?.let{roomPickCompiler.prepare(listOf(it),true)}?:com.blockcolc.world.NativeWorldPickIndex.EMPTY
                val occlusion=com.blockcolc.world.WorldInterfaceOcclusion(ground,roomPick)
                val preparation=InkPreparation(camera,viewport.first,viewport.second,realWorld,roomSource,pose,ground,meshes,lightSky)
                val ink=cachedInk?.takeIf{it.first==preparation}?.second?:com.blockcolc.world.WorldInkPlacement(camera,town,pose,viewport.first,viewport.second,realWorld,occlusion,if(roomSource==null)meshes else listOf(roomSource),lightSky).also{cachedInk=preparation to it}
                val beforeSurvey=System.nanoTime()
                if(openingBearing!=null&&building!=null){
                    val ratio=viewport.first.toDouble()/viewport.second
                    cachedFacade=FacadeSurvey(realWorld,building.id,ratio,meshes) to openingBearing
                }
                val address=if(manual==null && building!=null && value.site==WorldInterfaceSite.CLOCK && viewport.first>0 && viewport.second>0){
                    val ratio=viewport.first.toDouble()/viewport.second
                    val key=FacadeSurvey(realWorld,building.id,ratio,meshes)
                    val heading=cachedFacade?.takeIf{it.first==key}?.second?:com.blockcolc.world.WorldDistrictTour.facadeBearing(camera,building,town,realWorld,grazers,ratio,occlusion,sun,meshes).also{cachedFacade=key to it}
                    com.blockcolc.world.WorldDistrictTour.anchor(value.site,camera,building,town,pose,value.shot,heading)
                }else anchor
                val surveyNs=System.nanoTime()-beforeSurvey
                val compiler=cachedLabelCompiler?.takeIf{it.first==font}?.second?:WorldInterfaceCompiler(AndroidWorldLettering(appContext,font)).also{cachedLabelCompiler=font to it}
                compiler.prepare(value,address,camera.paper,ground,ink).let{built->built.copy(occlusion=occlusion,contourSource=meshes.find{it.owner=="building:"+building?.id},cost=built.cost.copy(queueNs=started-queuedAt,surveyNs=surveyNs))}
            }.onSuccess{result->main.post{
                if(!closed&&ticket==districtEpoch){
                    districtPackets=result
                    interfacePrepared=true
                    view?.worldInterface(result)
                    if(frameStamp!=null&&resume!=null){
                        val cache=WorldOpeningCache.get(appContext)
                        if(resume.shot==value.shot&&resume.buildingId==value.buildingId){
                            cache.prepare(frameStamp,frameQuality,frameLook,result.layout,meshes)
                        } else if(roomSource==null){
                            val facade=com.blockcolc.world.WorldDistrictTour.building(WorldInterfaceSite.CLOCK,resume.buildingId,town)?.let{
                                if(resume.shot==com.blockcolc.world.WorldInterfaceShot.REST)it
                                else com.blockcolc.world.WorldDistrictTour.constructed(it,realWorld)
                            }
                            cache.prepare(frameStamp,frameQuality,frameLook,resume,viewport.first,viewport.second,facade?.id,meshes){
                                val occlusion=com.blockcolc.world.WorldInterfaceOcclusion(ground)
                                val ratio=viewport.first.toDouble()/viewport.second
                                val bearing=facade?.let{com.blockcolc.world.WorldDistrictTour.facadeBearing(camera,it,town,realWorld,grazers,ratio,occlusion,sun,meshes)}
                                val anchor=com.blockcolc.world.WorldDistrictTour.anchor(WorldInterfaceSite.CLOCK,camera,facade,town,null,resume.shot,bearing)
                                val ink=com.blockcolc.world.WorldInkPlacement(camera,town,null,viewport.first,viewport.second,realWorld,occlusion,meshes,lightSky)
                                ink.place(com.blockcolc.world.WorldInterfaceArchitecture.layout(resume,anchor))
                            }
                        }
                    }
                    placingDistrict=false
                    if(pendingReadout){pendingReadout=false;prepareDistrict(force=true)}
                }
            }}.onFailure{e->main.post{if(!closed&&ticket==districtEpoch){
                placingDistrict=false;pendingReadout=false
                android.util.Log.e("BlockcolcWorld","District geometry preparation failed",e)
                onInterfaceFailure()
            }}}
        }
    }
    private var immersiveCue: ImmersiveCameraCue? = null
    private var reduceCameraMotion = false
    fun direct(cue: ImmersiveCameraCue?, reduceMotion: Boolean) {
        if (closed || cue == immersiveCue && (cue == null || reduceMotion == reduceCameraMotion)) return
        immersiveCue = cue
        reduceCameraMotion = reduceMotion
        if (hasScene) {
            view?.direct(cue, reduceMotion)
            if (cue == null) view?.navigate(selected)
        }
    }
    var openingTarget:String?=null
    var onBuildingPicked:(String)->Unit={}
    private var openingConsumed=false
    var opening by mutableStateOf(true);private set
    private var indoors=false;private var furniture=emptyList<NativeInteriorItem>()
    private var roomCamera:NativeSceneCamera?=null;private var roomTargets=emptyList<NativeOrbitTarget>()
    private val roomWorker=java.util.concurrent.Executors.newSingleThreadExecutor{work->Thread(work,"blockcolc-study-preparation")}
    private val roomCompiler by lazy{NativeInteriorCompiler()}
    private val roomResources=com.blockcolc.preview.resources.NativeWorldResourcePreparation(com.blockcolc.preview.resources.NativeResourceController.get(context.applicationContext),com.blockcolc.world.NativeInteriorBlocks.blockIds)
    private var roomTask:java.util.concurrent.Future<*>?=null;private var roomEpoch=0L;private var roomScene:NativeInteriorScene?=null
    private data class StudyInputs(val camera:NativeSceneCamera,val targets:List<NativeOrbitTarget>,val items:List<NativeInteriorItem>,val selection:ResourceWorldSelection?,val aspect:Double)
    private var preparedStudy:Pair<StudyInputs,NativeInteriorScene>?=null
    var roomLoading by mutableStateOf(false);private set
    var roomError by mutableStateOf(false);private set
    fun interior(value:Boolean,items:List<NativeInteriorItem>){
        if(closed||indoors==value&&furniture==items)return
        indoors=value;furniture=items.toList();prepareRoom()
    }
    private fun prepareRoom(){
        val ground=if(districtScene==null)null else precipitationContext?.ground
        val site=ground to (if(ground==null)null else districtMeshes.firstOrNull{it.owner=="world"})
        val ticket=++roomEpoch;roomTask?.cancel(true);roomTask=null
        roomError=false
        if(!indoors){
            val previous=roomScene;roomScene=null;val current=view
            if(previous!=null&&current!=null){roomLoading=true;current.interior(null,onPresented={if(!closed&&roomEpoch==ticket&&view===current)roomLoading=false})}else roomLoading=false
            prepareDistrict()
            return
        }
        val camera=roomCamera?:return;val targets=roomTargets.toList();val items=furniture.toList();roomLoading=true
        val roomAspect=if(width>0&&projectionHeight>0)width.toDouble()/projectionHeight else camera.aspect
        val inputs=StudyInputs(camera,targets,items,resourceSelection,roomAspect)
        fun adopt(candidate:NativeInteriorScene){
            if(closed||!indoors||roomEpoch!=ticket)return
            studyLandscape=site
            preparedStudy=inputs to candidate
            roomScene=candidate
            val current=view?:return
            current.interior(candidate,onPresented={if(!closed&&roomEpoch==ticket&&view===current)roomLoading=false})
            prepareDistrict()
        }
        val roomCompiler=this.roomCompiler.onLandscape(site.first,site.second)
        val retained=preparedStudy?.takeIf{studyLandscape==site}
        if(retained?.first==inputs){adopt(retained.second);return}
        roomTask=roomWorker.submit{runCatching{
            val cancelled={Thread.currentThread().isInterrupted}
            roomCompiler.prepare(camera,targets,items,roomResources.prepare(inputs.selection,cancelled),cancelled,aspect=roomAspect)
        }.onSuccess{candidate->main.post{adopt(candidate)}}.onFailure{failure->main.post{if(!closed&&roomEpoch==ticket){roomLoading=false;roomError=true;android.util.Log.w("BlockcolcWorld","Study preparation failed",failure)}}}}
    }
    fun retryRoom(){if(!closed)prepareRoom()}
    var targetIds by mutableStateOf<List<String>>(emptyList());private set
    private data class PreparationKey(val request:WorldRequestIdentity,val environment:String,val quality:String,val buildingCondition:Int?,val outlines:String,val resources:ResourceWorldSelection,val narrative:WorldDisplayNarrative=WorldDisplayNarrative.SETTLEMENT,val singleBackdrop:SingleBuildingBackdrop=SingleBuildingBackdrop.MAQUETTE,val singleOwnerId:String?=null,val darkSurface:Boolean=false,val immersiveInterface:Boolean=false)
    private var buildingCondition:Int?=null
    private var outlineVisibility="current"
    private var resourceSelection:ResourceWorldSelection?=ResourceWorldSelection()
    private var narrative=WorldDisplayNarrative.SETTLEMENT
    private var singleBackdrop=SingleBuildingBackdrop.MAQUETTE
    private var singleOwnerId:String?=null
    private var darkTheme=false
    private var queued by mutableStateOf<PreparationKey?>(null)
    private var pendingKey:PreparationKey?=null
    private var residentKey by mutableStateOf<PreparationKey?>(null)
    private val paperResources=ResourceWorldSelection()
    // An interactive retained scene can still belong to the previous commit.
    // Only its own GPU acknowledgement makes the requested scene current.
    fun presentedAppearance(environment:String?,quality:String,narrative:WorldDisplayNarrative=this.narrative,singleBackdrop:SingleBuildingBackdrop=this.singleBackdrop):Boolean=
        residentKey?.let{it.environment==environment&&it.quality==quality&&it.narrative==narrative&&(narrative!=WorldDisplayNarrative.SINGLE||it.singleBackdrop==singleBackdrop)}==true

    fun currentScene(input:CommittedWorldInput?,quality:String,condition:Int?,outlines:String,resources:ResourceWorldSelection?,narrative:WorldDisplayNarrative=WorldDisplayNarrative.SETTLEMENT,singleBackdrop:SingleBuildingBackdrop=SingleBuildingBackdrop.MAQUETTE,singleOwnerId:String?=null,darkSurface:Boolean=false):Boolean =
        input!=null&&hasScene&&!loading&&!error&&!roomLoading&&!roomError&&residentKey==queued&&
            (if(quality=="paper")paperResources else resources)?.let{
                residentKey==PreparationKey(input.sceneIdentity,input.environmentStyle,quality,condition,outlines,it,narrative,singleBackdrop,singleOwnerId,if(narrative==WorldDisplayNarrative.SINGLE&&singleBackdrop==SingleBuildingBackdrop.MAQUETTE)darkSurface else false,districtScene!=null)
            }==true
    private var pendingPresentation=-1L
    private var pendingView:NativeGeneratedScene?=null
    private var epoch=0L;private var recreateNeeded=false;private var width=0;private var height=0
    private val environmentWorker=ScheduledThreadPoolExecutor(1){work->Thread(work,"blockcolc-native-environment")}.apply{removeOnCancelPolicy=true}
    private var environmentTask:ScheduledFuture<*>?=null
    private var environmentContext:NativeEnvironmentContext?=null
    private var atmosphere:NativeAtmosphereFacts?=null
    private var cloudContext:NativeCloudContext?=null;private var cloudKey:NativeCloudKey?=null
    private val environmentClouds=NativeCloudCompiler()
    private var precipitationContext:NativePrecipitationContext?=null;private var precipitationKey:NativePrecipitationKey?=null
    private var cloudRandomTail=0L
    private val environmentPrecipitation=NativePrecipitationCompiler()
    private data class SampledEnvironment(val uniforms:NativeSceneEnvironment,val clouds:com.blockcolc.world.NativeCloudPrepared?,
        val precipitation:NativePrecipitationPrepared?,val randomTail:Long)
    private var environmentEpoch=0L;private var environmentSequence=0L
    private var appliedAtmosphere:Pair<Long,NativeAtmosphereFacts>?=null
    var viewKey by mutableStateOf<Long?>(null);private set
    var loading by mutableStateOf(false);private set
    var error by mutableStateOf(false);private set
    var hasScene by mutableStateOf(false);private set
    var loadProgress by mutableFloatStateOf(0.18f);private set
    var singleSwitching by mutableStateOf(false);private set
    private var projectionHeight=0;private var projectionTop=0;private var projectionEpoch=0L
    private var backdrop:NativeBackdrop?=null
    fun projectionWindow(height:Int,top:Int,target:NativeBackdrop?){
        backdrop=target;if(projectionHeight==height&&projectionTop==top)return
        val first=projectionHeight<=0;projectionHeight=height;projectionTop=top
        presentProjection()
        if(first&&height>0&&active&&queued==null)main.post{if(!closed)request(this.target,visible,quality)}
        if(!first&&indoors)prepareRoom()
        if(!first&&districtScene!=null)prepareDistrict()
    }
    private fun presentProjection(){
        backdrop?.presentedWindow=null
        val ticket=++projectionEpoch
        val current=view?:return
        val window=NativePresentedWindow(width,projectionHeight,projectionTop)
        current.projectionWindow(window.height,window.top,window.width){
            if(!closed&&ticket==projectionEpoch&&view===current)backdrop?.presentedWindow=window
        }
    }
    private var clipBottom:Int?=null
    fun clip(value:Int?){clipBottom=value;view?.visibleRegion(value)}
    // `visible` already includes the route and Activity lifecycle. `active` is
    // updated by the later request effect; gating here on its previous value
    // left a retained world without glass after returning from Settings.
    fun backdrop(target:NativeBackdrop?,visible:Boolean,bounds:Rect){target?.configure(view,visible&&!error,bounds)}
    fun resize(width:Int,height:Int){
        val firstSize=this.width<=0||this.height<=0
        val widthChanged=this.width!=width
        this.width=width;this.height=height
        if(widthChanged&&projectionHeight>0)presentProjection()
        if(firstSize&&width>0&&height>0)main.post{if(!closed&&active&&queued==null)request(target,visible,quality)}
        if(!firstSize&&widthChanged&&indoors)prepareRoom()
    }
    fun createView(context:Context,key:Long):NativeWorldView {
        return com.blockcolc.preview.NativeStartupTrace.measure("world-view-create",benchmark=true){createViewNow(context,key).also(::connectDistrict)}
    }
    private fun createViewNow(context:Context,key:Long):NativeWorldView {
        check(!closed&&key==viewKey&&view==null)
        val input=checkNotNull(pendingView)
        // Same signed performance build, with the stock renderer as control.
        val stockShadows = BuildConfig.BUILD_TYPE == "benchmark" &&
            (context as? android.app.Activity)?.intent?.getBooleanExtra("p4StockShadows", false) == true
        val next=NativeWorldView.generated(context,input,{generation,revision,presentation->
            if(!closed&&key==viewKey&&active&&presentation==pendingPresentation&&queued==pendingKey&&target?.sceneIdentity?.let{
                    it.replacementGeneration==generation&&it.revision==revision}==true){residentKey=pendingKey;loading=false;hasScene=true;loadProgress=1f;singleSwitching=false
                settlementChanging=false;qualityChanging=false
                pendingKey?.request?.let{interaction.scene(it.database,it.replacementGeneration,targetIds)}
                if(visible)playOpening()
                com.blockcolc.preview.NativeStartupTrace.point("world-presented")
                if(visible)startEnvironment(presentation)else view?.pause()}
        },{status->
            if(!closed&&key==viewKey&&status=="NATIVE_PREPARED")com.blockcolc.preview.NativeStartupTrace.point("world-renderer-prepared")
            if(!closed&&key==viewKey&&status=="NATIVE_PREPARED")immersiveCue?.let{view?.direct(it,reduceCameraMotion)}
            if(!closed&&key==viewKey&&status=="NATIVE_INTERIOR_ERROR"){roomLoading=false;roomError=true}
            // A callback from a retired engine must not mark its successor as
            // broken. A fatal renderer cannot be repaired by updateGenerated.
            if(!closed&&key==viewKey&&(status.startsWith("ERROR:")||status=="NATIVE_UPDATE_ERROR" || status=="NATIVE_INTERIOR_ERROR")){
                stopEnvironment();opening=false;singleSwitching=false;recreateNeeded=true;residentKey=null;pendingKey=null;queued=null;loading=false;error=true
                if(districtScene!=null){interfaceReady=false;onInterfaceFailure()}
            }
        },{generation,revision,presentation,id->
            val resident=residentKey?.request
            if(!closed&&key==viewKey&&active&&hasScene&&!loading&&!error&&!interaction.indoors&&interaction.resetVersion==resetVersion&&interaction.selected==selected&&presentation==pendingPresentation&&resident==target?.sceneIdentity&&resident?.replacementGeneration==generation&&resident.revision==revision&&id in targetIds){
                val timerOnly = immersiveCue?.let { it.shot == ImmersiveShot.FOCUS || it.shot == ImmersiveShot.REPORT }
                    ?: (backdrop?.immersive == true)
                if(timerOnly)interaction.focusWithoutMemory(id)
                else{interaction.pick(id);onBuildingPicked(id)}
            }
        }, optimizeRendering = !stockShadows, onCameraMoved = { main.post { if(!closed)interaction.markCameraMoved() } }, onWorldTap = { main.post { if(!closed)interaction.recordWorldTap() } })
        view=next;roomScene?.let{candidate->val ticket=roomEpoch;next.interior(candidate,onPresented={if(!closed&&roomEpoch==ticket&&view===next)roomLoading=false})}
        presentProjection();next.visibleRegion(clipBottom);pendingView=null;next.navigate(selected);if(!openingConsumed)next.prepareOpening(openingTarget);next.worldColor(worldColor);if(active)next.resume();return next
    }
    fun navigate(id:String?,version:Long,animate:Boolean=false){
        if(closed)return
        val reset=version!=resetVersion
        val changed=id!=selected
        selected=id;resetVersion=version
        // Reopening a sheet or refreshing study furniture keeps its composition.
        if (immersiveCue != null && !reset && (!changed || immersiveCue?.buildingId == id)) return
        view?.navigate(id,reset,animate=animate&&!reset&&changed,reduceMotion=immersiveCue!=null&&reduceCameraMotion)
    }
    private fun connectDistrict(next:NativeWorldView) {
        next.onInterfaceAction=onInterfaceAction@{action->
            if (closed || !active || error || view !== next) return@onInterfaceAction
            val scene = districtScene
            val allowed = action.startsWith("gesture/") ||
                action.startsWith("day-range/") && scene?.site == com.blockcolc.world.WorldInterfaceSite.STATISTICS ||
                action.startsWith("time/") && scene?.timeScale != null ||
                action.startsWith("furniture/") && roomScene?.items?.any { "furniture/" + it.id == action } == true ||
                scene?.acceptsSpatialHit(action) { it in targetIds } == true ||
                scene?.objects?.any { it.action == action } == true
            if (allowed) onInterfaceAction(action)
        }
        next.onInterfacePresented={if(!closed&&view===next&&districtScene!=null)interfaceReady=true}
        districtPackets?.let(next::worldInterface)
        if(immersiveCue!=null){
            if(!openingConsumed)next.prepareOpening(openingTarget,stationary=true)
            immersiveCue?.let{next.direct(it,reduceCameraMotion)}
            prepareDistrict()
        }
    }
    fun color(value:SourceWorldColor){if(closed||worldColor==value)return;worldColor=value;view?.worldColor(value)}
    fun atmosphere(value:NativeAtmosphereFacts?){
        if(closed||atmosphere==value)return
        val toneChanged=com.blockcolc.world.WorldInkPlacement.lightSky(atmosphere)!=com.blockcolc.world.WorldInkPlacement.lightSky(value)
        atmosphere=value;appliedAtmosphere=null;stopEnvironment()
        if(toneChanged && districtScene!=null)prepareDistrict()
        if(active&&hasScene&&residentKey==queued)startEnvironment(pendingPresentation)
    }
    private fun playOpening(){
        if(openingConsumed){
            immersiveCue?.let { view?.direct(it, reduceCameraMotion) }
            return
        }
        val key=viewKey
        openingConsumed=true
        selected=openingTarget?.takeIf{it in targetIds}
        interaction.focusWithoutMemory(selected)
        val cue = immersiveCue
        if (cue != null) {
            opening = false
            view?.direct(cue, reduceCameraMotion)
        } else view?.playOpening(selected){if(!closed&&key==viewKey)opening=false}
    }

    fun request(input:CommittedWorldInput?,visible:Boolean,quality:String,buildingCondition:Int?=this.buildingCondition,outlineVisibility:String=this.outlineVisibility,resourceSelection:ResourceWorldSelection?=this.resourceSelection,allowPreparation:Boolean=this.preparationAllowed,prepareHidden:Boolean=this.keepPreparingHidden,narrative:WorldDisplayNarrative=this.narrative,singleBackdrop:SingleBuildingBackdrop=this.singleBackdrop,singleOwnerId:String?=this.singleOwnerId,darkSurface:Boolean=this.darkTheme){
        check(Looper.myLooper()==Looper.getMainLooper());require(buildingCondition==null||buildingCondition in 0..10000)
        val outlines=com.blockcolc.world.NativeOutlineVisibility.fromWire(outlineVisibility)
        if(closed)return
        val changedSettlement=target!=null&&input!=null&&(target?.environmentStyle!=input.environmentStyle||this.narrative!=narrative||(narrative==WorldDisplayNarrative.SINGLE&&this.singleBackdrop!=singleBackdrop))
        val changedQuality=target!=null&&this.quality!=quality
        val updatedOpeningState=input!=null&&input.identity!=target?.identity&&input.sceneIdentity==target?.sceneIdentity
        val switchingSingle=narrative==WorldDisplayNarrative.SINGLE&&this.narrative==WorldDisplayNarrative.SINGLE&&hasScene&&!changedSettlement&&!changedQuality&&this.singleOwnerId!=null&&singleOwnerId!=null&&this.singleOwnerId!=singleOwnerId
        if(this.buildingCondition!=buildingCondition)appliedAtmosphere=null
        if(changedSettlement)settlementChanging=true
        if(changedQuality)qualityChanging=true
        if(changedSettlement||changedQuality)error=false
        if(switchingSingle)singleSwitching=true
        if(this.resourceSelection!=resourceSelection)preparedStudy=null
        this.target=input;this.quality=quality;this.buildingCondition=buildingCondition;this.outlineVisibility=outlineVisibility;this.resourceSelection=resourceSelection;preparationAllowed=allowPreparation
        this.narrative=narrative;this.singleBackdrop=singleBackdrop;this.singleOwnerId=singleOwnerId;this.darkTheme=darkSurface
        val wasActive=active
        val wasVisible=this.visible
        this.visible=visible;keepPreparingHidden=prepareHidden
        active=visible||prepareHidden&&(settlementChanging||qualityChanging)&&!error
        if(!active){
            if(wasActive){cancelDistrictPlacement();session.cancelPending();stopEnvironment();singleSwitching=false;queued=null;if(residentKey==null)pendingPresentation= -1;view?.pause()}
            return
        }
        if(!wasActive)prepareDistrict(force=true)
        if(!wasActive||visible&&!wasVisible)view?.resume()
        if(input==null)return
        val changingAppearance=settlementChanging||qualityChanging
        if(changingAppearance){loading=true;loadProgress=0.18f}
        if(!allowPreparation&&!hasScene){loading=true;return}
        val selectedResources=if(quality=="paper")paperResources else resourceSelection?:run{loading=!hasScene||changingAppearance;return}
        val sampled=atmosphere?:run{loading=!hasScene||changingAppearance;return}
        val ocean=input.environmentStyle=="ocean-island"
        // The committed terrain can reach Compose before the shared weather clock.
        // Sample its current time immediately with the terrain's correct preset.
        val facts=if(sampled.inputs.ocean==ocean)sampled else sampled.inputs.copy(ocean=ocean).sample(sampled.time)
        // CPU preparation may finish before the first Compose measurement.
        // Do not fit the initial camera to an arbitrary fallback aspect ratio.
        if(width<=0||height<=0||projectionHeight<=0){loading=!hasScene||changingAppearance;return}
        val effectiveDark=narrative==WorldDisplayNarrative.SINGLE&&singleBackdrop==SingleBuildingBackdrop.MAQUETTE&&darkSurface
        val includeInterface=districtScene!=null
        val key=PreparationKey(input.sceneIdentity,input.environmentStyle,quality,buildingCondition,outlineVisibility,selectedResources,narrative,singleBackdrop,singleOwnerId,effectiveDark,includeInterface)
        if(queued==key){
            if(updatedOpeningState&&includeInterface)prepareDistrict(force=true)
            return
        }
        if(hasScene&&view!=null&&!recreateNeeded&&!error&&residentKey==key&&pendingKey==key){
            queued=key;loading=false;loadProgress=1f;singleSwitching=false;settlementChanging=false;qualityChanging=false
            if(visible){playOpening();startEnvironment(pendingPresentation)}else view?.pause()
            return
        }
        stopEnvironment();queued=key;loading=!hasScene||changingAppearance;if(loading)loadProgress=0.18f;error=false
        if(BuildConfig.DEBUG&&changingAppearance)android.util.Log.i("BlockcolcWorldChange","prepare ${key.environment} ${key.narrative.wire} ${key.quality} r${key.request.revision}")
        val tier=when(quality){"paper"->NativeLightingQuality.PAPER;"performance"->NativeLightingQuality.LOW;"balanced"->NativeLightingQuality.BALANCED;else->NativeLightingQuality.HIGH}
        val aspect=width.toDouble()/projectionHeight
        val priorSpatial=spatial
        session.request(input.sceneIdentity,input.document,WorldTerrainOptions(rendering=WorldRenderOptions(facts.time,zone=facts.inputs.zone,quality=tier,aspect=aspect,worldColor=worldColor,
            weather=facts.inputs.weather,coordinates=facts.inputs.coordinates,atmosphere=facts,outlines=outlines,
            narrative=narrative,singleBackdrop=singleBackdrop,singleOwnerId=singleOwnerId,darkSurface=effectiveDark,immersiveInterface=includeInterface),buildingCondition=buildingCondition,resourceSelection=selectedResources),onReady={prepared->
            if(!closed&&active&&queued==key&&target?.sceneIdentity==prepared.identity){
                if(BuildConfig.DEBUG&&changingAppearance)android.util.Log.i("BlockcolcWorldChange","prepared ${key.environment} r${key.request.revision}")
                val frame=checkNotNull(prepared.frame);val changedDatabase=database!=prepared.identity.database;pendingKey=key;pendingPresentation=frame.scene.presentationIdentity
                appliedAtmosphere=null
                val surfaceChanged=precipitationContext?.ground?.texture?.identity!=frame.precipitationContext.ground?.texture?.identity
                precipitationContext=frame.precipitationContext
                districtPick=frame.scene.picking
                val openingStamp=WorldOpeningStamp(prepared.identity.database,prepared.identity.replacementGeneration,prepared.sourceSha)
                // A committed phase can change the opening even when scene preparation reuses every mesh.
                val openingChanged=includeInterface&&districtOpeningStamp!=openingStamp
                districtWorldIdentity=prepared.identity
                districtOpeningStamp=openingStamp
                districtOpeningLook=WorldOpeningLook.from(key.narrative,key.singleBackdrop)
                districtOpeningQuality=key.quality
                districtSun=frame.scene.environment.sky?.sunDirection
                districtMeshes=if(includeInterface)frame.scene.sources.filter{it.layer==com.blockcolc.world.NativePacketLayer.STATIC && it.world!=null} else emptyList()
                districtLivestock=frame.scene.animals?.initial?.agents?.filter{it.kind=="land"}?.map{it.position}.orEmpty()
                targetIds=frame.scene.orbitTargets.map{it.id}
                val roomChanged=roomCamera?.target!=frame.scene.camera.target||roomTargets!=frame.scene.orbitTargets||includeInterface && surfaceChanged
                roomCamera=frame.scene.camera;roomTargets=frame.scene.orbitTargets
                if(indoors&&roomChanged)prepareRoom()
                environmentContext=frame.environmentContext
                cloudContext=frame.cloudContext;cloudKey=frame.clouds.key
                cloudRandomTail=frame.clouds.randomTail;precipitationKey=frame.precipitation.key
                prepareDistrict(force=openingChanged)
                if(changedDatabase||narrative==WorldDisplayNarrative.SETTLEMENT&&spatial!=frame.spatialKey)loading=true
                val animateSingleArrival=narrative==WorldDisplayNarrative.SINGLE&&priorSpatial!=null&&priorSpatial.startsWith("single:")&&priorSpatial!=frame.spatialKey
                if(view==null||changedDatabase||recreateNeeded){
                    viewKey=null;view?.close();view=null;hasScene=false;loading=true
                    pendingView=frame.scene;database=prepared.identity.database;recreateNeeded=false;viewKey=++epoch
                }else {view!!.updateGenerated(frame.scene,spatial!=frame.spatialKey,animateSingleArrival=animateSingleArrival);view!!.worldColor(worldColor)}
                spatial=frame.spatialKey
                database=prepared.identity.database
            }
        },onFailure={failure->if(!closed&&active&&queued==key&&target?.sceneIdentity==input.sceneIdentity){loading=false;singleSwitching=false;error=true;queued=null;android.util.Log.e("BlockcolcP3","Native world preparation failed",failure);if(districtScene!=null){interfaceReady=false;onInterfaceFailure()}}},
            onProgress={fraction->if(!closed&&queued==key)loadProgress=maxOf(loadProgress,fraction)})
    }
    private fun stopEnvironment(){environmentEpoch++;environmentTask?.cancel(true);environmentTask=null}
    private fun startEnvironment(presentation:Long){
        if(environmentTask!=null||closed||!active||presentation!=pendingPresentation)return
        val isMaquette=narrative==WorldDisplayNarrative.SINGLE&&singleBackdrop==SingleBuildingBackdrop.MAQUETTE
        val before=environmentContext?:return
        val facts=atmosphere?.takeIf{it.inputs.ocean==before.ocean}?:return
        if(appliedAtmosphere?.let{it.first==presentation&&it.second==facts}==true)return
        val sampling=before.adopting(facts);environmentContext=sampling
        val cloudSampling=cloudContext?:return;val rainSampling=precipitationContext?:return;val epoch=environmentEpoch
        val beforeCloud=cloudKey;val beforeRain=precipitationKey;val beforeRandom=cloudRandomTail
        val darkForMaquette=darkTheme
        environmentTask=environmentWorker.schedule({
                val result=runCatching{
                    val rawSample=sampling.project(facts);val paper=sampling.quality==NativeLightingQuality.PAPER
                    val sample=if(isMaquette)NativeWorldPacketCompiler.maquetteEnvironment(rawSample,sampling.quality,darkForMaquette) else rawSample
                    val cloud=if(isMaquette){environmentClouds.clear();null}else{
                        val key=NativeCloudCompiler.key(cloudSampling,sample.weather,sampling.quality.cloudDensity,paper)
                        if(key==beforeCloud){environmentClouds.clear();null}else environmentClouds.prepare(cloudSampling,sample.weather,sampling.quality.cloudDensity,paper=paper)
                    }
                    val tail=cloud?.randomTail?:beforeRandom
                    val rainKey=NativePrecipitationCompiler.key(rainSampling,sample.weather,sampling.quality.cloudDensity,tail,paper)
                    val rain=if(rainKey==beforeRain){environmentPrecipitation.clear();null}else environmentPrecipitation.prepare(rainSampling,sample.weather,sampling.quality.cloudDensity,tail,paper=paper)
                    SampledEnvironment(sample.uniforms(),cloud,rain,tail)
                }
                main.post{
                    if(closed||!active||epoch!=environmentEpoch||presentation!=pendingPresentation||environmentContext!==sampling)return@post
                    fun finish(){environmentTask=null}
                    result.onSuccess{sample->
                        val world=view
                        if(world==null)finish()else world.updateEnvironment(presentation,++environmentSequence,sample.uniforms,sample.clouds?.source,sample.precipitation?.source){accepted->
                            if(!closed&&active&&epoch==environmentEpoch&&presentation==pendingPresentation&&environmentContext===sampling){
                                if(accepted){
                                    appliedAtmosphere=presentation to facts
                                    sample.clouds?.let{cloudKey=it.key}
                                    sample.precipitation?.let{precipitationKey=it.key}
                                    cloudRandomTail=sample.randomTail
                                }
                                finish()
                            }
                        }
                    }.onFailure{android.util.Log.w("BlockcolcP3","Native environment sampling deferred",it);finish()}
                }
            },0,TimeUnit.MILLISECONDS)
        // The shared application clock publishes future facts. Hidden worlds
        // stop this GPU projection lane without stopping the audio's weather.
    }
    // The Activity's Compose frame clock can already be stopped. Cancel the
    // renderer and atmosphere sampler directly from the screen/lifecycle event.
    fun pausePresentation() {
        if (!closed && active) request(target, false, quality, prepareHidden = false)
    }
    fun retry(){queued=null;error=false;request(target,visible,quality)}
    override fun close(){if(closed)return;closed=true;districtEpoch++;districtTask?.cancel(true);districtWorker.shutdownNow();roomEpoch++;roomTask?.cancel(true);roomWorker.execute{roomResources.close()};roomWorker.shutdown();roomScene=null;stopEnvironment();environmentWorker.execute{environmentClouds.clear();environmentPrecipitation.clear()};environmentWorker.shutdown();session.close();viewKey=null;pendingView=null;precipitationContext=null;view?.close();view=null}
}


@Composable private fun FormalWorldAction(title:String,icon:String,onClick:()->Unit){
    var motion by remember{mutableIntStateOf(0)}
    Box(Modifier.size(36.dp).background(androidx.compose.ui.graphics.Color(0xe6141d19)).clickable(role=Role.Button,interactionSource=remember{androidx.compose.foundation.interaction.MutableInteractionSource()},indication=null){motion++;onClick()}.semantics{contentDescription=title},contentAlignment=Alignment.Center){
        NativeMotionGlyph(icon,motion,Modifier.size(18.dp),androidx.compose.ui.graphics.Color.White)
    }
}
