package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
import com.blockcolc.presentation.RewardMemoryFact
import com.blockcolc.presentation.WorldAssetKind
import com.blockcolc.preview.NativeCelebrations

/** Integer-snapped pixel renderer for holiday & birthday emblems so edges stay
 * razor-crisp on every display density, matching NativeWidgets PixelGlyph. */
@Composable internal fun NativeHolidayPixelIcon(
    emblem: String,
    modifier: Modifier = Modifier,
    gentleTwinkle: Boolean = false,
) {
    val ui = LocalNativeUi.current
    val glyph = remember(emblem) { HolidayPixels.glyph(emblem) }
    val pulse = if (gentleTwinkle && !ui.reduceMotion) {
        rememberInfiniteTransition(label = "holiday-twinkle").animateFloat(
            initialValue = 0.25f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "holiday-spark",
        ).value
    } else 0f
    Canvas(modifier) {
        val cols = glyph.rows.maxOfOrNull { it.length }?.coerceAtLeast(10) ?: 10
        val grid = maxOf(cols, glyph.rows.size, 11)
        val cell = nativePixelCell(size.minDimension / grid)
        val ox = nativePixelOrigin(size.width, cols * cell)
        val oy = nativePixelOrigin(size.height, glyph.rows.size * cell)
        glyph.rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch in 'a'..'c') {
                    drawRect(
                        Color(glyph.colors[ch - 'a']),
                        Offset(ox + x * cell, oy + y * cell),
                        Size(cell, cell),
                    )
                }
            }
        }
        if (gentleTwinkle && pulse > 0.05f) {
            val glint = Color(0xfffff2c2).copy(alpha = pulse * 0.85f)
            val s = cell.coerceAtLeast(2f)
            drawRect(glint, Offset(ox + (cols - 1) * cell, (oy - s * 0.5f).coerceAtLeast(0f)), Size(s, s))
            drawRect(glint.copy(alpha = (1f - pulse) * 0.72f), Offset((ox - s * 0.5f).coerceAtLeast(0f), oy + (glyph.rows.size - 1) * cell), Size(s, s))
        }
    }
}

@Composable fun NativeOccasionEmblems(
    date: String,
    slot: Int,
    birthday: BirthdaySettings? = null,
    rewards: List<RewardMemoryFact> = emptyList(),
    onInspectReward: ((String) -> Unit)? = null,
    onGlass: Boolean = false,
) {
    val entries = remember(date, slot, birthday) { HolidayEmblems.at(date, slot, birthday) }
    if (entries.isEmpty()) return
    var open by remember(date, slot, birthday) { mutableStateOf<String?>(null) }
    val yearPrefix = remember(date) { date.take(4) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        entries.forEach { entry ->
            key(entry.id, entry.emblem) {
                val earnedReward = remember(entry.id, yearPrefix, rewards) {
                    if (entry.id == "birthday") {
                        rewards.firstOrNull { it.kind == WorldAssetKind.BIRTHDAY && it.date.startsWith(yearPrefix) }
                    } else {
                        rewards.firstOrNull { it.kind == WorldAssetKind.HOLIDAY && it.holidayId == entry.id && it.date.startsWith(yearPrefix) }
                    }
                }
                NativeOccasion(
                    entry = entry,
                    open = open == entry.id,
                    onToggle = { open = if (open == entry.id) null else entry.id },
                    onClose = { open = null },
                    earnedReward = earnedReward,
                    onInspectReward = onInspectReward,
                    onGlass = onGlass,
                )
            }
        }
    }
}

