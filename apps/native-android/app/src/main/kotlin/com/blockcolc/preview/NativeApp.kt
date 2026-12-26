package com.blockcolc.preview

import android.Manifest
import android.content.ContextWrapper
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.blockcolc.audio.AmbientAudioHost
import com.blockcolc.audio.AudioSelection
import com.blockcolc.audio.NativeAudioController
import com.blockcolc.presentation.*
import com.blockcolc.preview.blueprints.NativeBlueprintImport
import com.blockcolc.preview.environment.NativeEnvironmentSession
import com.blockcolc.preview.environment.NativeRealWeatherController
import com.blockcolc.preview.resources.NativeResourceController
import com.blockcolc.preview.ui.*
import com.blockcolc.preview.updates.NativeUpdateController
import com.blockcolc.preview.world.LocalColdWorldCacheTag
import com.blockcolc.preview.world.NativeWorldHost
import com.blockcolc.preview.world.NativeWorldInteractionState
import com.blockcolc.updates.UpdateFeed
import com.blockcolc.updates.UpdateView
import com.blockcolc.world.NativeWorldDebug
import com.blockcolc.world.SourceWorldColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.random.Random

// Keep the selected surface through Activity recreation and storage reloads,
// but use preferences for a new process instead of restoring yesterday's tab.
private val NATIVE_UI_PROCESS = UUID.randomUUID().toString()
private const val PREPARING_WORLD_PROGRESS = 0.34f

/** The default native application. P1/P2 diagnostic routes remain explicit
 * Activity extras; no synthetic 25-building fixture is loaded into a workspace. */
@Composable fun NativeApp(
    runtime: PreviewRuntime,
    loadingOverride: NativeLoadingChoice? = null,
    initialWorldDebug: NativeWorldDebug? = null,
    coldCacheTag: String? = null,
    onStartupStageComposed: ((Int) -> Unit)? = null,
) {
    var interactive by remember(runtime) { mutableStateOf(false) }
    // This is the usable core workspace milestone. The world has its own
    // scene/GPU receipt and must never impersonate this milestone, or block it.
    ReportDrawnWhen { interactive }
    var snapshot by remember { mutableStateOf(runtime.latest.forWorkspace()) }
    DisposableEffect(runtime) {
        val unsubscribe = runtime.subscribe { snapshot = it.forWorkspace() }
        onDispose { unsubscribe() }
    }
    val loadingChoice = remember(runtime, loadingOverride) {
        loadingOverride ?: NativeLoadingChoice(tomato = Random.nextBoolean())
    }
    val resources = snapshot.uiResources
    val startupStage = when {
        resources == null -> 0
        snapshot.ready || snapshot.error != null || snapshot.refreshRequired -> 2
        else -> 1
    }
    SideEffect { onStartupStageComposed?.invoke(startupStage) }
    if (resources == null) {
        val dark = when (snapshot.preferences.themeMode) {
            "dark" -> true
            "light" -> false
            else -> isSystemInDarkTheme()
        }
        val scheme = if (dark) NativePalette.dark else NativePalette.light
        MaterialTheme(colorScheme = scheme) {
            Box(Modifier.fillMaxSize().background(scheme.background), contentAlignment = Alignment.Center) {
                snapshot.error?.let { Text(it, color = scheme.onBackground, modifier = Modifier.padding(24.dp)) }
            }
        }
        return
    }
    // Take the installation baseline before first use or cloud restore can
    // turn an empty workspace into a populated one. This is not a display.
    val appContext = LocalContext.current.applicationContext
    if (snapshot.ready && snapshot.error == null && !snapshot.refreshRequired) {
        LaunchedEffect(appContext) {
            NativeUpdateController.get(appContext).brief.start(existingWorkspace = !snapshot.setupRequired)
        }
    }
    val pageSelection = rememberSaveable(key = "native-page-$NATIVE_UI_PROCESS") { mutableStateOf("timer") }
    val minimalSelection = rememberSaveable(key = "native-minimal-$NATIVE_UI_PROCESS") { mutableStateOf<Boolean?>(null) }
    val backdrop = remember(runtime) { NativeBackdrop().apply { corePresented = false } }
    DisposableEffect(backdrop) { onDispose { backdrop.close() } }
    val worldInteraction = remember(runtime) { NativeWorldInteractionState() }
    val worldSandbox = remember(runtime) { WorldSandboxState() }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) runtime.import(uri) }
    val onImport = { importer.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
    NativeTheme(snapshot.preferences, resources) {
        CompositionLocalProvider(LocalNativeLoading provides loadingChoice, LocalColdWorldCacheTag provides coldCacheTag) {
            if (!snapshot.ready && snapshot.error == null && !snapshot.refreshRequired) {
                NativeLoadingScene(LocalNativeUi.current.text("正在读取本机记录"), Modifier.fillMaxSize(), stageKind = "storage", progress = 0.22f)
            } else if (snapshot.ready && snapshot.setupRequired && snapshot.error == null && !snapshot.refreshRequired) {
                NativeFirstUse(snapshot, runtime, onImport) { interactive = true }
            } else {
                NativeReadyApp(snapshot, runtime, backdrop, worldInteraction, worldSandbox, pageSelection, minimalSelection, onImport, initialWorldDebug) { interactive = it }
            }
        }
    }
}

