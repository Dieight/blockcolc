package com.blockcolc.domain

import org.json.JSONArray
import org.json.JSONObject

/** Grid coordinates are relative to the seed's origin. A plot survives sealing a habit,
 * while the next cycle gets a new index and cannot overwrite its predecessor. */
data class PlotSite(val x: Int, val z: Int, val turns: Int = 0, val elevation: Int = 0) {
    init { require(x in -112..112 && z in -112..112 && turns in 0..3 && elevation in -2..8) }
    fun wire(): JSONObject = JSONObject().put("x", x).put("z", z).put("turns", turns).apply {
        if (elevation != 0) put("elevation", elevation)
    }
    companion object {
        fun read(value: JSONObject): PlotSite {
            val site = JsonChecks.shape(value, "site", "x z turns", "elevation")
            val elevation = if (site.has("elevation")) JsonChecks.int(site.get("elevation"), "elevation", -2, 8).toInt() else 0
            return PlotSite(grid(site, "x"), grid(site, "z"), JsonChecks.int(site.get("turns"), "turns", 0, 3).toInt(), elevation)
        }
    }
}

private fun grid(obj: JSONObject, key: String) = JsonChecks.int(obj.get(key), key, -112, 112).toInt()

data class ReservedLot(val x: Int, val z: Int, val size: Int, val kind: String, val name: String) {
    init {
        require(x in -112..112 && z in -112..112 && size in 9..65)
        require(kind in setOf("any", "finite", "habit") && name.length <= 32)
    }
    fun wire(): JSONObject = JSONObject().put("x", x).put("z", z).put("size", size).put("kind", kind).put("name", name)
    fun contains(site: PlotSite) = x == site.x && z == site.z
}

data class RoadNode(val x: Int, val z: Int, val kind: String = "plaza") {
    init {
        require(x in -112..112 && z in -112..112)
        require(kind in setOf("plaza", "junction"))
    }
    fun wire(): JSONObject = JSONObject().put("x", x).put("z", z).put("kind", kind)
    companion object {
        fun read(value: JSONObject): RoadNode {
            val node = JsonChecks.shape(value, "roadNode", "x z kind")
            return RoadNode(grid(node, "x"), grid(node, "z"), JsonChecks.choice(node.get("kind"), "kind", "plaza junction"))
        }
    }
}

/** Parametric terrain edit stamp. Stored as compact vector instructions
 * rather than voxel arrays so cloud sync and disk caches stay tiny and deterministic. */
data class TerrainStamp(
    val kind: String,
    val x: Int,
    val z: Int,
    val radius: Int,
    val delta: Int = 0,
    val material: String? = null,
    val points: List<Pair<Int, Int>> = emptyList(),
) {
    init {
        require(kind in ALLOWED_KINDS)
        require(x in -112..112 && z in -112..112 && radius in 2..28 && delta in -6..14)
        if (kind == "paint") require(material in ALLOWED_MATERIALS) else require(material == null)
        require(points.isEmpty() || points.size in 2..6)
        require(points.all { it.first in -112..112 && it.second in -112..112 })
    }
    fun wire(): JSONObject = JSONObject()
        .put("kind", kind)
        .put("x", x)
        .put("z", z)
        .put("radius", radius)
        .apply {
            if (delta != 0) put("delta", delta)
            if (material != null) put("material", material)
            if (points.isNotEmpty()) {
                put("points", JSONArray(points.map { JSONObject().put("x", it.first).put("z", it.second) }))
            }
        }
    companion object {
        val ALLOWED_KINDS = setOf("flatten", "raise", "lower", "water", "paint", "clear")
        val ALLOWED_MATERIALS = setOf("grass", "stone", "sand", "snow", "terracotta", "dirt")
        fun read(value: JSONObject): TerrainStamp {
            val stamp = JsonChecks.shape(value, "terrainEdit", "kind x z radius", "delta material points")
            val kind = JsonChecks.choice(stamp.get("kind"), "kind", "flatten raise lower water paint clear")
            val x = grid(stamp, "x")
            val z = grid(stamp, "z")
            val radius = JsonChecks.int(stamp.get("radius"), "radius", 2, 28).toInt()
            val delta = if (stamp.has("delta")) JsonChecks.int(stamp.get("delta"), "delta", -6, 14).toInt() else 0
            val material = if (stamp.has("material")) JsonChecks.choice(stamp.get("material"), "material", "grass stone sand snow terracotta dirt") else null
            val points = if (!stamp.has("points")) emptyList() else {
                val raw = JsonChecks.objects(stamp.get("points"), "points")
                require(raw.size in 2..6)
                raw.map { pt ->
                    JsonChecks.shape(pt, "point", "x z")
                    grid(pt, "x") to grid(pt, "z")
                }
            }
            return TerrainStamp(kind, x, z, radius, delta, material, points)
        }
    }
}

