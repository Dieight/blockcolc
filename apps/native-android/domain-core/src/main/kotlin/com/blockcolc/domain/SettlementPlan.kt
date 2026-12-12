package com.blockcolc.domain

import org.json.JSONArray
import org.json.JSONObject

/** Grid coordinates are relative to the seed's origin. A plot survives sealing a habit,
 * while the next cycle gets a new index and cannot overwrite its predecessor. */
data class PlotSite(val x: Int, val z: Int, val turns: Int = 0) {
    init { require(x in -112..112 && z in -112..112 && turns in 0..3) }
    fun wire(): JSONObject = JSONObject().put("x", x).put("z", z).put("turns", turns)
    companion object {
        fun read(value: JSONObject): PlotSite {
            val site = JsonChecks.shape(value, "site", "x z turns")
            return PlotSite(grid(site,"x"), grid(site,"z"), JsonChecks.int(site.get("turns"),"turns",0,3).toInt())
        }
    }
}

private fun grid(obj: JSONObject, key: String) = JsonChecks.int(obj.get(key), key, -112, 112).toInt()

data class ReservedLot(val x: Int, val z: Int, val size: Int, val kind: String, val name: String) {
    init {
        require(x in -112..112 && z in -112..112 && size in 9..65)
        require(kind in setOf("any","finite","habit") && name.length <= 32)
    }
    fun wire(): JSONObject = JSONObject().put("x",x).put("z",z).put("size",size).put("kind",kind).put("name",name)
    fun contains(site: PlotSite) = x == site.x && z == site.z
}

data class SettlementPlan(
    val sites: Map<Long, PlotSite> = emptyMap(),
    val lots: List<ReservedLot> = emptyList(),
    val plaza: Pair<Int, Int>? = null,
) {
    init {
        require(sites.size <= 1024 && lots.size <= 24)
        require(sites.keys.all { it in 0..JsonChecks.SAFE })
        require(plaza == null || (plaza.first in -112..112 && plaza.second in -112..112))
        val centers = sites.values.map { it.x to it.z } + lots.map { it.x to it.z }
        require(centers.distinct().size == centers.size)
    }

    fun wire(): JSONObject {
        val pins = JSONArray()
        for ((index, site) in sites.toSortedMap()) pins.put(JSONObject().put("index", index).put("site", site.wire()))
        return JSONObject().put("sites", pins).put("lots", JSONArray(lots.map(ReservedLot::wire)))
            .put("plaza", plaza?.let { JSONObject().put("x", it.first).put("z", it.second) } ?: JSONObject.NULL)
    }

    fun place(index: Long, site: PlotSite, kind: String): SettlementPlan {
        val reserved = lots.find { it.contains(site) }
        require(reserved == null || reserved.kind == "any" || reserved.kind == kind)
        return copy(sites = sites + (index to site), lots = lots.filterNot { it.contains(site) })
    }

    companion object {
        fun fromSettings(settings: JSONObject) = if (settings.has("villagePlan")) read(settings.getJSONObject("villagePlan")) else SettlementPlan()
        fun read(value: JSONObject): SettlementPlan {
            val plan = JsonChecks.shape(value, "villagePlan", "sites lots plaza")
            require(plan.getJSONArray("sites").length() <= 1024 && plan.getJSONArray("lots").length() <= 24)
            val sites = linkedMapOf<Long, PlotSite>()
            for (row in JsonChecks.objects(plan.get("sites"), "sites")) {
                JsonChecks.shape(row,"pin","index site")
                val index = JsonChecks.int(row.get("index"),"index")
                require(sites.put(index, PlotSite.read(row.getJSONObject("site"))) == null)
            }
            val lots = JsonChecks.objects(plan.get("lots"), "lots").map { lot ->
                JsonChecks.shape(lot,"lot","x z size kind name")
                ReservedLot(grid(lot,"x"), grid(lot,"z"), JsonChecks.int(lot.get("size"),"size",9,65).toInt(),
                    JsonChecks.string(lot.get("kind"),"kind"), JsonChecks.string(lot.get("name"),"name"))
            }
            val plaza = if (plan.isNull("plaza")) null else {
                val spot = JsonChecks.shape(plan.get("plaza"),"plaza","x z")
                grid(spot, "x") to grid(spot, "z")
            }
            return SettlementPlan(sites, lots, plaza)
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