@Composable private fun NativeReadyApp(
    snapshot: WorkspaceUiState,
    runtime: PreviewRuntime,
    backdrop: NativeBackdrop,
    worldInteraction: NativeWorldInteractionState,
    worldSandbox: WorldSandboxState,
    pageSelection: MutableState<String>,
    minimalSelection: MutableState<Boolean?>,
    onImport: () -> Unit,
    initialWorldDebug: NativeWorldDebug?,
    onInteractive: (Boolean) -> Unit,
) {
    // Attach observers to the verified workspace. Optional library reads and
    // update checks wait until the workbench has crossed its first draw frame.
    val context = LocalContext.current
    val resources = LocalNativeUi.current.resources
    val audio = remember(context.applicationContext) { NativeAudioController.get(context) }
    val realWeather = remember(context.applicationContext) { NativeRealWeatherController.get(context) }
    val resourcePacks = remember(context.applicationContext) { NativeResourceController.get(context) }
    val updates = remember(context.applicationContext) { NativeUpdateController.get(context) }
    val cloud = remember(runtime) { NativeCloudController.get(context, runtime) }
    DisposableEffect(realWeather, cloud, snapshot.ready) {
        if (snapshot.ready) cloud.start()
        val stop = realWeather.bindCloud(cloud)
        onDispose { stop() }
    }
    // Seed real-weather state synchronously before NativeEnvironmentSession acquires so
    // cold-start 3D world compilation immediately gets the cached weather & season latitude.
    DisposableEffect(realWeather, snapshot.ready, snapshot.preferencesReadFailed, snapshot.preferences.realWeatherEnabled, snapshot.preferences.language) {
        if (snapshot.ready) {
            if (snapshot.preferencesReadFailed) realWeather.preferencesUnavailable()
            else realWeather.configure(snapshot.preferences.realWeatherEnabled, snapshot.preferences.language)
        }
        onDispose {}
    }
    var directConsent by remember(realWeather){mutableStateOf(realWeather.consented())}
    var updateView by remember(updates) { mutableStateOf(updates.snapshot()) }
    DisposableEffect(updates) {
        val unsubscribe = updates.subscribe { updateView = it }
        onDispose {
            unsubscribe()
            updates.closeAbout()
        }
    }
    val blueprintImport = remember(context.applicationContext) { NativeBlueprintImport.get(context) }
    DisposableEffect(blueprintImport) { onDispose { blueprintImport.cancelParsing() } }
    var resourceLibrary by remember(resourcePacks) { mutableStateOf(resourcePacks.snapshot()) }
    DisposableEffect(resourcePacks) {
        val unsubscribe = resourcePacks.subscribe { resourceLibrary = it }
        onDispose { unsubscribe() }
    }
    val weatherLease = remember { Any() }
    var weatherView by remember(realWeather) { mutableStateOf(realWeather.snapshot()) }
    DisposableEffect(realWeather) {
        realWeather.acquire(weatherLease)
        val unsubscribe = realWeather.subscribe { weatherView = it }
        onDispose {
            unsubscribe()
            realWeather.release(weatherLease)
        }
    }
    var worldDebug by remember { mutableStateOf(initialWorldDebug ?: NativeWorldDebug()) }
    val environment = remember(runtime, audio) { NativeEnvironmentSession.get(context, runtime, audio).also { it.debug(worldDebug) } }
    LaunchedEffect(environment, worldDebug) { environment.debug(worldDebug) }
    val environmentLease = remember { Any() }
    var atmosphere by remember(environment) { mutableStateOf(environment.latest) }
    val initialAtmosphereReady = initialWorldDebug == null || !initialWorldDebug.enabled ||
        atmosphere?.inputs?.let { it.timeMinutes == initialWorldDebug.timeMinutes && it.weather == initialWorldDebug.weather.override } == true
    DisposableEffect(environment) {
        environment.acquire(environmentLease)
        val unsubscribe = environment.subscribe { atmosphere = it }
        onDispose {
            unsubscribe()
            environment.release(environmentLease)
        }
    }
    var audioLibrary by remember(audio) { mutableStateOf(audio.snapshot()) }
    var audioPlayback by remember(audio) { mutableStateOf(AmbientAudioHost.snapshot()) }
    DisposableEffect(audio) {
        val unsubscribe = audio.subscribe { audioLibrary = it }
        val stopPlayback = AmbientAudioHost.subscribe { audioPlayback = it }
        onDispose {
            unsubscribe()
            stopPlayback()
        }
    }
    LaunchedEffect(backdrop, resourcePacks, audio) {
        snapshotFlow { backdrop.corePresented }.first { it }
        resourcePacks.refresh()
        audio.refresh()
    }
    val lifecycle = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>()
            .firstOrNull()?.lifecycle
    }
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true) }
    DisposableEffect(audio, lifecycle, environment, realWeather, updates, cloud) {
        fun setForeground(value: Boolean) {
            foreground = value
            audio.foreground(value)
            environment.foreground(environmentLease, value)
            realWeather.foreground(weatherLease, value)
            cloud.foreground(value)
            if (backdrop.corePresented) updates.foreground(value)
        }
        setForeground(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) setForeground(true)
            else if (event == Lifecycle.Event.ON_STOP) setForeground(false)
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            setForeground(false)
        }
    }
    // The countdown on the timer uses the device's local date. A restored
    // workspace can have a different calendar zone for focus history.
    var countdownDay by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(foreground, snapshot.ready, snapshot.workspace?.settings?.birthday, snapshot.workspace?.settings?.timeZone, snapshot.generation) {
        while (foreground && snapshot.ready) {
            countdownDay = LocalDate.now()
            runtime.observeBirthday()
            delay(30000)
        }
    }
    LaunchedEffect(snapshot.ready, snapshot.preferences.ambience, snapshot.preferences.language) {
        if (snapshot.ready) {
            val value = snapshot.preferences.ambience
            audio.configure(AudioSelection(value.enabled, value.primary, value.rainEnabled, value.volume, snapshot.preferences.language))
        }
    }
    // Real-weather configuration is driven synchronously above before environment.acquire().
    var askWeatherPermission by remember { mutableStateOf(false) }
    val weatherPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { realWeather.permissionsChanged() }
    LaunchedEffect(askWeatherPermission, snapshot.preferences.realWeatherEnabled, snapshot.preferencesSaving, weatherView.clearing, weatherView.clearFailed) {
        if (askWeatherPermission && snapshot.preferences.realWeatherEnabled && !snapshot.preferencesSaving && !weatherView.clearing && !weatherView.clearFailed) {
            askWeatherPermission = false
            if (!realWeather.permissionGranted()) {
                weatherPermission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            }
        }
    }
    val audioImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) audio.importAudio(uri) { item ->
            runtime.updatePreferences { it.copy(ambience = it.ambience.copy(primary = item.id)) }
        }
    }
    val resourceImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) resourcePacks.import(uri) }
    val blueprintImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) blueprintImport.import(uri) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) runtime.export(uri) }
    val countdown = rememberCountdownPreference()
    val currentWeatherKind = if (snapshot.preferences.realWeatherEnabled && !worldDebug.enabled) {
        weatherView.current?.let { com.blockcolc.weather.WeatherAppearance.from(it)?.kind }
    } else null
    SideEffect { runtime.currentRealWeatherKind = { currentWeatherKind } }
    DisposableEffect(runtime) { onDispose { runtime.currentRealWeatherKind = null } }
    val countdownMigration = rememberNativeRequest(snapshot)
    LaunchedEffect(foreground) { if (foreground) countdownMigration.clearError() }
    LaunchedEffect(
        foreground, snapshot.ready, snapshot.generation, snapshot.busy, snapshot.error, snapshot.refreshRequired,
        snapshot.workspace?.countdown, snapshot.workspace?.countdownTrophies, snapshot.setupRequired,
        countdownMigration.busy, countdownMigration.error,
    ) {
        val ws = snapshot.workspace ?: return@LaunchedEffect
        if (!foreground || !snapshot.ready || snapshot.busy || snapshot.error != null ||
            snapshot.refreshRequired || countdownMigration.busy) return@LaunchedEffect
        val legacy = countdown.reconcile(ws) ?: return@LaunchedEffect
        if (countdownMigration.error == null && !snapshot.setupRequired) {
            countdownMigration.submit { id -> runtime.dispatch(WorkspaceMutation.ConfigureCountdown(legacy), id) }
        }
    }
    CompositionLocalProvider(LocalNativeBackdrop provides backdrop, LocalNativeAtmosphere provides atmosphere, LocalDateCountdownPreference provides countdown) {
        NativeWorkspace(
            snapshot,
            runtime,
            worldInteraction,
            worldSandbox,
            updates,
            updateView,
            foreground,
            countdownDay,
            pageSelection,
            minimalSelection,
            onInteractive = onInteractive,
            onImport = onImport,
            onExport = { exporter.launch("blockcolc-backup.json") },
            onConfirmImport = runtime::confirmImport,
            audioSettings = {
                NativeAudioSettings(
                    snapshot.preferences,
                    snapshot.preferencesSaving,
                    audioLibrary,
                    audioPlayback,
                    runtime::updatePreferences,
                    onImport = { audioImporter.launch(arrayOf("audio/*")) },
                    onDelete = { id ->
                        audio.remove(id) {
                            runtime.savePreferences { prefs ->
                                if (prefs.ambience.primary == id) prefs.copy(ambience = prefs.ambience.copy(primary = "forest-birds", enabled = false)) else prefs
                            }
                        }
                    },
                    onPlay = audio::play,
                    onPause = audio::pause,
                    onRetry = audio::retry,
                    onRefresh = audio::refresh,
                    preferenceError = snapshot.message,
                )
            },
            weatherSettings = {
                NativeWeatherSettings(
                    snapshot.preferences.realWeatherEnabled,
                    snapshot.preferencesSaving,
                    weatherView,
                    onEnabled = { value ->
                        if(!value){realWeather.setConsent(false);directConsent=false}
                        askWeatherPermission = value && realWeather.mayRequestLocation()
                        runtime.updatePreferences { it.copy(realWeatherEnabled = value) }
                    },
                    directConsented = directConsent,
                    onDirectConsent = { realWeather.setConsent(true);directConsent=realWeather.consented()
                        askWeatherPermission=realWeather.mayRequestLocation() },
                    onRetry = {
                        if (weatherView.clearFailed) realWeather.retry()
                        else if (snapshot.preferences.realWeatherEnabled && realWeather.mayRequestLocation() && !realWeather.permissionGranted()) {
                            weatherPermission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                        } else realWeather.retry()
                    },
                )
            },
            notificationSettings = {
                if (LocalNativePageActive.current) NativeNotificationSettings(snapshot.preferences.language, runtime::openSystemSettings)
            },
            debugSettings = {
                NativeWorldDebugSettings(
                    worldDebug,
                    { worldDebug = it },
                    runtime.celebrations::preview,
                    runtime.celebrations::previewAchievement,
                    { runtime.celebrations.previewHoliday("christmas") },
                )
            },
            resourceSettings = {
                NativeResourceSettings(
                    resourceLibrary,
                    onImport = { resourceImporter.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/java-archive", "application/x-java-archive", "application/octet-stream")) },
                    onRefresh = resourcePacks::refresh,
                    onRetry = resourcePacks::retry,
                    onOriginal = resourcePacks::original,
                    onSelect = resourcePacks::select,
                    onDelete = resourcePacks::remove,
                )
            },
            blueprintSettings = {
                NativeBlueprintSettings(snapshot, runtime, blueprintImport) {
                    blueprintImporter.launch(arrayOf("application/octet-stream", "application/gzip", "application/x-gzip", "*/*"))
                }
            },
            worldHost = { visible, retainSurface, coverVisible, quality, holdConstruction, modifier ->
                val c = snapshot.preferences.worldColorAdjustment
                val darkTheme = MaterialTheme.colorScheme.background.luminance() < .5f
                val details = snapshot.workspace?.takeIf { it.details == WorkspaceDetails.READY }
                val memories = details?.memories
                val labels = remember(memories, snapshot.preferences.language, snapshot.blueprintNames) {
                    memories?.buildings?.associate {
                        it.id to if (it.cycleNumber == null) it.title else resources.text(snapshot.preferences.language, "{0} · 第 {1} 座", it.title, it.cycleNumber)
                    }.orEmpty() + memories?.rewards?.associate {
                        val holidayKey = when (it.kind) {
                            WorldAssetKind.BIRTHDAY -> "birthday"
                            WorldAssetKind.HOLIDAY -> it.holidayId
                            else -> null
                        }
                        val resolved = it.title
                            ?: snapshot.blueprintNames[it.resource]?.let { name -> resources.text(snapshot.preferences.language, name) }
                            ?: HolidayEmblems.buildingName(holidayKey)?.let { name -> resources.text(snapshot.preferences.language, name) }
                            ?: resources.text(
                                snapshot.preferences.language,
                                when (it.kind) {
                                    WorldAssetKind.BIRTHDAY -> "生日小蛋糕"
                                    WorldAssetKind.HOLIDAY -> "节日奖励"
                                    else -> "每日奖励"
                                },
                            )
                        it.id to resolved
                    }.orEmpty()
                }
                val room = remember(details?.achievements) { details?.achievements?.let { RoomPresentationProjection.from(it) } }
                val latestSnapshot by rememberUpdatedState(snapshot)
                val worldPickSwitch = rememberNativeRequest(snapshot)
                NativeWorldHost(
                    runtime,
                    visible && initialAtmosphereReady,
                    quality,
                    modifier,
                    SourceWorldColor(c.saturation, c.brightness, c.contrast),
                    atmosphere,
                    worldDebug.buildingCondition,
                    snapshot.preferences.constructionOutlineVisibility,
                    worldInteraction,
                    if (memories == null) snapshot.projects.associate { it.id to it.title } else labels,
                    resourceLibrary.selection,
                    room = room,
                    retainSurface = retainSurface,
                    coverVisible = coverVisible,
                    worldDisplayMode = snapshot.preferences.worldDisplayMode,
                    singleBuildingBackdrop = snapshot.preferences.singleBuildingBackdrop,
                    activeProjectId = snapshot.activeProject,
                    darkTheme = darkTheme,
                    holdConstructionUpdates = holdConstruction,
                    spatialSource = snapshot.preferences.ambience.takeIf { it.spatial && (it.enabled || it.rainEnabled) }
                        ?.let { if (it.enabled) it.primary else "" },
                    onBuildingPicked = { pickedId ->
                        val current = latestSnapshot
                        val activeFlow = current.timer?.surface in setOf(TimerSurface.FOCUS, TimerSurface.REST, TimerSurface.WAITING, TimerSurface.REPORT) || current.reportPool != null
                        if (!worldSandbox.open && current.preferences.worldDisplayMode == "settlement" && !activeFlow && !current.busy && !worldPickSwitch.busy && current.planId == null) {
                            val targetProjectId = current.workspace?.memories?.buildings
                                ?.find { it.id == pickedId && it.status != "monument" }?.projectId
                                ?: current.projects.find { it.id == pickedId && it.status in setOf("active", "paused") }?.id
                            if (targetProjectId != null && targetProjectId != current.activeProject &&
                                current.projects.any { it.id == targetProjectId && it.status in setOf("active", "paused") }
                            ) {
                                worldPickSwitch.submit { runtime.dispatch(WorkspaceMutation.SwitchProject(targetProjectId), it) }
                            }
                        }
                    },
                    sandboxMode = worldSandbox.open,
                    sandboxPanMode = worldSandbox.panMode,
                    sandboxDraftPlan = if (worldSandbox.open && worldSandbox.dirty) worldSandbox.draftPlan else null,
                    sandboxOverlay = worldSandbox.overlaySpec(),
                    sandboxFocusSerial = worldSandbox.focusSerial,
                    sandboxFocusPoint = worldSandbox.focusPoint,
                    onSandboxTap = { gx, gz, hit -> worldSandbox.handleWorldTap(gx, gz, hit) },
                )
            },
        )
    }
}

