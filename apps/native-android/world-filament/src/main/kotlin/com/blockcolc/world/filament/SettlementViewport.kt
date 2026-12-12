package com.blockcolc.world.filament

/** Keep all visible pixels and a guard for bloom without resizing the
 * swapchain or allocating targets on each timer / immersive transition.
 * World pixels move down by [bottom] in the offscreen texture only. */
internal data class SceneClip(val width: Int, val bottom: Int, val height: Int) {
    private val factor = (height + bottom).toDouble() / height
    fun scale(value: Double) = value * factor
    fun shift(value: Double) = .5 + (value - .5) * factor
    val offset get() = bottom.toFloat() / (height + bottom)
    // Linear sampling must not touch the first unused row at the top.
    val lastCenter get() = (height - .5f) / (height + bottom)
}

internal object SettlementViewport {
    // Retain the full source used by the half-resolution blur chain;
    // shadow views own separate projections and keep all their casters.
    fun scene(visible: Int?, surface: Int, width: Int, height: Int): SceneClip? {
        val kept = (rows(visible, surface, height) + 16).coerceAtMost(height)
        return if (kept == height) null else SceneClip(width, height - kept, kept)
    }

    fun rows(visible: Int?, surface: Int, pass: Int): Int {
        require(surface > 0 && pass > 0)
        if (visible == null || visible !in 1 until surface) return pass
        val covered = (visible.toLong() * pass + surface - 1) / surface
        return minOf(pass.toLong(), covered + 8).toInt()
    }
}
