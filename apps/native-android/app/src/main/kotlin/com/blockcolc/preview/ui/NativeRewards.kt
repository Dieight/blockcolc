package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.BirthdaySettings
import com.blockcolc.presentation.CelebrationBurst
import com.blockcolc.presentation.CelebrationKind
import com.blockcolc.presentation.CelebrationTimeline
import com.blockcolc.presentation.DailyTarget
import com.blockcolc.presentation.HolidayEmblemEntry
import com.blockcolc.presentation.HolidayEmblems
import com.blockcolc.preview.NativeCelebrations

@Composable fun NativeOccasionEmblems(date: String, slot: Int, birthday: BirthdaySettings? = null) {
    val entries = remember(date, slot, birthday) { HolidayEmblems.at(date, slot, birthday) }
    var open by remember(date, slot, birthday) { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        entries.forEach { entry ->
            key(entry.id, entry.emblem) {
                NativeOccasion(entry, open == entry.id, { open = if (open == entry.id) null else entry.id }, { open = null }, slot == 1)
            }
        }
    }
}

@Composable private fun NativeOccasion(entry: HolidayEmblemEntry, open: Boolean, onToggle: () -> Unit, onClose: () -> Unit, goal: Boolean) {
    val ui = LocalNativeUi.current
    val glyph = remember(entry.emblem) { HolidayPixels.glyph(entry.emblem) }
    val label = ui.text(entry.name) + " · " + ui.text(entry.emblem)
    Box {
        val interaction = remember { MutableInteractionSource() }
        Box(
            Modifier
                .size(if (goal) 76.dp else 44.dp)
                .clickable(role = Role.Button, interactionSource = interaction, indication = null, onClick = onToggle)
                .nativePressMotion(interaction)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(if (goal) 64.dp else 32.dp)) {
                val cell = size.minDimension / 12f
                glyph.rows.forEachIndexed { y, row ->
                    row.forEachIndexed { x, ch ->
                        if (ch in 'a'..'c') {
                            drawRect(
                                Color(glyph.colors[ch - 'a']),
                                Offset((x + .5f) * cell, (y + (12 - glyph.rows.size) / 2f) * cell),
                                Size(cell, cell),
                            )
                        }
                    }
                }
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = onClose,
            modifier = Modifier.widthIn(max = 290.dp).background(MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.text(entry.name), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    NativeIconAction(ui.text("关闭节日介绍"), "close", onClose)
                }
                Text(ui.text(entry.description), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Runs on Compose's frame clock only while its host and visible world are
 * active. Canvas reads the elapsed value in draw, not in the world tree. */
@Composable fun NativeCelebrationOverlay(
    queue: NativeCelebrations,
    foreground: Boolean,
    worldReady: Boolean,
    allowMilestone: Boolean = worldReady,
    minimal: Boolean = false,
    dailyTargets: List<DailyTarget> = emptyList(),
    glassTransparency: Int = 100,
    onSelectNextHabit: ((String) -> Unit)? = null,
) {
    val current = queue.presenting
    val version = queue.version
    LaunchedEffect(queue, version, foreground, worldReady, allowMilestone, current) {
        if (current == null && foreground) queue.present(worldReady, allowMilestone)
    }
    val burst = current ?: return
    key(burst.serial) {
        val finish = { queue.finish(burst.serial) }
        if (burst.milestone) NativeMilestone(
            burst = burst,
            visible = foreground && allowMilestone,
            minimal = minimal,
            target = dailyTargets.firstOrNull { it.date == burst.goalDate },
            glassTransparency = glassTransparency,
            onSelectNextHabit = onSelectNextHabit,
            onClose = finish,
        ) else NativeCelebrationBurst(
            burst = burst,
            active = foreground && (worldReady || burst.preview),
            minimal = minimal,
            glassTransparency = glassTransparency,
            onFinished = finish,
        )
    }
}

/** Top-only architectural celebration banner with top-to-bottom unfold entrance
 * and automatic bottom-to-top fold exit once confetti finishes. Minimal mode
 * renders real GPU Liquid Glass; Normal mode renders matte Gallery paper/ink. */
@Composable private fun NativeMilestone(
    burst: CelebrationBurst,
    visible: Boolean,
    minimal: Boolean,
    target: DailyTarget?,
    glassTransparency: Int,
    onSelectNextHabit: ((String) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    val goal = burst.kind == CelebrationKind.GOAL
    val completion = burst.completion
    val title = ui.text(
        when {
            goal -> "今日目标达成"
            completion?.habit == true -> "习惯建筑落成"
            else -> "主体建筑完成"
        },
    )
    val subtitle = when {
        goal -> ui.text("今日专注节律圆满达成")
        completion != null -> {
            val detail = if (completion.habit) ui.text("先选择下一栋建筑，再继续这项习惯。") else ui.text("已在聚落留下完整建筑记录")
            "${completion.title} · $detail"
        }
        else -> ui.text("已在聚落留下完整建筑记录")
    }
    var confettiFinished by remember { mutableStateOf(false) }
    var dismissing by remember { mutableStateOf(false) }
    var sounded by remember { mutableStateOf(false) }
    val confettiTimeline = remember { CelebrationTimeline() }
    val confettiElapsed = remember { mutableLongStateOf(0L) }
    val unfold = remember { Animatable(if (ui.reduceMotion) 1f else 0f) }
    val dragOffset = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible && !sounded) {
            if (goal) NativeTactileAudio.goalChime(context) else NativeTactileAudio.chime(context)
            sounded = true
        }
    }
    LaunchedEffect(confettiFinished) {
        if (confettiFinished) dismissing = true
    }
    LaunchedEffect(visible, dismissing, ui.reduceMotion) {
        when {
            dismissing -> {
                if (!ui.reduceMotion) unfold.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
                onClose()
            }
            visible -> {
                dragOffset.snapTo(0f)
                if (ui.reduceMotion) unfold.snapTo(1f)
                else unfold.animateTo(1f, tween(360, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)))
            }
            else -> {
                unfold.snapTo(0f)
                dragOffset.snapTo(0f)
            }
        }
    }
    if (!visible && !dismissing) return

    BackHandler(enabled = visible && !dismissing) { dismissing = true }

    val safeTopInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall)

    Box(Modifier.fillMaxSize()) {
        if (!confettiFinished) {
            NativeCelebrationBurst(
                burst = burst,
                active = visible && !dismissing,
                banner = false,
                minimal = minimal,
                glassTransparency = glassTransparency,
                timeline = confettiTimeline,
                elapsedState = confettiElapsed,
            ) {
                confettiFinished = true
            }
        }

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(safeTopInsets)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .testTag("milestone-celebration-plaque")
                .semantics { liveRegion = LiveRegionMode.Polite }
                .dismissibleTopPlaque(
                    unfold = unfold,
                    dragOffset = dragOffset,
                    dragEnabled = !dismissing,
                    clickEnabled = !dismissing,
                    onClick = { dismissing = true },
                    onSwipeDismiss = { dismissing = true },
                ),
        ) {
            CelebrationTopPlate(
                minimal = minimal,
                style = if (goal) CelebrationPlateStyle.GOAL else CelebrationPlateStyle.BUILDING,
                title = title,
                subtitle = subtitle,
                glassTransparency = glassTransparency,
                active = visible && !dismissing,
                target = if (goal) target else null,
                completionBadge = burst.completion?.takeUnless { it.habit && onSelectNextHabit != null }?.let { "100%" },
                actionLabel = if (!goal && completion?.habit == true && onSelectNextHabit != null) ui.text("选择下一栋") else null,
                onAction = if (!goal && completion?.habit == true && onSelectNextHabit != null) {
                    {
                        dismissing = true
                        onSelectNextHabit(completion.projectId)
                    }
                } else null,
            )
        }
    }
}
