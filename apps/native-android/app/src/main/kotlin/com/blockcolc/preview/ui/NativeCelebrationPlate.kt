package com.blockcolc.preview.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.DailyTarget
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class CelebrationPlateStyle { BUILDING, GOAL, ACHIEVEMENT, FESTIVE }

internal const val ACHIEVEMENT_CELEBRATION_DURATION_MS = 3800L

internal fun plaqueDragAlpha(unfold: Float, dragPx: Float, swipeThresholdPx: Float): Float {
    val dragFactor = if (swipeThresholdPx > 0f) (1f + (dragPx / (swipeThresholdPx * 2.4f))).coerceIn(0.35f, 1f) else 1f
    return unfold.coerceIn(0f, 1f) * dragFactor
}

@Composable internal fun Modifier.dismissibleTopPlaque(
    unfold: Animatable<Float, AnimationVector1D>,
    dragOffset: Animatable<Float, AnimationVector1D>,
    dragEnabled: Boolean,
    clickEnabled: Boolean,
    onClick: () -> Unit,
    onSwipeDismiss: () -> Unit,
): Modifier {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val swipeThresholdPx = with(density) { 36.dp.toPx() }
    val maxDragPx = swipeThresholdPx * 2.8f
    val latestSwipeDismiss by rememberUpdatedState(onSwipeDismiss)
    return this
        .graphicsLayer {
            val drag = dragOffset.value
            translationY = drag
            alpha = plaqueDragAlpha(unfold.value, drag, swipeThresholdPx)
        }
        .clipToBounds()
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val shown = (placeable.height * unfold.value.coerceIn(0f, 1f)).roundToInt().coerceAtLeast(0)
            layout(placeable.width, shown) {
                placeable.place(0, shown - placeable.height)
            }
        }
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            enabled = clickEnabled,
            onClick = onClick,
        )
        .pointerInput(dragEnabled, swipeThresholdPx, maxDragPx) {
            if (!dragEnabled) return@pointerInput
            var dragY = 0f
            detectVerticalDragGestures(
                onDragStart = { dragY = dragOffset.value },
                onVerticalDrag = { _, dragAmount ->
                    dragY = (dragY + dragAmount).coerceIn(-maxDragPx, 0f)
                    val targetY = dragY
                    scope.launch { dragOffset.snapTo(targetY) }
                },
                onDragEnd = {
                    if (-dragY >= swipeThresholdPx) {
                        latestSwipeDismiss()
                    } else {
                        scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 520f)) }
                    }
                },
                onDragCancel = {
                    scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 520f)) }
                },
            )
        }
}

