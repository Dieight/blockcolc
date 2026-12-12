package com.blockcolc.world

import com.blockcolc.world.generation.TerrainSurfaceTable
import kotlin.math.abs
import kotlin.math.max

/** Local slots only. Picking this dynamic layer must never select an orbit
 * target, or put a friend's identifier in the renderer's scene/diagnostics. */
class NativeHousePicks private constructor(
    private val parts: List<Part>,
    private val ground: TerrainSurfaceTable?,
    private val highestGround: Double,
) {
    private class Part(val slot: Int, val bounds: PickBox)

    class Builder {
        private val parts = ArrayList<Part>()
        fun box(slot: Int, x: Double, y: Double, z: Double, width: Double, height: Double, depth: Double) {
            require(slot >= 0 && width > 0 && height > 0 && depth > 0)
            parts += Part(slot, PickBox(
                doubleArrayOf(x - width / 2, y - height / 2, z - depth / 2),
                doubleArrayOf(x + width / 2, y + height / 2, z + depth / 2),
            ))
        }
        fun build(ground: TerrainSurfaceTable? = null, highestGround: Double = 0.0) =
            NativeHousePicks(parts.toList(), ground, highestGround)
    }

    /** Parts are the same axis-aligned cuboids as the draw instances. A roof
     * gap isn't a hit. Ordinary buildings, animals and terrain win in front. */
    fun pick(ray: NativePickRay, world: NativeWorldPickIndex, inFront: Double): Int? {
        var nearest = inFront
        var slot: Int? = null
        for (part in parts) {
            val distance = part.bounds.near(ray, nearest)
            if (distance < nearest) {
                nearest = distance
                slot = part.slot
            }
        }
        return slot?.takeUnless { world.occluded(ray, nearest) || terrainInFront(ray, nearest) }
    }

    // Paper art omits the static terrain from its triangle index. Walk only
    // the short, potentially occluded tail of the ray, never its sky offset.
    private fun terrainInFront(ray: NativePickRay, distance: Double): Boolean {
        val surface = ground ?: return false
        val dir = ray.direction
        if (dir.y >= 0.0) return false
        val step = .45 / max(abs(dir.x), max(abs(dir.y), abs(dir.z)))
        var t = distance - .025
        while (t > 0.0) {
            val y = ray.origin.y + t * dir.y
            if (y > highestGround) return false
            val cell = surface.sample(ray.origin.x + t * dir.x, ray.origin.z + t * dir.z)
            if (cell != null && y < cell.supportY - .5) return true
            t -= step
        }
        return false
    }

    companion object {
        val EMPTY = NativeHousePicks(emptyList(), null, 0.0)
    }
}