@Composable private fun NativeOccasion(
    entry: HolidayEmblemEntry,
    open: Boolean,
    onToggle: () -> Unit,
    onClose: () -> Unit,
    earnedReward: RewardMemoryFact?,
    onInspectReward: ((String) -> Unit)?,
    onGlass: Boolean,
) {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val lightGlassInk = LocalNativeGlassLightInk.current ?: dark
    val label = ui.text(entry.name) + " · " + ui.text(entry.emblem)
    val accent = holidayAccentColor(entry.id, dark = if (onGlass) lightGlassInk else dark)
    val badgeBg = when {
        onGlass && lightGlassInk -> accent.copy(alpha = 0.18f)
        onGlass -> accent.copy(alpha = 0.12f)
        dark -> accent.copy(alpha = 0.16f)
        else -> accent.copy(alpha = 0.09f)
    }
    val badgeBorder = when {
        onGlass && lightGlassInk -> accent.copy(alpha = 0.56f)
        onGlass -> accent.copy(alpha = 0.42f)
        dark -> accent.copy(alpha = 0.48f)
        else -> accent.copy(alpha = 0.36f)
    }
    Box {
        val interaction = remember { MutableInteractionSource() }
        Box(
            Modifier
                .size(44.dp)
                .clickable(role = Role.Button, interactionSource = interaction, indication = null) {
                    NativeTactileAudio.tick(context, 1340f)
                    onToggle()
                }
                .nativePressMotion(interaction)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .background(badgeBg)
                    .border(1.dp, badgeBorder),
                contentAlignment = Alignment.Center,
            ) {
                NativeHolidayPixelIcon(entry.emblem, Modifier.size(24.dp), gentleTwinkle = false)
                if (earnedReward != null) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(4.dp)
                            .background(accent),
                    )
                }
            }
        }
        val menuBg = if (onGlass) {
            if (lightGlassInk) Color(0xf0131916) else Color(0xf5f6f5f1)
        } else {
            if (dark) colors.surfaceContainer else colors.surface
        }
        val menuInk = if (onGlass) {
            if (lightGlassInk) Color(0xfff1f4f0) else Color(0xff151715)
        } else colors.onSurface
        val menuMuted = menuInk.copy(alpha = 0.72f)
        DropdownMenu(
            expanded = open,
            onDismissRequest = onClose,
            modifier = Modifier
                .widthIn(min = 260.dp, max = 312.dp)
                .background(menuBg)
                .border(1.dp, accent.copy(alpha = 0.55f))
                .drawWithContent {
                    drawContent()
                    val len = 6.dp.toPx()
                    val t = 1.5.dp.toPx()
                    val col = accent.copy(alpha = 0.88f)
                    drawRect(col, Offset.Zero, Size(len, t))
                    drawRect(col, Offset.Zero, Size(t, len))
                    drawRect(col, Offset(size.width - len, 0f), Size(len, t))
                    drawRect(col, Offset(size.width - t, 0f), Size(t, len))
                    drawRect(col, Offset(0f, size.height - t), Size(len, t))
                    drawRect(col, Offset(0f, size.height - len), Size(t, len))
                    drawRect(col, Offset(size.width - len, size.height - t), Size(len, t))
                    drawRect(col, Offset(size.width - t, size.height - len), Size(t, len))
                },
        ) {
            CompositionLocalProvider(LocalContentColor provides menuInk) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(42.dp)
                                .background(badgeBg)
                                .border(1.dp, accent.copy(alpha = 0.50f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            NativeHolidayPixelIcon(entry.emblem, Modifier.size(30.dp), gentleTwinkle = true)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(ui.text(entry.name), color = menuInk, style = MaterialTheme.typography.titleMedium)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(Modifier.size(5.dp).background(accent))
                                Text(ui.text(entry.emblem), color = accent, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        NativeIconAction(ui.text("关闭节日介绍"), "close", onClose)
                    }
                    Text(ui.text(entry.description), color = menuInk.copy(alpha = 0.90f), style = MaterialTheme.typography.bodyMedium)
                    val buildingName = HolidayEmblems.buildingName(entry.id)?.let(ui::text)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(accent.copy(alpha = if (dark || (onGlass && lightGlassInk)) 0.14f else 0.08f))
                            .border(1.dp, accent.copy(alpha = 0.34f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        if (earnedReward != null) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PixelGlyph("check", Modifier.size(14.dp), accent)
                                Text(
                                    if (buildingName != null) ui.text("已收入聚落 ·「{0}」", buildingName)
                                    else ui.text("已收入聚落"),
                                    modifier = Modifier.weight(1f),
                                    color = accent,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                if (onInspectReward != null) {
                                    FormalTextAction(
                                        label = ui.text("前往查看"),
                                        icon = "compass",
                                        onClick = {
                                            onClose()
                                            onInspectReward(earnedReward.id)
                                        },
                                    )
                                }
                            }
                        } else if (entry.id == "birthday") {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                NativeHolidayPixelIcon("星星", Modifier.size(15.dp))
                                Text(
                                    ui.text("生日小蛋糕将留在你的聚落里"),
                                    color = menuMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        } else {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PixelGlyph("cube", Modifier.size(14.dp), accent)
                                Text(
                                    if (buildingName != null) ui.text("今日完成 1 轮专注，解锁节日建筑「{0}」", buildingName)
                                    else ui.text("今日完成 1 轮专注，即可解锁今日节日建筑"),
                                    color = menuMuted,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Per-holiday architectural accent color so each festival card matches its own theme. */
internal fun holidayAccentColor(holidayId: String?, dark: Boolean): Color = when (holidayId) {
    "christmas" -> if (dark) Color(0xff79c492) else Color(0xff2f6f49)
    "spring-festival", "lantern", "china-national" -> if (dark) Color(0xfff08a74) else Color(0xffc03e32)
    "new-year", "birthday", "mid-autumn", "oktoberfest" -> if (dark) Color(0xfff2c978) else Color(0xffad7722)
    "valentine" -> if (dark) Color(0xfff094a4) else Color(0xffbc4159)
    "dragon-boat", "nowruz", "africa" -> if (dark) Color(0xff84c486) else Color(0xff3c7547)
    "songkran", "france", "us-independence" -> if (dark) Color(0xff7ec4de) else Color(0xff2e6f8c)
    "halloween", "day-of-dead" -> if (dark) Color(0xfff0a862) else Color(0xffb85e1e)
    "women", "children", "carnival" -> if (dark) Color(0xffe896b0) else Color(0xffad466c)
    else -> if (dark) Color(0xffe8b66c) else Color(0xffb84336)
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
    onInspectReward: ((String) -> Unit)? = null,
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
            onInspectReward = onInspectReward,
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
    val view = androidx.compose.ui.platform.LocalView.current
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
            NativeHaptics.confirm(view)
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
