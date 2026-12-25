package com.blockcolc.preview.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import com.blockcolc.storage.PlanMode
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.sign

private data class TimeQuote(val zh: String, val zhBy: String, val en: String, val enBy: String)

private val TIME_QUOTES = listOf(
    TimeQuote("一寸光阴一寸金", "古谚", "Lost time is never found again.", "Franklin"),
    TimeQuote("逝者如斯夫，不舍昼夜", "论语", "Begin at once to live.", "Seneca"),
    TimeQuote("盛年不重来，一日难再晨", "陶渊明", "Time is the wisest counselor.", "Pericles"),
    TimeQuote("不饱食以终日，不弃功于寸阴", "葛洪", "Time stays long enough for use.", "Da Vinci"),
    TimeQuote("少壮不努力，老大徒伤悲", "长歌行", "Well-arranged time marks the mind.", "Pitman"),
    TimeQuote("明日复明日，明日何其多", "文嘉", "Make use of time; let not advantage slip.", "Shakespeare"),
    TimeQuote("光景不待人，须臾发成丝", "李白", "The key is not spending, but investing time.", "Covey"),
    TimeQuote("寸阴尺璧，当惜分秒", "淮南子", "Focus turns minutes into monuments.", "Blockcolc"),
)

@Composable internal fun NativeTimerEmptyWorkbench(
    s: WorkspaceUiState,
    panelHeight: Dp,
    panelMotion: Modifier,
    onCreate: () -> Unit,
    onNextBlueprint: (String) -> Unit,
    onStartChoice: (FocusDraft) -> Unit,
) {
    val ui = LocalNativeUi.current
    if (s.choices.isEmpty()) {
        Column(
            Modifier.fillMaxWidth().then(panelMotion).verticalScroll(LocalNativePageScroll.current ?: rememberScrollState()).heightIn(min = panelHeight).padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(4.dp))
            NativeEmptyStatePlate(
                motif = NativeEmptyMotif.CLOUD_SKY,
                title = ui.text("聚落暂无待建任务"),
                caption = ui.text("所有工程已告一段落，可随时动工新建筑。"),
            )
            NativeAction(ui.text("新增任务"), onCreate, Modifier.fillMaxWidth(), icon = "plus", enabled = !s.busy)
        }
    } else {
        Column(
            Modifier.fillMaxWidth().then(panelMotion).verticalScroll(LocalNativePageScroll.current ?: rememberScrollState()).heightIn(min = panelHeight).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NativeText(ui.text("其他任务"), NativeTextRole.SECTION)
            for (choice in s.choices) {
                NativeText(choice.title, NativeTextRole.BODY)
                if (choice.habit) {
                    val banked = s.workspace?.projects?.find { it.id == choice.id }?.takeIf { it.awaitingBuilding }?.habitApplied ?: 0
                    if (choice.canStart) FormalTextAction(choice.title, "play", { onStartChoice(FocusDraft(choice.id, null, PlanMode.ROUNDS, DraftSchedule.Rounds(1))) }, enabled = !s.busy)
                    else FormalTextAction(
                        if (banked > 0) ui.text("已暂存 {0} 轮 · 选择下一栋", banked) else ui.text("选择下一栋建筑"),
                        "cube",
                        { onNextBlueprint(choice.id) },
                        enabled = !s.busy,
                    )
                } else {
                    for (candidate in choice.tasks) {
                        FormalTextAction(candidate.title, "play", { onStartChoice(FocusDraft(choice.id, candidate.id, PlanMode.ROUNDS, DraftSchedule.Rounds(1))) }, enabled = !s.busy)
                    }
                }
            }
            Spacer(Modifier.weight(1f, fill = false))
            NativeAction(ui.text("新增任务"), onCreate, Modifier.fillMaxWidth(), icon = "plus", enabled = !s.busy)
        }
    }
}

