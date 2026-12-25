package com.blockcolc.preview.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.blockcolc.presentation.*
import com.blockcolc.preview.WorkspaceUiState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.*

internal data class TrophyPalette(
    val body: Color,
    val light: Color,
    val shade: Color,
    val rim: Color,
    val base: Color,
    val aura: Color,
    val label: String,
)

internal fun trophyPalette(tier: String, dark: Boolean): TrophyPalette = when (tier) {
    "gold" -> TrophyPalette(
        body = Color(0xffd9b45b),
        light = Color(0xfff8e6a8),
        shade = Color(0xff9c7624),
        rim = Color(0xfffff5d6),
        base = Color(0xff4a3a22),
        aura = if (dark) Color(0xfff3d078) else Color(0xff825e12),
        label = "灿金穹顶杯",
    )
    "silver" -> TrophyPalette(
        body = Color(0xffa9c0d1),
        light = Color(0xffe6f2fa),
        shade = Color(0xff637c91),
        rim = Color(0xfff5fbff),
        base = Color(0xff33424f),
        aura = if (dark) Color(0xffa6d0eb) else Color(0xff497594),
        label = "辉银星环杯",
    )
    "bronze" -> TrophyPalette(
        body = Color(0xffc9895b),
        light = Color(0xfff2c7a2),
        shade = Color(0xff844d2b),
        rim = Color(0xfffce3cc),
        base = Color(0xff472e21),
        aura = if (dark) Color(0xffe5a87a) else Color(0xff9c5d33),
        label = "鎏铜纪念杯",
    )
    else -> TrophyPalette(
        body = Color(0xff959992),
        light = Color(0xffcfd4c9),
        shade = Color(0xff5e625b),
        rim = Color(0xffe8ece3),
        base = Color(0xff3b3e38),
        aura = if (dark) Color(0xff98c4a6) else Color(0xff4a6d56),
        label = "岩纹石碑杯",
    )
}

