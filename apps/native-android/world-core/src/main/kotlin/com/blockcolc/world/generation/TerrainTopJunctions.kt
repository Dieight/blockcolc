package com.blockcolc.world.generation

import com.blockcolc.world.NativePacketBuffers
import java.nio.DoubleBuffer
import java.nio.FloatBuffer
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
    private val sourceCount = points.remaining() / 3
    var firstSide = sourceCount
        private set
    private var cell = Double.POSITIVE_INFINITY
    private var checks = 0

    private fun check() {
        if (++checks % 2048 == 0 && (cancelled() || Thread.currentThread().isInterrupted))
            throw CancellationException("Planar geometry superseded")
    }

    // Heights at the same column share a short probe chain. This lets a
    // vertical edge find its intermediate endpoints, including water levels
    // off the integer lattice, without a second grid or rounded equality.
    private fun column(x: Double, z: Double): Int {
        val hash = (x * 2).toInt() * 73856093 xor (z * 2).toInt() * 83492791
        return (hash xor (hash ushr 16)) and mask
    }

    private fun slot(x: Double, y: Double, z: Double): Int {
        var i = column(x, z)
        while (true) {
            val id = table[i] - 1
            if (id < 0) return i
            val at = point(id) * 3
            if (points[at] == x && points[at + 1] == y && points[at + 2] == z) return i
            i = (i + 1) and mask
        }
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
        // within a draw group. Each material still gets an independent
        // output stream, even if it references a shared source position.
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
            for (j in corners) {
                val id = group[i + j]
                firstSide = minOf(firstSide, id)
                remember(id)
            }
        }
    }

    private class Triangles(capacity: Int) {
        private var out = NativePacketBuffers.ints(capacity)
        fun add(a: Int, b: Int, c: Int) {
            if (out.remaining() < 3) out = grow(out)
            out.put(a).put(b).put(c)
        }
        fun finish(): IntBuffer {
            out.flip()
            return out
        }
    }

    private companion object {
        fun grow(out: IntBuffer): IntBuffer {
            val larger = NativePacketBuffers.ints(out.capacity() + maxOf(24, out.capacity() / 2))
            out.flip()
            larger.put(out)
            return larger
        }
    }

    fun stitch(indices: IntBuffer): IntBuffer {
        if (!indices.hasRemaining() || !cell.isFinite() || cell <= 0) return indices
        val out = Triangles(indices.remaining() + indices.remaining() / 2)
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
                        out.add(pivot, v, c)
                        pivot = v
                    } else {
                        out.add(pivot, start, v)
                        start = v
                    }
                }
            }
            // Preserve the original a,b,c / a,c,d order on uncut faces.
            if (second) out.add(c, pivot, start) else out.add(pivot, start, c)
        }
        for (i in indices.position() until indices.limit() step 6) {
            check()
            half(indices[i], indices[i + 1], indices[i + 2], false)
            half(indices[i + 2], indices[i + 5], indices[i], true)
        }
        return out.finish()
    }

    // A cut on a vertical face borrows a neighbouring point's coordinates,
    // but its UV projection and normal come from this very wall. Keep those
    // two source indices separate, leaving the original side triangles in
    // charge of normal accumulation (including the two-sided corner fillers).
    private var cuts = NativePacketBuffers.ints(64)
    val vertexCount get() = sourceCount + cuts.position() / 2
    fun point(id: Int) = if (id < sourceCount) id else cuts[(id - sourceCount) * 2]
    fun face(id: Int) = if (id < sourceCount) id else cuts[(id - sourceCount) * 2 + 1]

    // Once all topology is fixed, reuse the same position index to share
    // coplanar cliff endpoints. Faces meeting at hard corners keep separate
    // attributes. A two-sided filler can have a zero normal; leave it alone.
    fun shareWall(id: Int, normals: FloatBuffer): Int {
        val pos = point(id) * 3
        val key = slot(points[pos], points[pos + 1], points[pos + 2])
        val prior = table[key] - 1
        if (prior == id || prior < 0) return id
        val a = (face(id) - firstSide) * 3
        if (normals[a] == 0f && normals[a + 2] == 0f) return id
        val b = (face(prior) - firstSide) * 3
        if (b >= 0 && normals[a] == normals[b] && normals[a + 1] == normals[b + 1] &&
            normals[a + 2] == normals[b + 2]) return prior
        table.put(key, id + 1)
        return id
    }

    private fun nextHeight(from: Int, to: Int): Int {
        val x = points[from * 3]
        val z = points[from * 3 + 2]
        val start = points[from * 3 + 1]
        var limit = points[to * 3 + 1]
        val ascending = start < limit
        var i = column(x, z)
        var result = -1
        while (true) {
            val vertex = table[i] - 1
            if (vertex < 0) break
            val at = vertex * 3
            val y = points[at + 1]
            if (points[at] == x && points[at + 2] == z &&
                (if (ascending) y > start && y < limit else y < start && y > limit)) {
                limit = y
                result = vertex
            }
            i = (i + 1) and mask
        }
        return result
    }

    fun stitchWalls(indices: IntBuffer): IntBuffer {
        if (!indices.hasRemaining()) return indices
        val out = Triangles(indices.remaining() + indices.remaining() / 8)
        fun vertical(a: Int, b: Int) =
            points[a * 3] == points[b * 3] && points[a * 3 + 2] == points[b * 3 + 2]
        fun split(a: Int, b: Int, opposite: Int): Boolean {
            var point = nextHeight(a, b)
            if (point < 0) return false
            var previous = a
            do {
                if (cuts.remaining() < 2) cuts = grow(cuts)
                val id = vertexCount
                cuts.put(point).put(a)
                out.add(previous, id, opposite)
                previous = id
                point = nextHeight(point, b)
            } while (point >= 0)
            out.add(previous, b, opposite)
            return true
        }
        // Each triangle on a stepped cliff has one vertical leg. Rotate
        // the indices cyclically to keep its winding when cutting that leg.
        for (i in indices.position() until indices.limit() step 3) {
            check()
            val a = indices[i]
            val b = indices[i + 1]
            val c = indices[i + 2]
            val changed = when {
                vertical(a, b) -> split(a, b, c)
                vertical(b, c) -> split(b, c, a)
                vertical(c, a) -> split(c, a, b)
                else -> false
            }
            if (!changed) out.add(a, b, c)
        }
        return out.finish()
    }
}
