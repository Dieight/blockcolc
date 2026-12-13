package com.blockcolc.preview.world

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.core.content.res.ResourcesCompat
import com.blockcolc.preview.R
import com.blockcolc.world.*
import kotlin.math.min
import kotlin.math.roundToInt

/** A departing name is only ink. It has no action and never receives a
 * different building's coordinates, title or progress during the flight. */
private class LastVisibleCaption {
    var layout: WorldScreenLayout? = null
    var opacity: Float = 0f
}

private class DrawnCaption {
    var target: WorldInterfaceTarget? = null
    var reveal: Int = 0
}

/** The last measured frame is shared by drawing, physical touch and the accessibility tree.
 * Only the exhibit caption reads the camera. The opening and the live clock use the same face. */
@Composable internal fun WorldScreenInk(
    scene: WorldInterfaceScene, controls: WorldInterfaceControls?, style: String, opening: Boolean, enabled: Boolean,
    earlyClock: Boolean, clockAction: (String) -> Unit
) {
    var horizon by remember(controls) { mutableStateOf(WorldHorizon()) }
    DisposableEffect(controls) {
        controls?.observeHorizon { horizon = it }
        onDispose { controls?.observeHorizon(null); controls?.presentScreen(null) }
    }
    val showStart = scene.objects.any { it.id == "timer/start" }
    val reduced = com.blockcolc.preview.ui.LocalNativeUi.current.reduceMotion
    val reveal = remember(showStart, reduced) { Animatable(if (!showStart || reduced) 1f else 0f) }
    LaunchedEffect(reveal) {
        if (reveal.value < 1f) reveal.animateTo(1f, tween(190))
    }
    val context = LocalContext.current
    val font = remember(context, style) {
        if (style == "pixel") ResourcesCompat.getFont(context, R.font.fusion_pixel_12px_zh_hans) else null
    }
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    val gestures = WindowInsets.systemGestures
    val direction = LocalLayoutDirection.current
    val lettering = remember(font, density) { ScreenLettering(font, density.density, density.fontScale) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = WorldSafeArea(constraints.maxWidth, constraints.maxHeight, density.density,
            insets.getLeft(density, direction), insets.getTop(density),
            insets.getRight(density, direction), insets.getBottom(density), density.fontScale,
            WorldGestureEdges(gestures.getLeft(density, direction), gestures.getTop(density),
                gestures.getRight(density, direction), gestures.getBottom(density)))
        val prior = remember(viewport, scene.shot, scene.buildingId) { DrawnCaption() }
        val layout = remember(scene, viewport, horizon) {
            WorldScreenLayout.arrange(scene, viewport, horizon, prior.target)
        }
        val label = layout.caption
        val drawn = remember(viewport, reduced) { LastVisibleCaption() }
        val departing = remember(drawn, label == null) {
            if (reduced || label != null) null else drawn.layout
        }
        val retire = remember(departing) { Animatable(if (departing == null) 0f else drawn.opacity) }
        LaunchedEffect(retire) {
            if (retire.value > 0f) retire.animateTo(0f, tween(195, easing = FastOutLinearInEasing))
        }
        val episode = remember(prior, layout) {
            if (label != null && !layout.continuesCaption(prior.target)) prior.reveal + 1 else prior.reveal
        }
        val fade = remember(prior, episode, reduced) { Animatable(if (label == null || reduced) 1f else 0f) }
        LaunchedEffect(fade) {
            if (fade.value < 1f) fade.animateTo(1f, tween(180))
        }
        // Observe the threshold in composition. Reading only inside SideEffect would
        // leave the settled caption untappable until the next, unrelated camera frame.
        val readable = remember(fade) { derivedStateOf { fade.value >= .3f } }.value
        SideEffect {
            prior.target = label
            prior.reveal = episode
            controls?.presentScreen(when {
                !enabled -> null
                label != null && (!readable || layout.captionOpacity < .3f) ->
                    layout.copy(targets = layout.targets - label)
                else -> layout
            })
        }
        Canvas(Modifier.fillMaxSize()) {
            val visible = if (label == null || fade.value == 1f) layout
                else layout.copy(captionOpacity = layout.captionOpacity * fade.value)
            drawIntoCanvas {
                val native = it.nativeCanvas
                lettering.paint(native, visible, opening, reveal.value)
                if (!reduced && label != null) {
                    // Remember only the frame actually drawn, including a partially
                    // interrupted fade-in. Never brighten it again on reversal.
                    drawn.layout = layout
                    drawn.opacity = visible.captionOpacity
                } else if (departing != null && retire.value > 0f && !opening) {
                    lettering.departure(native, departing, layout, retire.value)
                }
            }
        }
        val room = scene.site == WorldInterfaceSite.STUDY && scene.shot == WorldInterfaceShot.STANDARD
        ImmediateScreenTargets(layout, earlyClock, room, enabled, clockAction)
    }
}

