package com.blockcolc.preview.world

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.presentation.errors.AppError
import com.blockcolc.presentation.errors.AppErrorMapper
import com.blockcolc.preview.BuildConfig
import com.blockcolc.preview.CommittedWorldInput
import com.blockcolc.preview.resources.ResourceWorldSelection
import com.blockcolc.preview.ui.NativeBackdrop
import com.blockcolc.preview.ui.NativePresentedWindow
import com.blockcolc.world.NativeAtmosphereFacts
import com.blockcolc.world.NativeGeneratedScene
import com.blockcolc.world.NativeHousePicks
import com.blockcolc.world.NativeInteriorItem
import com.blockcolc.world.NativeLightingQuality
import com.blockcolc.world.SourceWorldColor
import com.blockcolc.world.filament.NativeWorldView
import com.blockcolc.world.generation.TerrainSurfaceTable

/** UI-thread controller; immutable facts cross to the worker, GPU ownership
 * stays in NativeWorldView. A failed build keeps the prior rendered world. */
internal class NativeWorldHostOwner(
    context: Context,
    private val interaction: NativeWorldInteractionState = NativeWorldInteractionState(),
    coldCacheTag: String? = null,
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val compactGeometry = BuildConfig.BUILD_TYPE != "benchmark" ||
        (context as? android.app.Activity)?.intent?.getBooleanExtra("p4UncompactedGeometry", false) != true
    private val session = NativeWorldSession(
        context,
        { main.post(it) },
        java.io.File(context.cacheDir, if (coldCacheTag != null) "p4-cold-$coldCacheTag" else "native-world"),
        compactGeometry = compactGeometry,
    )
    private var view: NativeWorldView? = null
    private var database: String? = null
    private var spatial: String? = null
    private var closed = false
    private var active = false
    private var target: CommittedWorldInput? = null
    private var quality = "cinematic"
    private var visible = false
    private var keepPreparingHidden = false
    var settlementChanging by mutableStateOf(false)
        private set
    var qualityChanging by mutableStateOf(false)
        private set
    private var preparationAllowed = true
    private var worldColor = SourceWorldColor()
    private var selected: String? = null
    private var resetVersion = 0L
    var openingTarget: String? = null
    var onBuildingPicked: (String) -> Unit = {}
    private var openingConsumed = false
    var opening by mutableStateOf(true)
        private set

    private var buildingCondition: Int? = null
    private var outlineVisibility = "current"
    private var resourceSelection: ResourceWorldSelection? = ResourceWorldSelection()
    private var narrative = WorldDisplayNarrative.SETTLEMENT
    private var singleBackdrop = SingleBuildingBackdrop.MAQUETTE
    private var singleOwnerId: String? = null
    private var darkTheme = false
    private var planOverride: SettlementPlan? = null
    private var retainSurfaces = false

    private var width = 0
    private var height = 0
    private var projectionHeight = 0
    private var projectionTop = 0
    private var projectionEpoch = 0L
    private var backdrop: NativeBackdrop? = null
    private var clipBottom: Int? = null

    private var nextSoundField=SettlementSoundField.EMPTY
    private var soundField=SettlementSoundField.EMPTY
    private var source:String?=null
    fun audio(primary:String?) {
        if(source==primary)return
        source=primary
        attachListener()
    }

    private fun attachListener() {
        val selected=source
        val field=soundField
        val host=view
        if (selected==null || field===SettlementSoundField.EMPTY) {
            host?.sceneListener(null)
            com.blockcolc.audio.AmbientAudioHost.scene()
            return
        }
        host?.sceneListener { x,z,radius,heading,indoor ->
            val mix=field.mix(selected,x,z,radius,heading,indoor)
            main.post {
                if (!closed && host===view && source==selected && field===soundField) {
                    com.blockcolc.audio.AmbientAudioHost.scene(mix.left,mix.right,mix.rain)
                }
            }
        }
    }

    private var nextNeighbourhood=Neighbourhood.EMPTY
    var harbour by mutableStateOf(-1L to Neighbourhood.EMPTY)
        private set
    private var houseSelection: Pair<NativeHousePicks, (Int, com.blockcolc.world.generation.BlockPoint, Float?, Float?) -> Unit>? = null
    private var trackedAnchor: com.blockcolc.world.generation.BlockPoint? = null
    private var trackedAnchorCallback: ((Float?, Float?) -> Unit)? = null
    var onEmptyWorldTap: () -> Unit = {}
    var onAnimalTapped: (Int) -> Unit = {}
    private var neighboursRendered = false
    private var nextPlannerSurfaces: TerrainSurfaceTable? = null
    private var plannerSurfaces: TerrainSurfaceTable? = null
    private var plannerEnabled = false
    private var plannerPanMode = false
    private var plannerTapCallback: ((Int, Int, String?) -> Unit)? = null

    private fun plannerHeightSampler(): ((Double, Double) -> Double?)? {
        val surfaces = plannerSurfaces ?: return null
        return { x, z -> surfaces.sample(x, z)?.supportY }
    }

    fun setPlannerMode(enabled: Boolean, panMode: Boolean, onTap: ((Int, Int, String?) -> Unit)?) {
        plannerEnabled = enabled
        plannerPanMode = panMode
        plannerTapCallback = if (enabled) onTap else null
        if (!enabled) {
            plannerSurfaces = null
            nextPlannerSurfaces = null
        }
        view?.setPlannerHeightSampler(if (enabled) plannerHeightSampler() else null)
        view?.setPlannerMode(enabled, panMode, 0.5, plannerTapCallback)
    }

    fun focusPlannerPoint(x: Double, z: Double) {
        if (closed || !plannerEnabled) return
        val y = plannerSurfaces?.sample(x, z)?.supportY
        view?.focusPlannerPoint(x, z, y)
    }

    suspend fun showPlannerOverlay(id: Long, spec: PlannerOverlaySpec?) {
        if (closed || id < 0L) return
        val surfaces = plannerSurfaces
        val source = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            PlannerOverlay.prepare(spec, surfaces)
        }
        if (!closed && id == pendingPresentation && id == harbour.first) {
            view?.plannerOverlay(id, source)
        }
    }

    fun trackWorldAnchor(point: com.blockcolc.world.generation.BlockPoint?, onProjected: ((Float?, Float?) -> Unit)?) {
        if (closed) return
        trackedAnchor = point
        trackedAnchorCallback = onProjected
        view?.trackWorldAnchor(point, onProjected)
    }

    suspend fun showNeighbours(
        id: Long,
        layout: Neighbourhood,
        lights: List<VisitorLight>,
        interactive: Boolean = true,
        open: (Int, com.blockcolc.world.generation.BlockPoint, Float?, Float?) -> Unit,
    ) {
        if (layout === Neighbourhood.EMPTY || lights.isEmpty() && !neighboursRendered && houseSelection == null) return
        val next = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            GuestHouses.prepare(layout, lights)
        }
        if (!closed && id == pendingPresentation && id == harbour.first) {
            val activePicks = if (interactive) next.picks else NativeHousePicks.EMPTY
            houseSelection = if (activePicks === NativeHousePicks.EMPTY) null else activePicks to open
            neighboursRendered = lights.isNotEmpty()
            view?.neighbours(id, next.source, next.solids, activePicks)
        }
    }

    private var pendingPresentation = -1L
    private var pendingView: NativeGeneratedScene? = null
    private var epoch = 0L
    private var recreateNeeded = false

    private val study = StudyRoomCoordinator(
        context = context,
        main = main,
        isClosed = { closed },
        currentView = { view },
        currentSelection = { resourceSelection },
        currentDimensions = { width to projectionHeight },
    )
    private val environment = WorldEnvironmentSampler(
        main = main,
        isClosed = { closed },
        isActive = { active },
        pendingPresentation = { pendingPresentation },
        currentView = { view },
    )

    val roomLoading: Boolean get() = study.roomLoading
    val roomError: Boolean get() = study.roomError
    val roomErrorDetail: AppError? get() = study.roomErrorDetail

    fun interior(value: Boolean, items: List<NativeInteriorItem>) = study.setInterior(value, items)
    fun retryRoom() = study.retry()

    var targetIds by mutableStateOf<List<String>>(emptyList())
        private set

    private data class PreparationKey(
        val request: WorldRequestIdentity,
        val environment: String,
        val quality: String,
        val buildingCondition: Int?,
        val outlines: String,
        val resources: ResourceWorldSelection,
        val narrative: WorldDisplayNarrative = WorldDisplayNarrative.SETTLEMENT,
        val singleBackdrop: SingleBuildingBackdrop = SingleBuildingBackdrop.MAQUETTE,
        val singleOwnerId: String? = null,
        val darkSurface: Boolean = false,
        val durationDigest: String? = null,
        val planOverrideDigest: String? = null,
        val retainSurfaces: Boolean = false,
    )

    private var queued by mutableStateOf<PreparationKey?>(null)
    private var pendingKey: PreparationKey? = null
    private var residentKey by mutableStateOf<PreparationKey?>(null)
    private val paperResources = ResourceWorldSelection()

    // An interactive retained scene can still belong to the previous commit.
    // Only its own GPU acknowledgement makes the requested scene current.
    fun presentedAppearance(
        environment: String?,
        quality: String,
        narrative: WorldDisplayNarrative = this.narrative,
        singleBackdrop: SingleBuildingBackdrop = this.singleBackdrop,
    ): Boolean = residentKey?.let {
        it.environment == environment &&
            it.quality == quality &&
            it.narrative == narrative &&
            (narrative != WorldDisplayNarrative.SINGLE || it.singleBackdrop == singleBackdrop)
    } == true

    fun currentScene(
        input: CommittedWorldInput?,
        quality: String,
        condition: Int?,
        outlines: String,
        resources: ResourceWorldSelection?,
        narrative: WorldDisplayNarrative = WorldDisplayNarrative.SETTLEMENT,
        singleBackdrop: SingleBuildingBackdrop = SingleBuildingBackdrop.MAQUETTE,
        singleOwnerId: String? = null,
        darkSurface: Boolean = false,
        planOverride: SettlementPlan? = null,
        retainSurfaces: Boolean = false,
    ): Boolean = input != null && hasScene && !loading && !error && !roomLoading && !roomError && residentKey == queued &&
        (if (quality == "paper") paperResources else resources)?.let {
            residentKey == PreparationKey(
                input.sceneIdentity,
                input.environmentStyle,
                quality,
                condition,
                outlines,
                it,
                narrative,
                singleBackdrop,
                singleOwnerId,
                if (narrative == WorldDisplayNarrative.SINGLE && singleBackdrop == SingleBuildingBackdrop.MAQUETTE) darkSurface else false,
                input.duration?.digest,
                planOverride?.let { p -> com.blockcolc.domain.StrictJson.sha(com.blockcolc.domain.StrictJson.render(p.wire())) },
                retainSurfaces,
            )
        } == true

    var viewKey by mutableStateOf<Long?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var errorDetail by mutableStateOf<AppError?>(null)
        private set
    val error: Boolean
        get() = errorDetail != null
    var hasScene by mutableStateOf(false)
        private set
    var loadProgress by mutableFloatStateOf(0.18f)
        private set
    var singleSwitching by mutableStateOf(false)
        private set

    fun projectionWindow(height: Int, top: Int, target: NativeBackdrop?) {
        backdrop = target
        if (projectionHeight == height && projectionTop == top) return
        val first = projectionHeight <= 0
        projectionHeight = height
        projectionTop = top
        presentProjection()
        if (first && height > 0 && active && queued == null) main.post { if (!closed) request(this.target, visible, quality) }
        if (!first) study.onViewportChanged()
    }

    private fun presentProjection() {
        backdrop?.presentedWindow = null
        val ticket = ++projectionEpoch
        val current = view ?: return
        val window = NativePresentedWindow(width, projectionHeight, projectionTop)
        current.projectionWindow(window.height, window.top, window.width) {
            if (!closed && ticket == projectionEpoch && view === current) backdrop?.presentedWindow = window
        }
    }

    fun clip(value: Int?) {
        clipBottom = value
        view?.visibleRegion(value)
    }

    // `visible` already includes the route and Activity lifecycle. `active` is
    // updated by the later request effect; gating here on its previous value
    // left a retained world without glass after returning from Settings.
    fun backdrop(target: NativeBackdrop?, visible: Boolean, bounds: Rect) {
        target?.configure(view, visible && !error, bounds)
    }

    fun resize(width: Int, height: Int) {
        val firstSize = this.width <= 0 || this.height <= 0
        val widthChanged = this.width != width
        this.width = width
        this.height = height
        if (widthChanged && projectionHeight > 0) presentProjection()
        if (firstSize && width > 0 && height > 0) main.post { if (!closed && active && queued == null) request(target, visible, quality) }
        if (!firstSize && widthChanged) study.onViewportChanged()
    }

    fun createView(context: Context, key: Long): NativeWorldView {
        return com.blockcolc.preview.NativeStartupTrace.measure("world-view-create", benchmark = true) { createViewNow(context, key) }
    }

    private fun startEnvironment(presentation: Long) {
        // The packet already contains the initial atmosphere. Avoid restaging
        // a changed sample while the visible cold-start camera is gliding,
        // unless the initial frame had no real-weather override and live weather just arrived.
        if (opening && !environment.needsImmediateWeatherUpgrade()) return
        environment.start(
            presentation = presentation,
            isMaquette = narrative == WorldDisplayNarrative.SINGLE && singleBackdrop == SingleBuildingBackdrop.MAQUETTE,
            darkForMaquette = darkTheme,
        )
    }

    private fun createViewNow(context: Context, key: Long): NativeWorldView {
        check(!closed && key == viewKey && view == null)
        val input = checkNotNull(pendingView)
        // Same signed performance build, with the stock renderer as control.
        val stockShadows = BuildConfig.BUILD_TYPE == "benchmark" &&
            (context as? android.app.Activity)?.intent?.getBooleanExtra("p4StockShadows", false) == true
        val next = NativeWorldView.generated(
            context,
            input,
            { generation, revision, presentation ->
                if (!closed && key == viewKey && active && presentation == pendingPresentation && queued == pendingKey &&
                    target?.sceneIdentity?.let { it.replacementGeneration == generation && it.revision == revision } == true
                ) {
                    residentKey = pendingKey
                    neighboursRendered = false
                    harbour = presentation to nextNeighbourhood
                    plannerSurfaces = nextPlannerSurfaces
                    if (plannerEnabled) view?.setPlannerHeightSampler(plannerHeightSampler())
                    soundField=nextSoundField
                    attachListener()
                    backdrop?.presentedWorld = pendingKey?.request
                    loading = false
                    hasScene = true
                    loadProgress = 1f
                    singleSwitching = false
                    settlementChanging = false
                    qualityChanging = false
                    pendingKey?.request?.let { interaction.scene(it.database, it.replacementGeneration, targetIds) }
                    if (visible) playOpening()
                    com.blockcolc.preview.NativeStartupTrace.point("world-presented")
                    if (visible) startEnvironment(presentation) else view?.pause()
                }
            },
            { status ->
                if (!closed && key == viewKey && status == "NATIVE_PREPARED") {
                    if (loading) loadProgress = maxOf(loadProgress, 0.86f)
                    com.blockcolc.preview.NativeStartupTrace.point("world-renderer-prepared")
                }
                if (!closed && key == viewKey && status == "NATIVE_SUBMITTED") {
                    if (loading) loadProgress = maxOf(loadProgress, 0.90f)
                    com.blockcolc.preview.NativeStartupTrace.point("world-first-submitted")
                }
                if (!closed && key == viewKey && status == "NATIVE_INTERIOR_ERROR") study.onInteriorError(view?.lastFailureCode)
                if (!closed && key == viewKey && status == "NATIVE_GLASS_ERROR") {
                    android.util.Log.w("BlockcolcWorld", "Glass backdrop unavailable; falling back cleanly")
                }
                // A callback from a retired engine must not mark its successor as
                // broken. A fatal renderer cannot be repaired by updateGenerated.
                if (!closed && key == viewKey && (status.startsWith("ERROR:") || status == "NATIVE_UPDATE_ERROR")) {
                    environment.stop()
                    opening = false
                    study.clearLoading()
                    singleSwitching = false
                    recreateNeeded = true
                    residentKey = null
                    pendingKey = null
                    queued = null
                    loading = false
                    errorDetail = AppErrorMapper.fromWorldFailure(gpuFailureCode = view?.lastFailureCode, status = status)
                }
            },
            { generation, revision, presentation, id ->
                val resident = residentKey?.request
                if (!closed && key == viewKey && active && hasScene && !loading && !error && !interaction.indoors &&
                    interaction.resetVersion == resetVersion && interaction.selected == selected &&
                    presentation == pendingPresentation && resident == target?.sceneIdentity &&
                    resident?.replacementGeneration == generation && resident.revision == revision && id in targetIds
                ) {
                    if (backdrop?.immersive == true) interaction.focusWithoutMemory(id)
                    else {
                        interaction.pick(id)
                        onBuildingPicked(id)
                    }
                }
            },
            optimizeRendering = !stockShadows,
            measuredWidth = width,
            measuredHeight = height,
            onCameraMoved = { main.post { if (!closed) interaction.markCameraMoved() } },
            onWorldTap = { main.post { if (!closed) interaction.recordWorldTap() } },
            onHousePicked = { presentation, picks, slot, anchor, sx, sy ->
                val selectedHouse = houseSelection
                if (!closed && key == viewKey && active && hasScene && !loading && !error && !interaction.indoors &&
                    presentation == pendingPresentation && presentation == harbour.first &&
                    residentKey?.request == target?.sceneIdentity && selectedHouse != null && selectedHouse.first === picks
                ) selectedHouse.second(slot, anchor, sx, sy)
            },
            onEmptyWorldTap = {
                main.post { if (!closed && key == viewKey) onEmptyWorldTap() }
            },
            onAnimalTapped = { animalId ->
                main.post { if (!closed && key == viewKey) onAnimalTapped(animalId) }
            },
        )
        view = next
        study.attachToView(next)
        presentProjection()
        next.visibleRegion(clipBottom)
        if (trackedAnchor != null) next.trackWorldAnchor(trackedAnchor, trackedAnchorCallback)
        pendingView = null
        next.navigate(selected)
        if (!openingConsumed) next.prepareOpening(openingTarget)
        next.worldColor(worldColor)
        if (plannerEnabled) {
            next.setPlannerHeightSampler(plannerHeightSampler())
            next.setPlannerMode(true, plannerPanMode, 0.5, plannerTapCallback)
        }
        if (active) next.resume()
        return next
    }

    fun navigate(id: String?, version: Long, animate: Boolean = false) {
        if (closed) return
        val reset = version != resetVersion
        val changed = id != selected
        selected = id
        resetVersion = version
        view?.navigate(id, reset, animate = animate && !reset && changed)
    }

    fun color(value: SourceWorldColor) {
        if (closed || worldColor == value) return
        worldColor = value
        view?.worldColor(value)
    }

    fun atmosphere(value: NativeAtmosphereFacts?) {
        if (closed || !environment.setAtmosphere(value)) return
        if (active && hasScene && residentKey == queued) startEnvironment(pendingPresentation)
    }

    private fun playOpening() {
        if (openingConsumed) return
        val key = viewKey
        openingConsumed = true
        selected = openingTarget?.takeIf { it in targetIds }
        interaction.focusWithoutMemory(selected)
        view?.playOpening(selected) {
            if (!closed && key == viewKey) {
                opening = false
                com.blockcolc.preview.NativeStartupTrace.point("world-opening-finished")
                if (visible && active && hasScene && !error && residentKey != null && residentKey == queued) {
                    startEnvironment(pendingPresentation)
                }
            }
        }
    }

    fun request(
        input: CommittedWorldInput?,
        visible: Boolean,
        quality: String,
        buildingCondition: Int? = this.buildingCondition,
        outlineVisibility: String = this.outlineVisibility,
        resourceSelection: ResourceWorldSelection? = this.resourceSelection,
        allowPreparation: Boolean = this.preparationAllowed,
        prepareHidden: Boolean = this.keepPreparingHidden,
        narrative: WorldDisplayNarrative = this.narrative,
        singleBackdrop: SingleBuildingBackdrop = this.singleBackdrop,
        singleOwnerId: String? = this.singleOwnerId,
        darkSurface: Boolean = this.darkTheme,
        planOverride: SettlementPlan? = this.planOverride,
        retainSurfaces: Boolean = this.retainSurfaces,
    ) {
        check(Looper.myLooper() == Looper.getMainLooper())
        require(buildingCondition == null || buildingCondition in 0..10000)
        val outlines = com.blockcolc.world.NativeOutlineVisibility.fromWire(outlineVisibility)
        if (closed) return
        val changedSettlement = target != null && input != null && (
            target?.environmentStyle != input.environmentStyle ||
                this.narrative != narrative ||
                (narrative == WorldDisplayNarrative.SINGLE && this.singleBackdrop != singleBackdrop)
            )
        val changedQuality = target != null && this.quality != quality
        val switchingSingle = narrative == WorldDisplayNarrative.SINGLE && this.narrative == WorldDisplayNarrative.SINGLE &&
            hasScene && !changedSettlement && !changedQuality && this.singleOwnerId != null && singleOwnerId != null &&
            this.singleOwnerId != singleOwnerId
        if (this.buildingCondition != buildingCondition) environment.invalidateApplied()
        if (changedSettlement) settlementChanging = true
        if (changedQuality) qualityChanging = true
        if (changedSettlement || changedQuality) errorDetail = null
        if (switchingSingle) singleSwitching = true
        val resourcesChanged = this.resourceSelection != resourceSelection
        if (resourcesChanged) study.onResourcesChanged()
        this.target = input
        this.quality = quality
        this.buildingCondition = buildingCondition
        this.outlineVisibility = outlineVisibility
        this.resourceSelection = resourceSelection
        preparationAllowed = allowPreparation
        if (resourcesChanged) study.refreshIfIndoors()
        this.narrative = narrative
        this.singleBackdrop = singleBackdrop
        this.singleOwnerId = singleOwnerId
        this.darkTheme = darkSurface
        this.planOverride = planOverride
        this.retainSurfaces = retainSurfaces
        val wasActive = active
        val wasVisible = this.visible
        this.visible = visible
        keepPreparingHidden = prepareHidden
        active = visible || prepareHidden && (settlementChanging || qualityChanging) && !error
        if (!active) {
            if (wasActive) {
                session.cancelPending()
                environment.stop()
                singleSwitching = false
                queued = null
                if (residentKey == null) pendingPresentation = -1
                view?.pause()
            }
            return
        }
        if (!wasActive || visible && !wasVisible) view?.resume()
        if (input == null) return
        val changingAppearance = settlementChanging || qualityChanging
        if (changingAppearance) {
            loading = true
            loadProgress = 0.18f
        }
        if (!allowPreparation && !hasScene) {
            loading = true
            return
        }
        val selectedResources = if (quality == "paper") paperResources else resourceSelection ?: run {
            loading = !hasScene || changingAppearance
            return
        }
        val facts = environment.atmosphere?.takeIf {
            narrative == WorldDisplayNarrative.SINGLE || it.inputs.ocean == (input.environmentStyle == "ocean-island")
        } ?: run {
            loading = !hasScene || changingAppearance
            return
        }
        // CPU preparation may finish before the first Compose measurement.
        // Do not fit the initial camera to an arbitrary fallback aspect ratio.
        if (width <= 0 || height <= 0 || projectionHeight <= 0) {
            loading = !hasScene || changingAppearance
            return
        }
        val effectiveDark = narrative == WorldDisplayNarrative.SINGLE && singleBackdrop == SingleBuildingBackdrop.MAQUETTE && darkSurface
        val planOverrideDigest = planOverride?.let { p -> com.blockcolc.domain.StrictJson.sha(com.blockcolc.domain.StrictJson.render(p.wire())) }
        val key = PreparationKey(
            input.sceneIdentity,
            input.environmentStyle,
            quality,
            buildingCondition,
            outlineVisibility,
            selectedResources,
            narrative,
            singleBackdrop,
            singleOwnerId,
            effectiveDark,
            input.duration?.digest,
            planOverrideDigest,
            retainSurfaces,
        )
        if (queued == key) return
        if (hasScene && view != null && !recreateNeeded && !error && residentKey == key && pendingKey == key) {
            queued = key
            loading = false
            loadProgress = 1f
            singleSwitching = false
            settlementChanging = false
            qualityChanging = false
            if (visible) {
                playOpening()
                startEnvironment(pendingPresentation)
            } else {
                view?.pause()
            }
            return
        }
        environment.stop()
        queued = key
        loading = !hasScene || changingAppearance
        if (loading) loadProgress = 0.18f
        errorDetail = null
        val tier = when (quality) {
            "paper" -> NativeLightingQuality.PAPER
            "performance" -> NativeLightingQuality.LOW
            "balanced" -> NativeLightingQuality.BALANCED
            else -> NativeLightingQuality.HIGH
        }
        val aspect = width.toDouble() / projectionHeight
        val priorSpatial = spatial
        session.request(
            input.sceneIdentity,
            input.document,
            WorldTerrainOptions(
                rendering = WorldRenderOptions(
                    facts.time,
                    zone = facts.inputs.zone,
                    quality = tier,
                    aspect = aspect,
                    worldColor = worldColor,
                    weather = facts.inputs.weather,
                    coordinates = facts.inputs.coordinates,
                    atmosphere = facts,
                    outlines = outlines,
                    narrative = narrative,
                    singleBackdrop = singleBackdrop,
                    singleOwnerId = singleOwnerId,
                    darkSurface = effectiveDark,
                    retainSurfaces = retainSurfaces,
                ),
                buildingCondition = buildingCondition,
                resourceSelection = selectedResources,
                duration = input.duration,
                planOverride = planOverride,
            ),
            onReady = { prepared ->
                if (!closed && active && queued == key && target?.sceneIdentity == prepared.identity) {
                    val frame = checkNotNull(prepared.frame)
                    val changedDatabase = database != prepared.identity.database
                    pendingKey = key
                    nextNeighbourhood=frame.neighbourhood
                    nextPlannerSurfaces = frame.plannerSurfaces
                    nextSoundField=frame.soundField
                    pendingPresentation = frame.scene.presentationIdentity
                    targetIds = frame.scene.orbitTargets.map { it.id }
                    study.onSceneCameraUpdated(frame.scene.camera, frame.scene.orbitTargets)
                    environment.adoptFrame(frame)
                    if (changedDatabase || !plannerEnabled && narrative == WorldDisplayNarrative.SETTLEMENT && spatial != frame.spatialKey) loading = true
                    val animateSingleArrival = narrative == WorldDisplayNarrative.SINGLE &&
                        priorSpatial != null && priorSpatial.startsWith("single:") && priorSpatial != frame.spatialKey
                    if (view == null || changedDatabase || recreateNeeded) {
                        viewKey = null
                        view?.close()
                        view = null
                        hasScene = false
                        backdrop?.presentedWorld = null
                        loading = true
                        if (openingConsumed) opening = false
                        pendingView = frame.scene
                        database = prepared.identity.database
                        recreateNeeded = false
                        viewKey = ++epoch
                    } else {
                        view!!.updateGenerated(frame.scene, !plannerEnabled && spatial != frame.spatialKey, animateSingleArrival = animateSingleArrival)
                        view!!.worldColor(worldColor)
                    }
                    spatial = frame.spatialKey
                }
            },
            onFailure = { failure ->
                if (!closed && active && queued == key && target?.sceneIdentity == input.sceneIdentity) {
                    loading = false
                    singleSwitching = false
                    errorDetail = AppErrorMapper.fromWorldFailure(throwable = failure)
                    queued = null
                    android.util.Log.e("BlockcolcP3", "Native world preparation failed", failure)
                }
            },
            onProgress = { fraction -> if (!closed && queued == key) loadProgress = maxOf(loadProgress, fraction) },
        )
    }

    fun retry() {
        queued = null
        errorDetail = null
        request(target, visible, quality)
    }

    override fun close() {
        if (source != null) audio(null)
        if (closed) return
        closed = true
        houseSelection = null
        neighboursRendered = false
        nextNeighbourhood = Neighbourhood.EMPTY
        harbour = -1L to Neighbourhood.EMPTY
        plannerSurfaces = null
        nextPlannerSurfaces = null
        plannerTapCallback = null
        study.close()
        environment.close()
        session.close()
        viewKey = null
        pendingView = null
        view?.close()
        view = null
    }
}
