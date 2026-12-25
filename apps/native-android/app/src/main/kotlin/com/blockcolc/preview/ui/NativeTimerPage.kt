package com.blockcolc.preview.ui

import android.view.WindowManager.LayoutParams as WindowParams
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import com.blockcolc.preview.world.NativeWorldInteractionState
import com.blockcolc.storage.PlanMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Gallery architectural workbench paired with the preserved minimal/immersive
 * focus faces. Horizontal drags stay unclaimed so page swipes never conflict. */
@Composable internal fun NativeTimerPage(
    s: WorkspaceUiState,
    runtime: WorkspaceActions,
    minimal: Boolean,
    immersive: Boolean,
    pool: ReportPool?,
    reportPending: Boolean,
    delivered: Boolean,
    reportError: String?,
    selectedTask: String?,
    onMinimal: (Boolean) -> Unit,
    onAdjust: (PlanEditorModel) -> Unit,
    onManual: () -> Unit,
    onCreate: () -> Unit,
    onSubmit: (ReportDraft) -> Unit,
    onWorldHeight: (Int) -> Unit,
    memory: String?,
    onCloseMemory: () -> Unit,
    panelVisibility: State<Float>? = null,
    active: Boolean = true,
    onPanelTop: (Int) -> Unit = {},
    wide: Boolean = false,
    wideWorld: Dp = 0.dp,
    minimalFriends: (@Composable (Boolean) -> Unit)? = null,
    clockNow: () -> Long = System::currentTimeMillis,
    worldInteraction: NativeWorldInteractionState? = null,
    hasRoom: Boolean = false,
    onSelectTask: (String?) -> Unit = {},
    onFocusLaunch: (Boolean) -> Unit = {},
    onNextBlueprint: (String) -> Unit = {},
    onPartialHabit: (String, Int, String) -> Unit = { _, _, _ -> },
    partialHabitPending: Boolean = false,
    onOpenAccount: () -> Unit = {},
    onDismissReportError: () -> Unit = {},
    onPrepareEndTime: () -> Unit = {},
    minimalHabitPickerId: String? = null,
    onCloseMinimalHabitPicker: () -> Unit = {},
    cloudView: CloudView = CloudView(),
    onRetrySharedFocus: () -> Unit = {},
    onOpenFocusConflicts: () -> Unit = {},
) {
    val ui = LocalNativeUi.current
    val remoteOverlayTimer = remember(cloudView.sharedFocusEnabled, cloudView.sharedFocus, s.planId) {
        cloudView.sharedFocus
            ?.takeIf { cloudView.sharedFocusEnabled && it.isActivePlan && s.planId != it.planId }
            ?.toTimerPresentation(clockNow())
    }
    val timer = remoteOverlayTimer ?: s.timer ?: return
    val view = LocalView.current
    val context = LocalContext.current
    var now by remember(timer.planId, timer.surface, timer.deadline) { mutableLongStateOf(clockNow()) }
    val currentClock by rememberUpdatedState(clockNow)
    val reportShowing = pool != null
    LaunchedEffect(active, timer.planId, timer.surface, timer.deadline, timer.extensionStartedAt, reportShowing) {
        if (!active || timer.surface == TimerSurface.REPORT || reportShowing) return@LaunchedEffect
        val perSecond = timer.surface in setOf(TimerSurface.FOCUS, TimerSurface.REST) || timer.extensionStartedAt != null
        val secondOrigin = (timer.deadline ?: timer.extensionStartedAt)?.let(DomainTime::millis) ?: 0L
        while (active && isActive) {
            val instant = currentClock()
            now = instant
            val step = if (perSecond) 1000L - Math.floorMod(instant - secondOrigin, 1000L)
            else 60_000L - Math.floorMod(instant, 60_000L)
            delay(step.coerceAtLeast(50L))
        }
    }
    val countdown = s.workspace?.countdown?.let(DateCountdown::fromItem) ?: LocalDateCountdownPreference.current?.value
    val project = s.choices.find { it.id == timer.projectId } ?: s.choices.find { it.id == s.activeProject }
    val orderedChoices = remember(s.projects, s.choices) {
        val byId = s.choices.associateBy { it.id }
        s.projects.mapNotNull { byId[it.id] }.ifEmpty { s.choices }
    }
    val unfinishedTasks = project?.tasks.orEmpty()
    val projectRow = s.projects.find { it.id == project?.id }
    val task = if (timer.surface in setOf(TimerSurface.IDLE, TimerSurface.PREPARED)) {
        unfinishedTasks.find { it.id == selectedTask } ?: unfinishedTasks.find { it.id == timer.subtaskId } ?: unfinishedTasks.firstOrNull { it.progress < 10000 }
    } else {
        unfinishedTasks.find { it.id == timer.subtaskId } ?: unfinishedTasks.find { it.id == selectedTask } ?: unfinishedTasks.firstOrNull { it.progress < 10000 }
    }
    val details = s.workspace?.projects?.find { it.id == project?.id }
    val waitingHabit = project?.takeIf { it.habit && !it.canStart }
    val pendingHabit = remember(s.choices, project?.id) { s.choices.firstOrNull { it.habit && !it.canStart && it.id != project?.id } }
    var launchSource by rememberSaveable(s.generation, s.roomContext) { mutableStateOf<Boolean?>(null) }
    val start = rememberNativeRequest(s) { launchSource?.let(onFocusLaunch); launchSource = null }
    LaunchedEffect(start.error, start.busy) { if (start.error != null && !start.busy) launchSource = null }
    val projectSwitch = rememberNativeRequest(s)
    var noteNotice by remember { mutableStateOf<String?>(null) }
    val singleMode = s.preferences.worldDisplayMode == "single"
    val maquetteMode = singleMode && s.preferences.singleBuildingBackdrop == "maquette"
    var enteringFocus by remember { mutableStateOf(false) }
    LaunchedEffect(immersive, start.busy, start.error, s.busy, timer.surface) {
        if (immersive || start.error != null) {
            enteringFocus = false
        } else if (enteringFocus && !start.busy && !s.busy && timer.surface in setOf(TimerSurface.IDLE, TimerSurface.PREPARED)) {
            enteringFocus = false
        }
    }

    var draftModeName by rememberSaveable(timer.planId, project?.id) {
        mutableStateOf(if (timer.mode in setOf(PlanMode.MARATHON, PlanMode.MINIMAL)) PlanMode.MARATHON.name else PlanMode.ROUNDS.name)
    }
    var draftRounds by rememberSaveable(timer.planId, project?.id) {
        mutableIntStateOf(timer.totalRounds.coerceIn(1, 24))
    }
    var draftEndAt by rememberSaveable(timer.planId, project?.id) {
        mutableStateOf(if (timer.mode in setOf(PlanMode.MARATHON, PlanMode.MINIMAL)) timer.deadline?.let(DomainTime::millis) else null)
    }
    LaunchedEffect(timer.planId, timer.mode, timer.totalRounds, timer.deadline) {
        if (timer.planId != null && timer.surface == TimerSurface.PREPARED) {
            draftModeName = if (timer.mode in setOf(PlanMode.MARATHON, PlanMode.MINIMAL)) PlanMode.MARATHON.name else PlanMode.ROUNDS.name
            draftRounds = timer.totalRounds.coerceIn(1, 24)
            draftEndAt = if (timer.mode in setOf(PlanMode.MARATHON, PlanMode.MINIMAL)) timer.deadline?.let(DomainTime::millis) else null
        }
    }
    val draftMode = if (draftModeName == PlanMode.MARATHON.name) PlanMode.MARATHON else PlanMode.ROUNDS
    val canEditDraft = !s.busy && !start.busy && timer.surface in setOf(TimerSurface.IDLE, TimerSurface.PREPARED)

    var projectSheetOpen by rememberSaveable { mutableStateOf(false) }
    var subtaskSheetOpen by rememberSaveable { mutableStateOf(false) }

    val focusMinutes = if (project?.habit == true && draftMode == PlanMode.ROUNDS) s.preferences.habitFocusMinutes else s.preferences.focusMinutes
    val roundMs = s.plannedFocusMs?.takeIf { timer.surface !in setOf(TimerSurface.IDLE, TimerSurface.PREPARED) } ?: (focusMinutes * 60000L)
    val breakMs = s.preferences.breakMinutes * 60000L
    val selectedEndAt = if (draftMode == PlanMode.MARATHON) draftEndAt?.takeIf { it > now } else null
    var endDetentRound by rememberSaveable(timer.planId, project?.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectedEndAt, draftMode, now / 60_000L) {
        if (draftMode != PlanMode.MARATHON || selectedEndAt == null) {
            endDetentRound = null
        } else if (endDetentRound != null && ClockSelection.matchingDetentRound(selectedEndAt, now, s.preferences.focusMinutes, s.preferences.breakMinutes) != endDetentRound) {
            endDetentRound = null
        }
    }
    val activeEndDetent = if (draftMode == PlanMode.MARATHON && selectedEndAt != null) {
        endDetentRound ?: ClockSelection.matchingDetentRound(selectedEndAt, now, s.preferences.focusMinutes, s.preferences.breakMinutes)
    } else null

    fun begin() {
        val owner = project ?: return
        if (!owner.canStart) { onNextBlueprint(owner.id); return }
        if (s.planId != null && timer.surface == TimerSurface.WAITING) {
            enteringFocus = true
            launchSource = null
            start.submit { runtime.startPlan(it) }
            return
        }
        val unchangedPrepared = s.planId != null && timer.surface == TimerSurface.PREPARED && (
            draftMode == PlanMode.MARATHON && timer.mode in setOf(PlanMode.MARATHON, PlanMode.MINIMAL) && timer.deadline?.let(DomainTime::millis) == selectedEndAt ||
                draftMode == PlanMode.ROUNDS && timer.mode == PlanMode.ROUNDS && timer.totalRounds == draftRounds && timer.subtaskId == task?.id
            )
        if (unchangedPrepared) {
            enteringFocus = true
            launchSource = false
            start.submit { runtime.startPlan(it) }
            return
        }
        val replacing = s.planId.takeIf { timer.surface == TimerSurface.PREPARED }
        val draft = if (draftMode == PlanMode.MARATHON) {
            val targetEnd = selectedEndAt ?: return
            // End-time focus defers settlement (PlanMode.MINIMAL) into the unified report.
            FocusDraft(owner.id, null, PlanMode.MINIMAL, DraftSchedule.EndAt(targetEnd), replacing)
        } else {
            FocusDraft(owner.id, if (owner.habit) null else task?.id, PlanMode.ROUNDS, DraftSchedule.Rounds(draftRounds), replacing)
        }
        enteringFocus = true
        launchSource = false
        start.submit { runtime.beginFocus(draft, it) }
    }

    val remaining = timer.deadline?.let { (DomainTime.millis(it) - now).coerceAtLeast(0) } ?: timer.remainingMs
    val extensionElapsed = timer.extensionStartedAt?.let { (now - DomainTime.millis(it)).coerceAtLeast(0) }
    val runningClock = formalClock(extensionElapsed ?: remaining, countUp = extensionElapsed != null)

    val todayGoal = s.workspace?.todayGoal
    val goalComplete = todayGoal?.isComplete == true
    val remainingGoal = todayGoal?.let { ClockSelection.remainingGoalRounds(it.enabled, it.target, it.completed) }
    val goalReachedByDraft = draftMode == PlanMode.ROUNDS && remainingGoal != null && draftRounds == remainingGoal
    val endDetentReachesGoal = remainingGoal != null && activeEndDetent == remainingGoal
    val clockPineHighlight = !goalComplete && (goalReachedByDraft || activeEndDetent != null)

    val roundsTotalFocusMs = roundMs * draftRounds
    val roundsSpanMs = roundsTotalFocusMs + breakMs * (draftRounds - 1)
    val roundsEndLabel = formalEndLabel(now + roundsSpanMs, now)
    val marathonSchedule = selectedEndAt?.let { EndTimeSchedule.forDuration((it - now).coerceAtLeast(1L), s.preferences.focusMinutes, s.preferences.breakMinutes, maxRounds = 25) }
    val marathonTooLong = marathonSchedule != null && marathonSchedule.rounds > 24
    val endClockFormat = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val zone = remember { ZoneId.systemDefault() }
    val marathonClockText = Instant.ofEpochMilli(selectedEndAt ?: now).atZone(zone).format(endClockFormat)
    val workbenchClock = if (draftMode == PlanMode.MARATHON) marathonClockText else formalClock(roundsTotalFocusMs)
    val startLabel = when {
        draftMode == PlanMode.MARATHON && selectedEndAt == null -> ui.text("上下滑动设定结束时间")
        draftMode == PlanMode.MARATHON && marathonTooLong -> if (ui.language == "en") "Max 24 rounds" else "最多 24 轮"
        draftMode == PlanMode.MARATHON -> ui.text("开始专注至 {0}", marathonClockText)
        draftRounds == 1 -> ui.text("开始 1 轮")
        else -> ui.text("开始 {0} 轮", draftRounds)
    }
    val startTag = if (draftMode == PlanMode.MARATHON) {
        selectedEndAt?.takeUnless { marathonTooLong }?.let { "${((it - now) / 60_000L).coerceAtLeast(1L)} MIN" }
    } else {
        "${(roundsSpanMs / 60_000L).coerceAtLeast(1L)} MIN"
    }

    var revealed by rememberSaveable(timer.surface, minimal) { mutableStateOf(false) }
    val focusExit = if (timer.surface == TimerSurface.FOCUS) {
        key(timer.planId, timer.extensionStartedAt ?: timer.deadline) { rememberFocusExitControls() }
    } else null
    val reveal = if (focusExit != null) {
        Modifier.focusExitGestures(focusExit, !s.busy)
    } else {
        Modifier.pointerInput(timer.surface) { detectTapGestures(onDoubleTap = { revealed = true }) }
            .onFocusChanged { if (it.hasFocus) revealed = true }
            .semantics { customActions = listOf(CustomAccessibilityAction(ui.text("显示结束操作")) { revealed = true; true }) }
    }

    fun toggleDraftMode() {
        if (!canEditDraft) return
        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        NativeTactileAudio.tick(context, 1260f)
        draftModeName = if (draftMode == PlanMode.ROUNDS) PlanMode.MARATHON.name else PlanMode.ROUNDS.name
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val reportMax = maxHeight * .76f
        val focusPanelHeight = minimalPanelHeight(maxHeight)
        val windowLayout = LocalNativeWindowLayout.current
        val normalWorldHeight = with(LocalDensity.current) {
            normalTimerWorldHeight(constraints.maxHeight, wide, windowLayout.windowClass).toDp()
        }
        val navRail = windowLayout.useNavRail
        val basePanelSides = if (wide) WindowInsetsSides.End + WindowInsetsSides.Top else WindowInsetsSides.Horizontal
        val panelInsets = WindowInsets.safeDrawing.only(if (navRail) basePanelSides + WindowInsetsSides.Bottom else basePanelSides)
        val immersiveInsets = WindowInsets.displayCutout.union(WindowInsets.waterfall)
        val focusInsets = immersiveInsets.only(if (wide) WindowInsetsSides.End + WindowInsetsSides.Vertical else WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        val panelMotion = Modifier.graphicsLayer {
            val progress = panelVisibility?.value ?: 1f
            alpha = progress
            if (wide) translationX = (1f - progress) * 24.dp.toPx()
            else translationY = (1f - progress) * 20.dp.toPx()
        }
        val reward = s.workspace?.memories?.rewards?.find { it.id == memory }
        val insets = (if (immersive) immersiveInsets else WindowInsets.safeDrawing).asPaddingValues()
        val direction = LocalLayoutDirection.current
        val leftInset = insets.calculateLeftPadding(direction)
        val rightInset = insets.calculateRightPadding(direction)
        val safeWidth = (maxWidth - leftInset - rightInset).coerceAtLeast(0.dp)
        val panelWidth = if (immersive) minimalPanelWidth(safeWidth) + rightInset else maxWidth - wideWorld
        val colors = MaterialTheme.colorScheme

        NativeTimerFrame(
            wide = wide,
            immersive = immersive,
            panelWidth = panelWidth,
            normalWorldHeight = normalWorldHeight,
            onWorldHeight = onWorldHeight,
            worldVeil = {
                if (!immersive && !wide && !maquetteMode) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(84.dp)
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(0f to Color.Transparent, 0.58f to colors.background.copy(alpha = 0.72f), 1f to colors.background)),
                    )
                }
            },
        ) { panel ->
            if (!immersive && memory != null && reward == null) {
                NativeBuildingMemory(s, runtime, memory, onCloseMemory, panel.windowInsetsPadding(panelInsets).then(panelMotion), onNextBlueprint = onNextBlueprint)
                return@NativeTimerFrame
            }
            if (!immersive) {
                val layout = LocalNativeWindowLayout.current
                val centerWorkbench = !wide && layout.windowClass != NativeWindowClass.COMPACT
                BoxWithConstraints(
                    panel.background(colors.background).windowInsetsPadding(panelInsets)
                        .testTag("formal-normal-workbench")
                        .onGloballyPositioned { onPanelTop(it.positionInRoot().y.roundToInt()) },
                    contentAlignment = if (centerWorkbench) Alignment.TopCenter else Alignment.TopStart,
                ) {
                    val workbenchHeight = maxHeight
                    if (!maquetteMode) {
                        NativeGalleryPaperWeather(Modifier.matchParentSize(), wide = wide)
                    }
                    val workbenchWidthMod = if (centerWorkbench) Modifier.widthIn(max = 560.dp).fillMaxWidth() else Modifier.fillMaxWidth()
                    Box(workbenchWidthMod.fillMaxHeight()) {
                    if (project == null) {
                        NativeTimerEmptyWorkbench(
                            s = s,
                            panelHeight = workbenchHeight,
                            panelMotion = panelMotion,
                            onCreate = onCreate,
                            onNextBlueprint = onNextBlueprint,
                            onStartChoice = { draft -> launchSource = false; start.submit { runtime.beginFocus(draft, it) } },
                        )
                    } else {
                        NativeTimerWorkbench(
                            s = s,
                            timer = timer,
                            project = project,
                            projectRow = projectRow,
                            details = details,
                            unfinishedTasks = unfinishedTasks,
                            task = task,
                            waitingHabit = waitingHabit,
                            pendingHabit = pendingHabit,
                            panelHeight = workbenchHeight,
                            panelMotion = panelMotion,
                            active = active,
                            now = now,
                            clockNow = clockNow,
                            countdown = countdown,
                            draftMode = draftMode,
                            draftRounds = draftRounds,
                            draftEndAt = draftEndAt,
                            selectedEndAt = selectedEndAt,
                            activeEndDetent = activeEndDetent,
                            canEditDraft = canEditDraft,
                            goalComplete = goalComplete,
                            todayGoal = todayGoal,
                            remainingGoal = remainingGoal,
                            goalReachedByDraft = goalReachedByDraft,
                            endDetentReachesGoal = endDetentReachesGoal,
                            clockPineHighlight = clockPineHighlight,
                            roundsEndLabel = roundsEndLabel,
                            marathonSchedule = marathonSchedule,
                            marathonTooLong = marathonTooLong,
                            workbenchClock = workbenchClock,
                            startLabel = startLabel,
                            startTag = startTag,
                            startBusy = start.busy,
                            enteringFocus = enteringFocus,
                            onToggleDraftMode = { toggleDraftMode() },
                            onDraftRoundsChange = { draftRounds = it },
                            onDraftEndAtChange = { draftEndAt = it },
                            onEndDetentRoundChange = { endDetentRound = it },
                            onPrepareEndTime = onPrepareEndTime,
                            onCancelPlan = { launchSource = null; start.submit { runtime.decideFocus(FocusDecision.Cancel(), it) } },
                            onOpenSubtaskSheet = { subtaskSheetOpen = true },
                            onNextBlueprint = onNextBlueprint,
                            onBegin = { begin() },
                            onInspectReward = if (worldInteraction != null) { targetId -> worldInteraction.pick(targetId) } else null,
                        )
                    }
                    }
                }
            } else if (minimalHabitPickerId != null) {
                // Rendered below over the live 3D world as a dedicated liquid-glass picker.
                Spacer(Modifier.size(0.dp))
            } else if (pool != null) {
                if (active) ReportImeViewport(view)
                NativeGlass(s.preferences.focusGlassTransparency, panel.then(if (wide) Modifier else Modifier.heightIn(max = reportMax)).onGloballyPositioned { onPanelTop(it.positionInRoot().y.roundToInt()) }) {
                    Column(
                        // NativeApp already consumes IME space outside this panel.
                        Modifier.fillMaxWidth().windowInsetsPadding(focusInsets)
                            .testTag("report-scroll-viewport")
                            .then(panelMotion).verticalScroll(rememberScrollState())
                            .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        NativeReportPanel(pool, reportPending, delivered, onSubmit, onPartialHabit = onPartialHabit, onNextBlueprint = onNextBlueprint, partialPending = partialHabitPending, reportNoteEnabled = s.preferences.reportNoteEnabled)
                    }
                }
            } else {
                NativeGlass(
                    s.preferences.focusGlassTransparency,
                    panel.then(if (wide) Modifier else Modifier.height(focusPanelHeight)).testTag("formal-minimal-panel").onGloballyPositioned { onPanelTop(it.positionInRoot().y.roundToInt()) }.then(reveal),
                    goalReached = goalComplete,
                ) {
                    NativeTimerImmersivePanel(
                        s = s,
                        runtime = runtime,
                        timer = timer,
                        project = project,
                        task = task,
                        waitingHabit = waitingHabit,
                        pendingHabit = pendingHabit,
                        minimal = minimal,
                        active = active,
                        wide = wide,
                        now = now,
                        clockNow = clockNow,
                        countdown = countdown,
                        remainingGoal = remainingGoal,
                        goalComplete = goalComplete,
                        extensionElapsed = extensionElapsed,
                        runningClock = runningClock,
                        startBusy = start.busy,
                        revealed = revealed,
                        focusExit = focusExit,
                        minimalFriends = minimalFriends,
                        focusInsets = focusInsets,
                        panelMotion = panelMotion,
                        onNoteNotice = { noteNotice = it },
                        onPrepareEndTime = onPrepareEndTime,
                        onStartMinimal = { draft -> launchSource = true; start.submit { runtime.beginFocus(draft, it) } },
                        onNextBlueprint = onNextBlueprint,
                        onMinimal = onMinimal,
                        onBegin = { begin() },
                        onManual = onManual,
                        onInspectReward = if (worldInteraction != null) { targetId ->
                            onMinimal(false)
                            worldInteraction.pick(targetId)
                        } else null,
                    )
                }
            }
        }

        if (!immersive && memory == null && project != null) {
            NativeTimerNormalWorldHud(
                project = project,
                projectRow = projectRow,
                details = details,
                orderedChoiceCount = orderedChoices.size,
                busy = s.busy,
                hasPlan = s.planId != null,
                minimalModeEnabled = s.preferences.minimalMode,
                singleMode = singleMode,
                maquetteMode = maquetteMode,
                wide = wide,
                wideWorld = wideWorld,
                hasRoom = hasRoom,
                panelMotion = panelMotion,
                worldInteraction = worldInteraction,
                onOpenProjectSheet = { projectSheetOpen = true },
                onMinimal = onMinimal,
            )
        }

        if (memory == null && pool == null && minimalHabitPickerId == null && timer.surface != TimerSurface.FOCUS) {
            NativeWorldFriendCallout(
                immersive = immersive,
                wide = wide,
                wideWorld = wideWorld,
                normalWorldHeight = normalWorldHeight,
                focusPanelHeight = focusPanelHeight,
            )
        }

        NativeTimerFocusWorldHud(
            allowed = immersive && minimalHabitPickerId == null && pool == null && timer.surface in setOf(TimerSurface.FOCUS, TimerSurface.REST, TimerSurface.WAITING),
            planId = timer.planId,
            singleMode = singleMode,
            maquetteMode = maquetteMode,
            hasRoom = hasRoom,
            worldInteraction = worldInteraction,
            wide = wide,
            worldWidth = if (wide) (maxWidth - panelWidth).coerceAtLeast(0.dp) else Dp.Unspecified,
        )

        if (immersive && minimalHabitPickerId != null) {
            NativeMinimalHabitBlueprintPicker(
                habitProjectId = minimalHabitPickerId,
                s = s,
                runtime = runtime,
                wide = wide,
                safeWidth = safeWidth,
                rightInset = rightInset,
                maxHeight = maxHeight,
                focusInsets = focusInsets,
                onClose = onCloseMinimalHabitPicker,
            )
        }

        if (!immersive && reward != null) {
            NativeRewardMemoryPlate(
                reward = reward,
                onClose = onCloseMemory,
                modifier = if (wide) Modifier.width(wideWorld).align(Alignment.BottomStart).padding(12.dp)
                else Modifier.align(Alignment.TopCenter).padding(start = 12.dp, end = 12.dp, top = (normalWorldHeight - 92.dp).coerceAtLeast(12.dp)),
                blueprintNames = s.blueprintNames,
            )
        }
        if (active) {
            val failedReport = reportError.takeIf { pool != null }
            val overrides = failedReport ?: start.error ?: projectSwitch.error
            val notice = when {
                failedReport != null -> nativeRequestErrorKey(failedReport, "汇报未保存，请重试。")
                start.error != null -> nativeRequestErrorKey(checkNotNull(start.error), "开始专注失败，请重试。")
                projectSwitch.error != null -> nativeRequestErrorKey(checkNotNull(projectSwitch.error), "切换任务失败，请重试。")
                minimal && !s.busy -> noteNotice
                else -> null
            }
            if (notice != null) {
                NativeTimerNotice(
                    message = notice,
                    takeover = !cloudView.sharedFocusEnabled && overrides == "CLOUD_VIEW_ONLY",
                    onClose = {
                        when {
                            failedReport != null -> onDismissReportError()
                            start.error != null -> start.clearError()
                            projectSwitch.error != null -> projectSwitch.clearError()
                            else -> noteNotice = null
                        }
                    },
                    onOpenAccount = onOpenAccount,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(start = 16.dp, end = 16.dp, top = 56.dp)
                        .widthIn(max = 400.dp),
                )
            }
            NativeSharedFocusStatusPill(
                view = cloudView,
                onRetry = onRetrySharedFocus,
                onOpenConflicts = onOpenFocusConflicts,
                modifier = Modifier.align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(start = 16.dp, end = 16.dp, top = if (notice != null) 112.dp else 12.dp),
            )
        }
    }

    NativeTimerProjectSheet(
        open = projectSheetOpen && !immersive && s.planId == null,
        s = s,
        orderedChoices = orderedChoices,
        activeProjectId = project?.id,
        switchBusy = projectSwitch.busy,
        onDismiss = { projectSheetOpen = false },
        onNextBlueprint = onNextBlueprint,
        onSwitchProject = { id -> projectSwitch.submit { runtime.dispatch(WorkspaceMutation.SwitchProject(id), it) } },
    )

    NativeTimerSubtaskSheet(
        open = subtaskSheetOpen && !immersive && project != null && !project.habit,
        busy = s.busy,
        unfinishedTasks = unfinishedTasks,
        selectedTaskId = task?.id,
        onDismiss = { subtaskSheetOpen = false },
        onSelectTask = onSelectTask,
    )
}

