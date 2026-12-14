package com.blockcolc.domain

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SettlementPlanExtendedTest {
    @Test fun defaultPlanOmitsNewOptionalWireFieldsForBackwardsCompatibility() {
        val plan = SettlementPlan(
            sites = mapOf(0L to PlotSite(10, -12, 1)),
            lots = listOf(ReservedLot(24, 24, 21, "any", "Garden")),
            plaza = 0 to 0,
        )
        val wire = plan.wire()
        assertFalse(wire.has("layoutPreset"))
        assertFalse(wire.has("roadStyle"))
        assertFalse(wire.has("roadNodes"))
        assertFalse(wire.has("terrainEdits"))
        assertFalse(wire.getJSONArray("sites").getJSONObject(0).getJSONObject("site").has("elevation"))
        assertEquals(plan, SettlementPlan.read(JSONObject(wire.toString())))
    }

    @Test fun extendedPlanRoundTripsElevationRoadNodesAndTerrainStamps() {
        val plan = SettlementPlan(
            sites = mapOf(
                0L to PlotSite(12, 18, 2, elevation = 4),
                1L to PlotSite(-18, 10, 0, elevation = -2),
            ),
            lots = listOf(ReservedLot(36, -14, 13, "habit", "Dock")),
            plaza = 0 to 2,
            layoutPreset = "waterfront",
            roadStyle = "boardwalk",
            roadNodes = listOf(RoadNode(20, 20, "plaza"), RoadNode(-24, -18, "junction")),
            terrainEdits = listOf(
                TerrainStamp("raise", 16, 16, 10, delta = 5),
                TerrainStamp("water", -12, -12, 6, delta = -3, points = listOf(-12 to -12, 0 to -14, 12 to -10)),
                TerrainStamp("paint", 4, 20, 8, material = "sand"),
                TerrainStamp("clear", -28, 14, 12),
            ),
        )
        val wire = plan.wire()
        assertEquals("waterfront", wire.getString("layoutPreset"))
        assertEquals("boardwalk", wire.getString("roadStyle"))
        assertEquals(2, wire.getJSONArray("roadNodes").length())
        assertEquals(4, wire.getJSONArray("terrainEdits").length())
        val parsed = SettlementPlan.read(JSONObject(wire.toString()))
        assertEquals(plan, parsed)
    }

    @Test fun rejectsInvalidExtendedPlanInputs() {
        assertThrows(IllegalArgumentException::class.java) { PlotSite(0, 0, 0, elevation = 9) }
        assertThrows(IllegalArgumentException::class.java) { PlotSite(0, 0, 0, elevation = -3) }
        assertThrows(IllegalArgumentException::class.java) { RoadNode(0, 0, "highway") }
        assertThrows(IllegalArgumentException::class.java) { TerrainStamp("paint", 0, 0, 6, material = null) }
        assertThrows(IllegalArgumentException::class.java) { TerrainStamp("raise", 0, 0, 6, material = "grass") }
        assertThrows(IllegalArgumentException::class.java) { TerrainStamp("water", 0, 0, 6, points = listOf(0 to 0)) }
        assertThrows(IllegalArgumentException::class.java) {
            SettlementPlan(roadNodes = listOf(RoadNode(5, 5, "plaza"), RoadNode(5, 5, "junction")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettlementPlan(terrainEdits = List(33) { TerrainStamp("raise", it, 0, 4, delta = 2) })
        }
    }
}
