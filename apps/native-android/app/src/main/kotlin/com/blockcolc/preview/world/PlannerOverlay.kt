package com.blockcolc.preview.world

import com.blockcolc.domain.ReservedLot
import com.blockcolc.domain.RoadNode
import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import java.nio.FloatBuffer
import kotlin.math.*

enum class SandboxTool { BUILDING, LOT, ROAD, TERRAIN }

data class PlannerOverlaySpec(
    val tool: SandboxTool,
    val cursorX: Int,
    val cursorZ: Int,
    val width: Double = 13.0,
    val depth: Double = 13.0,
    val turns: Int = 0,
    val elevation: Int = 0,
    val valid: Boolean = true,
    val brushKind: String = "raise",
    val brushRadius: Int = 8,
    val brushMaterial: String? = null,
    val brushPoints: List<Pair<Int, Int>> = emptyList(),
    val lots: List<ReservedLot> = emptyList(),
    val roadNodes: List<RoadNode> = emptyList(),
    val plaza: Pair<Int, Int>? = null,
)

/** Lightweight live 3D ghost overlay for the in-world sandbox planner.
 * Lives in its own replaceable owner (PacketOwners.PLANNER) so cursor dragging
 * and brush previews render at 60fps without rebuilding static terrain. */
internal object PlannerOverlay {
    val empty by lazy { NativePacketBuilder(PacketOwners.PLANNER).build() }

    private const val VALID_GREEN = 0x42d389
    private const val INVALID_RED = 0xf05d5e
    private const val LOT_AMBER = 0xf2c14e
    private const val ROAD_CYAN = 0x52d1dc
    private const val WATER_BLUE = 0x4ca9e0
    private const val RAISE_AMBER = 0xf4a259
    private const val LOWER_INDIGO = 0x7b8cde
    private const val FLATTEN_MINT = 0x59d999
    private const val CLEAR_SLATE = 0xb8c2c8
    private const val ELEVATION_BLUE = 0x76b5ff