@Composable internal fun CelebrationTopPlate(
    minimal: Boolean,
    style: CelebrationPlateStyle,
    title: String,
    subtitle: String,
    glassTransparency: Int,
    active: Boolean,
    eyebrow: String? = null,
    detailLine: String? = null,
    sealLabel: String? = null,
    target: DailyTarget? = null,
    completionBadge: String? = null,
    actionLabel: String? = null,
    actionPending: Boolean = false,
    onAction: (() -> Unit)? = null,
    errorMessage: String? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    holidayEmblem: String? = null,
) {
    val ui = LocalNativeUi.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val backdrop = LocalNativeBackdrop.current
    val useGlass = minimal && backdrop != null && !ui.reduceTransparency
    val goal = style == CelebrationPlateStyle.GOAL
    val achievement = style == CelebrationPlateStyle.ACHIEVEMENT
    val festive = style == CelebrationPlateStyle.FESTIVE
    val phase = rememberGildedPhase((goal || achievement || festive) && active)

    @Composable fun plateContent(onGlass: Boolean) {
        val lightInk = if (onGlass) (LocalNativeGlassLightInk.current ?: dark) else dark
        val liveGlass = onGlass && LocalNativeGlassLive.current
        val accentInk = when {
            goal && onGlass -> gildedLiveGlassInk(lightInk, liveGlass)
            goal -> NativePalette.goalText(dark)
            achievement && onGlass -> NativePalette.achievementGlassInk(lightInk)
            achievement -> NativePalette.achievementInk(dark)
            festive && onGlass -> if (lightInk) Color(0xfff5c97a) else Color(0xffb84336)
            festive -> if (dark) Color(0xfff0b86e) else Color(0xffb34134)
            onGlass -> if (lightInk) Color(0xff84e0a8) else Color(0xff256244)
            else -> colors.primary
        }
        val frameBorder = when {
            goal && onGlass -> NativePalette.goalGlassBorder(lightInk)
            goal -> NativePalette.goalBorder(dark)
            achievement && onGlass -> NativePalette.achievementGlassBorder(lightInk)
            achievement -> NativePalette.achievementBorder(dark)
            festive && onGlass -> if (lightInk) Color(0x88f5c97a) else Color(0x66b84336)
            festive -> if (dark) Color(0x70e8b366) else Color(0x55b34134)
            onGlass -> if (lightInk) Color(0x52ffffff) else Color(0x44151715)
            else -> colors.outlineVariant
        }
        val bracketColor = when {
            goal -> if (onGlass && lightInk) NativePalette.goalGoldBright(true) else NativePalette.goalGoldDeep(dark)
            achievement -> if (onGlass && lightInk) NativePalette.achievementBright(true) else NativePalette.achievementDeep(dark)
            festive -> if (onGlass && lightInk) Color(0xfff5c97a) else if (dark) Color(0xffdf6d5a) else Color(0xffb84336)
            else -> accentInk
        }
        val starStudColor = if (onGlass && lightInk) NativePalette.goalGoldBright(true) else NativePalette.goalGoldDeep(dark)
        val badgeBg = when {
            goal && onGlass -> NativePalette.goalGlassTint(lightInk)
            goal -> NativePalette.goalTint(dark)
            achievement && onGlass -> NativePalette.achievementGlassTint(lightInk)
            achievement -> NativePalette.achievementTint(dark)
            festive && onGlass -> if (lightInk) Color(0x2cf5c97a) else Color(0x1cb84336)
            festive -> if (dark) Color(0x28e8a85e) else Color(0x16c84b3c)
            onGlass -> accentInk.copy(alpha = if (lightInk) 0.16f else 0.10f)
            else -> colors.primary.copy(alpha = if (dark) 0.16f else 0.10f)
        }
        val primaryInk = if (onGlass) LocalContentColor.current else colors.onBackground
        val secondaryInk = if (onGlass) LocalContentColor.current.copy(alpha = 0.78f) else colors.onSurfaceVariant
        val errorInk = if (onGlass && lightInk) Color(0xffffb4ab) else colors.error

        Box(Modifier.fillMaxWidth().border(1.dp, frameBorder)) {
            Canvas(Modifier.matchParentSize()) {
                val len = (if (achievement) 6.dp else 5.dp).toPx()
                val t = 1.5.dp.toPx()
                val col = bracketColor.copy(alpha = 0.88f)
                drawRect(col, Offset.Zero, Size(len, t))
                drawRect(col, Offset.Zero, Size(t, len))
                drawRect(col, Offset(size.width - len, 0f), Size(len, t))
                drawRect(col, Offset(size.width - t, 0f), Size(t, len))
                drawRect(col, Offset(0f, size.height - t), Size(len, t))
                drawRect(col, Offset(0f, size.height - len), Size(t, len))
                drawRect(col, Offset(size.width - len, size.height - t), Size(len, t))
                drawRect(col, Offset(size.width - t, size.height - len), Size(t, len))
                if (achievement) {
                    val inset = 3.5.dp.toPx()
                    val stud = 2.dp.toPx()
                    val studAlpha = if (!ui.reduceMotion && active) 0.45f + 0.45f * gildedPulse(phase.value) else 0.72f
                    val studPaint = starStudColor.copy(alpha = studAlpha)
                    drawRect(studPaint, Offset(inset, inset), Size(stud, stud))
                    drawRect(studPaint, Offset(size.width - inset - stud, inset), Size(stud, stud))
                    drawRect(studPaint, Offset(inset, size.height - inset - stud), Size(stud, stud))
                    drawRect(studPaint, Offset(size.width - inset - stud, size.height - inset - stud), Size(stud, stud))
                    val halfW = size.width * 0.5f
                    val sweepFrac = if (!ui.reduceMotion && active) gildedSweepFraction(phase.value) else 0.55f
                    if (sweepFrac != null) {
                        val reach = (halfW * 0.18f + halfW * 0.82f * sweepFrac).coerceAtLeast(1f)
                        val crestAlpha = if (!ui.reduceMotion && active) (sin(sweepFrac * PI).toFloat().coerceIn(0f, 1f) * 0.78f) else 0.32f
                        val rimPeak = if (dark || lightInk) Color(0xffedf6fc) else NativePalette.achievementInk(false)
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    rimPeak.copy(alpha = crestAlpha),
                                    NativePalette.goalGoldBright(dark).copy(alpha = crestAlpha),
                                    rimPeak.copy(alpha = crestAlpha),
                                    Color.Transparent,
                                ),
                                startX = halfW - reach,
                                endX = halfW + reach,
                            ),
                            topLeft = Offset.Zero,
                            size = Size(size.width, t),
                        )
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .background(badgeBg)
                            .border(1.dp, accentInk.copy(alpha = 0.56f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (festive && holidayEmblem != null) {
                            NativeHolidayPixelIcon(holidayEmblem, Modifier.size(22.dp), gentleTwinkle = !ui.reduceMotion && active)
                        } else if (achievement) {
                            Canvas(Modifier.matchParentSize()) {
                                val dot = 1.5.dp.toPx()
                                val pad = 2.5.dp.toPx()
                                val pulseA = if (!ui.reduceMotion && active) gildedPulse(phase.value) else 0.65f
                                val pulseB = 1f - pulseA * 0.65f
                                val cA = starStudColor.copy(alpha = 0.28f + 0.62f * pulseA)
                                val cB = accentInk.copy(alpha = 0.28f + 0.55f * pulseB)
                                drawRect(cA, Offset(pad, pad), Size(dot, dot))
                                drawRect(cA, Offset(size.width - pad - dot, size.height - pad - dot), Size(dot, dot))
                                drawRect(cB, Offset(size.width - pad - dot, pad), Size(dot, dot))
                                drawRect(cB, Offset(pad, size.height - pad - dot), Size(dot, dot))
                            }
                            PixelGlyph("trophy", Modifier.size(18.dp), accentInk)
                        } else if (goal) {
                            PixelSparkleGlyph(Modifier.size(18.dp), accentInk, phase.value, !ui.reduceMotion)
                        } else {
                            PixelGlyph("cube", Modifier.size(18.dp), accentInk)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (eyebrow != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    eyebrow,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accentInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (sealLabel != null) {
                                    Box(
                                        Modifier
                                            .background(badgeBg)
                                            .border(1.dp, accentInk.copy(alpha = 0.45f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text(sealLabel, style = MaterialTheme.typography.labelSmall, color = accentInk, maxLines = 1)
                                    }
                                }
                            }
                        }
                        if (goal) {
                            val brush = gildedTextBrush(
                                phase.value,
                                dark,
                                onGlass = onGlass,
                                lightGlassInk = lightInk,
                                animated = !ui.reduceMotion,
                                widthPx = 420f,
                                liveGlass = liveGlass,
                            )
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    brush = brush,
                                    shadow = gildedTextShadow(onGlass, lightInk, liveGlass),
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium,
                                color = primaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (subtitle.isNotEmpty()) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryInk,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (detailLine != null) {
                            Row(
                                modifier = Modifier.padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Canvas(Modifier.size(6.dp)) {
                                    val c = size.minDimension / 2f
                                    val p = size.minDimension / 3f
                                    drawRect(starStudColor, Offset(c - p * 0.5f, 0f), Size(p, size.minDimension))
                                    drawRect(starStudColor, Offset(0f, c - p * 0.5f), Size(size.minDimension, p))
                                }
                                Text(
                                    detailLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accentInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (goal && target != null && target.target > 0) {
                        GildedGoalSeal(
                            label = ui.text("{0} / {1} 轮", target.completed, target.target),
                            dark = dark,
                            onGlass = onGlass,
                            lightGlassInk = lightInk,
                            phase = phase.value,
                            animated = !ui.reduceMotion,
                        )
                    } else if (actionLabel != null && onAction != null) {
                        Box(
                            Modifier
                                .border(1.dp, accentInk.copy(alpha = 0.72f))
                                .background(badgeBg)
                                .clickable(enabled = !actionPending, role = Role.Button, onClick = onAction)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (actionPending) NativeBusy(Modifier.size(14.dp))
                            else NativeText(actionLabel, NativeTextRole.CAPTION, color = accentInk, accent = true, maxLines = 1)
                        }
                    } else if (completionBadge != null) {
                        NativeText(completionBadge, NativeTextRole.CAPTION, color = accentInk, accent = true)
                    }
                }
                if (goal && target != null && target.target > 0) {
                    FormalProgress(
                        value = target.completed,
                        max = target.target,
                        segments = target.target.coerceIn(1, 20),
                        height = 3.dp,
                        fill = if (onGlass && lightInk) NativePalette.goalGold(true) else NativePalette.goalGoldDeep(dark),
                        gilded = true,
                    )
                }
                if (errorMessage != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(errorMessage, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = errorInk)
                        if (secondaryActionLabel != null && onSecondaryAction != null && !actionPending) {
                            Box(
                                Modifier
                                    .border(1.dp, frameBorder)
                                    .clickable(role = Role.Button, onClick = onSecondaryAction)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                NativeText(secondaryActionLabel, NativeTextRole.CAPTION, color = secondaryInk, accent = true, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }

    if (useGlass) {
        NativeGlass(
            transparency = glassTransparency,
            modifier = Modifier.fillMaxWidth(),
            weatherEnabled = false,
            gpuSampling = true,
            goalReached = false,
        ) {
            plateContent(onGlass = true)
        }
    } else {
        val paperSurface = if (dark) colors.surfaceContainer else colors.surface
        Box(
            Modifier
                .fillMaxWidth()
                .shadow(elevation = 6.dp)
                .background(paperSurface),
        ) {
            plateContent(onGlass = false)
        }
    }
}
