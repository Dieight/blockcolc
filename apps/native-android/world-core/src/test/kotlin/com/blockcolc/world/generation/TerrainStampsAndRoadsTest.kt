package com.blockcolc.world.generation

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class TerrainStampsAndRoadsTest {
    @Test fun terrainStampsDeformGroundWhileProtectingBuildingFootprints() {
        val protected = listOf(
            VillagePlacement(0L, Position3(0.0, 2.0, 0.0), 0.0, Footprint(12.0, 12.0), Position2(0.0, 0.0), RoadCell(0, 7)),
        )
        val stamps = listOf(
            TerrainStampSpec(TerrainStampKind.RAISE, 20, 0, 8, delta = 6),
            TerrainStampSpec(TerrainStampKind.WATER, 0, 0, 10, delta = -4),
            TerrainStampSpec(TerrainStampKind.WATER, -20, 0, 8, delta = -4),
            TerrainStampSpec(TerrainStampKind.PAINT, 0, 20, 6, material = TerrainMaterial.SAND),
        )
        val field = TerrainStampField(stamps, protected, WorldEnvironment.VALLEY) { _, _ -> 2.0 }

        // Raised hill outside building
        val hill = field.apply(20.0, 0.0, TerrainSample(1.0, TerrainMaterial.GRASS, 0.0, 0.5, TerrainWater.NONE, 0.0))
        assertTrue("Expected raise stamp to increase height", hill.height > 5.0)
        assertEquals(TerrainWater.NONE, hill.waterKind)

        // Building footprint at (0,0) must NEVER be flooded or sunk by water stamp
        val insideBuilding = field.apply(0.0, 0.0, TerrainSample(2.0, TerrainMaterial.GRASS, 0.0, 0.5, TerrainWater.NONE, 0.0))
        assertEquals(2.0, insideBuilding.height, 1e-6)
        assertEquals(TerrainWater.NONE, insideBuilding.waterKind)

        // Open ground water stamp carves water
        val pond = field.apply(-20.0, 0.0, TerrainSample(2.0, TerrainMaterial.GRASS, 0.0, 0.5, TerrainWater.NONE, 0.0))
        assertEquals(TerrainWater.LAKE, pond.waterKind)
        assertEquals(TerrainMaterial.WATER, pond.material)

        // Paint stamp overrides material
        val painted = field.apply(0.0, 20.0, TerrainSample(1.0, TerrainMaterial.GRASS, 0.0, 0.5, TerrainWater.NONE, 0.0))
        assertEquals(TerrainMaterial.SAND, painted.material)

        // Scenery exclusion rects generated for water/clear/flatten stamps
        assertEquals(2, TerrainStampField.sceneryExclusions(stamps).size)
    }

    @Test fun terrainInputKeyChangesOnlyWhenStampsPresent() {
        val placements = VillageLayout.planned(listOf(VillageInput(0, FootprintBounds(0, 12, 0, 12))), GridPlan())
        val supported = SettlementSupport.align(placements, WorldEnvironment.VALLEY)
        val emptyKey = TerrainInputKey.key(
            supported.placements,
            emptyList(),
            supported.pads,
            null,
            TerrainOptions(WorldEnvironment.VALLEY, "seed-1"),
        )
        val stampedKey = TerrainInputKey.key(
            supported.placements,
            emptyList(),
            supported.pads,
            null,
            TerrainOptions(
                WorldEnvironment.VALLEY,
                "seed-1",
                stamps = listOf(TerrainStampSpec(TerrainStampKind.RAISE, 18, 12, 6, delta = 4)),
            ),
        )
        assertNotEquals(emptyKey, stampedKey)
    }

    @Test fun layoutPresetsAndHierarchicalRoadsWithNodesAndElevationWork() {
        val inputs = List(5) { VillageInput(it.toLong(), FootprintBounds(0, 10, 0, 10)) }
        for (preset in listOf("spiral", "waterfront", "courtyard")) {
            val plan = GridPlan(
                plots = mapOf(0L to GridSite(0, -14, 0, elevation = 3)),
                layoutPreset = preset,
                roadStyle = "boardwalk",
                roadNodes = listOf(GridRoadNode(18, 14, "plaza"), GridRoadNode(-18, 16, "junction")),
            )
            val placements = VillageLayout.planned(inputs, plan)
            assertEquals(5, placements.size)
            assertEquals(3, placements.first { it.settlementIndex == 0L }.elevationOffset)
            // No overlapping building footprints
            for (i in placements.indices) for (j in i + 1 until placements.size) {
                val a = placements[i]; val b = placements[j]
                val sepX = abs(a.worldPosition.x - b.worldPosition.x) >= (a.footprint.width + b.footprint.width) / 2.0
                val sepZ = abs(a.worldPosition.z - b.worldPosition.z) >= (a.footprint.depth + b.footprint.depth) / 2.0
                assertTrue("Buildings $i and $j overlapped under preset $preset", sepX || sepZ)
            }
            val supported = SettlementSupport.align(placements, WorldEnvironment.COAST)
            val lifted = supported.placements.first { it.settlementIndex == 0L }
            val naturalY = VillageLayout.terrainHeightAt(lifted.worldPosition.x, lifted.worldPosition.z) - 0.5
            assertEquals(naturalY + 3.0, lifted.worldPosition.y, 1.5)

            val network = VillageLayout.styledRoads(supported.placements, plan)
            assertEquals("boardwalk", network.style)
            assertTrue("Expected main avenue cells connecting road nodes", network.mainCells.isNotEmpty())
            assertTrue("Expected roadside lamps along avenues", network.lamps.isNotEmpty())
        }
    }
}
