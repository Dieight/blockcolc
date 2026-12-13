package com.blockcolc.world.generation

import com.blockcolc.world.NativePacketBuffers
import java.nio.DoubleBuffer
import java.nio.IntBuffer
import java.util.concurrent.CancellationException
import kotlin.math.abs

/**
 * A long edge and its shorter neighbours can round to different sample
 * positions in the rasterizer. Put the neighbours' endpoints back into that
 * edge, without restoring the interior grid or displacing any terrain.
 *
 * The index supplies positions, not shading attributes. The planar compiler
 * projects the resulting tops horizontally, even when a cut coincides with
 * the end of a vertical cliff at a level-of-detail transition.
 */
internal class TerrainTopJunctions(
    private val points: DoubleBuffer,
    original: List<IntBuffer>,
    compact: List<IntBuffer>,
    sides: List<IntBuffer>,
    private val cancelled: () -> Boolean
) {
    // Unboxed, job-local storage; on Android this can stay outside the ART heap.
    // Six indices cover four source vertices, keeping occupancy below 2/3.
    private val size = Integer.highestOneBit(maxOf(2, (compact + sides).sumOf { it.remaining() }) - 1) shl 1
    private val table = NativePacketBuffers.ints(size)
    private val mask = size - 1
    private var cell = Double.POSITIVE_INFINITY
    private var checks = 0

    private fun check() {
        if (++checks % 2048 == 0 && (cancelled() || Thread.currentThread().isInterrupted))
            throw CancellationException("Planar geometry superseded")
    }

    private fun slot(x: Double, y: Double, z: Double): Int {
        // The table only accelerates lookup. Never decide a weld from rounded
        // coordinates, especially at the waterline or at a split cliff.
        val hash = (x * 2).toInt() * 73856093 xor (y * 100).toInt() * 19349663 xor
            (z * 2).toInt() * 83492791
        var i = (hash xor (hash ushr 16)) and mask
        while (table[i] != 0) {
            val at = (table[i] - 1) * 3
            if (points[at] == x && points[at + 1] == y && points[at + 2] == z) break
            i = (i + 1) and mask
        }
        return i
    }

    private fun remember(vertex: Int): Int {
        val at = vertex * 3
        val i = slot(points[at], points[at + 1], points[at + 2])
        val existing = table[i]
        if (existing != 0) return existing - 1
        table.put(i, vertex + 1)
        return vertex
    }

    val indexedTops: List<IntBuffer>

    init {
        for (i in 0 until size) {
            if (i % 8192 == 0 && (cancelled() || Thread.currentThread().isInterrupted))
                throw CancellationException("Planar geometry superseded")
            table.put(i, 0)
        }
        val corners = intArrayOf(0, 1, 2, 5)
        for (group in original) for (i in group.position() until group.limit() step 6) {
            check()
            val a = group[i] * 3
            val c = group[i + 2] * 3
            // V4 terrain cells all lie on one lattice; each LOD is an
            // integer multiple of the finest source cell in this mesh.
            cell = minOf(cell, points[c] - points[a], points[c + 2] - points[a + 2])
        }
        // Reuse the exact-position lookup while registering the corners.
        // A horizontal point has the same world UV and normal everywhere
        // within a draw group. Even water can reuse equal vertices without
        // moving, merging or reordering any of its original triangles.
        indexedTops = compact.map { group ->
            if (!group.hasRemaining()) return@map group
            val result = NativePacketBuffers.ints(group.remaining())
            for (i in group.position() until group.limit() step 6) {
                check()
                val a = remember(group[i])
                val b = remember(group[i + 1])
                val c = remember(group[i + 2])
                val d = remember(group[i + 5])
                result.put(a).put(b).put(c).put(a).put(c).put(d)
            }
            result.flip()
            result
        }
        for (group in sides) for (i in group.position() until group.limit() step 6) {
            check()
            for (j in corners) remember(group[i + j])
        }
    }

    fun stitch(indices: IntBuffer): IntBuffer {
        if (!indices.hasRemaining() || !cell.isFinite() || cell <= 0) return indices
        var out = NativePacketBuffers.ints(indices.remaining() + indices.remaining() / 2)
        fun triangle(a: Int, b: Int, c: Int) {
            if (out.remaining() < 3) {
                val larger = NativePacketBuffers.ints(out.capacity() + maxOf(24, out.capacity() / 2))
                out.flip()
                larger.put(out)
                out = larger
            }
            out.put(a).put(b).put(c)
        }
        // The diagonal a-c is shared, the two outside legs can have cuts.
        // Fan the first leg towards c and the second towards the last vertex
        // before b. This keeps every triangle non-degenerate and facing up.
        fun half(a: Int, b: Int, c: Int, second: Boolean) {
            var pivot = a
            var start = b
            for (leg in 0..1) {
                val from = (if (leg == 0) a else b) * 3
                val to = (if (leg == 0) b else c) * 3
                val x = points[from]
                val y = points[from + 1]
                val z = points[from + 2]
                val dx = points[to] - x
                val dz = points[to + 2] - z
                val steps = (maxOf(abs(dx), abs(dz)) / cell).toInt()
                if (steps <= 1) continue
                val sx = dx / steps
                val sz = dz / steps
                for (n in 1 until steps) {
                    check()
                    val v = table[slot(x + sx * n, y, z + sz * n)] - 1
                    if (v < 0) continue
                    if (leg == 0) {
                        triangle(pivot, v, c)
                        pivot = v
                    } else {
                        triangle(pivot, start, v)
                        start = v
                    }
                }
            }
            // Preserve the original a,b,c / a,c,d order on uncut faces.
            if (second) triangle(c, pivot, start) else triangle(pivot, start, c)
        }
        for (i in indices.position() until indices.limit() step 6) {
            check()
            half(indices[i], indices[i + 1], indices[i + 2], false)
            half(indices[i + 2], indices[i + 5], indices[i], true)
        }
        out.flip()
        return out
    }
}
