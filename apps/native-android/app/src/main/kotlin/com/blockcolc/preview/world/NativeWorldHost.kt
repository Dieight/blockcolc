package com.blockcolc.preview.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.content.ContextWrapper
import com.blockcolc.world.filament.NativeWorldView
import com.blockcolc.world.ImmersiveCameraCue
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceSite
import com.blockcolc.world.ImmersiveShot
import android.view.View
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.blockcolc.presentation.RoomMount
import com.blockcolc.presentation.RoomPresentation
import com.blockcolc.preview.PreviewRuntime
import com.blockcolc.preview.resources.ResourceWorldSelection
import com.blockcolc.preview.ui.LocalNativeBackdrop
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeAction
import com.blockcolc.preview.ui.NativeWorldLoadingCover
import com.blockcolc.preview.ui.durationBuildingLabel
import com.blockcolc.preview.ui.nativeScreenBounds
import com.blockcolc.world.NativeAtmosphereFacts
import com.blockcolc.world.NativeInteriorItem
import com.blockcolc.world.SourceWorldColor
import kotlinx.coroutines.delay

/** Stable composition-root host. The hidden surface only runs while it is
 * presenting a newly requested settlement or lighting quality. */
internal val LocalColdWorldCacheTag = staticCompositionLocalOf<String?> { null }

