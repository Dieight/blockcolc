package com.blockcolc.world

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** Swipes work anywhere in the world. A short wobble never turns into a tap on release. */
class WorldGalleryTouch(private val building: String?, private val slopPx: Float, density: Float) {
    private val changePx = max(18f * density, 1.75f * slopPx)
    private val dismissPx = max(42f * density, 3f * slopPx)
    private var leftTapArea = false
    fun move(dx: Float, dy: Float) {
        if (hypot(dx, dy) > slopPx) leftTapArea = true
    }
    fun finish(dx: Float, dy: Float): String? {
        move(dx, dy)
        return when {
            !leftTapArea -> building?.let { "building/tap/$it" }
            building == null && dy >= dismissPx && dy >= abs(dx) * 1.30f -> "gallery/exit"
            abs(dx) >= changePx && abs(dx) >= abs(dy) * 1.30f ->
                if (dx < 0f) "gesture/next" else "gesture/previous"
            else -> null
        }
    }

    companion object {
        /** Same inset as the rendered line. End stops remain easy to hit with a thumb. */
        fun position(x: Float, track: WorldInterfaceTarget, count: Int): Int {
            val inset = (track.right - track.left) * .06f
            val fraction = ((x - track.left - inset) / (track.right - track.left - 2 * inset).coerceAtLeast(1f))
                .coerceIn(0f, 1f)
            return (fraction * (count - 1).coerceAtLeast(0)).roundToInt()
        }
    }
}
