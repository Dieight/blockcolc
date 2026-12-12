package com.blockcolc.world

import kotlin.math.abs
import kotlin.math.hypot

/** A single ruler or countdown contact, anchored to the originally displayed minutes. */
class WorldDurationTouch(
    val scale: WorldInterfaceTimeScale,
    private val startX: Float, private val startY: Float,
    private val width: Float, private val slop: Float
) {
    private enum class Intent { TAP, SCRUB, EXPAND, REJECT }
    private var intent = Intent.TAP
    private var expand = false
    val tapping get() = intent == Intent.TAP
    var minutes = scale.minutes
        private set
    val progress get() = (minutes - scale.minMinutes).toFloat() / (scale.maxMinutes - scale.minMinutes).coerceAtLeast(1)

    fun move(x: Float, y: Float) {
        val dx = x - startX
        val dy = y - startY
        if (tapping && hypot(dx, dy) > slop) {
            // Match the gallery's directional bias. Once moved, a retrace cannot turn into a tap.
            intent = when {
                abs(dx) >= abs(dy) * 1.30f -> Intent.SCRUB
                -dy >= abs(dx) * 1.30f -> Intent.EXPAND
                else -> Intent.REJECT
            }
        }
        expand = intent == Intent.EXPAND && -dy >= slop * 2.5f && -dy > abs(dx)
        if (intent == Intent.SCRUB) minutes = scale.move((dx / width.coerceAtLeast(1f)).toDouble())
    }

    fun release(onDigits: Boolean = false): String = when {
        tapping -> if (onDigits) "open/plan" else "time/arm"
        expand -> "open/plan"
        intent == Intent.SCRUB && minutes != scale.minutes -> "time/commit/$minutes"
        else -> "time/cancel"
    }
}