/** Crisp integer-snapped voxel stage trophy with distinct silhouette per tier. */
@Composable internal fun PixelStageTrophy(
    tier: String,
    modifier: Modifier = Modifier,
    shimmer: Float = 0.5f,
    animated: Boolean = false,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val pal = remember(tier, dark) { trophyPalette(tier, dark) }
    val glow = remember(tier) {
        when (tier) {
            "gold" -> Color(0xfffff2b2)
            "silver" -> Color(0xffd7effc)
            "bronze" -> Color(0xffffd8b0)
            else -> Color(0xff7ec99b)
        }
    }
    Canvas(modifier) {
        val grid = 20f
        val unit = floor(minOf(size.width, size.height) / grid).coerceAtLeast(1f)
        val ox = floor((size.width - grid * unit) * 0.5f)
        val oy = floor((size.height - grid * unit) * 0.5f)
        fun px(x: Int, y: Int, w: Int = 1, h: Int = 1, c: Color) {
            drawRect(c, Offset(ox + x * unit, oy + y * unit), Size(w * unit, h * unit))
        }
        // Soft pixel aura behind the cup
        if (animated || tier != "stone") {
            val auraA = if (animated) 0.14f + 0.10f * sin(shimmer * PI * 2).toFloat().coerceIn(-1f, 1f) else 0.12f
            px(5, 4, 10, 8, pal.aura.copy(alpha = auraA))
            px(4, 5, 12, 6, pal.aura.copy(alpha = auraA * 0.7f))
        }
        when (tier) {
            "stone" -> {
                // Mossy carved stele monolith trophy
                px(7, 3, 6, 1, pal.light)
                px(6, 4, 8, 9, pal.body)
                px(6, 4, 1, 9, pal.light)
                px(13, 4, 1, 9, pal.shade)
                px(7, 5, 6, 1, pal.rim)
                px(9, 7, 2, 3, glow.copy(alpha = 0.85f))
                px(6, 4, 2, 1, Color(0xff60996e))
                px(7, 5, 1, 1, Color(0xff4c7d58))
                px(5, 13, 10, 2, pal.base)
                px(4, 15, 12, 2, pal.shade)
                px(4, 15, 12, 1, pal.body)
            }
            "bronze" -> {
                // Antique bronze chalice with flared handles
                px(5, 4, 10, 1, pal.rim)
                px(5, 5, 10, 5, pal.body)
                px(6, 10, 8, 2, pal.body)
                px(7, 12, 6, 1, pal.shade)
                // Handles
                px(3, 5, 2, 1, pal.light); px(3, 6, 1, 3, pal.body); px(4, 8, 1, 1, pal.shade)
                px(15, 5, 2, 1, pal.body); px(16, 6, 1, 3, pal.shade); px(15, 8, 1, 1, pal.shade)
                // Shading + glint
                px(6, 5, 2, 5, pal.light)
                px(13, 5, 2, 5, pal.shade)
                px(9, 7, 2, 2, glow)
                // Stem & base
                px(9, 13, 2, 2, pal.body)
                px(8, 13, 1, 2, pal.light)
                px(6, 15, 8, 2, pal.base)
                px(6, 15, 8, 1, pal.body)
            }
            "silver" -> {
                // Radiant silver goblet encircled by a tilted star-ring
                px(5, 3, 10, 1, pal.rim)
                px(5, 4, 10, 6, pal.body)
                px(6, 10, 8, 2, pal.body)
                px(8, 12, 4, 1, pal.shade)
                px(6, 4, 2, 6, pal.light)
                px(13, 4, 2, 6, pal.shade)
                // Orbiting pixel star-ring
                px(2, 8, 3, 1, pal.rim)
                px(4, 7, 12, 1, pal.light.copy(alpha = 0.72f))
                px(15, 6, 3, 1, pal.rim)
                px(16, 5, 1, 3, glow)
                px(3, 6, 1, 1, glow)
                px(9, 5, 2, 3, glow)
                // Stem & plinth
                px(9, 13, 2, 2, pal.body)
                px(8, 13, 1, 2, pal.light)
                px(5, 15, 10, 1, pal.light)
                px(5, 16, 10, 1, pal.base)
                px(4, 17, 12, 1, pal.base)
            }
            else -> {
                // Grand gold domed cup with crown finials & diamond crest
                px(7, 1, 1, 2, pal.rim); px(9, 0, 2, 3, glow); px(12, 1, 1, 2, pal.rim)
                px(6, 2, 8, 1, pal.light)
                px(4, 3, 12, 1, pal.rim)
                px(4, 4, 12, 6, pal.body)
                px(5, 10, 10, 2, pal.body)
                px(7, 12, 6, 1, pal.shade)
                // Ornate ear handles
                px(2, 4, 2, 1, pal.rim); px(1, 5, 1, 3, pal.light); px(2, 8, 2, 1, pal.body)
                px(16, 4, 2, 1, pal.body); px(18, 5, 1, 3, pal.shade); px(16, 8, 2, 1, pal.shade)
                // Highlights & center diamond crest
                px(5, 4, 2, 6, pal.light)
                px(14, 4, 2, 6, pal.shade)
                px(9, 5, 2, 1, Color(0xfffffbf0))
                px(8, 6, 4, 2, glow)
                px(9, 8, 2, 1, pal.rim)
                // Pedestal & plaque
                px(8, 13, 4, 2, pal.body)
                px(8, 13, 1, 2, pal.light)
                px(5, 15, 10, 1, pal.light)
                px(5, 16, 10, 2, pal.base)
                px(7, 16, 6, 1, pal.rim)
                px(4, 18, 12, 1, pal.shade)
            }
        }
        // Diagonal glint band sweeping across the trophy body
        if (animated && shimmer in 0.05f..0.95f) {
            val bandX = (3 + (shimmer * 14f).roundToInt()).coerceIn(4, 14)
            px(bandX, 4, 1, 6, Color.White.copy(alpha = 0.55f))
            px((bandX + 1).coerceAtMost(15), 4, 1, 4, Color.White.copy(alpha = 0.25f))
        }
    }
}

