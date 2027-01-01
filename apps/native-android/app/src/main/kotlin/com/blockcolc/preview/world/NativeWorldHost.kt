package com.blockcolc.preview.world

import android.content.ContextWrapper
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
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.presentation.RoomMount
import com.blockcolc.presentation.RoomPresentation
import com.blockcolc.presentation.errors.AppErrorCode
import com.blockcolc.preview.PreviewRuntime
import com.blockcolc.preview.resources.NativeResourceController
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

@Composable fun NativeWorldHost(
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
    sandboxMode: Boolean = false,
    sandboxPanMode: Boolean = false,
    sandboxDraftPlan: SettlementPlan? = null,
    sandboxOverlay: PlannerOverlaySpec? = null,
    sandboxFocusSerial: Int = 0,
    sandboxFocusPoint: Pair<Double, Double>? = null,
    onSandboxTap: ((Int, Int, String?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val ui = LocalNativeUi.current
    val cacheTag = LocalColdWorldCacheTag.current
    val narrative = WorldDisplayNarrative.fromWire(worldDisplayMode)
    val singleBackdrop = SingleBuildingBackdrop.fromWire(singleBuildingBackdrop)
    val owner = remember(context, interaction, cacheTag) { NativeWorldHostOwner(context, interaction, cacheTag) }
    SideEffect { owner.audio(spatialSource.takeIf { visible }) }
    val houses = com.blockcolc.preview.ui.LocalFriendHouses.current
    val latestHouses by rememberUpdatedState(houses)
    val glassFriends = com.blockcolc.preview.ui.LocalGlassFriends.current
    val latestGlassFriends by rememberUpdatedState(glassFriends)
    val harbour = owner.harbour
    // Resident replacement invalidates the sun map. Do it after the camera
    // settles; hiding a revoked layer is still immediate.
    val revealHouses = visible && (!owner.opening || houses?.lights.isNullOrEmpty())
    LaunchedEffect(owner, harbour, houses?.account, houses?.residents, houses?.focusing, revealHouses, sandboxMode) {
        if (revealHouses) owner.showNeighbours(
            harbour.first, harbour.second, houses?.lights.orEmpty(),
            interactive = houses?.focusing != true && !sandboxMode,
        ) { slot, anchor, sx, sy ->
            houses?.openHouse(slot, latestHouses, anchor, sx, sy)
        }
    }
    val trackedFriendAnchor = glassFriends?.state?.anchor
    LaunchedEffect(owner, trackedFriendAnchor) {
        owner.trackWorldAnchor(trackedFriendAnchor) { sx, sy ->
            latestGlassFriends?.state?.updateProjection(sx, sy)
        }
    }
    val sandboxTapCallback by rememberUpdatedState(onSandboxTap)
    LaunchedEffect(owner, sandboxMode, sandboxPanMode) {
        owner.setPlannerMode(
            enabled = sandboxMode && narrative == WorldDisplayNarrative.SETTLEMENT,
            panMode = sandboxPanMode,
            onTap = { gx, gz, hit -> sandboxTapCallback?.invoke(gx, gz, hit) },
        )
    }
    LaunchedEffect(owner, sandboxMode, sandboxFocusSerial) {
        val pt = sandboxFocusPoint
        if (sandboxMode && sandboxFocusSerial > 0 && pt != null) {
            owner.focusPlannerPoint(pt.first, pt.second)
        }
    }
    LaunchedEffect(owner, harbour.first, sandboxMode, sandboxOverlay) {
        if (harbour.first >= 0L) {
            owner.showPlannerOverlay(harbour.first, if (sandboxMode) sandboxOverlay else null)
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
    val singleOwnerId = if (narrative == WorldDisplayNarrative.SINGLE) effectiveActiveProjectId else null
    val lifecycle = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>()
            .firstOrNull()?.lifecycle
    }
    var foreground by remember { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true) }
    val captureRequested = backdrop?.requested == true
    val clipBottom = backdrop?.clipBottom
    val projectionHeight = backdrop?.projectionHeight ?: measuredBounds.height.toInt()
    val projectionTop = backdrop?.projectionTop ?: 0
    val density = LocalDensity.current
    val preparingHidden = retainSurface && foreground && (owner.settlementChanging || owner.qualityChanging) && !owner.error
    val wantedSettlement = backdrop?.requestedSettlement ?: input?.environmentStyle
    val wantedQuality = backdrop?.requestedQuality ?: effectiveQuality
    val wantedNarrative = WorldDisplayNarrative.fromWire(backdrop?.requestedNarrative ?: worldDisplayMode)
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
    val hostView = androidx.compose.ui.platform.LocalView.current
    SideEffect {
        owner.onBuildingPicked = {
            latestGlassFriends?.state?.dismiss()
            pickedCallback(it)
        }
        owner.onEmptyWorldTap = {
            latestGlassFriends?.state?.dismiss()
        }
        owner.onAnimalTapped = { animalId ->
            com.blockcolc.preview.ui.NativeTactileAudio.animalTap(context, animalId)
            com.blockcolc.preview.ui.NativeHaptics.softTap(hostView)
        }
        backdrop?.ready = owner.hasScene && !owner.loading && !owner.error && appearanceReady
        backdrop?.opening = owner.opening
        backdrop?.failed = owner.error
        backdrop?.worldErrorDetail = owner.errorDetail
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
            if (event == Lifecycle.Event.ON_START) foreground = true
            else if (event == Lifecycle.Event.ON_STOP) foreground = false
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val ready = visible && foreground && owner.hasScene && !owner.loading && !owner.roomLoading && !owner.error && appearanceReady
    val readyCallback by rememberUpdatedState(onReady)
    LaunchedEffect(ready) { readyCallback(ready) }
    DisposableEffect(owner) { onDispose { readyCallback(false) } }
    val prepareWorld = backdrop?.corePresented != false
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
    LaunchedEffect(
        input,
        renderVisible,
        effectiveQuality,
        atmosphere,
        buildingCondition,
        outlineVisibility,
        resourceSelection,
        prepareWorld,
        retainSurface,
        foreground,
        preparingHidden,
        narrative,
        singleBackdrop,
        singleOwnerId,
        darkTheme,
        sandboxMode,
        sandboxDraftPlan,
    ) {
        owner.atmosphere(atmosphere)
        owner.request(
            input,
            renderVisible,
            effectiveQuality,
            buildingCondition,
            outlineVisibility,
            resourceSelection,
            prepareWorld,
            retainSurface && foreground,
            narrative,
            singleBackdrop,
            singleOwnerId,
            darkTheme,
            planOverride = sandboxDraftPlan.takeIf { sandboxMode && narrative == WorldDisplayNarrative.SETTLEMENT },
            retainSurfaces = sandboxMode && narrative == WorldDisplayNarrative.SETTLEMENT,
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
            .pointerInput(visible) {
                if (visible) awaitPointerEventScope {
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
                        if (appearanceReady && owner.currentScene(input, effectiveQuality, buildingCondition, outlineVisibility, resourceSelection, narrative, singleBackdrop, singleOwnerId, darkTheme, sandboxDraftPlan.takeIf { sandboxMode && narrative == WorldDisplayNarrative.SETTLEMENT }, sandboxMode && narrative == WorldDisplayNarrative.SETTLEMENT)) {
                            "世界已就绪"
                        } else {
                            "正在建造世界"
                        },
                    )
                    if (appearanceReady) {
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
                    factory = { owner.createView(it, viewKey) },
                    modifier = Modifier.fillMaxSize(),
                    update = {
                        it.visibility = if (visible || preparingHidden || retainSurface && owner.hasScene && !owner.error) View.VISIBLE else View.INVISIBLE
                        it.isEnabled = visible && appearanceReady
                        it.importantForAccessibility = if (visible) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    },
                )
            }
        }
        val singleVeilAlpha by animateFloatAsState(
            targetValue = if (owner.singleSwitching && narrative == WorldDisplayNarrative.SINGLE && !ui.reduceMotion) 0.76f else 0f,
            animationSpec = tween(if (owner.singleSwitching) 110 else 280, easing = FastOutSlowInEasing),
            label = "single-building-switch-veil",
        )
        if (visible && singleVeilAlpha > 0.005f && owner.hasScene && !owner.loading && appearanceReady) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = with(density) { projectionTop.toDp() })
                    .height(with(density) { projectionHeight.coerceAtLeast(1).toDp() })
                    .background(MaterialTheme.colorScheme.background.copy(alpha = singleVeilAlpha)),
            )
        }
        if (coverVisible && foreground) {
            val bounds = if (projectionHeight > 0) {
                Modifier
                    .fillMaxWidth()
                    .padding(top = with(density) { projectionTop.toDp() })
                    .height(with(density) { projectionHeight.toDp() })
            } else {
                Modifier.fillMaxSize()
            }
            if (owner.error || owner.roomError) {
                val activeError = if (owner.error) owner.errorDetail else owner.roomErrorDetail
                val english = ui.language == "en"
                val suggestPaper = owner.error && effectiveQuality != "paper" && activeError?.code in setOf(
                    AppErrorCode.WORLD_OOM,
                    AppErrorCode.WORLD_SCENE_BUDGET,
                    AppErrorCode.WORLD_GPU_TIMEOUT,
                    AppErrorCode.WORLD_GPU_INIT,
                )
                val suggestOriginalPack = owner.error && activeError?.code == AppErrorCode.WORLD_RESOURCE_PACK
                Box(
                    bounds.background(MaterialTheme.colorScheme.background.copy(alpha = if (owner.hasScene && appearanceReady) .88f else 1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.widthIn(max = 320.dp).padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(ui.text(if (owner.error) "世界暂未准备好" else "书房暂未准备好"), style = MaterialTheme.typography.titleMedium)
                        activeError?.let { detail ->
                            Text(
                                detail.message(ui.language),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            NativeAction(ui.text("重试"), if (owner.error) owner::retry else owner::retryRoom, primary = false, icon = "reset")
                            if (suggestPaper) {
                                NativeAction(
                                    if (english) "Use Paper quality" else "切为纸雕画质",
                                    {
                                        runtime.updatePreferences { it.copy(lightingQuality = "paper") }
                                        owner.retry()
                                    },
                                    primary = true,
                                )
                            } else if (suggestOriginalPack) {
                                NativeAction(
                                    if (english) "Use built-in textures" else "切回原创材质",
                                    {
                                        NativeResourceController.get(context).original()
                                        owner.retry()
                                    },
                                    primary = true,
                                )
                            }
                        }
                    }
                }
            } else {
                NativeWorldLoadingCover(!appearanceReady || owner.loading || !owner.hasScene || owner.roomLoading && slowRoomTransition, owner.loadProgress, bounds)
            }
        }
        val hudReady = showBuiltinHud && visible && foreground && owner.hasScene && !owner.loading && !owner.error && appearanceReady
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
