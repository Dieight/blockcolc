package com.blockcolc.world

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Interpret movement in screen space, keeping the pressed half of the track.
 * An excursion beyond slop is never reclassified as a tap on the way back. */
class WorldGalleryTouch(
    private val building: String?,
    private val previousHalf: Boolean,
    private val slopPx: Float,
    density: Float
) {
    private val changePx = max(18f*density, 1.75f*slopPx)
    private var leftTapArea = false
    fun move(dx: Float,dy: Float) {
        if (hypot(dx,dy)>slopPx) leftTapArea = true
    }
    fun finish(dx: Float,dy: Float): String? {
        move(dx,dy)
        if (!leftTapArea) return when {
            building != null -> "building/tap/$building"
            previousHalf -> "gallery/previous"
            else -> "gallery/next"
        }
        if (abs(dx) < changePx || abs(dx) < abs(dy)*1.30f) return null
        val prefix = if (building == null) "gallery/" else "gesture/"
        return prefix + if (dx < 0f) "next" else "previous"
    }
}