private fun DrawScope.drawTrophyCeremonyBackdrop(elapsedMs: Long, aura: Color, rim: Color) {
    if (size.width <= 0f || size.height <= 0f) return
    val unit = floor(density).coerceAtLeast(1f)
    val sec = elapsedMs / 1000.0
    val cx = size.width * 0.5f
    val cy = size.height * 0.36f
    val maxR = minOf(size.width, size.height) * 0.44f

    // 1. Expanding pixel halo ring
    if (sec < 1.6) {
        val p = (sec / 1.6).toFloat().coerceIn(0f, 1f)
        val ease = 1f - (1f - p).pow(3f)
        val r = maxR * (0.20f + 0.85f * ease)
        val a = (1f - p).pow(1.4f) * 0.65f
        val count = 24
        for (i in 0 until count) {
            val ang = i * (2.0 * PI / count) + p * 0.35
            val px = floor((cx + cos(ang).toFloat() * r) / unit) * unit
            val py = floor((cy + sin(ang).toFloat() * r) / unit) * unit
            val s = (if (i % 2 == 0) 4f else 2.5f) * unit
            drawRect((if (i % 3 == 0) rim else aura).copy(alpha = a), Offset(px - s * 0.5f, py - s * 0.5f), Size(s, s))
        }
    }

    // 2. Slow shimmering pixel sparks drifting upward around the pedestal, gently fading out before 6s
    val tailFade = if (sec < 4.6) 1f else ((6.0 - sec) / 1.4).toFloat().coerceIn(0f, 1f)
    if (tailFade > 0.01f) {
        for (i in 0 until 20) {
            val phase = ((sec * 0.42 + i * 0.173) % 1.0).toFloat()
            val spread = ((i * 73 + 17) % 100) / 100f - 0.5f
            val x = floor((cx + spread * size.width * 0.78f + sin(sec * 1.4 + i).toFloat() * 6f * unit) / unit) * unit
            val y = floor((size.height * (0.64f - phase * 0.56f)) / unit) * unit
            val env = sin(phase * PI).toFloat().coerceIn(0f, 1f) * tailFade
            val s = (if (i % 3 == 0) 3.5f else 2.2f) * unit
            drawRect((if (i % 2 == 0) rim else aura).copy(alpha = env * 0.72f), Offset(x, y), Size(s, s))
        }
    }
}

private fun formatStageDuration(ms: Long, ui: NativeUi): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0L)
    val h = totalMin / 60L
    val m = totalMin % 60L
    return when {
        h > 0 && m > 0 -> ui.text("{0} 小时 {1} 分", h, m)
        h > 0 -> ui.text("{0} 小时", h)
        else -> ui.text("{0} 分钟", m)
    }
}

/** Modal Stage Settlement & Special Trophy Ceremony.
 *  - When [trophy] is non-null: opens directly in Replay Award Ceremony mode (from trophy cabinet).
 *  - When [countdown] is non-null: opens in Stage Summary mode; claiming persists via SettleCountdown and plays Act 2! */