@Composable private fun NativeWorkspace(
    s: WorkspaceUiState,
    runtime: PreviewRuntime,
    worldInteraction: NativeWorldInteractionState,
    worldSandbox: WorldSandboxState,
    updates: NativeUpdateController,
    updateView: UpdateView,
    foreground: Boolean,
    countdownDay: LocalDate,
    pageSelection: MutableState<String>,
    minimalSelection: MutableState<Boolean?>,
    onInteractive: (Boolean) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onConfirmImport: (Boolean) -> Unit,
    worldHost: @Composable (Boolean, Boolean, Boolean, String, Boolean, Modifier) -> Unit,
    audioSettings: @Composable () -> Unit,
    weatherSettings: @Composable () -> Unit,
    debugSettings: @Composable () -> Unit,
    resourceSettings: @Composable () -> Unit,
    notificationSettings: @Composable () -> Unit,
    blueprintSettings: @Composable () -> Unit,
) {
    val ui = LocalNativeUi.current
    val cloudContext = LocalContext.current
    val cloud = remember(runtime) { NativeCloudController.get(cloudContext, runtime) }
    var cloudView by remember(cloud) { mutableStateOf(cloud.snapshot()) }
    var accountOpen by rememberSaveable { mutableStateOf(false) }
    var friendsOpen by rememberSaveable { mutableStateOf(false) }
    val friendAccount = cloudView.account?.optString("id")
    var requestedFriend by rememberSaveable(friendAccount) { mutableStateOf<String?>(null) }
    val showFriendHouses = cloudView.showFriendHouses
    val openFriendDetails: (String) -> Unit = { peer ->
        requestedFriend = peer
        friendsOpen = true
    }
    val openFriendCenter: () -> Unit = {
        requestedFriend = null
        accountOpen = false
        friendsOpen = true
    }
    DisposableEffect(cloud) {
        val remove = cloud.subscribe { cloudView = it }
        onDispose { remove() }
    }
    LaunchedEffect(s.ready) { if (s.ready) cloud.start() }
    val backdrop = LocalNativeBackdrop.current
    var everReady by remember { mutableStateOf(false) }
    var workspaceShown by remember { mutableStateOf(false) }
    val worldReady = backdrop?.ready == true
    val loadingChoice = LocalNativeLoading.current
    LaunchedEffect(worldReady) { if (worldReady) loadingChoice.reportBootProgress(1f) }
    val worldOpening = backdrop?.opening == true
    LaunchedEffect(worldReady) { if (worldReady) everReady = true }
    var pagesPrepared by remember { mutableStateOf(setOf("timer", pageSelection.value)) }
    var page by pageSelection
    val uiPrefs = runtime.focusEntryPreferences()
    var launchedFromMinimal by rememberSaveable(s.roomContext) {
        mutableStateOf(if (uiPrefs.contains("focus_entry_minimal")) uiPrefs.getBoolean("focus_entry_minimal", false) else null)
    }
    var launchedPlanId by rememberSaveable(s.roomContext) { mutableStateOf(uiPrefs.getString("focus_entry_plan", null)) }
    fun recordFocusLaunch(fromMinimal: Boolean) {
        launchedFromMinimal = fromMinimal
        launchedPlanId = s.planId
        uiPrefs.edit().putBoolean("focus_entry_minimal", fromMinimal).apply {
            if (s.planId == null) remove("focus_entry_plan") else putString("focus_entry_plan", s.planId)
        }.apply()
    }
    LaunchedEffect(s.planId, s.timer?.surface) {
        val pid = s.planId
        if (pid != null && s.timer?.surface == TimerSurface.FOCUS && launchedFromMinimal != null && launchedPlanId == null) {
            launchedPlanId = pid
            uiPrefs.edit().putString("focus_entry_plan", pid).apply()
        }
    }
    val protectionNotice = s.timer?.integrityNotice
    val interruption = protectionNotice?.takeIf { it.stopped }
    var handledInterruption by rememberSaveable { mutableStateOf<String?>(null) }
    val returning = interruption?.takeUnless { it.sessionId == handledInterruption }
    val recordedMinimal = returning?.let { notice ->
        val knownPlan = launchedPlanId
        if (knownPlan == null || notice.sessionId.startsWith("session:$knownPlan:")) launchedFromMinimal else null
    }
    val minimal = if (returning != null) {
        resolveFocusInterruptionMinimal(recordedMinimal, returning.returnsToMinimal, s.preferences.minimalMode)
    } else {
        minimalSelection.value ?: s.preferences.minimalMode
    }
    SideEffect {
        if (returning != null) {
            minimalSelection.value = minimal
            handledInterruption = returning.sessionId
            page = "timer"
        } else if (minimalSelection.value == null) {
            minimalSelection.value = s.preferences.minimalMode
        }
    }
    val travel = remember { NativePageTravel(page) }
    val routeScope = rememberCoroutineScope()
    val pageMoving = page != travel.origin || travel.target != null
    fun onRoute(key: String) = key == travel.origin || key == (travel.target ?: page)
    fun routeCompletion(): (String) -> Unit {
        val requested = page
        return { settled -> if (page == requested) page = settled }
    }
    val showSyncIssue = page == "timer" && cloudView.account != null && cloudView.syncIssue != null
    LaunchedEffect(showSyncIssue) { if (showSyncIssue) travel.reset(page) }
    val pageFocus = LocalFocusManager.current
    val pageKeyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(page) {
        pageFocus.clearFocus()
        pageKeyboard?.hide()
    }
    LaunchedEffect(page, ui.reduceMotion) {
        if (page != travel.origin || travel.target != null) travel.settle(page, routeScope, ui.reduceMotion, onSettled = routeCompletion())
    }

    var selectedTask by rememberSaveable(s.activeProject) { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<PlanEditorModel?>(null) }
    var projectEditor by remember { mutableStateOf<ProjectEditor?>(null) }
    var minimalHabitPickerProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var titleEditor by remember { mutableStateOf<TitleEditor?>(null) }
    var goal by rememberSaveable { mutableStateOf(false) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var villagePlanner2DOpen by rememberSaveable(s.generation) { mutableStateOf(false) }
    var tutorial by rememberSaveable { mutableStateOf(false) }
    var about by rememberSaveable { mutableStateOf(false) }
    var conflictSheetOpen by rememberSaveable { mutableStateOf(false) }
    var dismissedRemotePlanId by rememberSaveable { mutableStateOf<String?>(null) }
    var countdownSettleOpen by rememberSaveable(s.generation, s.roomContext) { mutableStateOf(false) }
    var settlingCountdownSnapshot by rememberSaveable(s.generation, s.roomContext) { mutableStateOf<List<String>?>(null) }
    var autoOfferedCountdownKey by rememberSaveable(s.generation, s.roomContext) { mutableStateOf<String?>(null) }
    var settingsJumpEntry by rememberSaveable { mutableStateOf<String?>(null) }
    val brief = updates.brief.presentation
    val briefOpen = remember(brief) { mutableStateOf(false) }
    var tutorialReturnPage by rememberSaveable { mutableStateOf<String?>(null) }
    var tutorialReturnMinimal by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    val lifecycle = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>()
            .firstOrNull()?.lifecycle
    }
    fun openNextHabitBlueprint(habitId: String) {
        if (minimal && page == "timer") {
            minimalHabitPickerProjectId = habitId
        } else {
            projectEditor = ProjectEditor(nextHabit = true, nextHabitProject = habitId)
        }
    }
    val reportHold = rememberReportHoldState(s, runtime, lifecycle) { habitId ->
        openNextHabitBlueprint(habitId)
    }
    LaunchedEffect(s.generation, s.roomContext) {
        editor = null
        projectEditor = null
        minimalHabitPickerProjectId = null
        titleEditor = null
        goal = false
        manual = false
    }
    LaunchedEffect(minimal, page) {
        if (!minimal || page != "timer") minimalHabitPickerProjectId = null
    }
    LaunchedEffect(interruption?.sessionId) { if (interruption != null) manual = false }
    val pool = reportHold.heldReport ?: s.reportPool
    val remoteSharedFocus = cloudView.sharedFocus?.takeIf { cloudView.sharedFocusEnabled && it.isActivePlan }
    val remoteOnlyFocus = remoteSharedFocus != null && !remoteSharedFocus.isOrigin(cloud.deviceId)
    val userBusyElsewhere = page != "timer" || projectEditor != null || titleEditor != null || editor != null || accountOpen || friendsOpen
    val deferRemoteImmersive = remoteOnlyFocus && userBusyElsewhere
    val remoteOverlayTimer = remoteSharedFocus
        ?.takeIf { s.planId != it.planId }
        ?.toTimerPresentation(runtime.focusNow())
    val effectiveTimer = remoteOverlayTimer ?: s.timer
    val ongoing = (effectiveTimer?.surface in setOf(TimerSurface.FOCUS, TimerSurface.REST, TimerSurface.WAITING, TimerSurface.REPORT) || pool != null) && !deferRemoteImmersive
    LaunchedEffect(ongoing, s.preferences.worldDisplayMode, projectEditor, s.roomContext, minimal) {
        if (worldSandbox.open && (ongoing || s.preferences.worldDisplayMode == "single" || projectEditor != null || minimal)) {
            worldSandbox.close()
        }
    }
    val sandboxActive = worldSandbox.open && !ongoing && s.preferences.worldDisplayMode != "single" && projectEditor == null
    val openSandbox: (() -> Unit)? = if (!ongoing && s.preferences.worldDisplayMode != "single" && !s.busy && s.planId == null && projectEditor == null) {
        {
            minimalSelection.value = false
            page = "timer"
            travel.reset("timer")
            worldInteraction.closeMemory()
            worldInteraction.exitInterior()
            worldSandbox.begin()
        }
    } else null
    val requestedWidgetPage = BlockcolcWidgetRouter.pendingPage
    LaunchedEffect(requestedWidgetPage, s.ready, ongoing, projectEditor) {
        if (requestedWidgetPage != null && s.ready) {
            BlockcolcWidgetRouter.pendingPage = null
            if (!ongoing && !s.setupRequired && projectEditor == null) {
                if (requestedWidgetPage != "timer") minimalSelection.value = false
                pagesPrepared = pagesPrepared + requestedWidgetPage
                page = requestedWidgetPage
            }
        }
    }
    val celebratingReport = reportHold.celebrateInFocus && runtime.celebrations.hasMilestone()
    LaunchedEffect(celebratingReport) { if (!celebratingReport) reportHold.celebrateInFocus = false }
    val immersive = (minimal && page == "timer") || ongoing || celebratingReport || minimalHabitPickerProjectId != null
    // Readiness gates the first workspace only. After showing the workbench,
    // even retrying a failed first scene must not revoke the saved controls.
    val startupOpen = workspaceShown || s.ready || s.error != null || s.refreshRequired
    val tutorialVisible = !briefOpen.value && (tutorial || s.tutorialPending) && startupOpen && !ongoing && !s.setupRequired &&
        editor == null && projectEditor == null && minimalHabitPickerProjectId == null && s.importSummary == null && s.backupImportIssue == null && !accountOpen
    // Pause and hide the main world SurfaceView while the interactive 3D tutorial demo
    // or a full-screen secondary page is open so SurfaceView never punches through.
    val subPageOpen = LocalNativeSubPageHost.current?.hasOpenPages == true
    val worldVisible = s.ready && s.error == null && !s.refreshRequired && projectEditor == null && !tutorialVisible && !subPageOpen && (immersive || onRoute("timer"))
    val corePresented = backdrop?.corePresented != false
    LaunchedEffect(startupOpen, foreground) {
        if (startupOpen && foreground && backdrop?.corePresented == false) {
            withFrameNanos {}
            withFrameNanos {}
            backdrop.corePresented = true
            NativeStartupTrace.point("workspace-core-frame-crossed")
        }
    }
    LaunchedEffect(corePresented, s.ready, foreground, runtime) {
        if (corePresented && s.ready && foreground) runtime.onFirstWorkspaceFrame()
    }
    SideEffect { onInteractive(startupOpen) }
    LaunchedEffect(startupOpen) {
        if (startupOpen) {
            workspaceShown = true
            NativeStartupTrace.point("workspace-interactive")
        }
    }
    val canPresentUpdate = !briefOpen.value && s.ready && s.error == null && !s.refreshRequired && !s.busy && !s.setupRequired &&
        !s.tutorialPending && !ongoing && !celebratingReport && projectEditor == null && minimalHabitPickerProjectId == null && editor == null &&
        s.importSummary == null && s.backupImportIssue == null
    val automaticUpdates = s.ready && !s.preferencesReadFailed && s.preferences.autoCheckUpdates
    LaunchedEffect(corePresented, automaticUpdates, s.preferences.language, canPresentUpdate) {
        if (corePresented) updates.configure(automaticUpdates, canPresentUpdate, s.preferences.language)
    }
    LaunchedEffect(corePresented) { if (corePresented) updates.foreground(foreground) }
    LaunchedEffect(updateView.notice, canPresentUpdate) { if (canPresentUpdate && updates.claimNotice(updateView.notice)) about = true }
    LaunchedEffect(s.preferences.minimalMode) { if (!s.preferences.minimalMode) minimalSelection.value = false }
    LaunchedEffect(ongoing) { if (ongoing) page = "timer" }
    LaunchedEffect(immersive) { worldInteraction.closeMemory() }
    val pageIdentity = "${s.roomContext}/${s.generation}"
    val timerScroll = key("$pageIdentity/scroll/timer") { rememberScrollState() }
    val tasksScroll = key("$pageIdentity/scroll/tasks") { rememberScrollState() }
    val statisticsScroll = key("$pageIdentity/scroll/statistics") { rememberScrollState() }
    val settingsScroll = key("$pageIdentity/scroll/settings") { rememberScrollState() }
    val timerMemory = key("$pageIdentity/memory/timer") { rememberSaveable(saver = NativePageMemory.Saver) { NativePageMemory() } }
    val tasksMemory = key("$pageIdentity/memory/tasks") { rememberSaveable(saver = NativePageMemory.Saver) { NativePageMemory() } }
    val statisticsMemory = key("$pageIdentity/memory/statistics") { rememberSaveable(saver = NativePageMemory.Saver) { NativePageMemory() } }
    val settingsMemory = key("$pageIdentity/memory/settings") { rememberSaveable(saver = NativePageMemory.Saver) { NativePageMemory() } }

    var worldHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    var rootWidthPx by remember { mutableIntStateOf(0) }
    var rootHeightPx by remember { mutableIntStateOf(0) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    var viewportWidth by remember { mutableIntStateOf(0) }
    var navigationHeight by remember { mutableIntStateOf(0) }
    var timerPanelTop by remember { mutableIntStateOf(0) }
    val rootWidthDp = if (rootWidthPx > 0) with(density) { rootWidthPx.toDp() } else configuration.screenWidthDp.dp
    val rootHeightDp = if (rootHeightPx > 0) with(density) { rootHeightPx.toDp() } else configuration.screenHeightDp.dp
    val rootWindowClass = NativeWindowLayout.classify(rootWidthDp, rootHeightDp)
    val useNavRail = rootWindowClass != NativeWindowClass.COMPACT
    val railWidth = when (rootWindowClass) {
        NativeWindowClass.COMPACT -> 0.dp
        NativeWindowClass.PHONE_LANDSCAPE -> 72.dp
        NativeWindowClass.TABLET_PORTRAIT, NativeWindowClass.TABLET_LANDSCAPE -> 80.dp
    }
    val effectiveContentWidthDp = if (viewportWidth > 0) with(density) { viewportWidth.toDp() } else (rootWidthDp - if (useNavRail && !immersive) railWidth else 0.dp).coerceAtLeast(0.dp)
    val effectiveContentHeightDp = if (viewportHeight > 0) with(density) { viewportHeight.toDp() } else rootHeightDp
    val wideTimer = effectiveContentWidthDp > effectiveContentHeightDp || effectiveContentWidthDp >= 840.dp
    val effectiveNavHeight = if (useNavRail) 0 else navigationHeight
    val pageBackground = MaterialTheme.colorScheme.background
    val estimatedSafeLeft = WindowInsets.safeDrawing.asPaddingValues().calculateLeftPadding(LocalLayoutDirection.current)
    val estimatedSafeRight = WindowInsets.safeDrawing.asPaddingValues().calculateRightPadding(LocalLayoutDirection.current)
    val swipeWorldEdge = with(density) {
        NativeWindowLayout.wideWorldWidth(
            effectiveContentWidthDp,
            if (useNavRail && !immersive) 0.dp else estimatedSafeLeft,
            estimatedSafeRight,
        ).toPx()
    }
    val normalWidth = if (wideTimer) swipeWorldEdge.roundToInt() else viewportWidth
    val normalReferenceHeight = if (viewportHeight > 0 && (useNavRail || effectiveNavHeight > 0)) {
        density.normalTimerWorldHeight(viewportHeight - effectiveNavHeight, wideTimer, rootWindowClass).coerceAtLeast(1)
    } else worldHeight

    val fullWorldRequested = immersive || sandboxActive
    val modeState = rememberModeTransition(
        minimal = minimal,
        immersive = fullWorldRequested,
        worldVisible = worldVisible,
        worldReady = worldReady,
        reduceMotion = ui.reduceMotion,
        lifecycle = lifecycle,
        backdrop = backdrop,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        normalReferenceHeight = normalReferenceHeight,
        currentNormalWidth = normalWidth,
    )
    val displayedMinimal = modeState.displayedMinimal
    val displayedFullWorld = modeState.displayedImmersive
    val displayedImmersive = displayedFullWorld && !sandboxActive
    val modeMotion = modeState.modeMotion
    val showNavRail = useNavRail && !displayedFullWorld
    val safeSides = if (showNavRail) WindowInsets.safeDrawing.only(WindowInsetsSides.End) else WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val sidePadding = safeSides.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    val safeLeft = sidePadding.calculateLeftPadding(layoutDirection)
    val safeRight = sidePadding.calculateRightPadding(layoutDirection)
    fun wideWorldWidth(total: Dp) = NativeWindowLayout.wideWorldWidth(total, safeLeft, safeRight)
    val windowLayout = NativeWindowLayout.from(
        windowWidth = rootWidthDp,
        windowHeight = rootHeightDp,
        railVisible = showNavRail,
        contentWidth = effectiveContentWidthDp,
        contentHeight = effectiveContentHeightDp,
    )

    CompositionLocalProvider(
        LocalNativeWindowLayout provides windowLayout,
        LocalVisitLibrary provides s.blueprints,
        LocalFriendTarget provides requestedFriend,
        LocalOpenFriendCenter provides openFriendCenter,
    ) {
        NativeCloudPanels(cloud, cloudView, accountOpen, friendsOpen, { accountOpen = false }, {
            friendsOpen = false
            requestedFriend = null
        }, onOpenFocusConflicts = { conflictSheetOpen = true })
        NativeFocusConflictSheet(conflictSheetOpen, cloud, cloudView) { conflictSheetOpen = false }
    }

    val timerOverSky = page == "timer" && !displayedImmersive && !pageMoving && !subPageOpen &&
        !(s.preferences.worldDisplayMode == "single" && s.preferences.singleBuildingBackdrop == "maquette")
    NativeSystemBars(displayedImmersive && !subPageOpen, darkStatusScrim = timerOverSky)
    var lastPageInteraction by remember { mutableLongStateOf(0L) }
    var pageTouchActive by remember { mutableStateOf(false) }
    LaunchedEffect(foreground) { if (!foreground) pageTouchActive = false }
    LaunchedEffect(corePresented, worldReady, worldOpening, foreground, s.busy, modeMotion, lastPageInteraction, pageTouchActive, page, pageMoving) {
        if (!corePresented || !foreground || worldReady && worldOpening || s.busy || modeMotion || pageTouchActive || pageMoving) return@LaunchedEffect
        for (key in listOf("tasks", "statistics", "settings")) if (key !in pagesPrepared) {
            val quiet = 250 - (SystemClock.uptimeMillis() - lastPageInteraction)
            if (quiet > 0) delay(quiet)
            awaitNativePageIdle()
            pagesPrepared = pagesPrepared + key
            withFrameNanos {}
        }
    }
    fun routeX(key: String): Float {
        if (immersive || !pageMoving) return 0f
        return (travel.position(key, page) * viewportWidth).roundToInt().toFloat()
    }
    LaunchedEffect(foreground, immersive) { if (!foreground || immersive) travel.reset(page) }

    val glassConsumers = backdrop?.glassConsumers ?: 0
    SideEffect {
        backdrop?.requested = (immersive && !ui.reduceTransparency && Build.VERSION.SDK_INT >= 31) || modeMotion || glassConsumers > 0
        backdrop?.immersive = displayedFullWorld
        if (displayedFullWorld && viewportHeight > 0) {
            backdrop?.clipBottom = null
            backdrop?.projectionHeight = viewportHeight
            backdrop?.projectionTop = 0
        } else if (!displayedFullWorld && normalReferenceHeight > 0) {
            backdrop?.clipBottom = normalReferenceHeight
            backdrop?.projectionHeight = normalReferenceHeight
            backdrop?.projectionTop = 0
        }
    }
    BackHandler(enabled = immersive && !ongoing && minimalHabitPickerProjectId == null) { minimalSelection.value = false }
    BackHandler(enabled = !immersive && page == "timer" && worldInteraction.memory != null) { worldInteraction.closeMemory() }
    val settlementReader = remember(runtime) {
        SettlementReader { history ->
            val committed = checkNotNull(runtime.committedWorld)
            SettlementHistory.read(committed.document, runtime.focusNow(), history)
        }
    }
    val isFocusing = s.timer?.surface == TimerSurface.FOCUS
    val glassFriends = if (showFriendHouses && !isFocusing &&
        (page == "timer" || displayedImmersive) && foreground && startupOpen && !modeMotion &&
        !friendsOpen && !accountOpen && !sandboxActive && worldInteraction.memory == null && !worldInteraction.indoors &&
        s.reportPool == null && minimalHabitPickerProjectId == null &&
        !friendAccount.isNullOrBlank() && cloudView.account?.optBoolean("friendsEnabled") == true &&
        cloudView.friendsError == null && cloudView.error != "UNAUTHORIZED"
    ) {
        val state = remember(friendAccount, s.timer?.surface, s.timer?.planId, displayedImmersive) { GlassFriendState() }
        remember(state, cloudView, cloud) { GlassFriends(state, cloudView, cloud::friendHistory) }
    } else null
    val houses = rememberFriendHouses(
        cloudView, visible = foreground && startupOpen && (page == "timer" || immersive),
        showHouses = showFriendHouses,
        focusing = isFocusing, poll = !friendsOpen && !accountOpen,
        clock = { cloud.focusNow() ?: System.currentTimeMillis() }, refresh = cloud::refreshFriends,
    ) { peer, anchor, sx, sy ->
        if (!isFocusing && !friendsOpen && !accountOpen && !sandboxActive && !s.busy && !modeMotion && !pageMoving &&
            worldInteraction.memory == null && !worldInteraction.indoors &&
            s.reportPool == null && minimalHabitPickerProjectId == null && !worldOpening
        ) {
            glassFriends?.state?.showPeer(peer, anchor, sx, sy)
        }
    }
    val submitAccount = cloudView.account?.optString("id")
    val submissions=remember(cloud,submitAccount) { DesignAccount(cloud.community,submitAccount){accountOpen=true} }
    val construction = cloudView.duration?.visibleFor(submitAccount,runtime.committedWorld?.identity?.database,s.generation)
    CompositionLocalProvider(LocalDurationConstruction provides (construction ?: LocalDurationConstruction.current),
        LocalNativeWindowLayout provides windowLayout, LocalSettlementReader provides settlementReader,
        LocalDesignAccount provides submissions, LocalFriendHouses provides houses, LocalGlassFriends provides glassFriends,
        LocalOpenSandboxPlanner provides openSandbox,
        LocalDiscoveryAction provides { flag -> runtime.recordDiscovery(flag) },
        LocalCountdownSettleAction provides {
            s.workspace?.countdown?.let {
                settlingCountdownSnapshot = listOf(it.id, it.title, it.targetDate, it.createdDate)
                countdownSettleOpen = true
            }
        }) {
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged {
                rootWidthPx = it.width
                rootHeightPx = it.height
            }
            .testTag(if (startupOpen) "workspace-ready" else "workspace-preparing"),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Row(Modifier.fillMaxSize()) {
                if (showNavRail) {
                    NativeNavigationRail(
                        page = page,
                        busy = s.busy,
                        railWidth = railWidth,
                        compactHeight = rootWindowClass == NativeWindowClass.PHONE_LANDSCAPE,
                        soundContext = cloudContext,
                        onSelect = { key ->
                            projectEditor = null
                            pagesPrepared = pagesPrepared + key
                            if (page == key && travel.target != null) travel.settle(key, routeScope, ui.reduceMotion, onSettled = routeCompletion())
                            page = key
                        },
                    )
                }
            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .onPreviewKeyEvent {
                        if (pagesPrepared.size < 4) lastPageInteraction = SystemClock.uptimeMillis()
                        false
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (pagesPrepared.size < 4 || brief.issue != null) {
                                    pageTouchActive = event.changes.any { it.pressed }
                                    lastPageInteraction = SystemClock.uptimeMillis()
                                }
                            }
                        }
                    }
                    .nativePageSwipe(
                        enabled = foreground && startupOpen && !immersive && !sandboxActive && !subPageOpen && !showSyncIssue && !modeMotion && !s.busy &&
                            projectEditor == null && minimalHabitPickerProjectId == null && editor == null && !goal && !manual && !tutorial && !about &&
                            !accountOpen && !friendsOpen && s.importSummary == null && s.backupImportIssue == null,
                        excluded = { point ->
                            val timerX = point.x - routeX("timer")
                            point.x < with(density) { 24.dp.toPx() } ||
                                point.x > viewportWidth - with(density) { 24.dp.toPx() } ||
                                point.y >= viewportHeight - effectiveNavHeight ||
                                onRoute("timer") && timerX in 0f..(if (wideTimer) swipeWorldEdge else viewportWidth.toFloat()) &&
                                (wideTimer || point.y < normalReferenceHeight)
                        },
                        catchMotion = travel::catchMotion,
                        resumeMotion = { travel.settle(travel.destination, routeScope, ui.reduceMotion, onSettled = routeCompletion()) },
                        onStart = travel::beginDrag,
                        onDrag = { dx -> travel.drag(dx / viewportWidth.coerceAtLeast(1))?.let { if (it !in pagesPrepared) pagesPrepared = pagesPrepared + it } },
                        onEnd = { pxPerSecond ->
                            val width = viewportWidth.coerceAtLeast(1)
                            val speed = pxPerSecond / width
                            val target = travel.releaseDestination(speed, with(density) { 400.dp.toPx() } / width)
                            travel.settle(target, routeScope, ui.reduceMotion, speed, routeCompletion())
                        },
                        onCancel = { travel.settle(page, routeScope, ui.reduceMotion, onSettled = routeCompletion()) },
                    )
                    .onSizeChanged {
                        viewportHeight = it.height
                        viewportWidth = it.width
                    },
            ) {
                val estimatedNavHeight = if (useNavRail) 0 else with(density) { 68.dp.roundToPx() } + WindowInsets.navigationBars.getBottom(density)
                val frameViewportW = if (viewportWidth > 0) viewportWidth else constraints.maxWidth
                val frameViewportH = if (viewportHeight > 0) viewportHeight else constraints.maxHeight
                val frameWide = frameViewportW > frameViewportH || with(density) { frameViewportW.toDp() } >= 840.dp
                val frameNavHeight = if (useNavRail) 0 else if (navigationHeight > 0) navigationHeight else estimatedNavHeight
                val frameNormalHeight = if (normalReferenceHeight > 0) normalReferenceHeight
                else if (frameViewportH > 0) density.normalTimerWorldHeight(frameViewportH - frameNavHeight, frameWide, rootWindowClass).coerceAtLeast(1)
                else 0
                SideEffect {
                    if (frameNormalHeight > 0 || frameViewportH > 0) {
                        val fullWorld = displayedFullWorld
                        backdrop?.clipBottom = if (fullWorld) null else frameNormalHeight.coerceAtLeast(1)
                        backdrop?.projectionHeight = if (fullWorld) frameViewportH else frameNormalHeight
                        backdrop?.projectionTop = 0
                    }
                }
                val wideWorld = wideWorldWidth(maxWidth)
                val rawHoldConstruction = shouldHoldConstructionUpdates(
                    extendingFocus = s.timer?.extensionStartedAt != null,
                    reportVisible = pool != null && (!minimal || pool.planId != reportHold.partialHabitReport),
                    reportSubmitting = reportHold.submit.busy || reportHold.delivered,
                    pendingReportReveal = reportHold.pendingReportReveal,
                    minimal = minimal,
                    displayedImmersive = displayedImmersive,
                    modeMotion = modeMotion,
                    page = page,
                    pageMoving = pageMoving,
                    foreground = foreground,
                    timerSurface = s.timer?.surface,
                    milestoneInFocus = celebratingReport,
                )
                LaunchedEffect(rawHoldConstruction, reportHold.pendingReportReveal, ui.reduceMotion) {
                    if (rawHoldConstruction) {
                        if (reportHold.pendingReportReveal) reportHold.delayedReportHold = true
                    } else if (reportHold.pendingReportReveal || reportHold.delayedReportHold) {
                        reportHold.delayedReportHold = true
                        withFrameNanos {}
                        if (!ui.reduceMotion) delay(110)
                        reportHold.delayedReportHold = false
                        reportHold.pendingReportReveal = false
                    }
                }
                val holdConstruction = rawHoldConstruction || reportHold.delayedReportHold
                if (corePresented) {
                    val fullWorld = displayedFullWorld
                    worldHost(
                        worldVisible && !pageMoving,
                        s.ready && s.error == null && !s.refreshRequired && projectEditor == null && !immersive && !sandboxActive && (page != "timer" || pageMoving),
                        worldVisible,
                        s.preferences.lightingQuality,
                        holdConstruction,
                        // Keep the separately composited SurfaceView stationary outside the page slide.
                        Modifier.fillMaxHeight().width(if (frameWide && !fullWorld) wideWorld else maxWidth).clipToBounds().drawWithContent {
                            clipRect(bottom = if (fullWorld) size.height else frameNormalHeight.toFloat().coerceAtLeast(1f)) {
                                this@drawWithContent.drawContent()
                            }
                        },
                    )
                } else if (worldVisible) {
                    val worldSize = when {
                        displayedImmersive -> Modifier.fillMaxHeight()
                        frameNormalHeight > 0 -> Modifier.height(with(density) { frameNormalHeight.toDp() })
                        else -> Modifier.height(0.dp) // No viewport has been measured yet.
                    }
                    val loading = ui.text("正在建造世界")
                    NativeLoadingScene(
                        loading,
                        Modifier.width(if (frameWide && !displayedImmersive) wideWorld else maxWidth).then(worldSize).semantics {
                            contentDescription = ui.text("聚落世界")
                            stateDescription = loading
                        },
                        embedded = true,
                        progress = PREPARING_WORLD_PROGRESS,
                    )
                }
                if (modeMotion) NativeModeWorldCover(modeState.modeFrame, modeState.modeFrameAlpha.asState(), MaterialTheme.colorScheme.background, Modifier.fillMaxSize())
                Column(
                    Modifier.fillMaxSize().imePadding()
                        .drawWithContent { if (startupOpen) drawContent() }
                        .then(if (startupOpen && !modeMotion) Modifier else Modifier.clearAndSetSemantics {}),
                ) {
                    Box(
                        Modifier.weight(1f).clipToBounds().drawWithContent {
                            drawContent()
                            if (pageMoving && !displayedImmersive) {
                                val left = safeLeft.toPx()
                                val right = safeRight.toPx()
                                val leftOpacity = if (wideTimer && worldVisible) (-routeX("timer") / swipeWorldEdge.coerceAtLeast(1f)).coerceIn(0f, 1f) else 1f
                                if (left > 0f) drawRect(pageBackground, size = Size(left, size.height), alpha = leftOpacity)
                                if (right > 0f) drawRect(pageBackground, topLeft = Offset(size.width - right, 0f), size = Size(right, size.height))
                            }
                        },
                    ) {
                        if (s.refreshRequired) {
                            NativePageScroll(Modifier.windowInsetsPadding(safeSides).statusBarsPadding()) {
                                val refresh = rememberNativeRequest(s)
                                Text(ui.text("记录已保存，页面暂未更新。"), style = MaterialTheme.typography.titleMedium)
                                NativeAction(ui.text("重试显示"), { refresh.submit { runtime.refreshWorkspace(it) } }, pending = refresh.busy, enabled = !s.busy)
                                NativeRequestError(refresh)
                            }
                        } else if (s.error != null) {
                            NativePageScroll(Modifier.windowInsetsPadding(safeSides).statusBarsPadding()) {
                                NativeHeading(ui.text("本地记录需要恢复"), ui.text("原文件已保留，请选择备份恢复。"))
                                NativeAction(ui.text("重试"), { runtime.start() }, pending = s.busy, primary = false)
                                NativeAction(ui.text("恢复备份"), onImport, pending = s.busy)
                                s.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            }
                        } else if (s.ready) {
                            val timerVisible = projectEditor == null && !(sandboxActive && displayedFullWorld) && (immersive || onRoute("timer"))
                            val timerActive = timerVisible && (page == "timer" || immersive) && startupOpen && foreground && !pageMoving
                            val hasRoom = s.workspace?.takeIf { it.details == WorkspaceDetails.READY }?.achievements != null
                            val friendsFocusing = rememberFriendWindows(
                                cloudView, visible = foreground && page == "tasks" && !immersive,
                                poll = !friendsOpen && !accountOpen, clock = runtime::focusNow, refresh = cloud::refreshFriends,
                            ).any { it.lit }
                            Box(
                                Modifier.fillMaxSize()
                                    .graphicsLayer { alpha = if (timerVisible) 1f else 0f; translationX = routeX("timer") }
                                    .then(if (timerActive) Modifier else Modifier.clearAndSetSemantics {})
                                    .retainedPageLayout(timerVisible),
                            ) {
                                key("$pageIdentity/timer") {
                                    NativePageActivation(timerActive) {
                                        NativePageState("$pageIdentity/timer", timerScroll, timerMemory) {
                                            NativeTimerPage(
                                                s,
                                                runtime,
                                                displayedMinimal,
                                                displayedImmersive,
                                                pool,
                                                reportHold.submit.busy,
                                                reportHold.delivered,
                                                reportHold.submit.error ?: reportHold.partialHabitSubmit.error,
                                                selectedTask,
                                                onMinimal = { minimalSelection.value = it },
                                                onAdjust = { editor = it },
                                                onManual = { manual = true },
                                                onCreate = { projectEditor = ProjectEditor() },
                                                onSubmit = { draft ->
                                                    if (!reportHold.submit.busy && !reportHold.partialHabitSubmit.busy && !reportHold.delivered) {
                                                        reportHold.heldReport = pool
                                                        reportHold.pendingReportReveal = true
                                                        reportHold.delayedReportHold = true
                                                        reportHold.submit.submit { runtime.submitReport(draft, it) }
                                                    }
                                                },
                                                onWorldHeight = { if (!displayedImmersive) worldHeight = it },
                                                memory = worldInteraction.memory,
                                                onCloseMemory = worldInteraction::closeMemory,
                                                panelVisibility = modeState.panelAlpha.asState(),
                                                active = timerActive,
                                                onPanelTop = { timerPanelTop = it },
                                                wide = wideTimer,
                                                wideWorld = wideWorld,
                                                minimalFriends = if (cloudView.account?.optBoolean("friendsEnabled") == true) {
                                                    { shown -> NativeMinimalFriends(cloudView, shown && foreground && !friendsOpen, cloud::friendHistory, cloud::refreshFriends) }
                                                } else null,
                                                clockNow = runtime::focusNow,
                                                worldInteraction = worldInteraction,
                                                hasRoom = hasRoom,
                                                onSelectTask = { selectedTask = it },
                                                onFocusLaunch = { recordFocusLaunch(it) },
                                                onNextBlueprint = { openNextHabitBlueprint(it) },
                                                onPartialHabit = { habitId, rounds, nextStep ->
                                                    val activePool = s.reportPool
                                                    if (activePool != null && !reportHold.submit.busy && !reportHold.partialHabitSubmit.busy && !reportHold.delivered) {
                                                        reportHold.pendingPartialHabitId = habitId
                                                        reportHold.partialHabitSubmit.submit { runtime.submitPartialHabitReport(activePool.planId, habitId, rounds, it, nextStep) }
                                                    }
                                                },
                                                partialHabitPending = reportHold.partialHabitSubmit.busy,
                                                onOpenAccount = { accountOpen = true },
                                                onDismissReportError = {
                                                    reportHold.submit.clearError()
                                                    reportHold.partialHabitSubmit.clearError()
                                                },
                                                onPrepareEndTime = runtime::warmFocusConnection,
                                                minimalHabitPickerId = minimalHabitPickerProjectId,
                                                onCloseMinimalHabitPicker = { minimalHabitPickerProjectId = null },
                                                cloudView = cloudView,
                                                onRetrySharedFocus = cloud::retrySharedFocus,
                                                onOpenFocusConflicts = { conflictSheetOpen = true },
                                            )
                                        }
                                    }
                                }
                            }
                            for (preparedPage in pagesPrepared.filter { it != "timer" }) key(preparedPage) {
                                val activePage = projectEditor == null && !immersive && page == preparedPage && startupOpen && foreground && !pageMoving
                                val placedPage = projectEditor == null && !immersive && onRoute(preparedPage)
                                var held by remember(pageIdentity) { mutableStateOf(s) }
                                if ((activePage || placedPage) && held !== s) held = s
                                Box(
                                    Modifier.fillMaxSize()
                                        .graphicsLayer { alpha = if (placedPage) 1f else 0f; translationX = routeX(preparedPage); clip = true }
                                        .background(MaterialTheme.colorScheme.background)
                                        .windowInsetsPadding(safeSides)
                                        .statusBarsPadding()
                                        .then(if (showNavRail) Modifier.navigationBarsPadding() else Modifier)
                                        .then(if (activePage) Modifier else Modifier.clearAndSetSemantics {})
                                        .retainedPageLayout(placedPage),
                                ) {
                                    key("$pageIdentity/$preparedPage") {
                                        NativePageActivation(activePage) {
                                            NativePageState(
                                                "$pageIdentity/$preparedPage",
                                                when (preparedPage) {
                                                    "tasks" -> tasksScroll
                                                    "statistics" -> statisticsScroll
                                                    else -> settingsScroll
                                                },
                                                when (preparedPage) {
                                                    "tasks" -> tasksMemory
                                                    "statistics" -> statisticsMemory
                                                    else -> settingsMemory
                                                },
                                            ) {
                                                when (preparedPage) {
                                                    "tasks" -> NativeTasksPage(
                                                        held,
                                                        runtime,
                                                        { projectEditor = ProjectEditor() },
                                                        { goal = true },
                                                        { titleEditor = it },
                                                        { _, task -> selectedTask = task; page = "timer" },
                                                        { projectEditor = ProjectEditor(nextHabit = true) },
                                                        onNextHabitFor = { projectEditor = ProjectEditor(nextHabit = true, nextHabitProject = it) },
                                                        onView = { worldInteraction.pick(it); page = "timer" },
                                                        onFriends = openFriendCenter,
                                                        friendsEnabled = cloudView.account?.optBoolean("friendsEnabled") == true,
                                                        friendsFocusing = friendsFocusing,
                                                    )
                                                    "statistics" -> NativeStatisticsPage(held, runtime, onViewMonument = { worldInteraction.pick(it); page = "timer" })
                                                    "settings" -> NativeSettingsPage(
                                                        held,
                                                        runtime,
                                                        { tutorial = true },
                                                        { about = true },
                                                        onImport,
                                                        onExport,
                                                        audioSettings,
                                                        weatherSettings,
                                                        debugSettings,
                                                        resourceSettings,
                                                        notificationSettings,
                                                        blueprintSettings,
                                                        cloudSettings = { NativeCloudSettings(cloudView) { accountOpen = true } },
                                                        updateSettings = {
                                                            var feed by remember(updates) { mutableStateOf(updates.selectedFeed()) }
                                                            NativeSettingsOptionTitle(ui.text("更新渠道"))
                                                            NativeSegments(
                                                                listOf(
                                                                    UpdateFeed.STABLE to ui.text("正式版"),
                                                                    UpdateFeed.BETA to "Beta",
                                                                    UpdateFeed.IRIS_RENDERING to "Iris Rendering",
                                                                ),
                                                                feed,
                                                                { feed = it; updates.selectFeed(it) },
                                                            )
                                                        },
                                                        requestedEntryId = settingsJumpEntry,
                                                        onRequestedEntryConsumed = { settingsJumpEntry = null },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (projectEditor != null) {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(safeSides).statusBarsPadding()) {
                                    NativeProjectEditor(projectEditor, s, runtime, bottomInset = displayedImmersive || showNavRail) { projectEditor = null }
                                }
                            }
                        }
                    }
                    if (!displayedFullWorld && !useNavRail) {
                        NativeBottomNavigation(
                            page = page,
                            busy = s.busy,
                            showSyncIssue = showSyncIssue,
                            safeSides = safeSides,
                            soundContext = cloudContext,
                            onHeightChanged = { navigationHeight = it },
                            onSelect = { key ->
                                projectEditor = null
                                pagesPrepared = pagesPrepared + key
                                if (page == key && travel.target != null) travel.settle(key, routeScope, ui.reduceMotion, onSettled = routeCompletion())
                                page = key
                            },
                        )
                    }
                }
                if (sandboxActive && displayedFullWorld) {
                    NativeWorldSandboxOverlay(
                        state = worldSandbox,
                        s = s,
                        actions = runtime,
                        onOpen2D = { villagePlanner2DOpen = true },
                    )
                }
                if (deferRemoteImmersive && dismissedRemotePlanId != remoteSharedFocus.planId) {
                    NativeRemoteFocusBanner(
                        taskTitle = remoteSharedFocus.taskTitle ?: remoteSharedFocus.projectTitle,
                        onJumpToTimer = {
                            projectEditor = null
                            titleEditor = null
                            editor = null
                            accountOpen = false
                            friendsOpen = false
                            page = "timer"
                        },
                        onDismiss = { dismissedRemotePlanId = remoteSharedFocus.planId },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                if (showSyncIssue) NativeSyncIssueBanner(cloud, cloudView, Modifier.align(Alignment.BottomCenter))
                if (modeMotion) {
                    Box(Modifier.fillMaxSize().testTag("mode-transition").pointerInput(Unit) {
                        awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                    })
                }
                if (!startupOpen) {
                    NativeLoadingScene(
                        ui.text("正在建造世界"),
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                        },
                        progress = PREPARING_WORLD_PROGRESS,
                    )
                }
                if (!displayedImmersive && !(page == "timer" && !pageMoving)) {
                    Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(MaterialTheme.colorScheme.background))
                }
                val bannerGap = with(density) { 12.dp.roundToPx() }
                val bannerInset = WindowInsets.safeDrawing.getTop(density) + bannerGap
                val bannerAnchor = if (timerPanelTop > 0 && !wideTimer) timerPanelTop else viewportHeight - effectiveNavHeight
                var bannerHeight by remember { mutableIntStateOf(0) }
                val bannerVisible = foreground && startupOpen && page == "timer" && !modeMotion && displayedImmersive == immersive
                NativeFocusIntegrityBanner(
                    protectionNotice,
                    bannerVisible,
                    Modifier.align(Alignment.TopCenter)
                        .offset { IntOffset(0, (bannerAnchor - bannerHeight - bannerGap).coerceAtLeast(bannerInset)) }
                        .padding(horizontal = 20.dp)
                        .onSizeChanged { bannerHeight = it.height },
                )
            }
            }
        }
    }
    if (startupOpen) {
    NativePlanEditor(editor, s, runtime, clockNow = runtime::focusNow, onPrepareEndTime = runtime::warmFocusConnection, onNextBlueprint = { openNextHabitBlueprint(it) }) { editor = null }
    NativeTitleEditor(titleEditor, s, runtime) { titleEditor = null }
    NativeGoalEditor(goal, s, runtime) { goal = false }
    NativeManualEditor(manual, s, runtime, overrideTimer = remoteOverlayTimer) { manual = false }
    NativeVillagePlanner(villagePlanner2DOpen && s.preferences.worldDisplayMode != "single" && !ongoing, s, runtime, onClose = { villagePlanner2DOpen = false })
    val achievementSafe = !briefOpen.value && foreground && startupOpen && !s.busy && !s.refreshRequired && s.error == null && !s.setupRequired &&
        !s.tutorialPending && !ongoing && !modeMotion && !manual && !goal && !tutorial && !about &&
        editor == null && projectEditor == null && minimalHabitPickerProjectId == null && titleEditor == null && s.importSummary == null && s.backupImportIssue == null
    val celebrationRoute = (immersive || page == "timer") && s.timer?.surface != TimerSurface.FOCUS
    val displayedCommittedWorld = backdrop == null || backdrop.presentedWorld == runtime.committedWorld?.sceneIdentity
    Box(Modifier.fillMaxSize()) {
        NativeCelebrationOverlay(
            runtime.celebrations,
            foreground,
            worldReady && celebrationRoute && !briefOpen.value,
            allowMilestone = celebrationRoute && achievementSafe && !countdownSettleOpen && !accountOpen && !friendsOpen && worldInteraction.memory == null &&
                (displayedCommittedWorld || backdrop?.failed == true),
            minimal = minimal,
            dailyTargets = s.workspace?.dailyTargets.orEmpty(),
            glassTransparency = s.preferences.focusGlassTransparency,
            onSelectNextHabit = { habitId -> openNextHabitBlueprint(habitId) },
            onInspectReward = { targetId ->
                if (minimalSelection.value == true) minimalSelection.value = false
                worldInteraction.pick(targetId)
                page = "timer"
            },
        )
    }
    key(s.generation, runtime.committedWorld?.identity?.database) {
        NativeAchievementUnlock(
            entries = s.workspace?.achievements.orEmpty(),
            runtime = runtime,
            canPresent = achievementSafe && !countdownSettleOpen && !sandboxActive && !accountOpen && !friendsOpen &&
                runtime.celebrations.presenting == null && (page != "timer" || !runtime.celebrations.hasMilestone()),
            includeHistorical = page == "statistics",
            eligible = s.achievementAttention,
            minimal = minimal && page == "timer",
            glassTransparency = s.preferences.focusGlassTransparency,
        )
    }
    NativeTutorial(
        tutorialVisible,
        replay = tutorial,
        onPage = { destination ->
            if (tutorialReturnPage == null) {
                tutorialReturnPage = page
                tutorialReturnMinimal = minimalSelection.value
            }
            if (minimalSelection.value == true) minimalSelection.value = false
            travel.reset(page)
            pagesPrepared = pagesPrepared + destination
            page = destination
        },
        onHidden = {
            tutorialReturnMinimal?.let { minimalSelection.value = it }
            tutorialReturnPage?.let { page = it }
            tutorialReturnPage = null
            tutorialReturnMinimal = null
        },
    ) {
        tutorial = false
        if (s.tutorialPending) runtime.finishTutorial()
    }
    val countdownPref = LocalDateCountdownPreference.current
    val activeCountdown = s.workspace?.countdown
    val offerDay = countdownDay.toString()
    val dueCountdown = activeCountdown?.takeIf {
        s.workspace.details == WorkspaceDetails.READY && offerDay >= it.targetDate
    }
    val offerKey = dueCountdown?.let { "${it.id}:${it.targetDate}" }
    val snoozedToday = offerKey != null && countdownPref?.isAutoOfferSnoozed(offerKey, offerDay) == true
    val canOfferCountdown = dueCountdown != null && foreground && !briefOpen.value && !countdownSettleOpen &&
        achievementSafe && page == "timer" && !pageMoving && !worldOpening &&
        !accountOpen && !friendsOpen && !sandboxActive && worldInteraction.memory == null &&
        runtime.celebrations.presenting == null && !runtime.celebrations.hasMilestone() &&
        offerKey != autoOfferedCountdownKey && !snoozedToday
    LaunchedEffect(canOfferCountdown, offerKey) {
        if (canOfferCountdown) {
            autoOfferedCountdownKey = offerKey
            val item = checkNotNull(dueCountdown)
            settlingCountdownSnapshot = listOf(item.id, item.title, item.targetDate, item.createdDate)
            countdownSettleOpen = true
        }
    }
    val modalCountdown = settlingCountdownSnapshot?.takeIf { it.size == 4 }?.let {
        CountdownItem(id = it[0], title = it[1], targetDate = it[2], createdDate = it[3])
    } ?: activeCountdown
    if (countdownSettleOpen && modalCountdown != null) {
        NativeCountdownSettlementDialog(
            countdown = modalCountdown,
            replayTrophy = null,
            s = s,
            runtime = runtime,
            onClose = {
                val stillPending = s.workspace?.countdown?.id == modalCountdown.id
                if (stillPending && offerDay >= modalCountdown.targetDate) {
                    countdownPref?.snoozeAutoOffer("${modalCountdown.id}:${modalCountdown.targetDate}", offerDay)
                } else if (!stillPending) {
                    countdownPref?.clearAutoOfferSnooze()
                }
                countdownSettleOpen = false
                settlingCountdownSnapshot = null
            },
            onSetNext = {
                countdownPref?.clearAutoOfferSnooze()
                countdownSettleOpen = false
                settlingCountdownSnapshot = null
                minimalSelection.value = false
                pagesPrepared = pagesPrepared + "settings"
                settingsJumpEntry = "日期倒计时"
                page = "settings"
            },
        )
    }
    NativeBackupConfirmation(s, onConfirmImport, onImport)
    NativeAboutSheet(about && !briefOpen.value, updateView, updates) { about = false }
    brief.issue?.let { issue ->
        val host = remember(brief, issue) { Any() }
        DisposableEffect(brief, host) { onDispose { brief.release(host) } }
        val eligible = brief.available && achievementSafe && !countdownSettleOpen && canPresentUpdate && corePresented && worldReady && !worldOpening &&
            page == "timer" && !pageMoving && !pageTouchActive && worldInteraction.memory == null &&
            !accountOpen && !friendsOpen && !cloudView.choiceRequired && !cloudView.busy &&
            s.backupOperation == null && requestedWidgetPage == null && !s.preferencesReadFailed &&
            runtime.celebrations.presenting == null && !runtime.celebrations.hasMilestone()
        NativeBriefSheet(issue, eligible, briefOpen,
            claim = { brief.claim(host) },
            onVisible = { brief.visible(host) },
            onClosed = { brief.visible(host); brief.release(host) },
        )
    }
    }
    }
}
