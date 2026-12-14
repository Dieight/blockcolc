package com.blockcolc.world

import kotlin.math.*

/** Runtime-only preferences over real collision and grazing surfaces. No path
 * search here; the same time-sliced navigator remains the authority on walks. */
class AnimalDailyLife(private val habitat: NativeAnimalHabitat) {
    private val roofs = linkedMapOf<String,List<AnimalPoint>>()
    var roost = false
    var frozen = false
    var forage = 1.0

    fun environment(surface: NativeSurfaceState) {
        roost = surface.nightFactor > .56f || surface.weather.wet > .79f
        frozen = surface.season.freshwater && surface.season.winter > .45f
        forage = when {
            roost -> .2
            surface.season.winter > .6 -> .45
            else -> .78 + surface.season.spring * .15
        }
    }

    /** Owners already indexed during collision preparation. A bounded sample
     * of candidates is sufficient. The final landing is checked at takeoff. */
    fun replace(owner: String, solids: List<AnimalSolid>) {
        if (!owner.startsWith("building:") && !owner.startsWith("reward:") && owner != PacketOwners.NEIGHBOURS) return
        roofs.remove(owner)
        if (solids.isEmpty()) return
        val choices = ArrayList<AnimalPoint>(24)
        // Guest roofs are not walking terrain. Only the flat chimney caps
        // are safe perches; a stride can miss all of them in repeated houses.
        val guests = owner == PacketOwners.NEIGHBOURS
        val stride = if (guests) 1 else max(1, solids.size / 24)
        for (i in solids.indices step stride) {
            val s = solids[i]
            val perchable = if (guests) s.id.endsWith(":chimney") else s.walkable
            if (s.water || !perchable || s.maxX - s.minX < .5 || s.maxZ - s.minZ < .5) continue
            choices += AnimalPoint((s.minX+s.maxX) / 2, s.maxY, (s.minZ+s.maxZ) / 2)
        }
        if (choices.isNotEmpty()) roofs[owner] = if (guests) choices.take(16) else choices.sortedByDescending { it.y }.take(4)
    }

    fun perch(a: NativeAnimalAgent, agents: List<NativeAnimalAgent>, random: Double): AnimalPoint? {
        if (roofs.isEmpty() || (!roost && random > .61)) return null
        var nearest: AnimalPoint? = null
        var best = 49.0
        for (row in roofs.values) for (p in row) {
            val distance = hypot(a.position.x-p.x, a.position.z-p.z)
            if (distance < 3 || distance >= best || p.y < habitat.center.y + .8) continue
            if (agents.any {
                val spot = it.route?.to ?: it.position
                it.kind == "bird" && hypot(p.x-spot.x,p.z-spot.z) < 1.5
            }) continue
            if (abs(habitat.flightFloor(p.x,p.z) - p.y) > .1) continue
            nearest = p
            best = distance
        }
        return nearest
    }

    fun grazingSpot(a: NativeAnimalAgent, agents: List<NativeAnimalAgent>, angle: Double): AnimalPoint? {
        // Animals rejoin a nearby animal of the same kind, but leave a few
        // metres of room. On their own they graze across adjoining grass.
        val p = a.position
        val mate = agents.asSequence().filter { it !== a && it.species == a.species }
            .minByOrNull { hypot(it.position.x-p.x,it.position.z-p.z) }
        val leader = mate?.position?.takeIf { hypot(it.x-p.x,it.z-p.z) in 5.0..26.0 }
        val goalX = (leader?.x ?: p.x) + sin(angle) * if (leader != null) 2.4 else 7.0
        val goalZ = (leader?.z ?: p.z) + cos(angle) * if (leader != null) 2.4 else 7.0
        return habitat.landSeeds.asSequence().filter {
            abs(it.y - p.y) < 3.5 && hypot(it.x-p.x,it.z-p.z) in 2.0..17.0
        }.minByOrNull { hypot(goalX-it.x,goalZ-it.z) }
    }

    fun onGrass(position: AnimalPoint) = habitat.hasGrass(position)
}
