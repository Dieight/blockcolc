package com.blockcolc.preview.world

import com.blockcolc.world.generation.*
import kotlin.math.*

internal enum class HouseLand { SKY, SEA, HILLSIDE, GROUND, MAQUETTE }
internal data class HouseSite(
    val point: BlockPoint,
    val land: HouseLand,
    val drop: Double = 0.0,
    val soil: TerrainMaterial = TerrainMaterial.GRASS,
)

/** Retain only the selected berths. Search on the generation worker while
 * the terrain table is already resident; a lazy bound function would keep
 * the old world alive when there are no residents to trigger its release.
 * Only paper omits terrain from its pick index and needs the table later. */
class Neighbourhood private constructor(
    val paper: Boolean,
    internal val surfaces: TerrainSurfaceTable?,
    internal val highestGround: Double,
    internal val sites: List<HouseSite>,
    internal val companionAnchor: BlockPoint? = null,
    internal val companionSpan: Double = 7.0,
    internal val darkSurface: Boolean = false,
) {
    val berths get() = sites.map { it.point }

    constructor(points: List<BlockPoint>, paper: Boolean) :
        this(paper, null, 0.0, points.map { HouseSite(it, HouseLand.GROUND) })

    companion object {
        val EMPTY = Neighbourhood(emptyList(), false)
        const val LIMIT = 16
        fun locate(world: WorldTerrainPlan, paper: Boolean, cancelled: () -> Boolean = { false }): Neighbourhood {
            if (world.input.buildings.isEmpty()) return EMPTY
            val sites = HouseSites(world, cancelled).locate()
            val focus = world.input.buildings.firstOrNull { it.fact.active } ?: world.input.buildings.first()
            val p = focus.placement
            val b = focus.blueprint.bounds
            val h = (b.maxY - b.minY + 1).toDouble()
            val anchor = BlockPoint(p.worldPosition.x, p.worldPosition.y + max(3.5, h * 0.72), p.worldPosition.z)
            val span = hypot(p.footprint.width, p.footprint.depth) * 0.5 + 2.2
            return Neighbourhood(paper, if (paper) world.surfaces else null, world.terrain.bounds.maxY, sites, anchor, span)
        }

        /** Museum gallery companion study lamps arranged cleanly on the outer rim
         * of the single-building plinth/island (y = 0.0) for all single-building
         * backdrops. Deterministic and O(1) without touching terrain. */
        fun forSingle(
            hx: Int,
            hz: Int,
            maquette: Boolean,
            darkSurface: Boolean,
            paper: Boolean,
            frontal: Boolean = false,
        ): Neighbourhood {
            val rx = hx - 0.15
            val rz = hz - 0.15
            val midZ = max(1.0, hz * 0.45)
            val midX = max(1.0, hx * 0.45)
            val sideZ = max(1.0, hz - 1.5)
            val sideX = max(1.0, hx - 1.5)
            // For eye-level frontal dioramas (viewed along -Z), arrange lamps symmetrically
            // along the left/right flanks so no lamp blocks the frontal bottle face.
            val sites = if (frontal) listOf(
                HouseSite(BlockPoint(-rx, 0.0, midZ), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(rx, 0.0, midZ), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(-rx, 0.0, 0.0), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(rx, 0.0, 0.0), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(-rx, 0.0, -midZ), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(rx, 0.0, -midZ), HouseLand.MAQUETTE),
            ) else listOf(
                HouseSite(BlockPoint(midX, 0.0, rz), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(-rx, 0.0, midZ), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(rx, 0.0, -midZ), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(-midX, 0.0, -rz), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(-rx, 0.0, -sideZ), HouseLand.MAQUETTE),
                HouseSite(BlockPoint(sideX, 0.0, -rz), HouseLand.MAQUETTE),
            )
            return Neighbourhood(paper, null, 0.0, sites, companionAnchor = null, companionSpan = 0.0, darkSurface = maquette && darkSurface)
        }
    }
}

/** A read-only overlay. Never feed these into settlement bounds, road routing,
 * the static terrain cache, the album, or the normal project orbit list. */
