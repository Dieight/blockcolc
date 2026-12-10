package com.blockcolc.world

import kotlin.math.ceil

/** The launch artwork uses the arrival camera of the actual timer scene. The opaque
 * projection is rasterized only to trace exterior edges, then stored as SVG paths. */
data class WorldOpeningOutline(val width: Int, val height: Int, val building: String, val settlement: String) {
    companion object {
        private const val Columns = 144

        fun project(
            projection: WorldScreenProjection,
            building: NativePacketSource?,
            scenery: List<NativePacketSource>
        ): WorldOpeningOutline {
            val rows = ceil(Columns * projection.height.toDouble() / projection.width).toInt().coerceIn(24, 512)
            val near = WorldMeshDepth(projection, Columns)
            building?.let { near.add(it, opaqueOnly = false) }
            val world = WorldMeshDepth(projection, Columns)
            for (source in scenery) world.add(source)
            fun sample(accept: (Double, Double) -> Boolean) = BooleanArray(Columns * rows) { index ->
                accept(
                    (index % Columns + .5) * projection.width / Columns,
                    (index / Columns + .5) * projection.height / rows
                )
            }
            val facade = exterior(Columns, rows, sample { x, y -> near.at(x, y).isFinite() })
            val skyline = exterior(Columns, rows, sample { x, y -> world.at(x, y).isFinite() })
            return WorldOpeningOutline(Columns, rows, facade, skyline)
        }

        /** Flooding empty pixels from beyond the viewport suppresses windows and
         * holes between visible pieces, as with the live selected-building outline. */
        internal fun exterior(width: Int, height: Int, filled: BooleanArray): String {
            require(width > 0 && height > 0 && filled.size == width * height)
            val stride = width + 2
            val outside = BooleanArray(stride * (height + 2))
            val queue = IntArray(outside.size)
            var first = 0
            var last = 0
            fun visit(x: Int, y: Int) {
                if (x !in 0..width + 1 || y !in 0..height + 1) return
                val p = y * stride + x
                if (outside[p]) return
                if (x in 1..width && y in 1..height && filled[(y - 1) * width + x - 1]) return
                outside[p] = true
                queue[last++] = p
            }
            visit(0, 0)
            while (first < last) {
                val p = queue[first++]
                val x = p % stride
                val y = p / stride
                visit(x - 1, y)
                visit(x + 1, y)
                visit(x, y - 1)
                visit(x, y + 1)
            }
            fun external(x: Int, y: Int) = outside[(y + 1) * stride + x + 1]
            return buildString {
                // Merge contiguous collinear edges. Exclude the viewport border, which
                // clips the artwork but is never itself part of the projected world.
                for (y in 1 until height) {
                    var x = 0
                    while (x < width) {
                        if (external(x, y - 1) == external(x, y)) { x++; continue }
                        val start = x++
                        while (x < width && external(x, y - 1) != external(x, y)) x++
                        append("M").append(start).append(' ').append(y).append('h').append(x - start)
                    }
                }
                for (x in 1 until width) {
                    var y = 0
                    while (y < height) {
                        if (external(x - 1, y) == external(x, y)) { y++; continue }
                        val start = y++
                        while (y < height && external(x - 1, y) != external(x, y)) y++
                        append("M").append(x).append(' ').append(start).append('v').append(y - start)
                    }
                }
            }
        }
    }
}