@Composable internal fun NativeCountdownSettlementDialog(
    countdown: CountdownItem?,
    replayTrophy: CountdownTrophyItem?,
    s: WorkspaceUiState,
    runtime: WorkspaceActions,
    onClose: () -> Unit,
    onSetNext: () -> Unit = {},
) {
    val ui = LocalNativeUi.current
    val workspace = s.workspace ?: return
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val context = LocalContext.current
    val view = LocalView.current

    val activeId = replayTrophy?.id ?: countdown?.id ?: return
    val persistedTrophy = workspace.countdownTrophies.firstOrNull { it.id == activeId }
    var claimedTrophy by remember(activeId, persistedTrophy) { mutableStateOf(replayTrophy ?: persistedTrophy) }
    var stage by androidx.compose.runtime.saveable.rememberSaveable(activeId) {
        mutableStateOf(if (replayTrophy != null) "ceremony" else "summary")
    }
    val detailsReady = replayTrophy != null || stage == "ceremony" || workspace.details == com.blockcolc.presentation.WorkspaceDetails.READY
    val preview = remember(workspace, countdown, activeId, workspace.details) {
        replayTrophy ?: countdown?.let {
            CountdownStageSummary.compute(workspace, it, com.blockcolc.domain.DomainTime.format(System.currentTimeMillis()))
        }
    } ?: return
    val shown = claimedTrophy ?: preview
    val pal = remember(shown.tier, dark) { trophyPalette(shown.tier, dark) }

    val save = rememberNativeRequest(s) {
        claimedTrophy = preview
        stage = "ceremony"
    }

    var ceremonyElapsed by remember(activeId, stage) { mutableLongStateOf(0L) }
    val shimmer = if (stage == "ceremony" && !ui.reduceMotion) {
        rememberInfiniteTransition(label = "trophy-shimmer").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
            label = "shimmer",
        ).value
    } else 0.5f
    val pedestalSpring = remember(activeId, stage) { Animatable(if (ui.reduceMotion || stage != "ceremony") 1f else 0f) }

    LaunchedEffect(activeId, stage, ui.reduceMotion) {
        if (stage == "ceremony") {
            NativeTactileAudio.trophyFanfare(context, shown.tier)
            NativeHaptics.confirm(view)
            if (!ui.reduceMotion) {
                pedestalSpring.snapTo(0f)
                kotlinx.coroutines.coroutineScope {
                    launch { pedestalSpring.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 260f)) }
                    val startNs = withFrameNanos { it }
                    while (ceremonyElapsed < 6000L) {
                        ceremonyElapsed = ((withFrameNanos { it } - startNs) / 1_000_000L).coerceAtLeast(0L)
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!save.busy) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = !save.busy, decorFitsSystemWindows = false),
    ) {
        NativeWindowAppearance()
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (dark) 0.72f else 0.50f))
                .clickable(
                    enabled = !save.busy,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose,
                )
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .testTag("countdown-settlement-dialog")
                    .border(1.5.dp, pal.aura.copy(alpha = 0.72f))
                    .background(colors.background),
            ) {
                if (stage == "ceremony" && !ui.reduceMotion) {
                    Canvas(Modifier.matchParentSize()) {
                        drawTrophyCeremonyBackdrop(ceremonyElapsed, pal.aura, pal.rim)
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Header eyebrow + title
                    NativeText(
                        ui.text(if (stage == "ceremony") pal.label else "阶段结算"),
                        NativeTextRole.CAPTION,
                        color = pal.aura,
                        accent = true,
                    )
                    Text(
                        shown.title.ifBlank { ui.text("日期倒计时") },
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.onBackground,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NativeText(
                        "${shown.startDate.replace('-', '.')} — ${shown.endDate.replace('-', '.')}",
                        NativeTextRole.CAPTION,
                        color = colors.onSurfaceVariant,
                    )

                    // Trophy focal pedestal
                    Box(
                        Modifier
                            .size(if (stage == "ceremony") 148.dp else 96.dp)
                            .graphicsLayer {
                                val p = pedestalSpring.value
                                val scale = 0.62f + 0.38f * p
                                scaleX = scale
                                scaleY = scale
                                translationY = (1f - p) * 28.dp.toPx()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        PixelStageTrophy(
                            tier = shown.tier,
                            modifier = Modifier.fillMaxSize(),
                            shimmer = if (ui.reduceMotion) 0.5f else shimmer,
                            animated = stage == "ceremony" && !ui.reduceMotion,
                        )
                    }

                    if (stage == "ceremony" && replayTrophy == null) {
                        val trophyCount = workspace.countdownTrophies.size
                        NativeText(
                            ui.text("第 {0} 座阶段奖杯已收入陈列柜", trophyCount.coerceAtLeast(1)),
                            NativeTextRole.BODY,
                            color = pal.aura,
                            accent = true,
                        )
                    }

                    // Hairline Stage Ledger
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp, colors.outlineVariant)
                            .background(colors.surface.copy(alpha = 0.85f))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LedgerMetric(ui.text("阶段总投入"), formatStageDuration(shown.durationMs, ui), pal.aura, Modifier.weight(1f))
                            LedgerMetric(ui.text("完成轮次"), "${shown.completedRounds}", colors.onBackground, Modifier.weight(1f))
                        }
                        NativeSeparator()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LedgerMetric(ui.text("活跃日"), "${shown.activeDays}", colors.onBackground, Modifier.weight(1f))
                            LedgerMetric(ui.text("目标达成日"), "${shown.goalDays}", colors.onBackground, Modifier.weight(1f))
                        }
                        NativeSeparator()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LedgerMetric(
                                ui.text("落成建筑"),
                                ui.text("普通 {0} · 习惯 {1}", shown.buildingsCount, shown.habitBuildingsCount),
                                colors.onBackground,
                                Modifier.weight(1f),
                            )
                            LedgerMetric(
                                ui.text("最长单日"),
                                if (shown.longestDayDate != null) "${shown.longestDayDate!!.substring(5).replace('-', '.')} · ${formatStageDuration(shown.longestDayMs, ui)}" else "—",
                                colors.onBackground,
                                Modifier.weight(1f),
                            )
                        }
                        if (shown.highlights.isNotEmpty()) {
                            NativeSeparator()
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                NativeText(ui.text("代表建筑"), NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (name in shown.highlights) {
                                        Box(
                                            Modifier
                                                .border(1.dp, colors.outlineVariant)
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        ) {
                                            NativeText(name, NativeTextRole.CAPTION, color = colors.onBackground, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    NativeRequestError(save)
                    if (!detailsReady) {
                        NativeHistoryDetailsStatus(s, runtime)
                    }

                    if (stage == "summary") {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            NativeAction(
                                ui.text("暂不结算"),
                                onClose,
                                Modifier.weight(1f).fillMaxHeight(),
                                icon = "close",
                                primary = false,
                                enabled = !save.busy,
                            )
                            NativeAction(
                                ui.text("领取奖杯并结束"),
                                {
                                    save.submit { req ->
                                        runtime.dispatch(WorkspaceMutation.SettleCountdown(preview), req)
                                    }
                                },
                                Modifier.weight(1.4f).fillMaxHeight().testTag("claim-countdown-trophy"),
                                pending = save.busy,
                                enabled = !s.busy && detailsReady,
                                icon = "trophy",
                                primary = true,
                            )
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (replayTrophy == null) {
                                NativeAction(
                                    ui.text("开启新倒计时"),
                                    { onClose(); onSetNext() },
                                    Modifier.weight(1.25f).fillMaxHeight(),
                                    icon = "plus",
                                    primary = false,
                                )
                            }
                            NativeAction(
                                ui.text("关闭"),
                                onClose,
                                Modifier.weight(1f).fillMaxHeight(),
                                icon = "close",
                                primary = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun LedgerMetric(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        NativeText(label, NativeTextRole.CAPTION, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Trophy Cabinet sheet displaying all archived countdown stage trophies with replay ceremony. */
@Composable internal fun NativeCountdownTrophyCabinet(
    open: Boolean,
    s: WorkspaceUiState,
    runtime: WorkspaceActions,
    onClose: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val workspace = s.workspace ?: return
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    var selectedId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val trophies = remember(workspace.countdownTrophies) {
        workspace.countdownTrophies.sortedByDescending { it.settledAt }
    }
    val selected = selectedId?.let { id -> trophies.firstOrNull { it.id == id } }

    NativeSheet(Unit.takeIf { open }, { ui.text("倒计时奖杯柜") }, onClose, initiallyExpanded = true, contentSpacing = 12.dp) {
        if (trophies.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PixelStageTrophy("stone", Modifier.size(64.dp).graphicsLayer { alpha = 0.45f })
                NativeText(ui.text("暂无阶段奖杯"), NativeTextRole.SECTION, color = colors.onSurfaceVariant)
                Text(
                    ui.text("设定一个日期倒计时，到达目标日后即可结算并领取专属阶段奖杯。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            val totalDurationMs = trophies.sumOf { it.durationMs }
            val totalBuildings = trophies.sumOf { it.buildingsCount + it.habitBuildingsCount }
            val tierOrder = listOf("gold" to "金", "silver" to "银", "bronze" to "铜", "stone" to "石")
            val tierCounts = tierOrder.mapNotNull { (tier, shortLabel) ->
                val count = trophies.count { it.tier == tier }
                if (count > 0) Triple(tier, shortLabel, count) else null
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, colors.outlineVariant)
                    .background(colors.surface.copy(alpha = 0.85f))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("trophy-cabinet-summary"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    LedgerMetric(ui.text("累计奖杯"), "${trophies.size}", colors.primary, Modifier.weight(0.9f))
                    LedgerMetric(ui.text("阶段总投入"), formatStageDuration(totalDurationMs, ui), colors.onBackground, Modifier.weight(1.2f))
                    LedgerMetric(ui.text("落成建筑"), "${totalBuildings} ${ui.text("栋")}", colors.onBackground, Modifier.weight(0.9f))
                }
                if (tierCounts.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        for ((tier, shortLabel, count) in tierCounts) {
                            val pal = trophyPalette(tier, dark)
                            Row(
                                Modifier
                                    .border(1.dp, pal.aura.copy(alpha = 0.55f))
                                    .background(pal.base.copy(alpha = if (dark) 0.30f else 0.10f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                NativeText(ui.text(shortLabel), NativeTextRole.CAPTION, color = pal.aura, accent = true)
                                NativeText("×$count", NativeTextRole.CAPTION, color = colors.onBackground)
                            }
                        }
                    }
                }
            }
            trophies.forEachIndexed { idx, trophy ->
                if (idx > 0) NativeSeparator()
                val pal = trophyPalette(trophy.tier, dark)
                val interaction = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, interactionSource = interaction, indication = null) { selectedId = trophy.id }
                        .nativePressMotion(interaction)
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier.size(56.dp).border(1.dp, pal.aura.copy(alpha = 0.55f)).background(pal.base.copy(alpha = if (dark) 0.35f else 0.10f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        PixelStageTrophy(trophy.tier, Modifier.size(44.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(trophy.title.ifBlank { ui.text("日期倒计时") }, style = MaterialTheme.typography.bodyLarge, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            NativeText(ui.text(pal.label), NativeTextRole.CAPTION, color = pal.aura, accent = true)
                        }
                        NativeText("${trophy.startDate.replace('-', '.')} — ${trophy.endDate.replace('-', '.')}", NativeTextRole.CAPTION, color = colors.onSurfaceVariant)
                        NativeText(
                            "${formatStageDuration(trophy.durationMs, ui)} · ${ui.rounds(trophy.completedRounds)} · ${trophy.buildingsCount + trophy.habitBuildingsCount} ${ui.text("栋")}",
                            NativeTextRole.CAPTION,
                            color = colors.onBackground.copy(alpha = 0.85f),
                        )
                    }
                    PixelGlyph("chevron", Modifier.size(16.dp).graphicsLayer { rotationZ = -90f }, colors.onSurfaceVariant)
                }
            }
        }
    }

    selected?.let { trophy ->
        NativeCountdownSettlementDialog(
            countdown = null,
            replayTrophy = trophy,
            s = s,
            runtime = runtime,
            onClose = { selectedId = null },
        )
    }
}