/** The clock during launch and the study's exit do not depend on a presented mesh.
 * A contact begun on the opening frame retains its down point until UP. */
@Composable private fun ImmediateScreenTargets(
    layout: WorldScreenLayout, earlyClock: Boolean, room: Boolean,
    surfaceInput: Boolean, action: (String) -> Unit
) {
    val enabled = earlyClock || room
    var held by remember { mutableStateOf<String?>(null) }
    val current by rememberUpdatedState(layout)
    val dispatch by rememberUpdatedState(action)
    val opening by rememberUpdatedState(enabled)
    if (!enabled && held == null) return
    val density = LocalDensity.current
    val targets = if (room) layout.targets.filter { it.id == "gesture/back" }
        else layout.openingClockTargets().filter { enabled || held == it.id }
    for (target in targets) key(target.id) {
        val latest by rememberUpdatedState(target)
        Box(Modifier.absoluteOffset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
            .size(with(density) { (target.right - target.left).toDp() }, with(density) { (target.bottom - target.top).toDp() })
            // Once live, the surface already exposes this exact virtual button.
            .then(if (surfaceInput) Modifier else Modifier.semantics {
                contentDescription = target.text
                role = Role.Button
                onClick { if (opening) dispatch(latest.action); opening }
            })
            .pointerInput(layout.area, layout.scene.buildingId, layout.scene.shot) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!opening || held != null) return@awaitEachGesture
                    down.consume()
                    held = target.id
                    val origin = down.position
                    val selector = current.clockContact(latest, origin.x, origin.y, slop)
                    var moved = false
                    var released = false
                    try {
                        while (true) {
                            val point = awaitPointerEvent().changes.singleOrNull() ?: break
                            if (point.id != down.id || point.isConsumed) break
                            moved = moved || (point.position - origin).getDistance() > slop
                            selector?.move(point.position.x, point.position.y)
                            point.consume()
                            if (!point.pressed) {
                                released = true
                                if (selector != null) selector.release(onDigits = target.id != "clock/scale")?.let(dispatch)
                                else if (!moved) dispatch(latest.action)
                                break
                            }
                            if (selector?.canScrub == true && selector.minutes != current.scene.timeScale?.minutes) {
                                dispatch("time/preview/" + selector.minutes)
                            }
                        }
                    } finally {
                        if (!released && selector?.canScrub == true) dispatch("time/cancel")
                        held = null
                    }
                }
            })
    }
}

