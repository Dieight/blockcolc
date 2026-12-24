package com.blockcolc.preview.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import com.blockcolc.storage.PlanMode
import kotlinx.coroutines.launch

@Composable internal fun NativeTimerImmersivePanel(
    s: WorkspaceUiState,
    runtime: WorkspaceActions,
    timer: TimerPresentation,
    project: ProjectChoice?,
    task: TaskChoice?,
    waitingHabit: ProjectChoice?,
    pendingHabit: ProjectChoice?,
    minimal: Boolean,
    active: Boolean,
    wide: Boolean,
    now: Long,
    clockNow: () -> Long,
    countdown: DateCountdown?,
    remainingGoal: Int?,
    goalComplete: Boolean,
    extensionElapsed: Long?,
    runningClock: String,
    startBusy: Boolean,
    revealed: Boolean,
    focusExit: FocusExitControls?,
    minimalFriends: (@Composable (Boolean) -> Unit)?,
    focusInsets: WindowInsets,
    panelMotion: Modifier,
    onNoteNotice: (String?) -> Unit,
    onPrepareEndTime: () -> Unit,
    onStartMinimal: (FocusDraft) -> Unit,
    onNextBlueprint: (String) -> Unit,
    onMinimal: (Boolean) -> Unit,
    onBegin: () -> Unit,
    onManual: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    val darkGlass = colors.background.luminance() < .5f
    val glassLightInk = LocalNativeGlassLightInk.current ?: darkGlass
    val glassGildedPhase = rememberGildedPhase(goalComplete && active)
    val currentClock by rememberUpdatedState(clockNow)

    val page = LocalGlassFriends.current?.takeIf { it.state.visible && timer.surface != TimerSurface.FOCUS }
    val glassSurface = Modifier.fillMaxSize().windowInsetsPadding(focusInsets).then(panelMotion)
    val surface = glassSurface.padding(horizontal = 20.dp, vertical = 16.dp)
    // Keep the actual clock draft, pager and scroll position alive. Unplaced
    // content receives neither touches nor accessibility focus behind the page.
    val hidden = if (page == null) Modifier else Modifier.clearAndSetSemantics {}.layout { child, constraints ->
        val measured = child.measure(constraints)
        layout(measured.width, measured.height) {}
    }
    Box(surface.then(hidden)) {
        if (minimal && timer.surface in setOf(TimerSurface.IDLE, TimerSurface.PREPARED)) {
            // Pure immersive idle: no top buttons, no start button, no length bar.
            val pages = remember(s.preferences.quickNotesEnabled, minimalFriends != null) {
                buildList {
                    if (s.preferences.quickNotesEnabled) add("notes")
                    add("clock")
                    add("statistics")
                    if (minimalFriends != null) add("friends")
                }
            }
            val pager = rememberPagerState(initialPage = pages.indexOf("clock"), pageCount = { pages.size })
            var activePageKey by rememberSaveable { mutableStateOf("clock") }
            LaunchedEffect(pager.settledPage, pages) {
                pages.getOrNull(pager.settledPage)?.let { activePageKey = it }
            }
            LaunchedEffect(pages) {
                val targetIndex = pages.indexOf(activePageKey).takeIf { it >= 0 } ?: pages.indexOf("clock").coerceAtLeast(0)
                if (pager.currentPage != targetIndex) pager.scrollToPage(targetIndex)
            }
            val pagerScope = rememberCoroutineScope()
            Column(Modifier.fillMaxSize()) {
                HorizontalPager(
                    pager,
                    Modifier.weight(1f).fillMaxWidth().testTag("minimal-info-pager").onKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key in listOf(Key.DirectionLeft, Key.DirectionRight)) {
                            val direction = if (event.key == Key.DirectionLeft) -1 else 1
                            pagerScope.launch { pager.animateScrollToPage((pager.currentPage + direction).coerceIn(0, pager.pageCount - 1)) }
                            true
                        } else false
                    },
                    key = { pages[it] },
                ) { index ->
                    when (pages[index]) {
                        "notes" -> NativeQuickNotes(s, runtime, compact = true, onIssue = onNoteNotice)
                        "statistics" -> Box(Modifier.fillMaxSize()) {
                            val timeline = s.workspace?.todayTimeline
                            if (timeline != null) NativeTodayFocusPanel(timeline, wide = wide)
                            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) { NativeHistoryDetailsStatus(s, runtime) }
                        }
                        "friends" -> minimalFriends?.invoke(active && page == null && pager.settledPage == index)
                        else -> FormalFocusFace(
                            stretch = true,
                            context = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    NativeDateCountdown(countdown, now)
                                    if (waitingHabit != null) {
                                        val banked = s.workspace?.projects?.find { it.id == waitingHabit.id }?.habitApplied ?: 0
                                        Text(
                                            if (banked > 0) ui.text("已暂存 {0} 轮，先选择下一栋建筑将自动计入。", banked)
                                            else ui.text("先选择下一栋建筑，再继续这项习惯。"),
                                            textAlign = TextAlign.Center,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurface,
                                            maxLines = 2,
                                        )
                                    }
                                }
                            },
                            timer = {
                                var end by rememberSaveable { mutableStateOf<Long?>(null) }
                                val activeEnd = end?.takeIf { it > now }
                                LaunchedEffect(activeEnd) { if (activeEnd == null && end != null) end = null }
                                NativeClockPicker(
                                    activeEnd,
                                    now,
                                    s.preferences.focusMinutes,
                                    s.preferences.breakMinutes,
                                    doubleConfirm = true,
                                    enabled = project?.canStart == true && !s.busy && !startBusy,
                                    clockStyle = MaterialTheme.typography.displayLarge,
                                    goalRemaining = remainingGoal,
                                    goalCompleted = goalComplete,
                                    onChange = {
                                        if (it != null && it != end) onPrepareEndTime()
                                        end = it
                                    },
                                    onConfirm = { deadline ->
                                        val instant = currentClock()
                                        val schedule = EndTimeSchedule.forDuration((deadline - instant).coerceAtLeast(0L), s.preferences.focusMinutes, s.preferences.breakMinutes, maxRounds = 25)
                                        if (deadline <= instant || schedule == null || schedule.rounds > 24) return@NativeClockPicker
                                        project?.takeIf { it.canStart }?.let { owner ->
                                            val replacing = timer.planId.takeIf { timer.surface == TimerSurface.PREPARED }
                                            onStartMinimal(FocusDraft(owner.id, null, PlanMode.MINIMAL, DraftSchedule.EndAt(deadline), replacing))
                                        }
                                    },
                                )
                            },
                            controls = {
                                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                                    if (waitingHabit != null) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FormalTextAction(ui.text("选择下一栋建筑"), "cube", { onNextBlueprint(waitingHabit.id) }, Modifier.weight(1f, fill = false), enabled = !s.busy)
                                            if (revealed) NativeIconAction(ui.text("返回普通模式"), "expand", { onMinimal(false) })
                                        }
                                    } else if (pendingHabit != null) {
                                        val pendingBanked = s.workspace?.projects?.find { it.id == pendingHabit.id }?.habitApplied ?: 0
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            val label = if (pendingBanked > 0) ui.text("为「{0}」选下一栋（+{1}轮）", pendingHabit.title, pendingBanked)
                                                else ui.text("为「{0}」选下一栋", pendingHabit.title)
                                            FormalTextAction(label, "cube", { onNextBlueprint(pendingHabit.id) }, Modifier.weight(1f, fill = false), enabled = !s.busy)
                                            if (revealed) NativeIconAction(ui.text("返回普通模式"), "expand", { onMinimal(false) })
                                        }
                                    } else if (revealed) {
                                        FormalTextAction(ui.text("返回普通模式"), "", { onMinimal(false) }, Modifier.offset(y = (-8).dp))
                                    }
                                }
                            },
                        )
                    }
                }
                NativePagerDots(pages.size, pager.currentPage, goalReached = goalComplete)
            }
            if (pages.getOrNull(pager.currentPage) == "clock") {
                s.workspace?.let { Box(Modifier.align(Alignment.TopEnd)) { NativeOccasionEmblems(it.today, 0, it.settings.birthday) } }
            }
        } else {
            // Exact 3-slot running focus layout without progress bar.
            val currentBegin by rememberUpdatedState(onBegin)
            FormalFocusFace(
                context = {
                    val contextLabel = when (timer.surface) {
                        TimerSurface.FOCUS -> if (extensionElapsed != null) ui.text("加时专注")
                        else if (timer.mode in setOf(PlanMode.MINIMAL, PlanMode.MARATHON)) ui.text("专注中 第{0}/{1}轮", timer.completedRounds + 1, timer.totalRounds)
                        else timer.taskTitle ?: task?.title ?: project?.title.orEmpty()
                        TimerSurface.REST -> ui.text("休息中")
                        TimerSurface.WAITING -> ui.text("剩余专注总时间")
                        else -> ""
                    }
                    val liveGlass = LocalNativeGlassLive.current
                    val focusGoalInk = gildedLiveGlassInk(glassLightInk, liveGlass)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (goalComplete && contextLabel.isNotEmpty()) {
                            GildedSparkleLeaf(Modifier.size(13.dp), focusGoalInk, glassGildedPhase, !ui.reduceMotion)
                        }
                        Text(
                            contextLabel,
                            style = MaterialTheme.typography.bodyLarge.copy(shadow = if (goalComplete) gildedTextShadow(true, glassLightInk, liveGlass) else Shadow.None),
                            color = if (goalComplete) focusGoalInk else LocalContentColor.current,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                        )
                    }
                },
                timer = {
                    NativeText(
                        runningClock,
                        NativeTextRole.IMMERSIVE_CLOCK,
                        Modifier.testTag("formal-focus-time").then(
                            if (timer.surface in setOf(TimerSurface.PREPARED, TimerSurface.WAITING)) {
                                Modifier.pointerInput(timer.planId, s.busy, startBusy) {
                                    detectTapGestures(onDoubleTap = { if (!s.busy && !startBusy) currentBegin() })
                                }
                            } else Modifier,
                        ),
                        accent = true,
                        gilded = goalComplete,
                    )
                },
                controls = {
                    when (timer.surface) {
                        TimerSurface.FOCUS -> NativeFocusExitControl(checkNotNull(focusExit), !s.busy, onManual)
                        else -> Unit
                    }
                },
            )
        }
    }
    if (page != null) {
        val labelledClock = when (timer.surface) {
            TimerSurface.REST -> cloudText("休息 $runningClock", "Rest $runningClock")
            TimerSurface.WAITING -> cloudText("待续 $runningClock", "Next $runningClock")
            TimerSurface.FOCUS -> runningClock
            else -> null
        }
        GlassFriendPage(page, glassSurface, clock = labelledClock)
    }
}

/** Minimal pages are otherwise found only by swiping. The marks only show
 * position: taps here stay with the panel's double-tap reveal. */
@Composable private fun NativePagerDots(count: Int, current: Int, goalReached: Boolean = false) {
    if (count < 2) return
    val ui = LocalNativeUi.current
    val glassLightInk = LocalNativeGlassLightInk.current
    val liveGlass = LocalNativeGlassLive.current
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val ink = if (goalReached) gildedLiveGlassInk(glassLightInk ?: dark, liveGlass) else LocalContentColor.current
    Row(
        Modifier.fillMaxWidth().height(16.dp).clearAndSetSemantics { stateDescription = ui.text("第 {0} 页，共 {1} 页", current + 1, count) },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (page in 0 until count) Canvas(Modifier.size(6.dp)) { drawRect(if (page == current) ink else ink.copy(alpha = .35f)) }
    }
}

@Composable private fun FormalFocusFace(stretch: Boolean = false, context: @Composable () -> Unit, timer: @Composable () -> Unit, controls: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = maxHeight
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = available),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) { context() }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().then(if (stretch) Modifier.weight(1f) else Modifier), contentAlignment = Alignment.Center) { timer() }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) { controls() }
        }
    }
}