data class SettlementPlan(
    val sites: Map<Long, PlotSite> = emptyMap(),
    val lots: List<ReservedLot> = emptyList(),
    val plaza: Pair<Int, Int>? = null,
    val layoutPreset: String? = null,
    val roadStyle: String? = null,
    val roadNodes: List<RoadNode> = emptyList(),
    val terrainEdits: List<TerrainStamp> = emptyList(),
) {
    init {
        require(sites.size <= 1024 && lots.size <= 24)
        require(sites.keys.all { it in 0..JsonChecks.SAFE })
        require(plaza == null || (plaza.first in -112..112 && plaza.second in -112..112))
        require(layoutPreset == null || layoutPreset in LAYOUT_PRESETS)
        require(roadStyle == null || roadStyle in ROAD_STYLES)
        require(roadNodes.size <= 6)
        require(roadNodes.map { it.x to it.z }.distinct().size == roadNodes.size)
        require(terrainEdits.size <= 32)
        val centers = sites.values.map { it.x to it.z } + lots.map { it.x to it.z }
        require(centers.distinct().size == centers.size)
    }

    fun wire(): JSONObject {
        val pins = JSONArray()
        for ((index, site) in sites.toSortedMap()) pins.put(JSONObject().put("index", index).put("site", site.wire()))
        return JSONObject().put("sites", pins).put("lots", JSONArray(lots.map(ReservedLot::wire)))
            .put("plaza", plaza?.let { JSONObject().put("x", it.first).put("z", it.second) } ?: JSONObject.NULL)
            .apply {
                if (layoutPreset != null) put("layoutPreset", layoutPreset)
                if (roadStyle != null) put("roadStyle", roadStyle)
                if (roadNodes.isNotEmpty()) put("roadNodes", JSONArray(roadNodes.map(RoadNode::wire)))
                if (terrainEdits.isNotEmpty()) put("terrainEdits", JSONArray(terrainEdits.map(TerrainStamp::wire)))
            }
    }

    fun place(index: Long, site: PlotSite, kind: String): SettlementPlan {
        val reserved = lots.find { it.contains(site) }
        require(reserved == null || reserved.kind == "any" || reserved.kind == kind)
        return copy(sites = sites + (index to site), lots = lots.filterNot { it.contains(site) })
    }

    companion object {
        val LAYOUT_PRESETS = setOf("spiral", "waterfront", "courtyard")
        val ROAD_STYLES = setOf("cobble", "dirt", "boardwalk", "slate")
        fun fromSettings(settings: JSONObject) = if (settings.has("villagePlan")) read(settings.getJSONObject("villagePlan")) else SettlementPlan()
        fun read(value: JSONObject): SettlementPlan {
            val plan = JsonChecks.shape(value, "villagePlan", "sites lots plaza", "layoutPreset roadStyle roadNodes terrainEdits")
            require(plan.getJSONArray("sites").length() <= 1024 && plan.getJSONArray("lots").length() <= 24)
            val sites = linkedMapOf<Long, PlotSite>()
            for (row in JsonChecks.objects(plan.get("sites"), "sites")) {
                JsonChecks.shape(row, "pin", "index site")
                val index = JsonChecks.int(row.get("index"), "index")
                require(sites.put(index, PlotSite.read(row.getJSONObject("site"))) == null)
            }
            val lots = JsonChecks.objects(plan.get("lots"), "lots").map { lot ->
                JsonChecks.shape(lot, "lot", "x z size kind name")
                ReservedLot(grid(lot, "x"), grid(lot, "z"), JsonChecks.int(lot.get("size"), "size", 9, 65).toInt(),
                    JsonChecks.string(lot.get("kind"), "kind"), JsonChecks.string(lot.get("name"), "name"))
            }
            val plaza = if (plan.isNull("plaza")) null else {
                val spot = JsonChecks.shape(plan.get("plaza"), "plaza", "x z")
                grid(spot, "x") to grid(spot, "z")
            }
            val layoutPreset = if (plan.has("layoutPreset")) JsonChecks.choice(plan.get("layoutPreset"), "layoutPreset", "spiral waterfront courtyard") else null
            val roadStyle = if (plan.has("roadStyle")) JsonChecks.choice(plan.get("roadStyle"), "roadStyle", "cobble dirt boardwalk slate") else null
            val roadNodes = if (!plan.has("roadNodes")) emptyList() else {
                val rows = JsonChecks.objects(plan.get("roadNodes"), "roadNodes")
                require(rows.size <= 6)
                rows.map(RoadNode::read)
            }
            val terrainEdits = if (!plan.has("terrainEdits")) emptyList() else {
                val rows = JsonChecks.objects(plan.get("terrainEdits"), "terrainEdits")
                require(rows.size <= 32)
                rows.map(TerrainStamp::read)
            }
            return SettlementPlan(sites, lots, plaza, layoutPreset, roadStyle, roadNodes, terrainEdits)
        }
    }
}

internal fun JSONObject.writePlan(plan: SettlementPlan) {
    if (plan == SettlementPlan()) remove("villagePlan") else put("villagePlan", plan.wire())
}

internal fun DomainMutation.siteFor(project: JSONObject) {
    if (!c.has("site")) return
    val settings = s.getJSONObject("worldSettings")
    val plan = SettlementPlan.fromSettings(settings)
    settings.writePlan(plan.place(project.getLong("settlementIndex"), PlotSite.read(c.getJSONObject("site")), project.getString("kind")))
}
