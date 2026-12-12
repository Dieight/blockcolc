package com.blockcolc.preview.world

import com.blockcolc.world.*
import com.blockcolc.world.generation.*
import java.nio.FloatBuffer

/** Only visual state reaches the renderer. No names, tokens, task data or
 * record identifiers are packed into a world, disk cache or backup. */
internal data class VisitorLight(val roof: Int, val lit: Boolean, val together: Boolean) {
    companion object {
        private val palette = intArrayOf(0xc9573c, 0x427e9d, 0xb57b36, 0x5b8d62, 0x8c6893, 0x378481, 0xa75866, 0x576cad)
        fun colour(id: String) = palette[id.hashCode().mod(palette.size)]
    }
}

internal data class HouseLayer(
    val source: NativePacketSource,
    val solids: List<AnimalSolid>,
    val picks: NativeHousePicks,
)

/** One dynamic owner shared by the four environments. A status change only
 * changes its materials and glints, never the world or the camera. */
internal object GuestHouses {
    val empty by lazy { NativePacketBuilder(PacketOwners.NEIGHBOURS).build() }
    private val hidden by lazy { HouseLayer(empty, emptyList(), NativeHousePicks.EMPTY) }
    private const val TIMBER = 0x795034
    private const val WALL = 0xffe3aa
    private const val GLASS = 0x445968
    private const val LAMP = 0xffde75
    private const val EMBER = 0xff944d
    private const val STAR = 0x92fff3
    private const val STONE = 0x626c6a
    private const val TURF = 0x81a759
    private const val BEACH = 0xdfbf83

    fun prepare(layout: Neighbourhood, lights: List<VisitorLight>): HouseLayer {
        if (lights.isEmpty() || layout.sites.isEmpty()) return hidden
        val batches = linkedMapOf<Int, MutableList<BlockTransform>>()
        val solids = ArrayList<AnimalSolid>()
        val picks = NativeHousePicks.Builder()
        for ((index, guest) in lights.take(layout.sites.size).withIndex()) {
            val site = layout.sites[index]
            val p = site.point
            fun box(x: Double, y: Double, z: Double, w: Double, h: Double, d: Double, color: Int, clickable: Boolean = true) {
                val transform = BlockTransform.fromElements(doubleArrayOf(
                    w, 0.0, 0.0, 0.0, 0.0, h, 0.0, 0.0, 0.0, 0.0, d, 0.0,
                    p.x + x, p.y + y, p.z + z, 1.0,
                ))
                batches.getOrPut(color) { ArrayList() } += transform
                if (clickable) picks.box(index, p.x + x, p.y + y, p.z + z, w, h, d)
            }
            fun solid(tag: String, half: Double, bottom: Double, top: Double, x: Double = 0.0, z: Double = 0.0) {
                val owner = PacketOwners.NEIGHBOURS
                solids += AnimalSolid("$owner:$index:$tag", owner,
                    p.x + x - half, p.x + x + half, p.y + bottom, p.y + top,
                    p.z + z - half, p.z + z + half, walkable = false)
            }

            when (site.land) {
                HouseLand.SKY, HouseLand.SEA -> {
                    val sky = site.land == HouseLand.SKY
                    // Staggered ledges, with a sandy tideline or a broken rock
                    // keel. Each foundation is isolated from the main island.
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
                    // Extend the masonry into the actual low side of the slope.
                    // A flat wooden pier on a steep hillside would float.
                    val depth = site.drop + .32
                    box(0.0, -depth / 2, 0.0, 5.6, depth, 5.6, STONE)
                    box(0.0, .045, 0.0, 5.9, .09, 5.9, top)
                    solid("ledge", 2.95, -depth, .09)
                }
            }

            val pane = if (guest.lit) LAMP else GLASS
            box(0.0, .18, 0.0, 4.9, .36, 4.9, TIMBER)
            box(0.0, 1.4, 0.0, 3.6, 2.2, 3.3, WALL)
            for (side in listOf(-1, 1)) {
                box(side * 1.8, 1.6, 0.0, .11, 1.05, 1.52, pane)
                box(0.0, 1.6, side * 1.67, 2.52, .95, .11, pane)
                box(0.0, 1.16, side * 1.74, .73, 1.73, .1, TIMBER)
            }
            for (i in 0..2) box(0.0, 2.67 + i * .52, 0.0, 4.48 - 1.24 * i, .56, 4.22, guest.roof)
            box(1.18, 3.57, -.74, .73, 1.3, .76, STONE)
            box(1.18, 4.24, -.74, .92, .2, .92, pane)
            box(0.0, 3.25, 1.83, 1.36, 1.05, .74, TIMBER)
            box(0.0, 3.25, 2.22, .92, .75, .12, pane)
            solid("body", 2.45, .08, 3.99)
            solid("chimney", .46, 2.9, 4.34, 1.18, -.74)
            if (guest.together) for (side in listOf(-1, 1)) {
                val ink = if (side < 0) EMBER else STAR
                val x = side * .81
                box(x, 5.44, 0.0, 1.24, .34, .34, ink, false)
                box(x, 5.44, 0.0, .34, 1.66, .34, ink, false)
                box(x, 5.44, 0.0, .34, .34, 1.24, ink, false)
            }
        }

        val cube = CuboidGeometry.create()
        val builder = NativePacketBuilder(PacketOwners.NEIGHBOURS)
        for ((ink, instances) in batches) {
            val rgb = LinearRgb.fromSrgb(ink)
            val lit = ink == LAMP || ink == EMBER || ink == STAR
            val material = NativeRenderMaterial(color = rgb, emission = rgb,
                emissionStrength = if (lit) 2.9f else if (layout.paper) .35f else .09f)
            val transforms = FloatArray(instances.size * 16)
            instances.forEachIndexed { i, m -> repeat(16) { transforms[i * 16 + it] = m[it].toFloat() } }
            builder.add(cube, material, FloatBuffer.wrap(transforms), castShadow = !lit && !layout.paper,
                receiveShadow = !layout.paper, priority = 4)
        }
        return HouseLayer(builder.build(), solids, picks.build(layout.surfaces, layout.highestGround))
    }
}