private class HouseSites(world: WorldTerrainPlan, private val cancelled: () -> Boolean) {
    private fun checkpoint() {
        if (cancelled() || Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException("House search superseded")
    }
    private val environment = world.input.spatial.environment
    private val surfaces = world.surfaces
    private val radius = world.terrain.framingBounds.maxX
    private val shoreline = world.terrain.oceanMain?.radius ?: 0.0
    private val coreY = world.input.buildings.minOf { it.placement.worldPosition.y }
    private val roads = world.input.spatial.roads
    private val obstacles = buildList {
        for (b in world.input.buildings) with(b.placement) {
            add(SceneryRect(worldPosition.x, worldPosition.z, footprint.width, footprint.depth))
        }
        for (b in world.rewards) with(b.support.placement) {
            add(SceneryRect(worldPosition.x, worldPosition.z, footprint.width, footprint.depth))
        }
        for (lot in world.input.facts.plan.lots) {
            add(SceneryRect(lot.x.toDouble(), lot.z.toDouble(), lot.size.toDouble(), lot.size.toDouble()))
        }
    }
    private val scenery = world.scenery.objects.map { it.rect }
    private val found = ArrayList<HouseSite>(Neighbourhood.LIMIT)

    private fun clear(x: Double, z: Double, margin: Double): Boolean {
        fun overlaps(r: SceneryRect) =
            abs(r.x - x) < r.width / 2 + margin && abs(r.z - z) < r.depth / 2 + margin
        return found.none {
            val gap = margin + (if (it.land == HouseLand.SEA || it.land == HouseLand.SKY) 5.0 else 3.6)
            abs(it.point.x - x) < gap && abs(it.point.z - z) < gap
        } && obstacles.none(::overlaps) &&
            roads.none { abs(it.x - x) < margin + .5 && abs(it.z - z) < margin + .5 } &&
            scenery.none(::overlaps)
    }

    // Begin on the far shore, offset from the central skyline. Alternate the
    // two sides, then fill the gaps so a few friends never appear as a grid.
    private fun angle(i: Int): Double {
        checkpoint()
        val sector = Integer.reverse(i / 2) ushr 28
        return 5 * PI / 4 + (if (i % 2 == 0) 1 else -1) * (sector + .5) * PI / 16
    }

    private fun sky() {
        for (i in 0 until 32) {
            val a = angle(i)
            val r = radius + 8.0 + (i % 3) * 1.5
            val x = round(r * cos(a))
            val z = round(r * sin(a))
            if (!clear(x, z, 5.0)) continue
            if (surfaces.footprint(TerrainPlanBounds(x - 4.5, x + 4.5, z - 4.5, z + 4.5)) != null) continue
            found += HouseSite(BlockPoint(x, coreY + (i % 3) - 1.0, z), HouseLand.SKY)
            if (found.size == Neighbourhood.LIMIT) break
        }
    }

    private fun sea(count: Int) {
        val start = if (shoreline > 0) shoreline * .76 else max(12.0, radius * .42)
        val end = if (shoreline > 0) shoreline * 1.58 + 32 else (radius + 100) * 1.5
        for (i in 0 until 32) {
            // A far-shore plot dead-centre often sits behind the settlement
            // skyline. Start one sector to its right without changing the
            // camera fit or sacrificing any berths.
            val a = angle(when (i) { 0 -> 8; 8 -> 0; else -> i })
            val step = max(3.0, (end - start) / 44)
            var r = start
            while (r <= end) {
                val x = round(r * cos(a))
                val z = round(r * sin(a))
                r += step
                val center = surfaces.sample(x, z) ?: continue
                if (!center.water) continue
                val tiles = surfaces.footprint(TerrainPlanBounds(x - 5, x + 5, z - 5, z + 5))
                if (tiles?.hasLand == true || !clear(x, z, 5.0)) continue
                found += HouseSite(BlockPoint(x, center.supportY + .85, z), HouseLand.SEA)
                if (found.size == count) return
                break
            }
        }
    }

    private fun land(hill: Boolean, count: Int) {
        val bySector = Array(32) { ArrayList<HouseSite>() }
        val step = max(5.0, radius / 18)
        // Probe the actual support surface (including the hand-planned lots),
        // not a second procedural terrain field that might differ from it.
        for (i in bySector.indices) {
            val a = angle(i)
            var r = if (hill) 12.0 else 9.0
            while (r <= max(140.0, radius + 96)) {
                val x = round(r * cos(a))
                val z = round(r * sin(a))
                r += step
                val center = surfaces.sample(x, z) ?: continue
                if (center.water || hill && center.supportY < max(5.0, coreY + 2.0)) continue
                val tiles = surfaces.footprint(TerrainPlanBounds(x - 3, x + 3, z - 3, z + 3))
                if (tiles == null || tiles.hasWater) continue
                val low = tiles.low
                val high = tiles.high
                if (high - low > if (hill) 3.1 else 1.1) continue
                bySector[i] += HouseSite(
                    BlockPoint(x, high - .5, z),
                    if (hill) HouseLand.HILLSIDE else HouseLand.GROUND, high - low, center.material,
                )
            }
        }
        // Prefer local ridges for valley, mix the coastal biomes before
        // repeating a material. Don't stack all homes on one mountain.
        val used = mutableSetOf<TerrainMaterial>()
        for (pass in 0..2) for (sector in bySector) {
            val options = if (hill) sector.sortedBy {
                hypot(it.point.x, it.point.z) - min(it.point.y, 18.0) * 2
            } else sector
            val candidate = options.firstOrNull {
                (hill || pass > 0 || it.soil !in used) && clear(it.point.x, it.point.z, 3.6)
            } ?: continue
            found += candidate
            used += candidate.soil
            if (found.size == count) return
        }
    }

    fun locate(): List<HouseSite> {
        val limit = Neighbourhood.LIMIT
        when (environment) {
            WorldEnvironment.FLOATING -> sky()
            WorldEnvironment.OCEAN -> sea(limit)
            WorldEnvironment.VALLEY -> land(true, limit)
            WorldEnvironment.COAST -> {
                land(false, limit / 2)
                val split = found.size
                sea(limit)
                if (found.size < limit) land(false, limit)
                val land = found.filter { it.land == HouseLand.GROUND }
                val water = found.filter { it.land == HouseLand.SEA }
                if (split > 0 && water.isNotEmpty()) {
                    val merged = buildList {
                        for (i in 0 until max(land.size, water.size)) {
                            land.getOrNull(i)?.let(::add)
                            water.getOrNull(i)?.let(::add)
                        }
                    }
                    return prioritizeFrontRow(merged)
                }
            }
        }
        return prioritizeFrontRow(found.toList())
    }

    /** Promote up to 4 closest foreground berths so top-ordered friends appear
     * comfortably within view of the main village while keeping outer variety. */
    private fun prioritizeFrontRow(sites: List<HouseSite>): List<HouseSite> {
        if (sites.size <= 4) return sites
        val closest = sites.sortedBy { hypot(it.point.x, it.point.z) }.take(4).toSet()
        val front = sites.filter { it in closest }.sortedBy { hypot(it.point.x, it.point.z) }
        val outer = sites.filter { it !in closest }
        return front + outer
    }
}
