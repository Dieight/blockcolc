package com.blockcolc.world.generation

import kotlin.math.*

enum class TerrainStampKind(val wire: String) {
    FLATTEN("flatten"),
    RAISE("raise"),
    LOWER("lower"),
    WATER("water"),
    PAINT("paint"),
    CLEAR("clear");

    companion object {
        fun fromWire(value: String): TerrainStampKind =
            entries.firstOrNull { it.wire == value } ?: throw IllegalArgumentException("Unknown terrain stamp kind: $value")
    }
}

/** Deterministic vector terrain edit. Keeps saves tiny and cloud-safe while
 * supporting circular brushes and multi-point river/ridge strokes. */
data class TerrainStampSpec(
    val kind: TerrainStampKind,
    val x: Int,
    val z: Int,
    val radius: Int,
    val delta: Int = 0,
    val material: TerrainMaterial? = null,
    val points: List<RoadCell> = emptyList(),
) {
    init {
        require(x in -112..112 && z in -112..112 && radius in 2..28 && delta in -6..14)
        if (kind == TerrainStampKind.PAINT) require(material != null && material != TerrainMaterial.WATER && material != TerrainMaterial.ICE)
        else require(material == null)
        require(points.isEmpty() || points.size in 2..6)
    }

    fun signature(): String = buildString {
        append(kind.wire).append(':').append(x).append(',').append(z).append(',').append(radius)
        if (delta != 0) append(',').append(delta)
        if (material != null) append(',').append(material.wireValue)
        if (points.isNotEmpty()) {
            append('[')
            for (pt in points) append(pt.x).append(',').append(pt.z).append(';')
            append(']')
        }
    }
}

data class TerrainPreviewSample(val height: Double, val material: TerrainMaterial, val isWater: Boolean)

