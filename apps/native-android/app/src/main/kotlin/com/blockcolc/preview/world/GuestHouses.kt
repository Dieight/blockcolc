package com.blockcolc.preview.world

import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import java.nio.FloatBuffer
import kotlin.math.*

/** Only visual state reaches the renderer. No names, tokens, task data or
 * record identifiers are packed into a world, disk cache or backup. */
internal data class VisitorLight(
    val roof: Int,
    val lit: Boolean,
    val together: Boolean,
    val variant: Int = 0,
    val goalReached: Boolean = false,
) {
    companion object {
        private val palette = intArrayOf(0xc9573c, 0x427e9d, 0xb57b36, 0x5b8d62, 0x8c6893, 0x378481, 0xa75866, 0x576cad)
        fun colour(id: String) = palette[id.hashCode().mod(palette.size)]
        fun variantFor(id: String, environment: String? = null): Int = when (environment) {
            "ocean-island" -> 1
            "natural-valley" -> 2
            "classic-island" -> 3
            "mosaic-coast" -> 0
            else -> id.hashCode().mod(4)
        }
    }
}

internal data class HouseLayer(
    val source: NativePacketSource,
    val solids: List<AnimalSolid>,
    val picks: NativeHousePicks,
)

/** One dynamic owner shared by Settlement and Single-Building modes. A status
 * change only changes its materials and glints, never the world or camera. */
internal object GuestHouses {
    val empty by lazy { NativePacketBuilder(PacketOwners.NEIGHBOURS).build() }
    private val hidden by lazy { HouseLayer(empty, emptyList(), NativeHousePicks.EMPTY) }
    private const val TIMBER = 0x795034
    private const val WALL = 0xffe3aa
    private const val GLASS = 0x445968
    private const val LAMP = 0xffde75
    private const val EMBER = 0xff944d
    private const val STAR = 0x92fff3
    private const val GOLD = 0xffc857
    private const val STONE = 0x626c6a
    private const val MAQUETTE_LIGHT = 0xdcd9cf
    private const val MAQUETTE_DARK = 0x2c3330
    private const val MAQUETTE_IDLE = 0x798486
    private const val LAMP_STEM_LIGHT = 0x4c4640
    private const val LAMP_STEM_DARK = 0x757b77
    private const val TURF = 0x81a759
    private const val BEACH = 0xdfbf83

