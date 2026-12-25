package com.blockcolc.preview.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

@Composable internal fun NativeTimerProjectSheet(
    open: Boolean,
    s: WorkspaceUiState,
    orderedChoices: List<ProjectChoice>,
    activeProjectId: String?,
    switchBusy: Boolean,
    onDismiss: () -> Unit,
    onNextBlueprint: (String) -> Unit,
    onSwitchProject: (String) -> Unit,
) {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    NativeSheet(Unit.takeIf { open }, { ui.text("切换任务") }, onDismiss, contentSpacing = 8.dp) {
        for (choice in orderedChoices) {
            val selected = choice.id == activeProjectId
            val info = s.workspace?.projects?.find { it.id == choice.id }
            val detail = when {
                choice.habit && info?.awaitingBuilding == true && (info.habitApplied) > 0 ->
                    ui.text("等待下一座建筑 · 已暂存 {0} 轮", info.habitApplied)
                choice.habit && info?.awaitingBuilding == true -> ui.text("等待下一座建筑")
                choice.habit -> ui.text("第 {0} 座 · {1} / {2} 轮", info?.habitCycle ?: 1, info?.habitApplied ?: 0, info?.habitTarget ?: 10)
                else -> "${((s.projects.find { it.id == choice.id }?.progress ?: 0) + 50) / 100}%"
            }
            NativeSheetCard(
                accentBorder = selected,
                padding = PaddingValues(0.dp),
                contentSpacing = 0.dp,
            ) {
                NativeChoice(choice.title, selected = selected, enabled = !s.busy && !switchBusy, icon = if (choice.habit) "repeat" else "cube", description = detail) {
                    onDismiss()
                    if (choice.habit && info?.awaitingBuilding == true && selected) {
                        onNextBlueprint(choice.id)
                    } else if (!selected) {
                        NativeTactileAudio.tick(context, 1200f)
                        onSwitchProject(choice.id)
                    }
                }
            }
        }
    }
}

@Composable internal fun NativeTimerSubtaskSheet(
    open: Boolean,
    busy: Boolean,
    unfinishedTasks: List<TaskChoice>,
    selectedTaskId: String?,
    onDismiss: () -> Unit,
    onSelectTask: (String) -> Unit,
) {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    NativeSheet(Unit.takeIf { open }, { ui.text("切换小任务") }, onDismiss, contentSpacing = 8.dp) {
        for (candidate in unfinishedTasks) {
            val selected = candidate.id == selectedTaskId
            NativeSheetCard(
                accentBorder = selected,
                padding = PaddingValues(0.dp),
                contentSpacing = 0.dp,
            ) {
                NativeChoice(candidate.title, selected = selected, enabled = !busy, icon = "flag", description = "${(candidate.progress + 50) / 100}%") {
                    onDismiss()
                    NativeTactileAudio.tick(context, 1180f)
                    onSelectTask(candidate.id)
                }
            }
        }
    }
}

/** Drawn beside the world and glass, without changing the clock or pager bounds. */
@Composable internal fun NativeTimerNotice(
    message: String,
    takeover: Boolean,
    onClose: () -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.testTag("timer-action-notice").semantics { liveRegion = LiveRegionMode.Polite },
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
    ) {
        Column(Modifier.padding(start = 14.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ui.text(message), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                NativeIconAction(ui.text("关闭"), "close", onClose)
            }
            if (takeover) FormalTextAction(ui.text("账户与云同步"), "", { onClose(); onOpenAccount() })
        }
    }
}

@Composable internal fun NativeTimerFrame(
    wide: Boolean,
    immersive: Boolean,
    panelWidth: Dp,
    normalWorldHeight: Dp,
    onWorldHeight: (Int) -> Unit,
    worldVeil: @Composable BoxScope.() -> Unit = {},
    panel: @Composable (Modifier) -> Unit,
) {
    if (wide) Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { onWorldHeight(it.height) }, content = worldVeil)
        panel(Modifier.width(panelWidth).fillMaxHeight())
    } else Column(Modifier.fillMaxSize()) {
        val world = if (immersive) Modifier.weight(1f) else Modifier.height(normalWorldHeight)
        Box(Modifier.fillMaxWidth().then(world).onSizeChanged { onWorldHeight(it.height) }, content = worldVeil)
        panel(if (immersive) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(1f))
    }
}

@Composable internal fun NativeFocusIntegrityBanner(notice: FocusIntegrityNotice?, visible: Boolean, modifier: Modifier = Modifier) {
    val ui = LocalNativeUi.current
    val key = notice?.let { "${it.sessionId}:${it.count}:${it.limit}:${it.stopped}" }
    var announced by rememberSaveable { mutableStateOf<String?>(null) }
    var showing by remember { mutableStateOf(false) }
    LaunchedEffect(key, visible) {
        showing = false
        if (visible && key != null && key != announced) {
            announced = key
            showing = true
            delay(4200)
            showing = false
        }
    }
    AnimatedVisibility(
        showing && notice != null,
        modifier,
        enter = if (ui.reduceMotion) EnterTransition.None else fadeIn(tween(160)),
        exit = if (ui.reduceMotion) ExitTransition.None else fadeOut(tween(180)),
    ) {
        if (notice != null) {
            val colors = MaterialTheme.colorScheme
            Surface(
                color = when {
                    notice.stopped -> colors.errorContainer
                    notice.count > 0 -> colors.tertiaryContainer
                    else -> colors.surface
                },
                contentColor = when {
                    notice.stopped -> colors.onErrorContainer
                    notice.count > 0 -> colors.onTertiaryContainer
                    else -> colors.onSurface
                },
                modifier = Modifier.testTag("focus-integrity-notice").semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ui.text("有效离开 {0}/{1} 次", notice.count, notice.limit), style = MaterialTheme.typography.bodyMedium)
                    if (notice.stopped) Text(
                        ui.text("已达离开次数上限，计划结束"),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Clock time a plan ends; a later day is named rather than implied. */
@Composable internal fun formalEndLabel(endsAt: Long, now: Long): String {
    val ui = LocalNativeUi.current
    val zone = ZoneId.systemDefault()
    return remember(endsAt / 60_000, now / 60_000, ui, zone) {
        val end = Instant.ofEpochMilli(endsAt).atZone(zone)
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), end.toLocalDate())
        val time = String.format(Locale.ROOT, "%02d:%02d", end.hour, end.minute)
        when {
            days <= 0L -> time
            days == 1L -> ui.text("明天") + " " + time
            else -> "${end.monthValue}/${end.dayOfMonth} $time"
        }
    }
}

internal fun formalClock(ms: Long, countUp: Boolean = false): String {
    val seconds = (ms.coerceAtLeast(0) + if (countUp) 0 else 999) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}