private class ScreenLettering(private val pixel: Typeface?, private val d: Float, fontScale: Float) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scale = fontScale.coerceIn(.9f, 2f)
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val darkInk = Color.rgb(21, 43, 53)
    private val snow = Color.rgb(252, 253, 249)
    private val sky = Color.rgb(216, 236, 240)
    private val shade = Color.rgb(8, 23, 29)
    private fun alpha(rgb: Int, fraction: Float) = (rgb and 0xffffff) or
        ((fraction.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    private fun Canvas.line(value: String, x: Float, y: Float, width: Float, size: Float, ink: Int,
                            align: Paint.Align = Paint.Align.LEFT, font: Typeface = medium,
                            maximumHeight: Float = 48 * d, opacity: Float = 1f, minimumSp: Float? = null) {
        if (value.isBlank() || width <= 0f || maximumHeight <= 0f) return
        text.typeface = pixel ?: font
        text.fontFeatureSettings = if (pixel == null) "tnum" else null
        text.color = alpha(ink, opacity)
        text.textSize = min(size * d * scale, maximumHeight * .80f)
        text.textAlign = align
        val natural = text.measureText(value).coerceAtLeast(1f)
        if (natural > width) {
            val limit = minimumSp?.let { (it * d / text.textSize).coerceAtMost(1f) }
                ?: if (size >= 32f) .48f else .78f
            text.textSize *= (width / natural).coerceAtLeast(limit)
        }
        val display = if (text.measureText(value) <= width) value
            else TextUtils.ellipsize(value, text, width, TextUtils.TruncateAt.END).toString()
        text.setShadowLayer(1.8f * d, 0f, d * .55f, alpha(if (ink == snow) shade else snow, .38f * opacity))
        drawText(display, x, y - (text.ascent() + text.descent()) * .5f, text)
    }

    /** Scale the entire row to its longest measured word. Each divider owns a real
     * gutter even at font scale 2, without stealing width from the adjacent tap zones. */
    private fun navigationSize(layout: WorldScreenLayout): Float {
        val width = layout.navigationInkWidth
        if (width <= 0f) return 16f
        text.typeface = pixel ?: medium
        text.textSize = 16f * d * scale
        var longest = 1f
        for (item in layout.scene.objects) {
            if (item.id.startsWith("nav/")) longest = maxOf(longest, text.measureText(item.text))
        }
        return 16f * min(1f, (width - 1f).coerceAtLeast(1f) / longest)
    }

    /** Break long instructions across the reserved strip, never over the clock. */
    private fun Canvas.notice(value: String, box: WorldInterfaceTarget) {
        val w = box.right - box.left
        val h = box.bottom - box.top
        text.typeface = pixel ?: medium
        text.textSize = min(15f * d * scale, h * .8f)
        if (value.length < 2 || text.measureText(value) <= w) {
            line(value, box.left, box.y, w, 15f, snow, maximumHeight = h)
            return
        }
        val words = ' ' in value
        val split = (1 until value.length).filter {
            !value[it].isLowSurrogate() && (!words || value[it] == ' ')
        }.minByOrNull { maxOf(text.measureText(value, 0, it), text.measureText(value, it, value.length)) }
            ?: return line(value, box.left, box.y, w, 15f, snow, maximumHeight = h)
        val first = value.take(split).trimEnd()
        val second = value.drop(split).trimStart()
        val widest = maxOf(text.measureText(first), text.measureText(second), 1f)
        val size = 15f * min(1f, (w - 1f).coerceAtLeast(1f) / widest)
        line(first, box.left, box.y - h * .235f, w, size, snow, maximumHeight = h * .46f)
        line(second, box.left, box.y + h * .235f, w, size, snow, maximumHeight = h * .46f)
    }

    /** Elliptical feathering avoids a visible panel edge on mixed foliage, clouds and water. */
    private fun Canvas.air(target: WorldInterfaceTarget, dark: Boolean, intensity: Float = 1f) {
        val color = if (dark) shade else sky
        save()
        translate(target.x, target.y)
        scale((target.right - target.left) * 1.12f, (target.bottom - target.top) * 1.55f)
        fill.alpha = 255
        fill.shader = RadialGradient(0f, 0f, 1f,
            intArrayOf(alpha(color, .77f * intensity), alpha(color, .63f * intensity), alpha(color, 0f)),
            floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP)
        drawRect(-1f, -1f, 1f, 1f, fill)
        fill.shader = null
        restore()
    }

    private fun Canvas.skyWash(bottom: Float, bright: Boolean) {
        val color = if (bright) sky else shade
        fill.alpha = 255
        fill.shader = LinearGradient(0f, 0f, 0f, bottom,
            intArrayOf(alpha(color, .73f), alpha(color, .70f), alpha(color, 0f)),
            floatArrayOf(0f, .61f, 1f), Shader.TileMode.CLAMP)
        drawRect(0f, 0f, width.toFloat(), bottom, fill)
        fill.shader = null
    }

    private fun Canvas.rail(item: WorldInterfaceObject, box: WorldInterfaceTarget, ink: Int) {
        val span = (box.right - box.left) * .88f
        val start = box.x - span / 2
        val last = (item.count - 1).coerceAtLeast(1)
        val x = start + span * item.position / last
        fill.strokeCap = Paint.Cap.ROUND
        fill.strokeWidth = 2f * d
        fill.color = alpha(ink, .28f)
        drawLine(start, box.y, start + span, box.y, fill)
        fill.color = ink
        drawLine(start, box.y, x, box.y, fill)
        if (last <= 16) {
            for (i in 0..last) {
                fill.color = alpha(ink, if (i <= item.position) 1f else .55f)
                drawCircle(start + span * i / last, box.y, 2.4f * d, fill)
            }
        }
        fill.color = ink
        drawCircle(x, box.y, 5.5f * d, fill)
        fill.strokeCap = Paint.Cap.BUTT
    }

    private fun Canvas.inscription(item: WorldInterfaceObject, box: WorldInterfaceTarget, opacity: Float) {
        val w = box.right - box.left
        val h = box.bottom - box.top
        line(item.text, box.x, box.top + h * .31f, w, 23f, snow, Paint.Align.CENTER,
            maximumHeight = .53f * h, opacity = opacity, minimumSp = 16f)
        line(item.value, box.x, box.top + h * .75f, w, 14f, snow, Paint.Align.CENTER, Typeface.DEFAULT,
            maximumHeight = .39f * h, opacity = opacity, minimumSp = 12f)
    }

    fun departure(canvas: Canvas, prior: WorldScreenLayout, next: WorldScreenLayout, opacity: Float) {
        val box = prior.caption ?: return
        val item = prior.scene.objects.firstOrNull { it.id == box.id } ?: return
        // The old caption must not compete with newly active navigation.
        if (next.targets.any { it.left < box.right && box.left < it.right &&
                it.top < box.bottom && box.top < it.bottom }) return
        with(canvas) {
            air(box, true, opacity)
            inscription(item, box, opacity)
        }
    }

    fun paint(canvas: Canvas, layout: WorldScreenLayout, opening: Boolean, startOpacity: Float) = with(canvas) {
        val scene = layout.scene
        val bright = layout.light && !opening
        val ink = if (bright) darkInk else snow
        val boxes = layout.targets
        val room = scene.site == WorldInterfaceSite.STUDY && scene.shot == WorldInterfaceShot.STANDARD
        if (!opening && room) {
            // One feathered band at each end instead of a black halo around every
            // letter group during the flight from the bright sky into the study.
            boxes.firstOrNull { it.id == "gesture/back" }?.let { skyWash(it.bottom * 1.65f, false) }
            val top = boxes.filterNot { it.id == "gesture/back" || it.id == "display" }.minOfOrNull { it.top }
            if (top != null) {
                save()
                translate(0f, height.toFloat())
                scale(1f, -1f)
                skyWash((height - top) * 1.45f, false)
                restore()
            }
        } else if (!opening) {
            when (scene.shot) {
                WorldInterfaceShot.OVERVIEW -> boxes.lastOrNull { it.id.startsWith("nav/") }?.let { skyWash(it.bottom * 1.55f, bright) }
                WorldInterfaceShot.GALLERY -> boxes.firstOrNull { it.id == "gallery/exit" }?.let { skyWash(it.bottom * 1.65f, bright) }
                else -> Unit
            }
            for (box in boxes) when (box.id) {
                "clock/info", "overview/open" -> air(box, !bright)
                "gallery/subject" -> air(box, true, layout.captionOpacity)
                "overview/summary", "overview/back", "gallery/track", "gallery/exit" -> Unit
                "clock/scale", "timer/start" -> air(box, true, .82f)
                else -> if (!box.id.startsWith("nav/")) air(box, true)
            }
        }
        val navSize = if (scene.shot == WorldInterfaceShot.OVERVIEW) navigationSize(layout) else 16f
        for (box in boxes) {
            val item = scene.objects.firstOrNull { it.id == box.id } ?: continue
            val w = box.right - box.left
            val h = box.bottom - box.top
            val x = box.left; val y = box.top
            when {
                item.id == "overview/summary" -> {
                    line(item.text, x, y + .21f * h, w, 14f, ink, maximumHeight = .36f * h)
                    line(item.value, x, y + .69f * h, w, 32f, ink, font = Typeface.DEFAULT, maximumHeight = .62f * h)
                }
                item.id.startsWith("nav/") -> {
                    line(item.text, box.x, box.y, layout.navigationInkWidth, navSize, ink, Paint.Align.CENTER, maximumHeight = h)
                    if (item.id != "nav/settings") {
                        fill.color = alpha(ink, .66f)
                        drawCircle(box.right, box.y, 1.25f * d, fill)
                    }
                }
                item.id == "overview/back" -> line(item.text, box.right, box.y, w, 15f, ink, Paint.Align.RIGHT)
                item.id == "gallery/exit" -> line(item.text, x, box.y, w, 16f, ink)
                item.id == "gallery/track" -> rail(item, box, ink)
                item.id == "gallery/subject" -> inscription(item, box, layout.captionOpacity)
                room && item.id.startsWith("furniture/") && item.value.isNotBlank() -> {
                    // Keep the year and day legible instead of shortening an entire
                    // furniture + ISO date string when font size is increased.
                    line(item.text, box.x, y + h * .30f, w - 10 * d, 16f, snow, Paint.Align.CENTER,
                        maximumHeight = h * .46f, minimumSp = 14f)
                    line(item.value, box.x, y + h * .73f, w - 10 * d, 13f, snow, Paint.Align.CENTER,
                        Typeface.DEFAULT, maximumHeight = h * .39f, opacity = .88f, minimumSp = 11f)
                }
                item.id == "clock/info" || item.id == "overview/open" -> {
                    line(item.text, box.right, y + h * .30f, w, 19f, ink, Paint.Align.RIGHT, maximumHeight = .51f * h)
                    line(item.value, box.right, y + h * .73f, w, 14f, ink, Paint.Align.RIGHT, maximumHeight = .41f * h)
                }
                item.id.startsWith("clock/") && item.role == WorldInterfaceRole.DISPLAY -> {
                    line(item.text, x, y + h * .15f, w, 15f, snow, maximumHeight = .28f * h)
                    line(item.value, x, y + h * .63f, w, 58f, snow, font = light, maximumHeight = .74f * h)
                }
                item.id == "clock/scale" -> {
                    val length = w * .88f
                    val pos = ((scene.timeScale?.minutes ?: 1) - 1) / 179f
                    for (i in 0..24) {
                        val tick = x + i * length / 24f
                        fill.strokeWidth = d * if (i % 4 == 0) 1.6f else 1f
                        fill.color = alpha(snow, if (i % 4 == 0) .9f else .62f)
                        drawLine(tick, box.y - (if (i % 4 == 0) 10f else 6f) * d, tick, box.y + 3f * d, fill)
                    }
                    fill.color = snow
                    drawCircle(x + length * pos, box.y + 9 * d, 2.6f * d, fill)
                }
                item.id == "timer/start" -> line(item.text, x, box.y, w, 20f, snow, opacity = startOpacity * if (item.action == null) .55f else 1f)
                item.id == "message" -> notice(item.text, box)
                else -> line(box.text, box.x, box.y, w - 12 * d, 15f, snow, Paint.Align.CENTER)
            }
        }
    }
}