    fun prepare(layout: Neighbourhood, lights: List<VisitorLight>): HouseLayer {
        if (lights.isEmpty() || layout.sites.isEmpty()) return hidden
        val batches = linkedMapOf<Int, MutableList<BlockTransform>>()
        val emissiveBatches = linkedMapOf<Int, MutableList<BlockTransform>>()
        val solids = ArrayList<AnimalSolid>()
        val picks = NativeHousePicks.Builder()

        // In single-building gallery mode (6 lamp slots), prioritize actively focusing friends
        // while preserving each resident's true slot index for accurate pick mapping.
        val isSingleGallery = layout.sites.firstOrNull()?.land == HouseLand.MAQUETTE
        val indexedGuests: List<IndexedValue<VisitorLight>> = if (isSingleGallery && lights.size > layout.sites.size) {
            val indexed = lights.withIndex().toList()
            (indexed.filter { it.value.lit } + indexed.filterNot { it.value.lit }).take(layout.sites.size)
        } else {
            lights.withIndex().take(layout.sites.size)
        }

        for ((siteIndex, entry) in indexedGuests.withIndex()) {
            val index = entry.index
            val guest = entry.value
            val site = layout.sites[siteIndex]
            val p = site.point
            val scale = 1.0
            val houseAnchor = if (site.land == HouseLand.MAQUETTE) {
                BlockPoint(p.x, p.y + (if (guest.lit) 2.75 else 2.25), p.z)
            } else {
                BlockPoint(p.x, p.y + (if (guest.lit) 5.85 else 4.35), p.z)
            }
            fun box(
                x: Double, y: Double, z: Double,
                w: Double, h: Double, d: Double,
                color: Int, clickable: Boolean = true, glow: Boolean = false,
            ) {
                val sw = w * scale; val sh = h * scale; val sd = d * scale
                val px = p.x + x * scale; val py = p.y + y * scale; val pz = p.z + z * scale
                val transform = BlockTransform.fromElements(doubleArrayOf(
                    sw, 0.0, 0.0, 0.0, 0.0, sh, 0.0, 0.0, 0.0, 0.0, sd, 0.0,
                    px, py, pz, 1.0,
                ))
                (if (glow) emissiveBatches else batches).getOrPut(color) { ArrayList() } += transform
                if (clickable) picks.box(index, px, py, pz, sw, sh, sd, houseAnchor)
            }
            fun solid(tag: String, half: Double, bottom: Double, top: Double, x: Double = 0.0, z: Double = 0.0) {
                if (site.land == HouseLand.MAQUETTE) return
                val owner = PacketOwners.NEIGHBOURS
                solids += AnimalSolid("$owner:$index:$tag", owner,
                    p.x + x - half, p.x + x + half, p.y + bottom, p.y + top,
                    p.z + z - half, p.z + z + half, walkable = false)
            }

            if (site.land == HouseLand.MAQUETTE) {
                // Museum gallery companion study lamp resting cleanly on the single-building
                // rim (y = 0.0): architectural pedestal, friend-color brass collar, slender
                // stem, and warm glowing study lantern when focusing (matte glass when idle).
                val plinthColor = if (layout.darkSurface) MAQUETTE_DARK else MAQUETTE_LIGHT
                val stemColor = if (layout.darkSurface) LAMP_STEM_DARK else LAMP_STEM_LIGHT
                box(0.0, 0.27, 0.0, 0.96, 0.54, 0.96, plinthColor)
                box(0.0, 0.61, 0.0, 1.04, 0.14, 1.04, guest.roof, glow = guest.lit)
                box(0.0, 1.03, 0.0, 0.24, 0.70, 0.24, stemColor)
                box(0.0, 1.41, 0.0, 0.58, 0.10, 0.58, guest.roof)
                if (guest.lit) {
                    box(0.0, 1.84, 0.0, 0.62, 0.76, 0.62, LAMP, glow = true)
                    box(0.0, 2.30, 0.0, 0.86, 0.16, 0.86, guest.roof)
                    box(0.0, 2.45, 0.0, 0.32, 0.14, 0.32, GOLD, clickable = false, glow = true)
                    if (guest.together) {
                        box(-0.36, 2.74, 0.0, 0.22, 0.22, 0.22, EMBER, clickable = false, glow = true)
                        box(0.36, 2.74, 0.0, 0.22, 0.22, 0.22, STAR, clickable = false, glow = true)
                    } else {
                        box(0.0, 2.72, 0.0, 0.20, 0.20, 0.20, GOLD, clickable = false, glow = true)
                    }
                } else {
                    box(0.0, 1.77, 0.0, 0.54, 0.62, 0.54, MAQUETTE_IDLE)
                    box(0.0, 2.15, 0.0, 0.78, 0.14, 0.78, guest.roof)
                }
                if (guest.goalReached) {
                    box(-0.36, 0.75, 0.36, 0.16, 0.16, 0.16, GOLD, clickable = false, glow = true)
                    box(0.36, 0.75, 0.36, 0.16, 0.16, 0.16, GOLD, clickable = false, glow = true)
                }
                continue
            }

            when (site.land) {
                HouseLand.SKY, HouseLand.SEA -> {
                    val sky = site.land != HouseLand.SEA
                    box(0.0, -.21, 0.0, 7.0, .42, 7.0, TURF)
                    val rim = if (sky) TIMBER else BEACH
                    box(0.0, -.72, 0.0, 7.0, .6, 7.0, rim)
                    box(0.0, -.82, 0.0, 9.0, .88, 5.0, rim)
                    box(.5, -.82, 0.0, 4.0, .88, 9.0, rim)
                    if (sky) {
                        box(0.0, -1.74, 0.0, 7.0, 1.44, 6.0, STONE)
                        box(-.5, -2.94, 0.0, 4.0, .96, 4.0, STONE)
                        box(-1.0, -3.91, .5, 1.0, .98, 1.0, STONE)
                    } else {
                        box(0.0, -1.32, 0.0, 8.0, .64, 7.0, BEACH)
                    }
                    box(-2.8, .34, 2.5, .9, .68, 1.0, 0x416d4b)
                    box(-2.8, .62, 1.6, .8, 1.24, .8, 0x548756)
                    solid("islet", 4.5, if (sky) -4.4 else -1.64, .08)
                    solid("shrub", .55, 0.0, 1.24, -2.8, 2.0)
                }
                HouseLand.HILLSIDE, HouseLand.GROUND -> {
                    val top = when (site.soil) {
                        TerrainMaterial.SNOW, TerrainMaterial.ICE -> 0xcbdde1
                        TerrainMaterial.TERRACOTTA -> 0xb56b43
                        TerrainMaterial.SAND -> BEACH
                        TerrainMaterial.STONE -> STONE
                        else -> TURF
                    }
                    val depth = site.drop + .32
                    box(0.0, -depth / 2, 0.0, 5.6, depth, 5.6, STONE)
                    box(0.0, .045, 0.0, 5.9, .09, 5.9, top)
                    solid("ledge", 2.95, -depth, .09)
                }
                HouseLand.MAQUETTE -> Unit
            }

            val pane = if (guest.lit) LAMP else GLASS
            val glowPane = guest.lit
            box(0.0, .18, 0.0, 4.9, .36, 4.9, TIMBER)
            val wallColor = when (guest.variant.mod(4)) {
                1 -> 0xf4efe6 // coastal lime plaster
                2 -> 0xe6d5b8 // valley stone-timber
                else -> WALL
            }
            box(0.0, 1.4, 0.0, 3.6, 2.2, 3.3, wallColor)
            for (side in listOf(-1, 1)) {
                box(side * 1.8, 1.6, 0.0, .11, 1.05, 1.52, pane, glow = glowPane)
                box(0.0, 1.6, side * 1.67, 2.52, .95, .11, pane, glow = glowPane)
                box(0.0, 1.16, side * 1.74, .73, 1.73, .1, TIMBER)
            }
            // Architectural roof silhouettes by environment variant
            when (guest.variant.mod(4)) {
                1 -> {
                    // Coastal mini lighthouse turret + cottage roof
                    for (i in 0..1) box(0.0, 2.67 + i * .52, 0.0, 4.35 - 1.15 * i, .54, 4.05, guest.roof)
                    box(1.15, 3.65, -0.70, 1.15, 1.75, 1.15, 0xf4efe6)
                    box(1.15, 4.72, -0.70, 0.92, 0.62, 0.92, pane, glow = glowPane)
                    box(1.15, 5.18, -0.70, 1.24, 0.34, 1.24, guest.roof)
                }
                2 -> {
                    // Valley steep stone chalet + timber porch beam
                    for (i in 0..2) box(0.0, 2.62 + i * .58, 0.0, 4.66 - 1.28 * i, .60, 4.36, guest.roof)
                    box(0.0, 1.05, 1.98, 2.8, 0.24, 0.65, TIMBER)
                    box(1.22, 3.65, -0.74, .82, 1.45, .82, STONE)
                    box(1.22, 4.44, -0.74, .98, .22, .98, pane, glow = glowPane)
                }
                3 -> {
                    // Floating wind-chime pavilion with upturned eaves + lantern pole
                    box(0.0, 2.65, 0.0, 4.95, .36, 4.65, guest.roof)
                    box(0.0, 3.22, 0.0, 3.45, .48, 3.25, guest.roof)
                    box(0.0, 3.74, 0.0, 1.65, .44, 1.65, guest.roof)
                    box(-2.0, 1.95, 1.85, 0.22, 2.1, 0.22, TIMBER)
                    box(-2.0, 3.15, 1.85, 0.56, 0.56, 0.56, pane, glow = glowPane)
                }
                else -> {
                    for (i in 0..2) box(0.0, 2.67 + i * .52, 0.0, 4.48 - 1.24 * i, .56, 4.22, guest.roof)
                    box(1.18, 3.57, -.74, .73, 1.3, .76, STONE)
                    box(1.18, 4.24, -.74, .92, .2, .92, pane, glow = glowPane)
                    box(0.0, 3.25, 1.83, 1.36, 1.05, .74, TIMBER)
                    box(0.0, 3.25, 2.22, .92, .75, .12, pane, glow = glowPane)
                }
            }
            if (guest.goalReached) {
                for (dx in listOf(-1.6, 0.0, 1.6)) {
                    box(dx, 2.42, 2.15, 0.28, 0.28, 0.28, GOLD, clickable = false, glow = true)
                }
            }
            solid("body", 2.45, .08, 3.99)
            solid("chimney", .46, 2.9, 4.34, 1.18, -.74)

            // Daytime-readable overhead focus lantern signal so focusing friends stand out immediately.
            if (guest.lit && !guest.together) {
                box(0.0, 5.18, 0.0, 0.62, 0.96, 0.62, LAMP, clickable = false, glow = true)
                box(0.0, 5.76, 0.0, 0.84, 0.22, 0.84, guest.roof, clickable = false, glow = true)
            }
            if (guest.together) for (side in listOf(-1, 1)) {
                val ink = if (side < 0) EMBER else STAR
                val x = side * .81
                box(x, 5.44, 0.0, 1.24, .34, .34, ink, clickable = false, glow = true)
                box(x, 5.44, 0.0, .34, 1.66, .34, ink, clickable = false, glow = true)
                box(x, 5.44, 0.0, .34, .34, 1.24, ink, clickable = false, glow = true)
            }
        }

        // Near-view ambient companion lanterns around the user's active building in Settlement mode
        // so focusing friends remain visible (and clickable when idle) even when zoomed tight.
        val anchor = layout.companionAnchor
        val focusingFriends = lights.withIndex().filter { it.value.lit }.take(4)
        if (anchor != null && focusingFriends.isNotEmpty()) {
            val r = layout.companionSpan
            for ((i, entry) in focusingFriends.withIndex()) {
                val originalSlot = entry.index
                val friend = entry.value
                val angle = i * (PI / 2.0) + PI / 5.0
                val lx = anchor.x + cos(angle) * r
                val lz = anchor.z + sin(angle) * r
                val ly = anchor.y + (if (i % 2 == 0) 0.8 else -0.4)
                fun addGlow(x: Double, y: Double, z: Double, w: Double, h: Double, d: Double, color: Int) {
                    emissiveBatches.getOrPut(color) { ArrayList() } += BlockTransform.fromElements(doubleArrayOf(
                        w, 0.0, 0.0, 0.0, 0.0, h, 0.0, 0.0, 0.0, 0.0, d, 0.0,
                        x, y, z, 1.0,
                    ))
                }
                // Warm floating study lantern + roof-color cap + subtle companion star spark
                addGlow(lx, ly, lz, 0.42, 0.56, 0.42, LAMP)
                addGlow(lx, ly + 0.36, lz, 0.54, 0.16, 0.54, friend.roof)
                if (friend.together) {
                    addGlow(lx, ly + 0.72, lz, 0.22, 0.22, 0.22, STAR)
                }
                picks.box(originalSlot, lx, ly + 0.14, lz, 0.60, 0.90, 0.60, BlockPoint(lx, ly + 0.72, lz))
            }
        }

        val cube = CuboidGeometry.create()
        val builder = NativePacketBuilder(PacketOwners.NEIGHBOURS)
        for ((ink, instances) in batches) {
            val rgb = LinearRgb.fromSrgb(ink)
            val material = NativeRenderMaterial(
                color = rgb,
                emission = rgb,
                emissionStrength = if (layout.paper) .35f else .09f,
            )
            val transforms = FloatArray(instances.size * 16)
            instances.forEachIndexed { i, m -> repeat(16) { transforms[i * 16 + it] = m[it].toFloat() } }
            builder.add(cube, material, FloatBuffer.wrap(transforms), castShadow = !layout.paper,
                receiveShadow = !layout.paper, priority = 4)
        }
        for ((ink, instances) in emissiveBatches) {
            val rgb = LinearRgb.fromSrgb(ink)
            val material = NativeRenderMaterial(
                color = rgb,
                emission = rgb,
                emissionStrength = 3.0f,
            )
            val transforms = FloatArray(instances.size * 16)
            instances.forEachIndexed { i, m -> repeat(16) { transforms[i * 16 + it] = m[it].toFloat() } }
            builder.add(cube, material, FloatBuffer.wrap(transforms), castShadow = false,
                receiveShadow = false, priority = 4)
        }
        return HouseLayer(builder.build(), solids, picks.build(layout.surfaces, layout.highestGround))
    }
}
