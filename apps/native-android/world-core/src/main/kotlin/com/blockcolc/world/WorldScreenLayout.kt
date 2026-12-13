package com.blockcolc.world

import com.blockcolc.world.generation.BlockPoint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Screen-space coordinates, measured in physical pixels relative to the world viewport. */
data class WorldSafeArea(
    val width: Int, val height: Int, val density: Float,
    val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0,
    val fontScale: Float = 1f,
    val gestures: WorldGestureEdges = WorldGestureEdges()
)

/** Coordinates are relative to the same viewport, NOT additional padding.
 * A system back gesture can claim a strip wider than the visible system bars. */
data class WorldGestureEdges(val left:Int=0, val top:Int=0, val right:Int=0, val bottom:Int=0)

data class WorldRoof(
    val id: String, val left: Float, val top: Float, val right: Float, val bottom: Float,
    val x: Float, val y: Float
) {
    companion object {
        /** The lens only supplies an anchor and a keep-out envelope, never a text transform. */
        fun project(projection: WorldScreenProjection, home: NativeOrbitTarget, top: Int = 0): WorldRoof? {
            val center = projection.screen(home.position.copy(y = home.position.y + home.height * .5)) ?: return null
            var left = Double.POSITIVE_INFINITY
            var right = Double.NEGATIVE_INFINITY
            var first = Double.POSITIVE_INFINITY
            var last = Double.NEGATIVE_INFINITY
            for (i in 0 until 8) {
                val corner = BlockPoint(
                    home.position.x + (if (i and 1 == 0) -.5 else .5) * home.width,
                    home.position.y + (if (i and 2 == 0) 0.0 else home.height),
                    home.position.z + (if (i and 4 == 0) -.5 else .5) * home.depth
                )
                val (x, y) = projection.screen(corner) ?: return null
                left = min(left, x); right = max(right, x)
                first = min(first, y); last = max(last, y)
            }
            if (left >= projection.width || first >= projection.height || right <= 0 || last <= 0) return null
            return WorldRoof(home.id, left.toFloat(), first.toFloat() + top, right.toFloat(), last.toFloat() + top,
                center.first.toFloat(), center.second.toFloat() + top)
        }
    }
}

data class WorldHorizon(
    val light: Boolean = true, val roofs: List<WorldRoof> = emptyList(),
    val galleryId: String? = null, val travelling: Boolean = false
)

