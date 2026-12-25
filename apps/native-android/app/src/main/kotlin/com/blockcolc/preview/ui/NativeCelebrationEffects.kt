package com.blockcolc.preview.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.CelebrationBurst
import com.blockcolc.presentation.CelebrationFrames
import com.blockcolc.presentation.CelebrationKind
import com.blockcolc.presentation.CelebrationTimeline
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private data class StarburstSpec(
    val delaySec: Double,
    val cx: Float,
    val cy: Float,
    val radiusDp: Float,
    val rays: Int,
    val innerRays: Int,
    val primaryColor: Int,
    val secondaryColor: Int,
    val innerColor: Int,
    val rotOffset: Double,
)

private val ACHIEVEMENT_STARBURSTS = listOf(
    StarburstSpec(0.04, 0.24f, 0.27f, 118f, 18, 10, 0, 2, 3, 0.15),
    StarburstSpec(0.36, 0.76f, 0.24f, 110f, 16, 10, 1, 5, 4, 0.42),
    StarburstSpec(0.72, 0.50f, 0.36f, 142f, 22, 12, 1, 3, 5, 0.08),
    StarburstSpec(1.18, 0.33f, 0.43f, 78f, 12, 0, 3, 5, 3, 0.28),
    StarburstSpec(1.44, 0.69f, 0.40f, 74f, 12, 0, 0, 4, 2, 0.55),
)

private val DARK_FIREWORKS_PALETTE = listOf(
    Color(0xff5b99bf), // deep celadon azure
    Color(0xff8bc8ec), // bright sky porcelain
    Color(0xffcde8f8), // pale ice starlight
    Color(0xffe6d8b3), // matte champagne gold
    Color(0xffe0a184), // muted terracotta copper
    Color(0xfffaf7ee), // crisp ivory spark
)

private val LIGHT_FIREWORKS_PALETTE = listOf(
    Color(0xff2b5978), // kiln porcelain indigo
    Color(0xff4680a6), // glazed slate blue
    Color(0xff84b8d8), // morning azure tint
    Color(0xffb89c5e), // antique champagne bronze
    Color(0xffc97d5e), // muted terracotta rose
    Color(0xfff7f3e8), // gallery ivory glint
)

/** Distinct crisp voxel starburst fireworks + expanding pixel diamond halo rings
 * + floating 4-point constellation glints for Achievement unlocks. */