    fun prepare(spec: PlannerOverlaySpec?, surfaces: TerrainSurfaceTable?): NativePacketSource {
        if (spec == null) return empty
        val batches = linkedMapOf<Int, MutableList<BlockTransform>>()

        fun groundY(x: Double, z: Double): Double =
            surfaces?.sample(x, z)?.supportY ?: (VillageLayout.terrainHeightAt(x, z) - 0.5)

        fun box(x: Double, y: Double, z: Double, w: Double, h: Double, d: Double, color: Int) {
            batches.getOrPut(color) { ArrayList() } += BlockTransform.fromElements(doubleArrayOf(
                w, 0.0, 0.0, 0.0, 0.0, h, 0.0, 0.0, 0.0, 0.0, d, 0.0,
                x, y, z, 1.0,
            ))
        }

        fun rectFrame(cx: Double, cz: Double, w: Double, d: Double, y: Double, color: Int, thickness: Double = 0.42, cornerHeight: Double = 1.6) {
            val hw = w / 2.0
            val hd = d / 2.0
            box(cx, y + 0.16, cz - hd, w + thickness, 0.22, thickness, color)
            box(cx, y + 0.16, cz + hd, w + thickness, 0.22, thickness, color)
            box(cx - hw, y + 0.16, cz, thickness, 0.22, d + thickness, color)
            box(cx + hw, y + 0.16, cz, thickness, 0.22, d + thickness, color)
            for (sx in listOf(-1, 1)) for (sz in listOf(-1, 1)) {
                box(cx + sx * hw, y + cornerHeight / 2.0, cz + sz * hd, thickness * 1.15, cornerHeight, thickness * 1.15, color)
            }
        }

        // Always show subtle existing reserved lots & road hubs as orientation anchors
        for (lot in spec.lots) {
            val y = groundY(lot.x.toDouble(), lot.z.toDouble())
            rectFrame(lot.x.toDouble(), lot.z.toDouble(), lot.size.toDouble(), lot.size.toDouble(), y, LOT_AMBER, 0.30, 1.2)
        }
        val primaryPlaza = spec.plaza
        if (primaryPlaza != null) {
            val y = groundY(primaryPlaza.first.toDouble(), primaryPlaza.second.toDouble())
            box(primaryPlaza.first.toDouble(), y + 1.4, primaryPlaza.second.toDouble(), 1.1, 2.6, 1.1, ROAD_CYAN)
        }
        for (node in spec.roadNodes) {
            val y = groundY(node.x.toDouble(), node.z.toDouble())
            val h = if (node.kind == "plaza") 2.6 else 1.8
            box(node.x.toDouble(), y + h / 2.0, node.z.toDouble(), 0.9, h, 0.9, ROAD_CYAN)
        }

        val cx = spec.cursorX.toDouble()
        val cz = spec.cursorZ.toDouble()
        val cy = groundY(cx, cz)
        val cursorColor = if (spec.valid) VALID_GREEN else INVALID_RED

        when (spec.tool) {
            SandboxTool.BUILDING -> {
                val liftedY = cy + spec.elevation
                rectFrame(cx, cz, spec.width, spec.depth, liftedY, cursorColor, 0.50, 2.4)
                if (spec.elevation != 0) {
                    val base = min(cy, liftedY)
                    val span = abs(spec.elevation).toDouble().coerceAtLeast(0.4)
                    box(cx, base + span / 2.0, cz, spec.width * 0.94, span, spec.depth * 0.94, ELEVATION_BLUE)
                }
                // Entrance direction chevron
                val angle = spec.turns * (PI / 2.0)
                val reach = (if (spec.turns % 2 != 0) spec.width else spec.depth) / 2.0 + 2.2
                val ex = cx + sin(angle) * reach
                val ez = cz + cos(angle) * reach
                box(ex, liftedY + 0.55, ez, 1.2, 0.65, 1.2, cursorColor)
                box(cx + sin(angle) * (reach + 1.2), liftedY + 0.55, cz + cos(angle) * (reach + 1.2), 0.7, 0.55, 0.7, cursorColor)
            }
            SandboxTool.LOT -> {
                rectFrame(cx, cz, spec.width, spec.depth, cy, cursorColor, 0.50, 2.2)
            }
            SandboxTool.ROAD -> {
                rectFrame(cx, cz, 5.0, 5.0, cy, cursorColor, 0.42, 1.8)
                box(cx, cy + 1.8, cz, 0.95, 3.2, 0.95, cursorColor)
            }
            SandboxTool.TERRAIN -> {
                val brushColor = when (spec.brushKind) {
                    "raise" -> RAISE_AMBER
                    "lower" -> LOWER_INDIGO
                    "flatten" -> FLATTEN_MINT
                    "water" -> WATER_BLUE
                    "clear" -> CLEAR_SLATE
                    "paint" -> when (spec.brushMaterial) {
                        "stone" -> 0x8b98a0
                        "sand" -> 0xe7d294
                        "snow" -> 0xf2f7fc
                        "terracotta" -> 0xc4734d
                        "dirt" -> 0x9b7956
                        else -> VALID_GREEN
                    }
                    else -> VALID_GREEN
                }
                val r = spec.brushRadius.toDouble()
                val ringCount = (spec.brushRadius * 2).coerceIn(14, 32)
                for (i in 0 until ringCount) {
                    val a = i * (2.0 * PI / ringCount)
                    val px = cx + cos(a) * r
                    val pz = cz + sin(a) * r
                    val py = groundY(px, pz)
                    box(px, py + 0.45, pz, 0.72, 0.45, 0.72, brushColor)
                }
                box(cx, cy + 1.2, cz, 0.65, 2.2, 0.65, brushColor)
                // Draw polyline stroke vertices & connector dots if active
                for (i in spec.brushPoints.indices) {
                    val pt = spec.brushPoints[i]
                    val py = groundY(pt.first.toDouble(), pt.second.toDouble())
                    box(pt.first.toDouble(), py + 0.9, pt.second.toDouble(), 1.1, 1.4, 1.1, brushColor)
                    if (i > 0) {
                        val prev = spec.brushPoints[i - 1]
                        val steps = max(2, hypot((pt.first - prev.first).toDouble(), (pt.second - prev.second).toDouble()).toInt() / 2)
                        for (s in 1 until steps) {
                            val t = s.toDouble() / steps
                            val sx = prev.first + (pt.first - prev.first) * t
                            val sz = prev.second + (pt.second - prev.second) * t
                            box(sx, groundY(sx, sz) + 0.45, sz, 0.65, 0.45, 0.65, brushColor)
                        }
                    }
                }
            }
        }

        val cube = CuboidGeometry.create()
        val builder = NativePacketBuilder(PacketOwners.PLANNER)
        for ((ink, instances) in batches) {
            val rgb = LinearRgb.fromSrgb(ink)
            val material = NativeRenderMaterial(
                color = rgb,
                emission = rgb,
                emissionStrength = 1.85f,
            )
            val transforms = FloatArray(instances.size * 16)
            instances.forEachIndexed { i, m -> repeat(16) { transforms[i * 16 + it] = m[it].toFloat() } }
            builder.add(cube, material, FloatBuffer.wrap(transforms), castShadow = false, receiveShadow = false, priority = 5)
        }
        return builder.build()
    }
}