class TerrainStampField(
    val stamps: List<TerrainStampSpec>,
    placements: List<VillagePlacement>,
    private val environment: WorldEnvironment,
    anchorHeight: (Double, Double) -> Double,
) {
    private data class PadBox(val minX: Double, val maxX: Double, val minZ: Double, val maxZ: Double)
    private data class PreparedStamp(
        val spec: TerrainStampSpec,
        val minX: Double,
        val maxX: Double,
        val minZ: Double,
        val maxZ: Double,
        val anchorY: Double,
    )

    private val protectedPads = placements.map { p ->
        val hw = p.footprint.width / 2.0 + 1.5
        val hd = p.footprint.depth / 2.0 + 1.5
        PadBox(p.worldPosition.x - hw, p.worldPosition.x + hw, p.worldPosition.z - hd, p.worldPosition.z + hd)
    }

    private val prepared = stamps.map { spec ->
        val reach = spec.radius + 3.0
        var minX = spec.x - reach
        var maxX = spec.x + reach
        var minZ = spec.z - reach
        var maxZ = spec.z + reach
        for (pt in spec.points) {
            minX = min(minX, pt.x - reach)
            maxX = max(maxX, pt.x + reach)
            minZ = min(minZ, pt.z - reach)
            maxZ = max(maxZ, pt.z + reach)
        }
        PreparedStamp(spec, minX, maxX, minZ, maxZ, anchorHeight(spec.x.toDouble(), spec.z.toDouble()))
    }

    val active get() = prepared.isNotEmpty()

    private fun onProtectedPad(x: Double, z: Double): Boolean =
        protectedPads.any { x >= it.minX && x <= it.maxX && z >= it.minZ && z <= it.maxZ }

    private fun distanceTo(spec: TerrainStampSpec, x: Double, z: Double): Double {
        if (spec.points.size < 2) return hypot(x - spec.x, z - spec.z)
        var best = Double.POSITIVE_INFINITY
        for (i in 0 until spec.points.lastIndex) {
            val a = spec.points[i]
            val b = spec.points[i + 1]
            val dx = (b.x - a.x).toDouble()
            val dz = (b.z - a.z).toDouble()
            val lenSq = dx * dx + dz * dz
            val t = if (lenSq <= 1e-6) 0.0 else (((x - a.x) * dx + (z - a.z) * dz) / lenSq).coerceIn(0.0, 1.0)
            val px = a.x + dx * t
            val pz = a.z + dz * t
            best = min(best, hypot(x - px, z - pz))
        }
        return best
    }

    fun preview(x: Double, z: Double, baseHeight: Double, baseMaterial: TerrainMaterial, baseWater: Boolean): TerrainPreviewSample {
        val result = apply(x, z, TerrainSample(baseHeight, baseMaterial, 0.0, 0.5, if (baseWater) TerrainWater.LAKE else TerrainWater.NONE, 0.0))
        return TerrainPreviewSample(result.height, result.material, result.waterKind != TerrainWater.NONE)
    }

    internal fun apply(x: Double, z: Double, base: TerrainSample): TerrainSample {
        if (prepared.isEmpty() || abs(x) > 144.0 || abs(z) > 144.0) return base
        val protected = onProtectedPad(x, z)
        var height = base.height
        var material = base.material
        var waterKind = base.waterKind
        var influence = base.supportInfluence
        var changed = false

        for (entry in prepared) {
            if (x < entry.minX || x > entry.maxX || z < entry.minZ || z > entry.maxZ) continue
            val spec = entry.spec
            if (spec.kind == TerrainStampKind.CLEAR) continue
            val d = distanceTo(spec, x, z)
            val outer = spec.radius + 2.5
            if (d >= outer) continue
            val inner = spec.radius * 0.48
            val weight = 1.0 - TerrainMath.smooth(inner, outer, d)
            if (weight <= 1e-4) continue

            when (spec.kind) {
                TerrainStampKind.FLATTEN -> {
                    if (protected) continue
                    val target = (TerrainMath.round(entry.anchorY) + spec.delta)
                        .coerceIn(if (environment == WorldEnvironment.OCEAN) 1.0 else 0.0, 42.0)
                    height = TerrainMath.round(height + (target - height) * weight)
                    if (waterKind != TerrainWater.NONE && height >= 1.0) {
                        waterKind = TerrainWater.NONE
                        material = TerrainMaterial.GRASS
                    }
                    influence = max(influence, weight * 0.35)
                    changed = true
                }
                TerrainStampKind.RAISE -> {
                    if (protected) continue
                    val lift = (if (spec.delta > 0) spec.delta else 4).toDouble()
                    val next = min(44.0, TerrainMath.round(height + lift * weight))
                    if (next > height) {
                        height = next
                        if (waterKind != TerrainWater.NONE && height >= 1.0) {
                            waterKind = TerrainWater.NONE
                            material = if (height >= 18.0) TerrainMaterial.STONE else TerrainMaterial.GRASS
                        } else if (height >= 20.0 && material == TerrainMaterial.GRASS) {
                            material = TerrainMaterial.STONE
                        }
                        changed = true
                    }
                }
                TerrainStampKind.LOWER -> {
                    if (protected) continue
                    val drop = (if (spec.delta < 0) -spec.delta else if (spec.delta > 0) spec.delta else 3).toDouble()
                    val floorY = if (environment == WorldEnvironment.FLOATING) 0.0 else 0.0
                    val next = max(floorY, TerrainMath.round(height - drop * weight))
                    if (next < height) {
                        height = next
                        changed = true
                    }
                }
                TerrainStampKind.WATER -> {
                    if (protected) continue
                    val waterY = when (environment) {
                        WorldEnvironment.OCEAN -> 0.0
                        WorldEnvironment.FLOATING -> max(0.0, TerrainMath.round(entry.anchorY) - 1.0)
                        else -> max(0.0, min(TerrainMath.round(entry.anchorY) - 1.0, 6.0))
                    }
                    if (d <= spec.radius) {
                        height = min(height, waterY)
                        material = TerrainMaterial.WATER
                        waterKind = TerrainWater.LAKE
                        changed = true
                    } else if (waterKind == TerrainWater.NONE && d <= spec.radius + 1.8) {
                        height = TerrainMath.round(height + (waterY + 1.0 - height) * weight)
                        if (material == TerrainMaterial.GRASS || material == TerrainMaterial.DIRT) {
                            material = TerrainMaterial.SAND
                        }
                        changed = true
                    }
                }
                TerrainStampKind.PAINT -> {
                    if (waterKind != TerrainWater.NONE || d > spec.radius) continue
                    material = checkNotNull(spec.material)
                    changed = true
                }
                TerrainStampKind.CLEAR -> Unit
            }
        }
        return if (!changed) base else base.copy(height = height, material = material, waterKind = waterKind, supportInfluence = influence)
    }

    companion object {
        fun sceneryExclusions(stamps: List<TerrainStampSpec>): List<SceneryRect> = buildList {
            for (stamp in stamps) {
                if (stamp.kind != TerrainStampKind.CLEAR && stamp.kind != TerrainStampKind.WATER && stamp.kind != TerrainStampKind.FLATTEN) continue
                val size = stamp.radius * 2.0 + 2.0
                if (stamp.points.size < 2) {
                    add(SceneryRect(stamp.x.toDouble(), stamp.z.toDouble(), size, size))
                } else {
                    for (pt in stamp.points) add(SceneryRect(pt.x.toDouble(), pt.z.toDouble(), size, size))
                }
            }
        }
    }
}