private fun DrawScope.drawAchievementFireworks(elapsedMs: Long, dark: Boolean) {
    if (elapsedMs < 0L || elapsedMs > ACHIEVEMENT_CELEBRATION_DURATION_MS || size.width <= 0f || size.height <= 0f) return
    val palette = if (dark) DARK_FIREWORKS_PALETTE else LIGHT_FIREWORKS_PALETTE
    val d = density
    val unit = maxOf(1f, floor(d))
    fun snap(v: Float) = floor(v / unit) * unit
    fun pixelSquare(cx: Float, cy: Float, sideDp: Float, color: Color, alpha: Float) {
        if (alpha <= 0.02f) return
        val s = maxOf(unit, snap(sideDp * d))
        val half = s * 0.5f
        val x = snap(cx - half)
        val y = snap(cy - half)
        if (x + s < 0f || x > size.width || y + s < 0f || y > size.height) return
        drawRect(color.copy(alpha = alpha.coerceIn(0f, 1f)), Offset(x, y), Size(s, s))
    }
    fun pixelCross(cx: Float, cy: Float, armDp: Float, thickDp: Float, color: Color, alpha: Float) {
        if (alpha <= 0.02f) return
        val arm = maxOf(unit * 2f, snap(armDp * d))
        val th = maxOf(unit, snap(thickDp * d))
        val col = color.copy(alpha = alpha.coerceIn(0f, 1f))
        drawRect(col, Offset(snap(cx - th * 0.5f), snap(cy - arm)), Size(th, arm * 2f))
        drawRect(col, Offset(snap(cx - arm), snap(cy - th * 0.5f)), Size(arm * 2f, th))
    }

    val sec = elapsedMs / 1000.0
    val scaleFit = (minOf(size.width, size.height) / (390f * d)).coerceIn(0.68f, 1.25f)

    // 1. Staggered radial voxel starburst shells with drag, comet trails & diamond halo rings
    ACHIEVEMENT_STARBURSTS.forEachIndexed { burstIdx, spec ->
        val dt = sec - spec.delaySec
        if (dt < 0.0 || dt > 2.18) return@forEachIndexed
        val ox = size.width * spec.cx
        val oy = size.height * spec.cy
        val maxR = spec.radiusDp * scaleFit * d

        if (dt < 0.24) {
            val fp = (dt / 0.24).toFloat()
            val flashArm = (15f * (1f - fp * 0.65f)) * scaleFit
            val flashAlpha = (1f - fp).pow(1.4f) * 0.92f
            pixelCross(ox, oy, flashArm, 2.4f, palette[5], flashAlpha)
            pixelSquare(ox, oy, 5.5f * (1f - fp * 0.4f), palette[spec.innerColor], flashAlpha)
        }

        if (dt < 0.74) {
            val rp = (dt / 0.74).toFloat()
            val ease = 1f - (1f - rp).pow(3f)
            val ringR = maxR * (0.16f + 0.78f * ease)
            val ringAlpha = (1f - rp).pow(1.5f) * 0.78f
            val ticks = if (spec.rays >= 18) 24 else 16
            val ringCol = palette[spec.primaryColor]
            for (k in 0 until ticks) {
                val u = k.toFloat() / ticks.toFloat() * 4f
                val side = u.toInt().coerceIn(0, 3)
                val f = u - side
                val dx = when (side) { 0 -> f; 1 -> 1f - f; 2 -> -f; else -> f - 1f }
                val dy = when (side) { 0 -> f - 1f; 1 -> f; 2 -> 1f - f; else -> -f }
                pixelSquare(ox + dx * ringR, oy + dy * ringR, if (k % 2 == 0) 3.4f else 2.5f, if (k % 4 == 0) palette[5] else ringCol, ringAlpha)
            }
        }

        val baseFade = when {
            dt < 0.12 -> (dt / 0.12).toFloat()
            dt < 1.05 -> 1f
            else -> (1.0 - (dt - 1.05) / 1.08).toFloat().coerceIn(0f, 1f).pow(1.45f)
        }
        val stepAngle = 2.0 * PI / spec.rays
        for (i in 0 until spec.rays) {
            val hash = ((i * 19 + burstIdx * 31 + 7) % 13) / 12.0
            val angle = spec.rotOffset + i * stepAngle + (hash - 0.5) * 0.09
            val speedScale = (0.84 + hash * 0.30).toFloat()
            val ca = cos(angle).toFloat()
            val sa = sin(angle).toFloat()
            val col = palette[if (i % 3 == 0) spec.secondaryColor else spec.primaryColor]
            val twinkle = if (dt > 0.92) (0.58 + 0.42 * cos(dt * 18.0 + i * 2.3 + burstIdx)).toFloat() else 1f
            val headAlpha = baseFade * twinkle

            for (step in 3 downTo 1) {
                val td = dt - step * 0.052
                if (td <= 0.0) continue
                val tDrag = (1.0 - exp(-2.85 * td)).toFloat()
                val tGrav = (32.0 * td * td).toFloat() * d
                val tx = ox + ca * maxR * speedScale * tDrag
                val ty = oy + sa * maxR * speedScale * tDrag + tGrav
                val tSize = when (step) { 1 -> 3.2f; 2 -> 2.3f; else -> 1.6f }
                val tAlpha = headAlpha * (0.52f - step * 0.13f)
                pixelSquare(tx, ty, tSize, col, tAlpha)
            }
            val drag = (1.0 - exp(-2.85 * dt)).toFloat()
            val grav = (32.0 * dt * dt).toFloat() * d
            val hx = ox + ca * maxR * speedScale * drag
            val hy = oy + sa * maxR * speedScale * drag + grav
            val headSize = if (i % 4 == 0) 5.6f else 4.5f
            pixelSquare(hx, hy, headSize, col, headAlpha)
            if (dt < 0.78 && i % 3 == 0) {
                pixelSquare(hx, hy, 2.5f, palette[5], headAlpha * 0.86f)
            }
        }

        if (spec.innerRays > 0 && dt < 1.68) {
            val iFade = when {
                dt < 0.10 -> (dt / 0.10).toFloat()
                dt < 0.78 -> 1f
                else -> (1.0 - (dt - 0.78) / 0.90).toFloat().coerceIn(0f, 1f).pow(1.4f)
            }
            val iStep = 2.0 * PI / spec.innerRays
            val iMaxR = maxR * 0.54f
            val iDrag = (1.0 - exp(-3.45 * dt)).toFloat()
            val iGrav = (22.0 * dt * dt).toFloat() * d
            for (j in 0 until spec.innerRays) {
                val ang = spec.rotOffset + iStep * (j + 0.5)
                val jitter = 0.90f + ((j * 11 + burstIdx * 5) % 7) / 35f
                val ix = ox + cos(ang).toFloat() * iMaxR * jitter * iDrag
                val iy = oy + sin(ang).toFloat() * iMaxR * jitter * iDrag + iGrav
                val tw = (0.65 + 0.35 * sin(dt * 22.0 + j * 1.9)).toFloat()
                pixelSquare(ix, iy, if (j % 2 == 0) 3.4f else 2.6f, palette[if (j % 3 == 0) 5 else spec.innerColor], iFade * tw)
            }
        }
    }

    // 2. Floating 4-point pixel constellation glints gently drifting upward
    for (g in 0 until 18) {
        val seedA = ((g * 48271 + 1013) % 9973) / 9973.0f
        val seedB = ((g * 16807 + 5381) % 9973) / 9973.0f
        val startSec = 0.18 + seedA * 1.75
        val life = 1.35 + (g % 3) * 0.22
        val gt = sec - startSec
        if (gt < 0.0 || gt > life) continue
        val norm = (gt / life).toFloat()
        val env = sin(norm * PI).toFloat().coerceIn(0f, 1f)
        val blink = 0.55f + 0.45f * abs(cos(norm * PI * 2.5)).toFloat()
        val gx = size.width * (0.08f + seedB * 0.84f)
        val gy = size.height * (0.14f + ((g * 29 + 13) % 41) / 100f) - (14f * norm * d)
        val arm = (4.5f + (g % 3) * 1.8f) * scaleFit * (0.7f + 0.3f * env)
        val col = palette[when (g % 4) { 0 -> 3; 1 -> 1; 2 -> 5; else -> 0 }]
        pixelCross(gx, gy, arm, 1.7f, col, env * blink * 0.82f)
    }
}