@Composable internal fun NativeWorldHost(
    runtime: PreviewRuntime,
    visible: Boolean,
    quality: String,
    modifier: Modifier = Modifier,
    worldColor: SourceWorldColor = SourceWorldColor(),
    atmosphere: NativeAtmosphereFacts?,
    buildingCondition: Int? = null,
    outlineVisibility: String = "current",
    interaction: NativeWorldInteractionState = remember { NativeWorldInteractionState() },
    labels: Map<String, String> = emptyMap(),
    resourceSelection: ResourceWorldSelection? = ResourceWorldSelection(),
    onReady: (Boolean) -> Unit = {},
    room: RoomPresentation? = null,
    retainSurface: Boolean = false,
    coverVisible: Boolean = visible,
    worldDisplayMode: String = "settlement",
    singleBuildingBackdrop: String = "maquette",
    activeProjectId: String? = null,
    darkTheme: Boolean = false,
    showBuiltinHud: Boolean = false,
    spatialSource: String? = null,
    holdConstructionUpdates: Boolean = false,
    onBuildingPicked: (String) -> Unit = {},
    immersiveCue: ImmersiveCameraCue? = null,
    interfaceScene: WorldInterfaceScene? = null,
    onInterfaceAction: (String) -> Unit = {},
    onInterfaceView: (NativeWorldView) -> Unit = {},
    onInterfaceFailure: () -> Unit = {},
    onInterfacePrepared: (Boolean) -> Unit = {},
    inputEnabled: Boolean = true,
    restoreOpeningPose: WorldOpeningArt? = null,
    rememberedOpening: WorldInterfaceScene? = null,
) {
    val context = LocalContext.current
    val ui = LocalNativeUi.current
    val cacheTag = LocalColdWorldCacheTag.current
    val usesWorldPreference=interfaceScene==null || interfaceScene.site==WorldInterfaceSite.SETTINGS ||
        interfaceScene.site==WorldInterfaceSite.REPORT ||
        interfaceScene.site==WorldInterfaceSite.CLOCK && interfaceScene.shot!=com.blockcolc.world.WorldInterfaceShot.OVERVIEW
    val narrative=if(usesWorldPreference)WorldDisplayNarrative.fromWire(worldDisplayMode) else WorldDisplayNarrative.SETTLEMENT
    val singleBackdrop=if(narrative==WorldDisplayNarrative.SINGLE)SingleBuildingBackdrop.fromWire(singleBuildingBackdrop)
        else SingleBuildingBackdrop.MAQUETTE
    val owner = remember(context, interaction, cacheTag) { NativeWorldHostOwner(context, interaction, cacheTag) }
    SideEffect { owner.audio(spatialSource.takeIf { visible }) }
    val houses = com.blockcolc.preview.ui.LocalFriendHouses.current
    val latestHouses by rememberUpdatedState(houses)
    val harbour = owner.harbour
    // Resident replacement invalidates the sun map. Do it after the camera
    // settles; hiding a revoked layer is still immediate.
    val revealHouses = visible && (!owner.opening || houses?.lights.isNullOrEmpty())
    LaunchedEffect(owner, harbour, houses?.account, houses?.residents, houses?.focusing, revealHouses) {
        if (revealHouses) owner.showNeighbours(harbour.first, harbour.second, houses?.lights.orEmpty()) { slot ->
            houses?.openHouse(slot, latestHouses)
        }
    }
    val pickedCallback by rememberUpdatedState(onBuildingPicked)
    val effectiveQuality = if (quality == "auto") remember(context) { automaticQuality(context) } else quality
    val backdrop = LocalNativeBackdrop.current
    val nativeView = LocalView.current
    var measuredBounds by remember { mutableStateOf(Rect.Zero) }
    val worldBounds = measuredBounds
    var latestWorld by remember(runtime) { mutableStateOf(runtime.committedWorld) }
    var heldWorld by remember(runtime) { mutableStateOf(runtime.committedWorld) }
    var heldActiveProjectId by remember(runtime) { mutableStateOf(activeProjectId) }
    val canHold = holdConstructionUpdates && heldWorld != null &&
        latestWorld?.identity?.database == heldWorld?.identity?.database &&
        latestWorld?.identity?.replacementGeneration == heldWorld?.identity?.replacementGeneration
    LaunchedEffect(latestWorld, activeProjectId, holdConstructionUpdates) {
        if (!holdConstructionUpdates || heldWorld == null ||
            latestWorld?.identity?.database != heldWorld?.identity?.database ||
            latestWorld?.identity?.replacementGeneration != heldWorld?.identity?.replacementGeneration
        ) {
            heldWorld = latestWorld
            heldActiveProjectId = activeProjectId
        }
    }
    val base = if (canHold) heldWorld else latestWorld
    val duration = com.blockcolc.preview.LocalDurationConstruction.current?.takeIf {
        narrative == WorldDisplayNarrative.SETTLEMENT && it.buildings.isNotEmpty()
    }
    val input = remember(base,duration) { if (duration==null) base else base?.copy(duration=duration) }
    val displayLabels = remember(labels,duration,ui.language) {
        if (duration == null) labels else labels + duration.buildings.mapIndexed { i,b ->
            b.id to ui.durationBuildingLabel(i+1)
        }.toMap()
    }
    val effectiveActiveProjectId = if (canHold) heldActiveProjectId else activeProjectId
    val singleOwnerId = if (narrative == WorldDisplayNarrative.SINGLE)
        interfaceScene?.buildingId ?: effectiveActiveProjectId else null
    val lifecycle = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>()
            .firstOrNull()?.lifecycle
    }
    var started by remember { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true) }
    val districtCue=immersiveCue ?: interfaceScene?.let { district ->
        val clock=district.objects.firstOrNull{it.role==com.blockcolc.world.WorldInterfaceRole.DISPLAY}?.id
        val shot=when(district.site){
            com.blockcolc.world.WorldInterfaceSite.CLOCK->if(clock in setOf("clock/focus","clock/extension","clock/rest"))ImmersiveShot.FOCUS else ImmersiveShot.TIMER
            com.blockcolc.world.WorldInterfaceSite.TASKS->if(interaction.selected!=null)ImmersiveShot.BUILDING else ImmersiveShot.TASKS
            com.blockcolc.world.WorldInterfaceSite.STATISTICS,com.blockcolc.world.WorldInterfaceSite.FRIENDS,com.blockcolc.world.WorldInterfaceSite.SETTINGS->ImmersiveShot.PANORAMA
            com.blockcolc.world.WorldInterfaceSite.STUDY->ImmersiveShot.STUDY
            com.blockcolc.world.WorldInterfaceSite.REPORT->ImmersiveShot.REPORT
        }
        val subject=district.buildingId ?: if(district.site==com.blockcolc.world.WorldInterfaceSite.TASKS)interaction.selected?:effectiveActiveProjectId else effectiveActiveProjectId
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
    val captureRequested = backdrop?.requested == true
    val clipBottom=if(interfaceScene!=null)null else backdrop?.clipBottom
    val projectionHeight=if(interfaceScene!=null)measuredBounds.height.toInt() else backdrop?.projectionHeight?:measuredBounds.height.toInt()
    val projectionTop=if(interfaceScene!=null)0 else backdrop?.projectionTop?:0
    val density = LocalDensity.current
    val preparingHidden = retainSurface && foreground && (owner.settlementChanging || owner.qualityChanging) && !owner.error
    val wantedSettlement = backdrop?.requestedSettlement ?: input?.environmentStyle
    val wantedQuality = backdrop?.requestedQuality ?: effectiveQuality
    val wantedNarrative=if(usesWorldPreference)WorldDisplayNarrative.fromWire(backdrop?.requestedNarrative?:worldDisplayMode)
        else WorldDisplayNarrative.SETTLEMENT
    val wantedBackdrop = SingleBuildingBackdrop.fromWire(backdrop?.requestedBackdrop ?: singleBuildingBackdrop)
    val appearanceReady = owner.presentedAppearance(wantedSettlement, wantedQuality, wantedNarrative, wantedBackdrop)
    LaunchedEffect(narrative, singleBackdrop, singleOwnerId) {
        if (narrative == WorldDisplayNarrative.SINGLE) interaction.exitInterior()
        interaction.clearCameraMoved()
    }
    var lastSettlementProject by remember(owner) { mutableStateOf<String?>(null) }
    LaunchedEffect(effectiveActiveProjectId, narrative, owner.hasScene, owner.opening, interaction.indoors, owner.targetIds) {
        if (narrative != WorldDisplayNarrative.SETTLEMENT) {
            lastSettlementProject = null
            return@LaunchedEffect
        }
        if (effectiveActiveProjectId == null) return@LaunchedEffect
        if (lastSettlementProject == null) {
            if (owner.hasScene && !owner.opening) lastSettlementProject = effectiveActiveProjectId
            return@LaunchedEffect
        }
        if (effectiveActiveProjectId != lastSettlementProject && owner.hasScene && !owner.opening &&
            !interaction.indoors && effectiveActiveProjectId in owner.targetIds
        ) {
            lastSettlementProject = effectiveActiveProjectId
            if (interaction.memory == null && interaction.selected != effectiveActiveProjectId) {
                interaction.focusWithoutMemory(effectiveActiveProjectId)
            }
        }
    }
    SideEffect {
        owner.onInterfaceAction=onInterfaceAction
        owner.onInterfaceFailure=onInterfaceFailure
        owner.restoreOpeningPose=restoreOpeningPose
        owner.rememberedOpening=rememberedOpening
        owner.rememberedOpeningLook=WorldOpeningLook.from(worldDisplayMode,singleBuildingBackdrop)
        owner.interfaceScene(interfaceScene,districtCue?.buildingId,runtime.latest.preferences.fontStyle)
        owner.direct(districtCue, ui.reduceMotion||platformStill)
        owner.onBuildingPicked = { pickedCallback(it) }
        backdrop?.ready = owner.hasScene && !owner.loading && !owner.error && appearanceReady
        backdrop?.opening = owner.opening
        backdrop?.failed = owner.error
        backdrop?.preparingSettlement = owner.settlementChanging && !owner.error
        backdrop?.preparingQuality = owner.qualityChanging && !owner.error
        backdrop?.worldSettingFailed = owner.error && (owner.settlementChanging || owner.qualityChanging)
        backdrop?.retryWorld = owner::retry
        if (appearanceReady && backdrop != null) {
            if (input?.environmentStyle == backdrop.requestedSettlement) backdrop.requestedSettlement = null
            if (effectiveQuality == backdrop.requestedQuality) backdrop.requestedQuality = null
            if (worldDisplayMode == backdrop.requestedNarrative) backdrop.requestedNarrative = null
            if (singleBuildingBackdrop == backdrop.requestedBackdrop) backdrop.requestedBackdrop = null
        }
        val current = runtime.latest
        owner.openingTarget = if (backdrop?.immersive == true || narrative == WorldDisplayNarrative.SINGLE) null else current.activeProject?.takeIf { id ->
            current.projects.any { it.id == id && it.status != "deleted" } &&
                current.workspace?.projects?.find { it.id == id }?.awaitingBuilding != true
        }
        owner.projectionWindow(projectionHeight, projectionTop, backdrop)
        owner.clip(clipBottom)
        owner.backdrop(backdrop, visible && foreground && captureRequested, worldBounds)
    }
    DisposableEffect(runtime) {
        val unsubscribe = runtime.subscribeWorld { latestWorld = it }
        onDispose { unsubscribe() }
    }
    DisposableEffect(owner) {
        onDispose {
            backdrop?.retryWorld = {}
            backdrop?.configure(null, false, Rect.Zero)
            owner.close()
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                started = true
                if (immersiveNow) wakeRevision++
            } else if (event == Lifecycle.Event.ON_STOP) {
                started = false
                if (immersiveNow) owner.pausePresentation()
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(owner.roomError,interfaceScene?.site){
        if(owner.roomError && interfaceScene?.site==WorldInterfaceSite.STUDY)owner.onInterfaceFailure()
    }
    val scenePresented=owner.hasScene&&!owner.loading&&!owner.roomLoading&&!owner.error&&!owner.singleSwitching&&appearanceReady
    val ready=visible&&foreground&&scenePresented&&(interfaceScene==null||owner.interfaceReady)
    val interfacePrepared=interfaceScene!=null&&owner.interfacePrepared&&!owner.error
    LaunchedEffect(interfacePrepared){onInterfacePrepared(interfacePrepared)}
    val readyCallback by rememberUpdatedState(onReady)
    LaunchedEffect(ready) { readyCallback(ready) }
    DisposableEffect(owner) { onDispose { readyCallback(false) } }
    val prepareWorld = interfaceScene != null || backdrop?.corePresented != false
    var heldByOtherPage by remember(owner) { mutableStateOf(false) }
    var resumeRetainedWorld by remember(owner) { mutableStateOf(true) }
    LaunchedEffect(visible, retainSurface) {
        if (!visible && retainSurface && owner.hasScene) {
            heldByOtherPage = true
            resumeRetainedWorld = false
        } else if (visible) {
            // Keep the displayed buffer while the window compositor drains
            // the tail of the page animation. There is no world rebuild here.
            if (heldByOtherPage && owner.hasScene && appearanceReady && !owner.loading) delay(150)
            heldByOtherPage = false
            resumeRetainedWorld = true
        }
    }
    val renderVisible = visible && foreground && resumeRetainedWorld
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
    LaunchedEffect(
        input,
        renderVisible,
        projectionHeight,
        wakeRevision,
        interfaceScene != null,
        effectiveQuality,
        worldAtmosphere,
        buildingCondition,
        sceneOutlines,
        resourceSelection,
        prepareWorld,
        retainSurface,
        foreground,
        preparingHidden,
        narrative,
        singleBackdrop,
        singleOwnerId,
        darkTheme,
    ) {
        owner.atmosphere(worldAtmosphere)
        owner.request(
            input,
            renderVisible,
            effectiveQuality,
            buildingCondition,
            sceneOutlines,
            resourceSelection,
            prepareWorld,
            retainSurface && foreground,
            narrative,
            singleBackdrop,
            singleOwnerId,
            darkTheme,
        )
    }
    LaunchedEffect(worldColor) { owner.color(worldColor) }
    val furniture = remember(room) {
        room?.placed?.map { p ->
            NativeInteriorItem(p.owned.item.id, p.slot.x, p.slot.y, p.slot.z, p.slot.mount == RoomMount.WALL, p.slot.quarterTurns)
        }.orEmpty()
    }
    LaunchedEffect(interaction.indoors, furniture, interaction.selected, interaction.resetVersion, narrative) {
        // Leave the room before focusing an outdoor owner. The render queue
        // otherwise rejects that focus while its indoor camera is still live.
        owner.interior(interaction.indoors && narrative == WorldDisplayNarrative.SETTLEMENT, furniture)
        owner.navigate(
            if (narrative == WorldDisplayNarrative.SINGLE) null else interaction.selected,
            interaction.resetVersion,
            animate = narrative == WorldDisplayNarrative.SETTLEMENT,
        )
    }
    var slowRoomTransition by remember(owner) { mutableStateOf(false) }
    LaunchedEffect(owner.roomLoading) {
        if (owner.roomLoading) {
            delay(180)
            slowRoomTransition = true
        } else {
            slowRoomTransition = false
        }
    }
    val targets = owner.targetIds
    var actionPage by remember(owner, targets, visible) { mutableIntStateOf(0) }
    val currentPage = actionPage
    Box(
        modifier
            .pointerInput(visible, inputEnabled) {
                if (visible && inputEnabled) awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) resumeRetainedWorld = true
                    }
                }
            }
            .then(
                if (visible) Modifier.semantics {
                    contentDescription = ui.text("聚落世界")
                    stateDescription = ui.text(
                        if (appearanceReady && owner.currentScene(input, effectiveQuality, buildingCondition, sceneOutlines, resourceSelection, narrative, singleBackdrop, singleOwnerId, darkTheme)) {
                            "世界已就绪"
                        } else {
                            "正在建造世界"
                        },
                    )
                    if (appearanceReady && inputEnabled && interfaceScene == null) {
                        customActions = worldAccessibilityActions(
                            ui, targets, displayLabels, currentPage, onPage = { actionPage = it },
                        ) { id ->
                            interaction.pick(id)
                            pickedCallback(id)
                        }
                    }
                } else Modifier.clearAndSetSemantics {},
            )
            .onGloballyPositioned { measuredBounds = it.nativeScreenBounds(nativeView) }
            .onSizeChanged { owner.resize(it.width, it.height) },
    ) {
        // Create the SurfaceView hierarchy inside AndroidView's factory. Adding
        // it later to an already measured, otherwise empty native container can
        // leave Compose with no created Surface despite an attached/sized view.
        owner.viewKey?.let { viewKey ->
            key(viewKey) {
                AndroidView(
                    factory = { owner.createView(it, viewKey).also(onInterfaceView) },
                    modifier = Modifier.fillMaxSize(),
                    update = {
                        if (interfaceScene != null) onInterfaceView(it)
                        it.visibility = if (visible || preparingHidden || retainSurface && owner.hasScene && !owner.error) View.VISIBLE else View.INVISIBLE
                        it.isEnabled = visible && inputEnabled && (appearanceReady || interfaceScene != null)
                        it.importantForAccessibility = if (visible && inputEnabled) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    },
                )
            }
        }
        val singleVeilAlpha by animateFloatAsState(
            targetValue = if (owner.singleSwitching && narrative == WorldDisplayNarrative.SINGLE && !ui.reduceMotion) 0.76f else 0f,
            animationSpec = tween(if (owner.singleSwitching) 110 else 280, easing = FastOutSlowInEasing),
            label = "single-building-switch-veil",
        )
        if (interfaceScene == null && visible && singleVeilAlpha > 0.005f && owner.hasScene && !owner.loading && appearanceReady) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = with(density) { projectionTop.toDp() })
                    .height(with(density) { projectionHeight.coerceAtLeast(1).toDp() })
                    .background(MaterialTheme.colorScheme.background.copy(alpha = singleVeilAlpha)),
            )
        }
        if (interfaceScene == null && coverVisible && foreground) {
            val bounds = if (projectionHeight > 0) {
                Modifier
                    .fillMaxWidth()
                    .padding(top = with(density) { projectionTop.toDp() })
                    .height(with(density) { projectionHeight.toDp() })
            } else {
                Modifier.fillMaxSize()
            }
            if (owner.error || owner.roomError) {
                Box(
                    bounds.background(MaterialTheme.colorScheme.background.copy(alpha = if (owner.hasScene && appearanceReady) .88f else 1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(ui.text(if (owner.error) "世界暂未准备好" else "书房暂未准备好"))
                        NativeAction(ui.text("重试"), if (owner.error) owner::retry else owner::retryRoom, primary = false, icon = "reset")
                    }
                }
            } else {
                NativeWorldLoadingCover(!appearanceReady || owner.loading || !owner.hasScene || owner.roomLoading && slowRoomTransition, owner.loadProgress, bounds)
            }
        }
        val hudReady = interfaceScene == null && showBuiltinHud && visible && foreground && owner.hasScene && !owner.loading && !owner.error && appearanceReady
        NativeWorldHud(
            hudReady = hudReady,
            immersive = backdrop?.immersive == true,
            projectionTop = projectionTop,
            environment = runtime.latest.workspace?.settings?.environment,
            labels = displayLabels,
            targetCount = owner.targetIds.size,
            room = room,
            narrative = narrative,
            interaction = interaction,
        )
    }
}
