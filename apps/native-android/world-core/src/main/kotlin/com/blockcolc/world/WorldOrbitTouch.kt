package com.blockcolc.world

import kotlin.math.exp
import kotlin.math.hypot

/** One contact. Apply slop to the path from DOWN, never to individual MOVE packets. */
class WorldOrbitTouch(
    private val originX: Float, private val originY: Float, downMs: Long,
    private val density: Double, slopPx: Int, nearWidthPx: Int = 0
) {
    private val slop = slopPx / density
    // A short sweep relative to a wide view should still reveal a side wall,
    // not turn the building away. Keep the compact response below 600 dp.
    private val horizontal = if (nearWidthPx > 0) minOf(1.0, 600.0 * density / nearWidthPx) else 1.0
    private var rawX = 0.0
    private var rawY = 0.0
    private var sentX = 0.0
    private var sentY = 0.0
    private var lastMs = downMs
    var moved = false
        private set
    var velocityX = 0.0
        private set
    var velocityY = 0.0
        private set

    fun move(x: Float, y: Float, timeMs: Long, rotate: (Double, Double) -> Unit) {
        val dx = (x - originX) / density
        val dy = (y - originY) / density
        // A stationary sample, including UP, damps the last velocity. Otherwise
        // a finger that has come to rest can still launch a full-speed coast.
        if (dx == rawX && dy == rawY && timeMs <= lastMs) return
        val seconds = (timeMs - lastMs).coerceAtLeast(1L) * .001
        // A continuous low-pass response replaces the per-event blend: several
        // samples of one straight sweep contribute the same total velocity.
        val weight = 1.0 - exp(-seconds / .021)
        velocityX += ((dx - rawX) * horizontal / seconds - velocityX) * weight
        velocityY += ((dy - rawY) / seconds - velocityY) * weight
        rawX = dx
        rawY = dy
        lastMs = timeMs
        val radius = hypot(dx, dy)
        val outside = if (radius > slop) 1.0 - slop / radius else 0.0
        val nextX = dx * outside * horizontal
        val nextY = dy * outside
        if (nextX == sentX && nextY == sentY) return
        moved = true
        rotate(nextX - sentX, nextY - sentY)
        sentX = nextX
        sentY = nextY
    }

    fun canCoast(releaseMs: Long) = (sentX != 0.0 || sentY != 0.0) && releaseMs - lastMs in 0..80L
}
