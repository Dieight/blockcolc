package com.blockcolc.world

import kotlin.math.roundToInt

/** Pixels relative to the safe drawing area; ink stays horizontal, even during an orbit. */
data class WorldPanelPosition(val left: Int, val top: Int) {
    companion object {
        fun place(
            width: Int, height: Int, panelWidth: Int, panelHeight: Int,
            gap: Int, roof: WorldRoof?, insetX: Int = 0, insetY: Int = 0
        ): WorldPanelPosition {
            val maxX = (width - panelWidth).coerceAtLeast(0)
            val maxY = (height - panelHeight).coerceAtLeast(0)
            val center = WorldPanelPosition(maxX / 2, maxY / 2)
            if (roof == null || !roof.x.isFinite() || !roof.y.isFinite()) return center
            val x = roof.x - insetX
            val y = roof.y - insetY
            val left = (roof.left - insetX).coerceIn(0f, width.toFloat())
            val right = (roof.right - insetX).coerceIn(0f, width.toFloat())
            val top = (roof.top - insetY).coerceIn(0f, height.toFloat())
            val bottom = (roof.bottom - insetY).coerceIn(0f, height.toFloat())
            if (left > right || top > bottom) return center
            val alignedX = (x - panelWidth / 2f).roundToInt().coerceIn(0, maxX)
            val alignedY = (y - panelHeight / 2f).roundToInt().coerceIn(0, maxY)
            // Keep the building visible. If the panel is larger than every free
            // strip (large fonts or a short phone), overlap as little as possible.
            val above = top - panelHeight - gap
            val below = (height - bottom) - panelHeight - gap
            val before = left - panelWidth - gap
            val after = (width - right) - panelWidth - gap
            val alongside = maxOf(before, after)
            val vertically = maxOf(above, below)
            val useSide = if (alongside >= 0 && vertically >= 0) width > height
                else alongside > vertically
            if (useSide) {
                val px = if (before >= after) before else right + gap
                return WorldPanelPosition(px.roundToInt().coerceIn(0, maxX), alignedY)
            }
            val py = if (above >= below) above else bottom + gap
            return WorldPanelPosition(alignedX, py.roundToInt().coerceIn(0, maxY))
        }
    }
}