@Composable internal fun NativeCelebrationBurst(
    burst: CelebrationBurst,
    active: Boolean,
    banner: Boolean = true,
    minimal: Boolean = false,
    glassTransparency: Int = 100,
    timeline: CelebrationTimeline = remember(burst.serial) { CelebrationTimeline() },
    elapsedState: MutableLongState = remember(burst.serial) { mutableLongStateOf(0L) },
    onInspectReward: ((String) -> Unit)? = null,
    onFinished: () -> Unit,
) {
    val ui = LocalNativeUi.current
    val kind = burst.kind
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val isGoal = kind == CelebrationKind.GOAL || kind == CelebrationKind.GOAL_PREVIEW
    val isAchievement = kind == CelebrationKind.ACHIEVEMENT || kind == CelebrationKind.ACHIEVEMENT_PREVIEW
    val isBirthday = kind == CelebrationKind.BIRTHDAY
    val isHoliday = kind == CelebrationKind.HOLIDAY || kind == CelebrationKind.HOLIDAY_PREVIEW
    val isFestive = isBirthday || isHoliday
    val festiveHolidayId = if (isBirthday) "birthday" else (burst.holidayId ?: "christmas")
    val festiveEmblem = if (isFestive) com.blockcolc.presentation.HolidayEmblems.primaryEmblem(festiveHolidayId) else null
    val festiveHolidayName = if (isHoliday) com.blockcolc.presentation.HolidayEmblems.name(festiveHolidayId)?.let(ui::text) else null
    val festiveBuildingName = if (isFestive) com.blockcolc.presentation.HolidayEmblems.buildingName(festiveHolidayId)?.let(ui::text) else null
    val confettiDuration = when {
        ui.reduceMotion -> if (isAchievement || isFestive) 1500L else 1200L
        isAchievement -> ACHIEVEMENT_CELEBRATION_DURATION_MS
        isFestive -> 4200L
        else -> CelebrationFrames.DURATION_MS.toLong()
    }
    val showTopBanner = banner && kind != CelebrationKind.ACHIEVEMENT
    val exitDuration = if (showTopBanner && !ui.reduceMotion) 300L else 0L
    val totalDuration = confettiDuration + exitDuration
    var sounded by remember(burst.serial) { mutableStateOf(false) }
    var dismissedEarly by remember(burst.serial) { mutableStateOf(false) }
    val dragOffset = remember(burst.serial) { Animatable(0f) }
    val manualUnfold = remember(burst.serial) { Animatable(1f) }
    val view = androidx.compose.ui.platform.LocalView.current
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(burst.serial, active) {
        if (active && !sounded && banner && kind in setOf(
                CelebrationKind.BUILDING,
                CelebrationKind.GOAL,
                CelebrationKind.BIRTHDAY,
                CelebrationKind.HOLIDAY,
                CelebrationKind.HOLIDAY_PREVIEW,
                CelebrationKind.ACHIEVEMENT,
                CelebrationKind.ACHIEVEMENT_PREVIEW,
            )
        ) {
            sounded = true
            NativeHaptics.confirm(view)
            when {
                isAchievement -> NativeTactileAudio.achievementChime(context)
                isFestive -> NativeTactileAudio.festiveChime(context)
                isGoal -> NativeTactileAudio.goalChime(context)
                else -> NativeTactileAudio.chime(context)
            }
        }
    }
    LaunchedEffect(dismissedEarly, ui.reduceMotion) {
        if (dismissedEarly) {
            if (!ui.reduceMotion) manualUnfold.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
            finish()
        }
    }
    LaunchedEffect(active, totalDuration, ui.reduceMotion, dismissedEarly) {
        if (active && !dismissedEarly) {
            if (ui.reduceMotion) {
                val remaining = (totalDuration - elapsedState.longValue).coerceAtLeast(0L)
                if (remaining > 0L) delay(remaining)
                elapsedState.longValue = totalDuration
                finish()
            } else {
                try {
                    while (elapsedState.longValue < totalDuration) withFrameNanos { elapsedState.longValue = timeline.frame(it) }
                    finish()
                } finally {
                    timeline.pause()
                }
            }
        }
    }
    if (!active) return
    val announcement = when (kind) {
        CelebrationKind.BIRTHDAY -> ui.text("生日快乐！小蛋糕已送到聚落。")
        CelebrationKind.HOLIDAY, CelebrationKind.HOLIDAY_PREVIEW ->
            if (festiveHolidayName != null) ui.text("{0}快乐！", festiveHolidayName) else ui.text("节日快乐！")
        CelebrationKind.BUILDING -> ui.text("建筑落成！")
        CelebrationKind.GOAL -> ui.text("今日目标达成！")
        CelebrationKind.ACHIEVEMENT, CelebrationKind.ACHIEVEMENT_PREVIEW -> ui.text("新的成就！")
        else -> ui.text("彩纸预览")
    }
    val subtitle = when (kind) {
        CelebrationKind.BIRTHDAY -> ui.text("一份温暖的小蛋糕已送达")
        CelebrationKind.HOLIDAY ->
            if (festiveBuildingName != null) ui.text("节日建筑「{0}」已入驻聚落", festiveBuildingName)
            else ui.text("专属节日建筑已入驻聚落")
        CelebrationKind.HOLIDAY_PREVIEW ->
            if (festiveBuildingName != null) ui.text("节日礼卡预览 ·「{0}」", festiveBuildingName)
            else ui.text("节日礼卡与礼花预览")
        CelebrationKind.BUILDING -> ui.text("已在聚落留下完整建筑记录")
        CelebrationKind.GOAL -> ui.text("今日专注节律圆满达成")
        CelebrationKind.ACHIEVEMENT -> ui.text("新陈设已自动摆放入书房")
        CelebrationKind.ACHIEVEMENT_PREVIEW -> ui.text("成就解锁 · 星印烟花预览")
        else -> ui.text("体素庆祝效果预览")
    }
    val safeTopInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).union(WindowInsets.waterfall)
    val showParticles by remember(ui.reduceMotion, confettiDuration) {
        derivedStateOf { !ui.reduceMotion && elapsedState.longValue <= confettiDuration }
    }
    val enterEasing = remember { CubicBezierEasing(0.16f, 1f, 0.3f, 1f) }
    fun currentReveal(): Float {
        val base = if (ui.reduceMotion) 1f else {
            val t = elapsedState.longValue
            when {
                t < 360L -> enterEasing.transform((t / 360f).coerceIn(0f, 1f))
                t > confettiDuration -> 1f - FastOutSlowInEasing.transform(((t - confettiDuration) / exitDuration.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f))
                else -> 1f
            }
        }
        return (base * manualUnfold.value).coerceIn(0f, 1f)
    }
    Box(Modifier.fillMaxSize().semantics { contentDescription = announcement; liveRegion = LiveRegionMode.Polite }) {
        if (showParticles) {
            if (isAchievement) {
                Canvas(Modifier.fillMaxSize().testTag("achievement-fireworks-canvas")) {
                    drawAchievementFireworks(elapsedState.longValue, dark)
                }
            } else {
                val confettiColors = remember(isGoal, isFestive) {
                    when {
                        isFestive -> listOf(0xffd9584aL, 0xfff0c45cL, 0xff4f9468L, 0xfffaf3e3L, 0xffe48f4dL, 0xff8ec5d6L).map(::Color)
                        isGoal -> listOf(0xffdccba0L, 0xffeadec0L, 0xffb59f68L, 0xff6fce96L, 0xff256244L, 0xfffaf6e8L).map(::Color)
                        else -> listOf(0xff256244L, 0xff6fce96L, 0xffdccba0L, 0xffd46b5cL, 0xff73b2c8L, 0xfff6f5f1L).map(::Color)
                    }
                }
                val frameKind = if (isFestive) CelebrationKind.BUILDING else kind
                Canvas(Modifier.fillMaxSize()) {
                    CelebrationFrames.frame(frameKind, elapsedState.longValue, size.width / density, size.height / density).forEach { pixel ->
                        val w = if (pixel.turn % 2 == 0) pixel.width else pixel.height
                        val h = if (pixel.turn % 2 == 0) pixel.height else pixel.width
                        drawRect(confettiColors[pixel.color], Offset(pixel.x * density, pixel.y * density), Size(w * density, h * density))
                    }
                }
            }
        }
        if (showTopBanner) {
            val targetId = burst.rewardTargetId?.takeIf { isFestive && !burst.preview && onInspectReward != null }
            val revealUnfold = remember(burst.serial) { Animatable(1f) }
            val currentRevealValue = currentReveal()
            val topModifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(safeTopInsets)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .testTag(if (isFestive) "festive-celebration-plaque" else "burst-celebration-plaque")
                .let { base ->
                    if (isFestive) {
                        base.dismissibleTopPlaque(
                            unfold = revealUnfold,
                            dragOffset = dragOffset,
                            dragEnabled = !dismissedEarly,
                            clickEnabled = !dismissedEarly,
                            onClick = { dismissedEarly = true },
                            onSwipeDismiss = { dismissedEarly = true },
                        )
                    } else base
                }
                .graphicsLayer { alpha = currentRevealValue }
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val shown = (placeable.height * currentRevealValue).roundToInt().coerceAtLeast(0)
                    layout(placeable.width, shown) {
                        placeable.place(0, shown - placeable.height)
                    }
                }
            Box(topModifier) {
                CelebrationTopPlate(
                    minimal = minimal,
                    style = when {
                        isAchievement -> CelebrationPlateStyle.ACHIEVEMENT
                        isFestive -> CelebrationPlateStyle.FESTIVE
                        isGoal -> CelebrationPlateStyle.GOAL
                        else -> CelebrationPlateStyle.BUILDING
                    },
                    eyebrow = when {
                        isAchievement -> ui.text("新的成就")
                        isBirthday -> ui.text("生辰纪念")
                        isHoliday -> ui.text("节日限定")
                        else -> null
                    },
                    title = if (isAchievement) ui.text("新的成就！") else announcement,
                    subtitle = subtitle,
                    glassTransparency = glassTransparency,
                    active = active,
                    holidayEmblem = festiveEmblem,
                    actionLabel = if (targetId != null) ui.text("前往查看") else null,
                    onAction = if (targetId != null) {
                        {
                            dismissedEarly = true
                            onInspectReward?.invoke(targetId)
                        }
                    } else null,
                )
            }
        }
    }
}