@Composable internal fun NativeTimerWorkbench(
    s: WorkspaceUiState,
    timer: TimerPresentation,
    project: ProjectChoice,
    projectRow: ProjectRow?,
    details: ProjectDetails?,
    unfinishedTasks: List<TaskChoice>,
    task: TaskChoice?,
    waitingHabit: ProjectChoice?,
    pendingHabit: ProjectChoice?,
    panelHeight: Dp,
    panelMotion: Modifier,
    active: Boolean,
    now: Long,
    clockNow: () -> Long,
    countdown: DateCountdown?,
    draftMode: PlanMode,
    draftRounds: Int,
    draftEndAt: Long?,
    selectedEndAt: Long?,
    activeEndDetent: Int?,
    canEditDraft: Boolean,
    goalComplete: Boolean,
    todayGoal: DailyTarget?,
    remainingGoal: Int?,
    goalReachedByDraft: Boolean,
    endDetentReachesGoal: Boolean,
    clockPineHighlight: Boolean,
    roundsEndLabel: String,
    marathonSchedule: EndTimeSchedule?,
    marathonTooLong: Boolean,
    workbenchClock: String,
    startLabel: String,
    startTag: String?,
    startBusy: Boolean,
    enteringFocus: Boolean,
    onToggleDraftMode: () -> Unit,
    onDraftRoundsChange: (Int) -> Unit,
    onDraftEndAtChange: (Long?) -> Unit,
    onEndDetentRoundChange: (Int?) -> Unit,
    onPrepareEndTime: () -> Unit,
    onCancelPlan: () -> Unit,
    onOpenSubtaskSheet: () -> Unit,
    onNextBlueprint: (String) -> Unit,
    onBegin: () -> Unit,
    onInspectReward: ((String) -> Unit)? = null,
) {
    val ui = LocalNativeUi.current
    val view = LocalView.current
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val compact = compactTimerWorkbench(panelHeight, LocalDensity.current.fontScale)
    val dark = colors.background.luminance() < .5f
    val goalAccent = NativePalette.goalText(dark)
    val gildedPhase = rememberGildedPhase(goalComplete && active)
    val canStartNow = project.canStart && !s.busy && (if (draftMode == PlanMode.MARATHON) selectedEndAt != null && !marathonTooLong else project.habit || task != null)

    val daySeed = remember(now / 3_600_000L) { ((now / 3_600_000L) % TIME_QUOTES.size).toInt().coerceIn(0, TIME_QUOTES.lastIndex) }
    var quoteOffset by rememberSaveable { mutableIntStateOf(0) }
    val activeQuote = TIME_QUOTES[(daySeed + quoteOffset) % TIME_QUOTES.size]

    var sparkSerial by remember { mutableIntStateOf(0) }
    val clockScale = remember { Animatable(1f) }
    LaunchedEffect(sparkSerial, ui.reduceMotion) {
        if (sparkSerial > 0 && !ui.reduceMotion) {
            clockScale.snapTo(1f)
            clockScale.animateTo(1.055f, tween(110, easing = FastOutSlowInEasing))
            clockScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 520f))
        }
    }

    // Vertical-only clock drag so horizontal page swipes never conflict.
    val currentClock by rememberUpdatedState(clockNow)
    val currentRounds by rememberUpdatedState(draftRounds)
    val currentEnd by rememberUpdatedState(draftEndAt)
    val currentMode by rememberUpdatedState(draftMode)
    val currentGoalRem by rememberUpdatedState(remainingGoal)
    val currentFocusMin by rememberUpdatedState(s.preferences.focusMinutes)
    val currentBreakMin by rememberUpdatedState(s.preferences.breakMinutes)
    val currentOnRounds by rememberUpdatedState(onDraftRoundsChange)
    val currentOnDetent by rememberUpdatedState(onEndDetentRoundChange)
    val updateEndAt by rememberUpdatedState<(Long?) -> Unit> { deadline ->
        if (deadline != null && deadline != draftEndAt) onPrepareEndTime()
        onDraftEndAtChange(deadline)
    }
    val adjustStep: (Int) -> Unit = { delta ->
        if (draftMode == PlanMode.ROUNDS) {
            onDraftRoundsChange((draftRounds + delta).coerceIn(1, 24))
        } else {
            onEndDetentRoundChange(null)
            updateEndAt(ClockSelection.shift(draftEndAt, delta, currentClock()))
        }
    }
    val clockGesture = Modifier
        .pointerInput(canEditDraft, project.id) {
            if (!canEditDraft) return@pointerInput
            val pxPerDp = density
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val startX = down.position.x
                var anchorY = down.position.y
                var lastY = anchorY
                var axis = 0 // 1=horizontal (yield to page swipe), 2=vertical time adjust
                var baseRounds = currentRounds
                var selectedRounds = currentRounds
                var baseEnd = currentEnd
                var selectedEnd = currentEnd
                var direction = 0
                var dwellUntil = 0L
                val nowAnchor = Math.floorDiv(currentClock(), 60000L) * 60000L
                while (true) {
                    val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val dxDp = (change.position.x - startX) / pxPerDp
                    var dyDp = (anchorY - change.position.y) / pxPerDp
                    if (axis == 0 && maxOf(abs(dxDp), abs(dyDp)) >= 12f) {
                        axis = if (abs(dxDp) > abs(dyDp) * 1.2f) 1 else 2
                    }
                    if (axis != 2) continue
                    change.consume()
                    val prevY = lastY
                    val nextDir = sign(prevY - change.position.y).toInt()
                    lastY = change.position.y
                    if (nextDir == 0) continue
                    val stamp = android.os.SystemClock.uptimeMillis()
                    if (direction != 0 && nextDir != direction) {
                        dwellUntil = 0L
                        baseRounds = selectedRounds
                        baseEnd = selectedEnd
                        anchorY = prevY
                        dyDp = (anchorY - change.position.y) / pxPerDp
                    }
                    direction = nextDir
                    if (stamp < dwellUntil) {
                        anchorY = change.position.y
                        baseRounds = selectedRounds
                        baseEnd = selectedEnd
                        continue
                    }
                    if (currentMode == PlanMode.ROUNDS) {
                        val candidate = (baseRounds + ClockSelection.roundSteps(dyDp.toDouble())).coerceIn(1, 24)
                        if (candidate != selectedRounds) {
                            val goalRem = currentGoalRem
                            val next = if (ClockSelection.crossesGoalRound(selectedRounds, candidate, goalRem) && goalRem != null) {
                                dwellUntil = stamp + ClockSelection.DWELL_MS
                                anchorY = change.position.y
                                baseRounds = goalRem
                                sparkSerial++
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                NativeTactileAudio.tick(context, 1380f)
                                goalRem
                            } else {
                                view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                NativeTactileAudio.tick(context, 1060f + candidate * 18f)
                                candidate
                            }
                            selectedRounds = next
                            currentOnRounds(next)
                        }
                    } else {
                        var next = ClockSelection.shift(baseEnd, ClockSelection.steps(dyDp.toDouble()), currentClock())
                        val detent = ClockSelection.detent(selectedEnd ?: nowAnchor, next ?: nowAnchor, nowAnchor, currentFocusMin, currentBreakMin, currentGoalRem)
                        if (detent != null) {
                            next = detent.endMs
                            dwellUntil = stamp + detent.dwellMs
                            anchorY = change.position.y
                            baseEnd = next
                            currentOnDetent(detent.round)
                            sparkSerial++
                            nativeClockDetentFeedback(view, context, detent)
                        } else if (next != selectedEnd) {
                            currentOnDetent(next?.let { ClockSelection.matchingDetentRound(it, nowAnchor, currentFocusMin, currentBreakMin) })
                            NativeTactileAudio.tick(context, 1040f)
                        }
                        if (next != selectedEnd) {
                            selectedEnd = next
                            updateEndAt(next)
                        }
                    }
                }
            }
        }
        .onKeyEvent { event ->
            if (!canEditDraft || event.type != KeyEventType.KeyDown) false else when (event.key) {
                Key.DirectionUp -> { adjustStep(1); true }
                Key.DirectionDown -> { adjustStep(-1); true }
                else -> false
            }
        }
        .semantics {
            contentDescription = ui.text(if (draftMode == PlanMode.ROUNDS) "固定轮次，上下滑动增减轮次" else "结束时间，上下滑动设定结束时间")
            if (canEditDraft) {
                customActions = listOf(
                    CustomAccessibilityAction(ui.text("增加")) { adjustStep(1); true },
                    CustomAccessibilityAction(ui.text("减少")) { adjustStep(-1); true },
                )
            }
        }
        .focusable(canEditDraft)

    // Measure the clock and its actions at their natural height. Only the spacers absorb
    // leftover room; enlarged text or a short split-screen can scroll instead of clipping.
    Column(
        Modifier
            .fillMaxWidth()
            .then(panelMotion)
            .verticalScroll(LocalNativePageScroll.current ?: rememberScrollState())
            .heightIn(min = panelHeight)
            .padding(start = 24.dp, end = 24.dp, top = if (compact) 4.dp else 8.dp, bottom = 14.dp),
    ) {
        Spacer(Modifier.weight(1f))
        // 1. Hero left-aligned clock and dual mode hairline bars.
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = if (compact) 0.dp else 16.dp)
                .then(clockGesture),
        ) {
            val roundsBarW by animateDpAsState(if (draftMode == PlanMode.ROUNDS) 30.dp else 18.dp, tween(if (ui.reduceMotion) 0 else 220, easing = FastOutSlowInEasing), label = "rounds-bar")
            val endBarW by animateDpAsState(if (draftMode == PlanMode.MARATHON) 30.dp else 18.dp, tween(if (ui.reduceMotion) 0 else 220, easing = FastOutSlowInEasing), label = "end-bar")
            val activeBarColor = if (goalComplete) NativePalette.goalGoldDeep(dark) else colors.primary
            val inactiveBarColor = if (goalComplete) NativePalette.goalBorder(dark).copy(alpha = 0.45f) else colors.outlineVariant
            Row(
                Modifier.fillMaxWidth().padding(bottom = if (compact) 4.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier
                        .clickable(enabled = canEditDraft, role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggleDraftMode)
                        .semantics { contentDescription = ui.text("切换计时模式") }
                        .padding(top = 4.dp, bottom = 4.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(width = roundsBarW, height = if (draftMode == PlanMode.ROUNDS) 2.5.dp else 2.dp).background(if (draftMode == PlanMode.ROUNDS) activeBarColor else inactiveBarColor))
                    Box(Modifier.size(width = endBarW, height = if (draftMode == PlanMode.MARATHON) 2.5.dp else 2.dp).background(if (draftMode == PlanMode.MARATHON) activeBarColor else inactiveBarColor))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    todayGoal?.takeIf { goalComplete }?.let { reachedGoal ->
                        GildedGoalSealLeaf(
                            label = "${ui.text("今日已达标")} · ${reachedGoal.completed}/${reachedGoal.target}",
                            dark = dark,
                            phaseState = gildedPhase,
                            animated = !ui.reduceMotion,
                            modifier = Modifier.testTag("normal-goal-seal"),
                        )
                    }
                    s.workspace?.let {
                        NativeOccasionEmblems(
                            date = it.today,
                            slot = 0,
                            birthday = it.settings.birthday,
                            rewards = it.memories.rewards,
                            onInspectReward = onInspectReward,
                        )
                    }
                }
            }

            Box(
                Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
            ) {
                val heroStyle = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium
                val clockModifier = Modifier.fillMaxWidth().testTag("normal-hero-clock").graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0.6f)
                    scaleX = clockScale.value
                    scaleY = clockScale.value
                }
                if (goalComplete) {
                    GildedClockTextLeaf(
                        text = workbenchClock,
                        modifier = clockModifier,
                        style = heroStyle,
                        phaseState = gildedPhase,
                        dark = dark,
                        animated = !ui.reduceMotion,
                    )
                } else {
                    Text(
                        workbenchClock,
                        modifier = clockModifier,
                        style = heroStyle,
                        color = if (clockPineHighlight) colors.primary else colors.onBackground,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Spacer(Modifier.height(if (compact) 4.dp else 7.dp))

            if (draftMode == PlanMode.ROUNDS) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (goalComplete) {
                        GildedSparkleLeaf(Modifier.size(13.dp), goalAccent, gildedPhase, !ui.reduceMotion)
                        NativeText(ui.text("{0} · 预计 {1} 结束", ui.rounds(draftRounds), roundsEndLabel), NativeTextRole.CAPTION, color = goalAccent, maxLines = 1)
                    } else if (goalReachedByDraft) {
                        PixelGlyph("target", Modifier.size(14.dp), colors.primary)
                        NativeText(ui.text("达成今日目标") + " · " + roundsEndLabel, NativeTextRole.CAPTION, color = colors.primary, maxLines = 1)
                    } else {
                        NativeText(ui.text("{0} · 预计 {1} 结束", ui.rounds(draftRounds), roundsEndLabel), NativeTextRole.CAPTION, color = colors.onSurfaceVariant, maxLines = 1)
                    }
                }
            } else {
                val info = if (selectedEndAt != null && marathonSchedule != null) {
                    if (marathonTooLong) if (ui.language == "en") "Max 24 rounds per plan" else "单次计划最多 24 轮"
                    else {
                        val roundLabel = if (endDetentReachesGoal) ui.text("达成今日目标")
                        else ui.text("共 {0} 轮", activeEndDetent ?: marathonSchedule.rounds)
                        roundLabel + " · " + formatDuration((selectedEndAt - now).coerceAtLeast(60_000L))
                    }
                } else ui.text("上下滑动设定结束时间")
                val endCaptionColor = when {
                    marathonTooLong -> colors.error
                    goalComplete -> goalAccent
                    activeEndDetent != null -> colors.primary
                    else -> colors.onSurfaceVariant
                }
                NativeEndTimeCaption(info, !marathonTooLong && (endDetentReachesGoal || goalComplete), endCaptionColor, sparkle = !marathonTooLong && goalComplete && !endDetentReachesGoal)
            }
            if (timer.mayCancelUnstarted) {
                FormalTextAction(ui.text("取消本次计划"), "close", onCancelPlan, Modifier.padding(top = 4.dp), !startBusy && !s.busy)
            }
        }

        Spacer(Modifier.weight(1f))

        // 2. Two-column hairline spec strip (subtask on left, countdown or quote on right).
        val canSwitchSubtask = draftMode == PlanMode.ROUNDS && !project.habit && unfinishedTasks.isNotEmpty() && !s.busy
        val specHairline = if (goalComplete) NativePalette.goalBorder(dark) else colors.outlineVariant
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .drawBehind {
                    val stroke = 1.dp.toPx()
                    drawLine(specHairline, Offset.Zero, Offset(size.width, 0f), stroke)
                    drawLine(specHairline, Offset(0f, size.height), Offset(size.width, size.height), stroke)
                }
                .padding(vertical = if (compact) 8.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .weight(1.08f)
                    .fillMaxHeight()
                    .then(if (canSwitchSubtask) Modifier
                        .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            NativeTactileAudio.tick(context, 1160f)
                            onOpenSubtaskSheet()
                        }
                        .semantics { contentDescription = ui.text("切换小任务") }
                    else Modifier),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                val leftEyebrow = when {
                    waitingHabit != null -> ui.text("当前建筑已落成")
                    draftMode == PlanMode.MARATHON -> ui.text("按结束时间")
                    project.habit -> ui.text("习惯建筑")
                    else -> {
                        val totalSubs = projectRow?.tasks?.size ?: unfinishedTasks.size
                        val doneSubs = projectRow?.tasks?.count { it.progress >= 10000 } ?: 0
                        val stepIdx = (doneSubs + 1).coerceAtMost(totalSubs.coerceAtLeast(1))
                        ui.text("当前推进 · {0}/{1}", stepIdx, totalSubs.coerceAtLeast(1))
                    }
                }
                val bankedRounds = if (waitingHabit != null) details?.habitApplied ?: 0 else 0
                val leftVal = when {
                    waitingHabit != null && bankedRounds > 0 -> ui.text("已暂存 {0} 轮 · 选下一栋", bankedRounds)
                    waitingHabit != null -> ui.text("先选择下一栋建筑")
                    draftMode == PlanMode.MARATHON -> ui.text("结束后统一分配")
                    project.habit -> s.blueprintNames[projectRow?.blueprint] ?: project.title
                    else -> task?.title ?: project.title
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    NativeText(leftEyebrow, NativeTextRole.CAPTION, Modifier.weight(1f, fill = false), color = colors.onSurfaceVariant, maxLines = 1)
                    if (canSwitchSubtask && unfinishedTasks.size > 1) {
                        PixelGlyph("chevron", Modifier.size(12.dp), colors.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(leftVal, style = MaterialTheme.typography.bodyMedium, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.CenterStart) {
                    if (draftMode == PlanMode.ROUNDS) {
                        if (project.habit) {
                            val target = (details?.habitTarget ?: 10).coerceAtLeast(1)
                            FormalProgress(if (waitingHabit != null) target else details?.habitApplied ?: 0, max = target, segments = target.coerceIn(1, 16), height = 2.5.dp)
                        } else {
                            FormalProgress(task?.progress ?: 0, segments = 16, height = 2.5.dp)
                        }
                    } else {
                        NativeText(ui.text("完成后按轮次分配"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant, maxLines = 1)
                    }
                }
            }

            Box(Modifier.padding(horizontal = 14.dp, vertical = 2.dp).width(1.dp).fillMaxHeight().background(colors.outlineVariant))

            val nextNote = if (draftMode != PlanMode.ROUNDS) null else s.workspace?.memories?.journal
                ?.firstOrNull { it.current && it.projectId == project.id && it.taskId == task?.id }
            if (nextNote != null && countdown == null) {
                WorkbenchNote(nextNote.text, Modifier.weight(0.92f).fillMaxHeight())
            } else if (countdown != null) {
                val today = remember(now / 60_000L) { Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate() }
                val daysLeft = ChronoUnit.DAYS.between(today, countdown.date)
                val due = daysLeft <= 0L
                val daysText = when {
                    daysLeft > 0 -> ui.text("还有 {0} 天", daysLeft)
                    daysLeft == 0L -> ui.text("已到达目标日 · 结算")
                    else -> ui.text("已过 {0} 天 · 结算", -daysLeft)
                }
                val discovery = LocalDiscoveryAction.current
                val settle = LocalCountdownSettleAction.current
                val accentColor = if (due) NativePalette.goalText(dark) else colors.primary
                var cdMotion by remember { mutableIntStateOf(0) }
                var showNote by remember(nextNote) { mutableStateOf(false) }
                val noteTitle = if (nextNote != null) ui.text("上次留言") else null
                val canSettle = due && s.workspace?.countdown != null
                Column(
                    Modifier
                        .weight(0.92f)
                        .fillMaxHeight()
                        .clickable(role = Role.Button, onClickLabel = if (canSettle) ui.text("结算倒计时") else noteTitle,
                            interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            cdMotion++
                            if (cdMotion >= 3) discovery("egg-countdown-icon")
                            if (canSettle) settle() else showNote = nextNote != null
                            NativeTactileAudio.tick(context, 1200f)
                        },
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        NativeMotionGlyph("countdown", cdMotion, Modifier.size(12.dp), accentColor)
                        NativeText(ui.text("日期倒计时"), NativeTextRole.CAPTION, Modifier.weight(1f), color = colors.onSurfaceVariant, maxLines = 1)
                        if (noteTitle != null) {
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                        showNote = true
                                        NativeTactileAudio.tick(context, 1140f)
                                    }
                                    .semantics { contentDescription = noteTitle },
                                contentAlignment = Alignment.Center,
                            ) {
                                PixelGlyph("note", Modifier.size(14.dp), colors.primary)
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(countdown.title.ifBlank { ui.text("目标日期") }, style = MaterialTheme.typography.bodyMedium, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    NativeText(daysText, NativeTextRole.CAPTION, color = accentColor, maxLines = 1, accent = true)
                    if (nextNote != null && showNote) WorkbenchNoteDetail(nextNote.text) { showNote = false }
                }
            } else {
                val quoteText = if (ui.language == "en") activeQuote.en else activeQuote.zh
                val quoteAuthor = if (ui.language == "en") activeQuote.enBy else activeQuote.zhBy
                Column(
                    Modifier
                        .weight(0.92f)
                        .fillMaxHeight()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            quoteOffset = (quoteOffset + 1) % TIME_QUOTES.size
                            NativeTactileAudio.tick(context, 1140f)
                        },
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        quoteText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onBackground.copy(alpha = 0.84f),
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    NativeText("— $quoteAuthor", NativeTextRole.CAPTION, color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
        }

        Spacer(Modifier.height(if (compact) 10.dp else 14.dp))

        // 3. Pending habit banner and primary CTA bar.
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (waitingHabit == null && pendingHabit != null && s.planId == null) {
                val pendingBanked = s.workspace?.projects?.find { it.id == pendingHabit.id }?.habitApplied ?: 0
                Row(
                    Modifier
                        .fillMaxWidth()
                        .border(1.dp, colors.outlineVariant)
                        .background(colors.surfaceContainer)
                        .clickable(enabled = !s.busy, role = Role.Button) { onNextBlueprint(pendingHabit.id) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PixelGlyph("cube", Modifier.size(14.dp), colors.primary)
                    val bannerText = if (pendingBanked > 0) ui.text("习惯「{0}」已暂存 {1} 轮，选择下一栋", pendingHabit.title, pendingBanked)
                        else ui.text("习惯「{0}」已落成，选择下一栋", pendingHabit.title)
                    NativeText(bannerText, NativeTextRole.CAPTION, Modifier.weight(1f), color = colors.onSurface, maxLines = 2)
                    PixelGlyph("chevron", Modifier.size(12.dp).graphicsLayer { rotationZ = -90f }, colors.primary)
                }
            }
            val ctaLockedPine = startBusy || enteringFocus || timer.surface == TimerSurface.FOCUS
            NativeAction(
                label = if (waitingHabit != null) ui.text("选择下一栋建筑") else startLabel,
                onClick = {
                    NativeTactileAudio.tick(context, 1240f)
                    onBegin()
                },
                modifier = Modifier.fillMaxWidth(),
                pending = startBusy || enteringFocus,
                enabled = canStartNow || ctaLockedPine || waitingHabit != null && !s.busy,
                icon = if (waitingHabit != null) "cube" else "play",
                tag = startTag,
                holdAccent = ctaLockedPine,
                goalReached = todayGoal?.isComplete == true && waitingHabit == null,
            )
        }
    }
}

@Composable internal fun GildedGoalSealLeaf(
    label: String,
    dark: Boolean,
    phaseState: State<Float>,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    GildedGoalSeal(label = label, dark = dark, phase = phaseState.value, animated = animated, modifier = modifier)
}

/** Keep the two spec columns aligned. A short note is already complete; only
 * a clipped note needs an action. The whole column is the touch target. */
@Composable private fun WorkbenchNote(text: String, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val title = LocalNativeUi.current.text("上次留言")
    var clipped by remember(text) { mutableStateOf(false) }
    var open by remember(text) { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val reveal = if (!clipped) Modifier else Modifier.clickable(
        role = Role.Button, onClickLabel = title, interactionSource = interaction, indication = null,
    ) { open = true }.nativePressMotion(interaction)
    Column(modifier.heightIn(min = 44.dp).then(reveal), verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NativeText(title, NativeTextRole.CAPTION, Modifier.weight(1f), color = colors.onSurfaceVariant, maxLines = 1)
            if (clipped) PixelGlyph("chevron", Modifier.size(12.dp).graphicsLayer { rotationZ = -90f }, colors.onSurfaceVariant)
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onBackground, minLines = 2, maxLines = 2,
            overflow = TextOverflow.Ellipsis, onTextLayout = { clipped = it.hasVisualOverflow })
        if (open) WorkbenchNoteDetail(text) { open = false }
    }
}

@Composable private fun WorkbenchNoteDetail(text: String, dismiss: () -> Unit) {
    DropdownMenu(expanded = true, onDismissRequest = dismiss, shape = androidx.compose.ui.graphics.RectangleShape,
        containerColor = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(
            1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Text(text, Modifier.widthIn(max = 300.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable internal fun GildedClockTextLeaf(
    text: String,
    modifier: Modifier,
    style: TextStyle,
    phaseState: State<Float>,
    dark: Boolean,
    animated: Boolean,
) {
    val brush = gildedTextBrush(phaseState.value, dark, animated = animated, widthPx = 520f)
    Text(text, modifier = modifier, style = style.copy(brush = brush), maxLines = 1, softWrap = false)
}

@Composable internal fun GildedSparkleLeaf(
    modifier: Modifier,
    color: Color,
    phaseState: State<Float>,
    animated: Boolean,
) {
    PixelSparkleGlyph(modifier, color, phaseState.value, animated)
}