/** On R+ Compose receives the IME insets directly. Android's implicit adjustPan
 * otherwise shifts the entire window a second time toward the old caret.
 * Keep pre-R's compatibility insets and every other screen's policy intact. */
@Composable private fun ReportImeViewport(view: android.view.View) {
    if (android.os.Build.VERSION.SDK_INT < 30) return
    DisposableEffect(view) {
        val window = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>().firstOrNull()?.window
            ?: return@DisposableEffect onDispose {}
        val mask = WindowParams.SOFT_INPUT_MASK_ADJUST
        val previous = window.attributes.softInputMode and mask
        if (previous == WindowParams.SOFT_INPUT_ADJUST_NOTHING) return@DisposableEffect onDispose {}
        setWindowSoftInputAdjust(window, WindowParams.SOFT_INPUT_ADJUST_NOTHING)
        onDispose {
            if ((window.attributes.softInputMode and mask) == WindowParams.SOFT_INPUT_ADJUST_NOTHING) {
                // ViewRootImpl keeps the last resolved mode when handed UNSPECIFIED.
                // This Compose window has no platform scroll container: its default is PAN.
                if (previous == WindowParams.SOFT_INPUT_ADJUST_UNSPECIFIED) {
                    setWindowSoftInputAdjust(window, WindowParams.SOFT_INPUT_ADJUST_PAN)
                }
                setWindowSoftInputAdjust(window, previous)
            }
        }
    }
}

@android.annotation.SuppressLint("WrongConstant") // Preserves state/nav bits while replacing SOFT_INPUT_MASK_ADJUST.
private fun setWindowSoftInputAdjust(window: android.view.Window, adjustMode: Int) {
    window.attributes = window.attributes.apply {
        softInputMode = (softInputMode and WindowParams.SOFT_INPUT_MASK_ADJUST.inv()) or adjustMode
    }
}