data class WorldScreenLayout(
    val scene: WorldInterfaceScene,
    val targets: List<WorldInterfaceTarget>,
    val light: Boolean,
    val captionOpacity: Float = 1f,
    val area: WorldSafeArea? = null
) {
    fun hit(x: Float, y: Float) = targets.firstOrNull { target ->
        target.action.isNotEmpty() && x >= target.left && x < target.right && y >= target.top && y < target.bottom
    }

    /** No camera, ray or GPU frame is needed for these actions. Leave the summary,
     * world navigation and mesh picks to the world once it has actually been shown. */
    fun openingClockTargets() = targets.filter {
        it.action.isNotEmpty() && (it.id == "timer/start" || it.id == "cancel/prepared" ||
            (it.id.startsWith("clock/") && (it.action == "open/plan" ||
                it.action == "open/end" || it.action == "time/arm")))
    }

    fun clockContact(target: WorldInterfaceTarget?, x: Float, y: Float, slop: Float): WorldDurationTouch? {
        if (target == null) return null
        val editable = target.id.startsWith("clock/") && target.action == "open/plan"
        if (!editable && (target.id != "clock/scale" || scene.timeScale == null)) return null
        val face = targets.firstOrNull { it.id == "clock/idle" } ?: target
        return WorldDurationTouch(scene.timeScale, x, y, face.right - face.left, slop)
    }

    /** The ink fits inside the middle three quarters of each target. The remaining
     * quarter separates words and the small dots, not the interactive hit boxes. */
    val navigationInkWidth: Float
        get() = targets.firstOrNull { it.id.startsWith("nav/") }?.let { (it.right - it.left) * .75f } ?: 0f

    val caption get() = targets.firstOrNull { it.id == "gallery/subject" }

    /** Short, continuous motion can retain a visible label. A forced change of side
     * starts a new reveal instead of crossing the roof or teleporting a bright label. */
    fun continuesCaption(previous: WorldInterfaceTarget?): Boolean {
        val next = caption ?: return false
        val limit = 56f * (area?.density ?: 1f)
        return previous != null && abs(next.x - previous.x) <= limit && abs(next.y - previous.y) <= limit
    }

    companion object {
        fun arrange(scene: WorldInterfaceScene, area: WorldSafeArea, world: WorldHorizon,
                    previousCaption: WorldInterfaceTarget? = null): WorldScreenLayout {
            val d = area.density.coerceAtLeast(.1f)
            val width = (area.width - area.left - area.right) / d
            val height = (area.height - area.top - area.bottom) / d
            val items = scene.objects.associateBy { it.id }
            val targets = mutableListOf<WorldInterfaceTarget>()
            val bright = scene.shot == WorldInterfaceShot.OVERVIEW || world.light
            if (width <= 0 || height <= 0) return WorldScreenLayout(scene, emptyList(), bright)
            val compact = height < 420f
            // Reuse the visual gutter before reserving extra pixels. Adding
            // both in full would undersize the five overview actions on phones.
            val gesture = area.gestures
            fun guard(edge:Int, covered:Int) = if (edge > covered) (edge-covered)/d + 2f else 0f
            val sideGuard = max(guard(gesture.left,area.left),guard(gesture.right,area.right))
            val margin = max(sideGuard,min(width * .0625f, if (width >= 600f) 40f else 24f))
                .coerceAtMost(width * .24f)
            val top = max(guard(gesture.top,area.top),if (compact) 4f else min(height * .034f, 32f))
            val footer = height - max(guard(gesture.bottom,area.bottom),
                if (compact) 8f else min(48f, height * .057f))
            val available = width - margin * 2
            val textScale = area.fontScale.coerceIn(1f, 1.5f)
            var opacity = 1f
            fun place(id: String, x: Float, y: Float, w: Float, h: Float) {
                val item = items[id] ?: return
                val x0 = area.left + x.coerceIn(0f, max(0f, width - w)) * d
                val y0 = area.top + y.coerceIn(0f, max(0f, height - h)) * d
                val x1 = x0 + min(w, width) * d
                val y1 = y0 + min(h, height) * d
                val text = listOf(item.text, item.value).filter(String::isNotBlank).joinToString(" ")
                targets += WorldInterfaceTarget(id, item.action.orEmpty(), text, (x0 + x1) / 2, (y0 + y1) / 2, x0, y0, x1, y1)
            }
            when (scene.shot) {
                WorldInterfaceShot.OVERVIEW -> {
                    val back = min(72f, width * .22f)
                    val heading = if (compact) 52f else 64f * textScale
                    val row = min(available, 540f)
                    val start = (width - row) / 2
                    place("overview/summary", start, top, row - back, heading)
                    place("overview/back", start + row - back, top + (heading - 48f) / 2, back, 48f)
                    val links = scene.objects.filter { it.id.startsWith("nav/") }
                    val pitch = row / links.size.coerceAtLeast(1)
                    val line = top + heading + if (compact) 0f else 8f
                    for ((index, item) in links.withIndex()) {
                        place(item.id, start + pitch * index, line, pitch, 48f * textScale)
                    }
                    place("countdown/glance", start, footer - 52f, row, 52f)
                }
                WorldInterfaceShot.GALLERY -> {
                    val back = min(72f, width * .24f)
                    place("gallery/exit", margin, top, back, 48f)
                    val rail = min(available - back - 12f, 360f)
                    place("gallery/track", width - margin - rail, top, rail, 48f)
                    // A new selection can arrive before its frame, or a frame before
                    // its label. Never attach the new name to the old view of the town.
                    val arrived = !world.travelling && (world.galleryId == null || world.galleryId == scene.buildingId)
                    val subject = if (arrived) world.roofs.firstOrNull { it.id == scene.buildingId } else null
                    if (subject == null) {
                        if (arrived && items["gallery/subject"]?.action == "gallery/exit")
                            place("gallery/subject", margin, height * .63f, available, 72f)
                    } else {
                        val x = (subject.x - area.left) / d
                        val y = (subject.y - area.top) / d
                        val t = (subject.top - area.top) / d
                        val b = (subject.bottom - area.top) / d
                        val l = (subject.left - area.left) / d
                        val r = (subject.right - area.left) / d
                        val h = (if (compact) 56f else 68f) * textScale
                        val w = min(available, if (compact) 232f else 304f)
                        val center = (x - w / 2).coerceIn(margin, width - w - margin + .001f)
                        val upper = top + 56f
                        val lower = height - 8f
                        val gap = 10f
                        data class Slot(val x: Float, val y: Float, val w: Float)
                        val options = mutableListOf<Slot>()
                        if (b + gap + h <= lower) options += Slot(center, min(b + 28f, lower - h), w)
                        if (t - gap - h >= upper) options += Slot(center, max(t - 28f - h, upper), w)
                        if (lower - h >= upper) {
                            val side = (y - h / 2).coerceIn(upper, lower - h)
                            if (l - margin - gap >= 136f) {
                                val extent = min(w, l - margin - gap)
                                options += Slot(l - gap - extent, side, extent)
                            }
                            if (width - r - margin - gap >= 136f)
                                options += Slot(r + gap, side, min(w, width - r - margin - gap))
                        }
                        // Never clamp half an inscription against the screen or lay it on a roof.
                        fun clear(slot: Slot) = world.roofs.none { roof ->
                            val left = (roof.left - area.left) / d
                            val right = (roof.right - area.left) / d
                            val above = (roof.top - area.top) / d
                            val below = (roof.bottom - area.top) / d
                            slot.x < right + 2 && slot.x + slot.w > left - 2 &&
                                slot.y < below + 2 && slot.y + h > above - 2
                        }
                        // A neighbour can leave just enough air beside one eave without
                        // freeing the entire ideal rectangle. Scan only the roofs' breakpoints
                        // and keep the closest continuous line that can hold an entire title.
                        fun openSpan(): Slot? {
                            val bottom = lower - h
                            if (bottom < upper) return null
                            val ordered = world.roofs.sortedBy { it.left }
                            val rows = mutableListOf(upper, bottom, (y - h / 2).coerceIn(upper, bottom))
                            for (roof in ordered) {
                                val before = (roof.top - area.top) / d - gap - h
                                val after = (roof.bottom - area.top) / d + gap
                                if (before in upper..bottom) rows += before
                                if (after in upper..bottom) rows += after
                            }
                            var choice: Slot? = null
                            var best = Float.MAX_VALUE
                            for (row in rows) {
                                var start = margin
                                fun consider(end: Float) {
                                    val length = min(w, end - start)
                                    if (length < min(124f, w)) return
                                    val left = (x - length / 2).coerceIn(start, max(start, end - length))
                                    val score = abs(x - left - length / 2) + abs(y - row - h / 2) +
                                        (w - length) * .38f
                                    if (score < best) {
                                        choice = Slot(left, row, length)
                                        best = score
                                    }
                                }
                                for (roof in ordered) {
                                    if (row >= (roof.bottom - area.top) / d + 3 ||
                                        row + h <= (roof.top - area.top) / d - 3) continue
                                    consider(min(width - margin, (roof.left - area.left) / d - gap))
                                    start = max(start, (roof.right - area.left) / d + gap)
                                    if (start >= width - margin) break
                                }
                                consider(width - margin)
                            }
                            return choice
                        }
                        // Once above the eaves, keep the inscription there even when the
                        // camera has just gained enough space to also fit it underneath.
                        val choices = options.filter(::clear)
                        val label = if (previousCaption == null) choices.firstOrNull() ?: openSpan()
                            else choices.minByOrNull { slot ->
                                abs(area.left + (slot.x + slot.w / 2) * d - previousCaption.x) +
                                    abs(area.top + (slot.y + h / 2) * d - previousCaption.y)
                            } ?: openSpan()
                        val edge = min(min(x, width - x), min(y, height - y))
                        opacity = (edge / 52f).coerceIn(0f, 1f)
                        if (label != null && opacity > 0f) place("gallery/subject", label.x, label.y, label.w, h)
                    }
                }
                WorldInterfaceShot.QUICK, WorldInterfaceShot.ARMED, WorldInterfaceShot.FOCUS, WorldInterfaceShot.REST -> {
                    val home = if ("clock/info" in items) "clock/info" else "overview/open"
                    val infoWidth = min(available * .54f, 184f)
                    val infoHeight = if (compact) 56f else 56f * textScale
                    place(home, width - margin - infoWidth, top, infoWidth, infoHeight)
                    val clock = scene.objects.firstOrNull { it.role == WorldInterfaceRole.DISPLAY }
                    val w = min(available, if (width < 600f) 216f else 260f)
                    val bottom = footer - 48f
                    val side = compact && width >= 520f
                    val note = items["message"] ?: items["clock/integrity"]
                        ?: scene.objects.firstOrNull { it.id.startsWith("celebration/") }
                    val retry = items["retry"]
                    val noteHeight = if (compact) 48f else 52f * textScale
                    val extra = if (!side && (note != null || retry != null)) noteHeight + 8f else 0f
                    val h = min((if (compact) 80f else 94f) * textScale, max(52f, bottom - top - infoHeight - extra))
                    val dial = bottom - h
                    clock?.let { place(it.id, margin, dial, w, h) }
                    place("clock/scale", margin, bottom, w, 48f)
                    place("timer/start", margin, bottom, min(w, available * .61f), 48f)
                    val cancel = min(available * .37f, 132f)
                    place("cancel/prepared", width - margin - cancel, bottom, cancel, 48f)
                    // One status line owns its own strip. A failure takes precedence over
                    // celebrations; the retry action stays tappable beside it, never over it.
                    if (note != null || retry != null) {
                        val left = if (side) margin + w + 12f else margin
                        val band = min(420f, width - margin - left)
                        val y = if (side) max(top + infoHeight, dial) else dial - 8f - noteHeight
                        val button = if (retry == null) 0f else min(96f, band * .35f)
                        if (note != null) place(note.id, left, y, band - button, noteHeight)
                        if (retry != null) place(retry.id, left + band - button, y, button, noteHeight)
                    }
                }
                WorldInterfaceShot.STANDARD -> {
                    if (scene.site == WorldInterfaceSite.STUDY) {
                        place("gesture/back", margin, top, 72f, 48f)
                        place("display", width - margin - 144f, top, 144f, 48f)
                        val entries = scene.objects.filterNot { it.id == "gesture/back" || it.id == "display" }
                        val columns = if (width < 600) 2 else 4
                        val rows = (entries.size + columns - 1) / columns
                        val gap = min(available, 680f) / columns
                        for ((i, item) in entries.withIndex()) {
                            place(item.id, (width - gap * columns) / 2 + i % columns * gap,
                                footer - (rows - i / columns) * 52f, gap, 52f)
                        }
                    }
                }
                WorldInterfaceShot.REPORT -> Unit
            }
            return WorldScreenLayout(scene, targets, bright, opacity, area)
        }
    }
}
