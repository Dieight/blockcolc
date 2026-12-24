package com.blockcolc.preview.world

import com.blockcolc.domain.PlotSite
import com.blockcolc.domain.ReservedLot
import com.blockcolc.domain.RoadNode
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.presentation.HistoryPlot
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.preview.ui.FriendHouses
import com.blockcolc.preview.ui.FriendWindow
import com.blockcolc.preview.ui.SandboxHint
import com.blockcolc.preview.ui.WorldSandboxState
import com.blockcolc.preview.ui.computeFaceRoadTurns
import com.blockcolc.preview.ui.friendWindows
import com.blockcolc.world.NativeHousePicks
import com.blockcolc.world.NativeWorldNavigation
import com.blockcolc.world.NativeSceneCamera
import com.blockcolc.world.PacketOwners
import com.blockcolc.world.SourceCamera
import com.blockcolc.world.generation.BlockPoint
import com.blockcolc.world.generation.Footprint
import com.blockcolc.world.generation.Position2
import com.blockcolc.world.generation.Position3
import com.blockcolc.world.generation.RoadCell
import com.blockcolc.world.generation.VillagePlacement
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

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

    @Test fun terrainHeightfieldRaycastEliminatesFlatPlaneParallaxAndFocusCentersCamera() {
        val cam = NativeSceneCamera(
            target = BlockPoint(0.0, 2.0, 0.0),
            position = BlockPoint(40.0, 35.0, 40.0),
            fittedDistance = 60.0,
            fov = 40.0,
            volume = SourceCamera(30.0, listOf(listOf(-80.0, -10.0, -80.0), listOf(80.0, 40.0, 80.0)), 400.0, 0.8, 0.9, 1.5, 400.0),
            aspect = 0.75,
        )
        val nav = NativeWorldNavigation(cam, emptyList(), 0.75)
        nav.setPlannerOverview(true, reduceMotion = true)
        val ray = nav.ray(360.0, 480.0, 720, 960)
        // Raised sloped hill y(x, z) = 8.0 + 0.08 * x
        val terrainHeight: (Double, Double) -> Double = { x, _ -> 8.0 + 0.08 * x }
        val flatHit = checkNotNull(NativeWorldNavigation.intersectGroundRay(ray, planeY = 0.5))
        val hillHit = checkNotNull(NativeWorldNavigation.intersectTerrainRay(ray, terrainHeight, fallbackY = 0.5))
        assertEquals(terrainHeight(hillHit.x, hillHit.z), hillHit.y, 1e-3)
        assertTrue(
            "Terrain heightfield hit should differ horizontally from flat planeY=0.5 parallax",
            abs(hillHit.x - flatHit.x) > 1.0 || abs(hillHit.z - flatHit.z) > 1.0,
        )

        val pitchBeforeFocus = nav.frame.pitch
        nav.focusPlannerPoint(18.0, -14.0, 4.0, reduceMotion = true)
        assertEquals(18.0, nav.frame.target.x, 1e-4)
        assertEquals(4.0, nav.frame.target.y, 1e-4)
        assertEquals(-14.0, nav.frame.target.z, 1e-4)
        assertEquals(pitchBeforeFocus, nav.frame.pitch, 1e-4)
    }

    @Test fun sandboxStateSupportsNudgeConflictSafetyUndoRedoAndLotMismatchFeedback() {
        val h1 = HistoryPlot(0L, "p1", "主工坊", "finite", "builtin-small-workshop", 1L, emptyList())
        val h2 = HistoryPlot(1L, "p2", "邻居家", "finite", "builtin-small-workshop", 2L, emptyList())
        val wrongLot = ReservedLot(x = -30, z = -30, size = 13, kind = "habit", name = "")
        val initialPlan = SettlementPlan(
            sites = mapOf(0L to PlotSite(0, 0, 0, 0), 1L to PlotSite(18, 0, 0, 0)),
            lots = listOf(wrongLot),
        )
        val book = SettlementHistory(today = 10L, environment = "valley", plan = initialPlan, nextIndex = 2L, plots = listOf(h1, h2))
        // Rectangular building (10x24) at (0,0) and neighbor (12x12) at (18,0):
        // x-distance is 18; (10+12)/2 + 3 = 14 (valid at turns=0),
        // rotating 90 deg swaps to 24x10 -> (24+12)/2 + 3 = 21 > 18 (conflicts!).
        val bp1 = BoardPlot(h1, null, VillagePlacement(0L, Position3(0.0, 0.0, 0.0), 0.0, Footprint(10.0, 24.0), Position2(0.0, 0.0), RoadCell(0, 12)))
        val bp2 = BoardPlot(h2, null, VillagePlacement(1L, Position3(18.0, 0.0, 0.0), 0.0, Footprint(12.0, 12.0), Position2(0.0, 0.0), RoadCell(18, 6)))
        val board = SettlementBoard(book, listOf(bp1, bp2), emptyList(), initialPlan, RoadCell(0, 0))

        val sandbox = WorldSandboxState()
        sandbox.begin()
        sandbox.adoptHistory(book, board)
        assertEquals(0L, sandbox.selectedPlotIndex)
        assertEquals(0, sandbox.turns)

        // 1. Rotating into a neighbor conflict must preserve original turns and report conflict
        sandbox.updateSelectedBuildingSite(newTurns = 1, hint = SandboxHint.Copy("已旋转 90°"))
        assertEquals("Conflicting rotation must not mutate turns", 0, sandbox.turns)
        assertFalse(sandbox.cursorValid)
        assertFalse(sandbox.dirty)
        assertEquals(SandboxHint.Copy("旋转后与周边冲突"), sandbox.statusHint)

        // 2. Tapping the already-selected building gives guidance instead of conflict
        sandbox.handleWorldTap(0, 0, "p1")
        assertTrue(sandbox.cursorValid)
        assertEquals(SandboxHint.Copy("已选中当前建筑，点空地移动或微调"), sandbox.statusHint)

        // 3. Tapping an incompatible reserved lot gives the specific mismatch hint
        sandbox.handleWorldTap(-30, -30, null)
        assertFalse(sandbox.cursorValid)
        assertEquals(SandboxHint.Copy("该预留地尺寸或类型不匹配"), sandbox.statusHint)

        // 4. ±1 grid nudge moves cleanly, updates undo stack, and undo/redo immediately sync cursor & draft
        sandbox.nudgeSelectedBuilding(-1, 0)
        assertTrue(sandbox.cursorValid)
        assertTrue(sandbox.dirty)
        assertTrue(sandbox.canUndo)
        assertFalse(sandbox.canRedo)
        assertEquals(-1, sandbox.cursorX)
        assertEquals(-1, sandbox.draftPlan.sites[0L]?.x)

        sandbox.undo()
        assertFalse(sandbox.dirty)
        assertFalse(sandbox.canUndo)
        assertTrue(sandbox.canRedo)
        assertEquals(0, sandbox.cursorX)
        assertEquals(0, sandbox.draftPlan.sites[0L]?.x)

        sandbox.redo()
        assertTrue(sandbox.dirty)
        assertTrue(sandbox.canUndo)
        assertFalse(sandbox.canRedo)
        assertEquals(-1, sandbox.cursorX)
        assertEquals(-1, sandbox.draftPlan.sites[0L]?.x)
    }

    @Test fun frontalDioramaFlanksLampsAndSingleModePrioritizesFocusingFriends() {
        val frontal = Neighbourhood.forSingle(hx = 7, hz = 6, maquette = true, darkSurface = false, paper = false, frontal = true)
        assertEquals(6, frontal.sites.size)
        // All 6 frontal diorama lamps sit strictly along the ±X flanks so none block the front face.
        assertTrue(frontal.sites.all { abs(it.point.x) >= 6.0 })

        // 8 friends where only slots 6 and 7 are actively focusing: both must be rendered in the 6 gallery slots.
        val lights = (0 until 8).map { i ->
            VisitorLight(0x528f70, lit = i >= 6, together = false, variant = i % 4)
        }
        val layer = GuestHouses.prepare(frontal, lights)
        assertNotNull(layer.source.world)
        // Lit study lamps add glowing lanterns/crowns compared to 6 idle lamps.
        val allIdle = GuestHouses.prepare(frontal, List(8) { VisitorLight(0x528f70, lit = false, together = false) })
        assertTrue(
            "Single-building gallery must prioritize focusing friends beyond slot 5",
            layer.source.world!!.packets.size > allIdle.source.world!!.packets.size,
        )
    }

    @Test fun settlementBoardFreeRejectsRoadNodeCollisions() {
        val h1 = HistoryPlot(0L, "p1", "工坊", "finite", "builtin-small-workshop", 1L, emptyList())
        val plan = SettlementPlan(
            sites = mapOf(0L to PlotSite(0, 0, 0, 0)),
            roadNodes = listOf(RoadNode(20, 20, "plaza"), RoadNode(-20, -20, "junction")),
        )
        val book = SettlementHistory(today = 10L, environment = "valley", plan = plan, nextIndex = 1L, plots = listOf(h1))
        val bp1 = BoardPlot(h1, null, VillagePlacement(0L, Position3(0.0, 0.0, 0.0), 0.0, Footprint(10.0, 10.0), Position2(0.0, 0.0), RoadCell(0, 5)))
        val board = SettlementBoard(book, listOf(bp1), emptyList(), plan, RoadCell(0, 0))

        assertFalse("Building must not overlap a secondary plaza roadNode", board.free(20, 20, 10.0, 10.0, except = 0L))
        assertFalse("Building must not overlap a road junction roadNode", board.free(-20, -20, 10.0, 10.0, except = 0L))
        assertTrue("Distant open ground remains free", board.free(45, 45, 10.0, 10.0, except = 0L))
    }

    @Test fun friendWindowsReadsTodayActualFocusMsRespectingDailyGrant() {
        val now = 1_767_225_600_000L
        val allowed = org.json.JSONObject()
            .put("id", "f-goal")
            .put("status", "accepted")
            .put("focusing", true)
            .put("todayActualFocusMs", 75L * 60_000L)
            .put("visible", org.json.JSONObject().put("status", true).put("daily", true))
        val revokedDaily = org.json.JSONObject()
            .put("id", "f-private")
            .put("status", "accepted")
            .put("focusing", true)
            .put("todayActualFocusMs", 120L * 60_000L)
            .put("visible", org.json.JSONObject().put("status", true).put("daily", false))
        val view = com.blockcolc.preview.CloudView(
            account = org.json.JSONObject().put("id", "me").put("friendsEnabled", true),
            friends = listOf(allowed, revokedDaily),
        )
        val windows = view.friendWindows(now).associateBy { it.id }
        assertEquals(true, windows["f-goal"]?.goalReached)
        assertEquals(false, windows["f-private"]?.goalReached)
    }
}
