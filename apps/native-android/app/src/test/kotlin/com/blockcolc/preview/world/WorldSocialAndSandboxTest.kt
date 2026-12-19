package com.blockcolc.preview.world

import com.blockcolc.domain.RoadNode
import com.blockcolc.preview.ui.FriendHouses
import com.blockcolc.preview.ui.FriendWindow
import com.blockcolc.preview.ui.computeFaceRoadTurns
import com.blockcolc.world.NativeHousePicks
import com.blockcolc.world.NativeWorldNavigation
import com.blockcolc.world.NativeSceneCamera
import com.blockcolc.world.PacketOwners
import com.blockcolc.world.SourceCamera
import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.RoadCell
import org.junit.Assert.*
import org.junit.Test

class WorldSocialAndSandboxTest {
    @Test fun singleMaquetteAndSkyHarboursRenderGalleryStudyLampsWithDistinctLitState() {
        val maquette = Neighbourhood.forSingle(hx = 7, hz = 6, maquette = true, darkSurface = false, paper = false)
        assertEquals(6, maquette.sites.size)
        assertTrue(maquette.sites.all { it.land == HouseLand.MAQUETTE && it.point.y == 0.0 })

        val idle = GuestHouses.prepare(maquette, listOf(VisitorLight(0x528f70, lit = false, together = false, variant = 0)))
        val focusing = GuestHouses.prepare(maquette, listOf(VisitorLight(0x528f70, lit = true, together = true, variant = 0, goalReached = true)))
        assertNotNull(idle.source.world)
        assertNotNull(focusing.source.world)
        // Focusing study lamp adds glowing lantern core + crown sparks compared to unlit frosted shade
        assertTrue(focusing.source.world!!.packets.size > idle.source.world!!.packets.size)
        assertNotSame(NativeHousePicks.EMPTY, focusing.picks)

        // Single-building sky backdrop also uses museum gallery study lamps (no floating friend islands).
        val sky = Neighbourhood.forSingle(hx = 7, hz = 6, maquette = false, darkSurface = false, paper = false)
        assertEquals(6, sky.sites.size)
        assertTrue(sky.sites.all { it.land == HouseLand.MAQUETTE && it.point.y == 0.0 })
        val skyLayer = GuestHouses.prepare(sky, listOf(VisitorLight(0xb26d52, lit = true, together = false, variant = 2)))
        assertNotNull(skyLayer.source.world)
        assertNotSame(NativeHousePicks.EMPTY, skyLayer.picks)
    }

    @Test fun focusTapGateBlocksOpeningFriendHouseDuringFocus() {
        var opened: String? = null
        val residents = listOf(FriendWindow("friend-1", lit = true, variant = 1, goalReached = true))
        val idleHouses = FriendHouses(
            account = "u1",
            friends = residents,
            focusing = false,
            open = { opened = it },
        )
        val focusingHouses = FriendHouses(
            account = "u1",
            friends = residents,
            focusing = true,
            open = { opened = it },
        )

        // Blocked when focusing == true
        focusingHouses.openHouse(0, focusingHouses)
        assertNull("Friend house tap must be blocked during focus", opened)

        // Blocked even if caller holds stale non-focusing ref while latest state is focusing
        idleHouses.openHouse(0, focusingHouses)
        assertNull("Stale callback must still respect latest focusing state", opened)

        // Allowed outside focus
        idleHouses.openHouse(0, idleHouses)
        assertEquals("friend-1", opened)
    }

    @Test fun plannerOverlayProducesValidPacketsForAllSandboxTools() {
        for (tool in SandboxTool.entries) {
            val spec = PlannerOverlaySpec(
                tool = tool,
                cursorX = 10,
                cursorZ = -8,
                width = 13.0,
                depth = 15.0,
                turns = 1,
                elevation = 3,
                valid = true,
                brushKind = "water",
                brushRadius = 8,
                brushPoints = listOf(0 to 0, 8 to 4, 16 to 2),
                roadNodes = listOf(RoadNode(12, 12, "plaza")),
                plaza = 0 to 0,
            )
            val source = PlannerOverlay.prepare(spec, null)
            assertEquals(PacketOwners.PLANNER, source.owner)
            assertNotNull("Expected live 3D overlay geometry for $tool", source.world)
            assertTrue(source.world!!.packets.isNotEmpty())
        }
        assertNull(PlannerOverlay.prepare(null, null).world)
    }

    @Test fun faceRoadTurnsAndNavigationPanAndGroundIntersectWork() {
        val roads = listOf(RoadCell(0, 10), RoadCell(10, 0))
        assertEquals(0, computeFaceRoadTurns(0, 0, listOf(RoadCell(0, 10))))   // +Z
        assertEquals(1, computeFaceRoadTurns(0, 0, listOf(RoadCell(10, 0))))   // +X
        assertEquals(2, computeFaceRoadTurns(0, 0, listOf(RoadCell(0, -10))))  // -Z
        assertEquals(3, computeFaceRoadTurns(0, 0, listOf(RoadCell(-10, 0))))  // -X
        assertTrue(computeFaceRoadTurns(0, 2, roads) == 0)

        val cam = NativeSceneCamera(
            target = BlockPoint(0.0, 2.0, 0.0),
            position = BlockPoint(40.0, 35.0, 40.0),
            fittedDistance = 60.0,
            fov = 40.0,
            volume = SourceCamera(30.0, listOf(listOf(-80.0, -10.0, -80.0), listOf(80.0, 40.0, 80.0)), 400.0, 0.8, 0.9, 1.5, 400.0),
            aspect = 0.75,
        )
        val nav = NativeWorldNavigation(cam, emptyList(), 0.75)
        val before = nav.frame
        nav.setPlannerOverview(true, reduceMotion = true)
        assertTrue("Planner overview should raise pitch", nav.frame.pitch > before.pitch)
        val hit = nav.intersectGround(360.0, 480.0, 720, 960, planeY = 0.5)
        assertNotNull("Center ray should intersect ground plane", hit)
        assertEquals(0.5, hit!!.y, 1e-6)
        nav.panGround(60.0, -40.0)
        assertTrue("Pan should move camera target horizontally", nav.frame.target.x != before.target.x || nav.frame.target.z != before.target.z)
        nav.setPlannerOverview(false, reduceMotion = true)
        assertEquals(before.pitch, nav.frame.pitch, 1e-4)
    }
}
