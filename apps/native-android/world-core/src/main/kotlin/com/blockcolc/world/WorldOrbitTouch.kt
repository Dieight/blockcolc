package com.blockcolc.world

import kotlin.math.exp
import kotlin.math.hypot

/** One contact. Apply slop to the path from DOWN, never to individual MOVE packets. */
class WorldOrbitTouch(
    private val originX: Float, private val originY: Float, downMs: Long,
    private val density: Double, slopPx: Int
) {
    private val slop = slopPx / density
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
        if (dx == rawX && dy == rawY) return
        val seconds = (timeMs - lastMs).coerceAtLeast(1L) * .001
        // A continuous low-pass response replaces the per-event blend: several
        // samples of one straight sweep contribute the same total velocity.
        val weight = 1.0 - exp(-seconds / .021)
        velocityX += ((dx - rawX) / seconds - velocityX) * weight
        velocityY += ((dy - rawY) / seconds - velocityY) * weight
        rawX = dx
        rawY = dy
        lastMs = timeMs
        val radius = hypot(dx, dy)
        val outside = if (radius > slop) 1.0 - slop / radius else 0.0
        val nextX = dx * outside
        val nextY = dy * outside
        if (nextX == sentX && nextY == sentY) return
        moved = true
        rotate(nextX - sentX, nextY - sentY)
        sentX = nextX
        sentY = nextY
    }

    fun canCoast(releaseMs: Long) = (sentX != 0.0 || sentY != 0.0) && releaseMs - lastMs in 0..80L
}
