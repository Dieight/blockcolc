package com.blockcolc.preview.world

import com.blockcolc.world.generation.SceneryRole
import kotlin.math.*

/** Compact sources only. No mesh, player, location or user record travels with
 * a camera update. Coordinates are in settlement blocks, not physical GPS. */
internal data class SoundPoint(val x: Double, val z: Double)
internal data class ChannelBalance(val left: Float=1f, val right: Float=1f, val rain: Float=1f)

class SettlementSoundField internal constructor(
    private val trees: List<SoundPoint>, private val streams: List<SoundPoint>
) {
    internal fun mix(source: String, x: Double, z: Double, radius: Double, heading: Double, inside: Boolean): ChannelBalance {
        val rain = if (inside) .68f else 1f
        val samples = when(source) {
            "forest-birds" -> trees
            "shore-waves" -> streams
            else -> return ChannelBalance(rain=rain)
        }
        if (this === EMPTY) return ChannelBalance(rain=rain)
        // The viewpoint is an orbit around the target. The listener stands
        // slightly toward the camera so shores sweep past instead of muting
        // when the user zooms all the way out.
        val sideX = cos(heading)
        val sideZ = -sin(heading)
        val offset = if (inside) 0.0 else min(20.0,radius * .24)
        val listenX = x - sideZ*offset
        val listenZ = z + sideX*offset
        var weight = 0.0
        var rightward = 0.0
        var nearest = 0.0
        for (s in samples) {
            val dx = s.x-listenX
            val dz = s.z-listenZ
            val d2 = dx*dx+dz*dz
            val gain = 1.0/(1.0+d2/625.0)
            nearest = max(nearest,gain)
            val w = gain*gain
            rightward += w*(dx*sideX+dz*sideZ)/sqrt(16.0+d2)
            weight += w
        }
        val pan = rightward / max(.04,weight) * if (inside) .36 else .74
        val distanceGain = 1 / (1 + max(radius-35,0.0)*.003)
        val gain = (.37 + .63*sqrt(nearest)) * distanceGain * if (inside) .52 else 1.0
        return ChannelBalance((gain*sqrt(1-max(0.0,pan))).toFloat(),(gain*sqrt(1+min(0.0,pan))).toFloat(),rain)
    }

    companion object {
        val EMPTY = SettlementSoundField(emptyList(),emptyList())
        fun from(world: WorldTerrainPlan): SettlementSoundField {
            // One representative per grove and sector, capped to avoid coastal
            // worlds drowning out the nearest stream. Sample only cached rows.
            val origin=world.input.buildings.minByOrNull { it.fact.settlementIndex }?.placement?.worldPosition ?: return EMPTY
            val forest=mutableMapOf<Pair<Int,Int>,SoundPoint>()
            for (item in world.scenery.objects) if (item.role == SceneryRole.TREE) {
                val key = floor(item.x/16).toInt() to floor(item.z/16).toInt()
                forest.putIfAbsent(key,SoundPoint(item.x,item.z))
            }
            val water=mutableMapOf<Pair<Int,Int>,SoundPoint>()
            val table=world.surfaces
            val stride=max(1,table.length/2304)
            for (i in 0 until table.length step stride) {
                val row=table.at(i) ?: continue
                if (!row.water) continue
                val x=(row.minX+row.maxX)*.5
                val z=(row.minZ+row.maxZ)*.5
                val key=floor(x/16).toInt() to floor(z/16).toInt()
                water.putIfAbsent(key,SoundPoint(x,z))
            }
            fun nearby(points: Collection<SoundPoint>) = points.sortedBy { hypot(it.x-origin.x,it.z-origin.z) }.take(64)
            return SettlementSoundField(nearby(forest.values),nearby(water.values))
        }
    }
}
