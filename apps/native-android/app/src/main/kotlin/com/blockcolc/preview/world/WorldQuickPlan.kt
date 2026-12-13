package com.blockcolc.preview.world

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.ClockSelection
import com.blockcolc.preview.WorkspaceUiState
import com.blockcolc.preview.ui.*
import com.blockcolc.storage.PlanMode
import kotlinx.coroutines.delay

/** This panel has its own dark surface. Native steppers, unselected tasks, close glyphs
 * and the unsnapped time picker read LocalContentColor, not the palette's onSurface. */
@Composable private fun QuickPlanTheme(palette: ColorScheme, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalContentColor provides palette.onSurface,
        LocalNativeGlassLightInk provides null,
        LocalNativeGlassLive provides false,
        LocalNativeSettingsActions provides true
    ) {
        MaterialTheme(colorScheme = palette, content = content)
    }
}

/** An edit is scoped to this fold. Back and tapping outside leave the underlying clock intact. */
@Composable internal fun WorldQuickPlan(
    state: WorkspaceUiState, initial: WorldWorkspaceDraft, currentTime: () -> Long,
    dismiss: () -> Unit, save: (WorldWorkspaceDraft) -> Unit
) {
    val ui = LocalNativeUi.current
    val en = ui.language == "en"
    var now by remember { mutableLongStateOf(currentTime()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - Math.floorMod(now, 60_000L))
            now = currentTime()
        }
    }
    var draft by remember { mutableStateOf(initial) }
    val owner = selectedProject(state, draft)
    val task = selectedTask(owner, draft)
    val rounds = draft.mode == PlanMode.ROUNDS
    val minutes = if (rounds) quickDuration(state, draft) else state.preferences.focusMinutes
    val rest = state.preferences.breakMinutes
    val end = draft.endAt?.takeIf { it > now }
    val issue = WorldWorkspaceActions.planIssue(state, draft, now)
    val enabled = !state.busy && initial.pending == null
    val entrance = remember { Animatable(if (ui.reduceMotion) 1f else 0f) }
    LaunchedEffect(ui.reduceMotion) {
        if (ui.reduceMotion) entrance.snapTo(1f) else entrance.animateTo(1f, tween(180))
    }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClick = dismiss)
            .clearAndSetSemantics {})
        val maxPanel = maxHeight * if (maxHeight < 440.dp) .96f else .78f
        val palette = NativePalette.dark.withGlassInk(Color.White).copy(
            primary = Color(0xffa9decf), onPrimary = Color(0xff10201c),
            surface = Color(0xff162320), surfaceVariant = Color(0xff22322f),
            onSurfaceVariant = Color(0xffc7d9d2)
        )
        QuickPlanTheme(palette) {
            Column(
                Modifier.align(Alignment.BottomStart).widthIn(max = 460.dp).fillMaxWidth()
                    .heightIn(max = maxPanel).graphicsLayer {
                        alpha = entrance.value
                        translationY = 16.dp.toPx() * (1f - entrance.value)
                    }.clipToBounds().background(palette.surface.copy(alpha = if (ui.reduceTransparency) 1f else .96f))
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                    .testTag("world-quick-plan").padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (en) "Focus plan" else "计时调整", Modifier.weight(1f),
                        color = palette.onSurface, style = MaterialTheme.typography.titleLarge)
                    NativeIconAction(ui.text("返回"), "close", dismiss)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val modes = buildList {
                        add(PlanMode.ROUNDS to ui.text("固定轮次"))
                        add(PlanMode.MARATHON to ui.text("按结束时间"))
                        if (state.preferences.minimalMode || initial.mode == PlanMode.MINIMAL)
                            add(PlanMode.MINIMAL to if (en) "Minimal" else "极简")
                    }
                    NativeSegments(modes, draft.mode, { next ->
                        draft = draft.copy(mode = next,
                            endAt = if (next == PlanMode.ROUNDS) null else end ?: ClockSelection.shift(null, 1, now))
                    }, enabled)
                    if (rounds) {
                        NativeStepper(ui.text("计划轮数"), draft.rounds, 1, 24, enabled) {
                            draft = draft.copy(rounds = it)
                        }
                        Text(ui.text("每轮 {0} 分钟 · 休息 {1} 分钟", minutes, rest),
                            style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
                        for (project in state.choices) key(project.id) {
                            if (!project.habit) {
                                NativeSeparator()
                                Text(project.title, color = palette.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                            }
                            if (project.habit) {
                                NativeChoice(project.title, owner?.id == project.id, enabled && project.canStart,
                                    description = if (project.canStart) null else ui.text("等待下一座建筑")) {
                                    draft = draft.copy(project = project.id, task = null)
                                }
                            } else for (choice in project.tasks) key(choice.id) {
                                NativeChoice(choice.title, owner?.id == project.id && choice.id == task?.id,
                                    enabled && project.canStart) {
                                    draft = draft.copy(project = project.id, task = choice.id)
                                }
                            }
                        }
                    } else {
                        NativeClockPicker(end, now, minutes, rest, enabled = enabled,
                            goalRemaining = state.workspace?.todayGoal?.let {
                                ClockSelection.remainingGoalRounds(it.enabled, it.target, it.completed)
                            },
                            onChange = { draft = draft.copy(endAt = it) })
                    }
                }
                // Never hide the reason for a disabled action inside the scrollable choices.
                val notice = issue ?: initial.message.takeIf { it.isNotBlank() && draft == initial }
                if (notice != null) Text(notice, color = palette.error, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
                NativeAction(ui.text("确认计划"), { save(draft) },
                    Modifier.fillMaxWidth().testTag("world-quick-plan-save"), enabled = enabled && issue == null)
            }
        }
    }
}
