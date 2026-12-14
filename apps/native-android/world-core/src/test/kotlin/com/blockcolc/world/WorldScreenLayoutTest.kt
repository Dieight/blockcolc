package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class WorldScreenLayoutTest {
    private val configurations = listOf(
        WorldSafeArea(320, 568, 1f, 0, 28, 0, 48),
        WorldSafeArea(640, 360, 1f, 35, 2, 20, 24, 1.3f),
        WorldSafeArea(1440, 2460, 3f, 42, 92, 42, 120),
        WorldSafeArea(2560, 1600, 2f, 0, 68, 0, 60, 1.5f),
        WorldSafeArea(1080, 1920, 3f, 0, 94, 0, 120, 1.5f),
        WorldSafeArea(1080, 2340, 2.75f, 0, 84, 0, 72, 2f),
        WorldSafeArea(2340, 1080, 2.75f, 72, 0, 72, 60, 2f)
    )
    private val links = listOf("nav/tasks","nav/statistics","nav/study","nav/friends","nav/settings")
    private fun scene(shot: WorldInterfaceShot, ids: List<String>) = WorldInterfaceScene(
        WorldInterfaceSite.CLOCK, "", ids.map { id ->
            val role = if (id in listOf("clock/idle","overview/summary","gallery/subject"))
                WorldInterfaceRole.DISPLAY else WorldInterfaceRole.ACTION
            WorldInterfaceObject(id, role, id, action = id)
        }, shot, buildingId = "house"
    )

    private fun inside(area: WorldSafeArea, layout: WorldScreenLayout) {
        for (target in layout.targets) {
            assertTrue(target.toString(), target.left >= area.left && target.top >= area.top &&
                target.right <= area.width-area.right+.001f && target.bottom <= area.height-area.bottom+.001f)
            assertTrue(target.toString(), target.right-target.left >= area.density*47.99f &&
                target.bottom-target.top >= area.density*47.99f)
            assertEquals(target,layout.hit(target.x,target.y))
            for (other in layout.targets) if (other != target) {
                assertTrue("Overlapping targets: "+target+" / "+other,
                    target.left >= other.right-.001f || target.right <= other.left+.001f ||
                        target.top >= other.bottom-.001f || target.bottom <= other.top+.001f)
            }
        }
    }

    @Test fun systemBackBandsReserveOnlyTheUncoveredPartOfTheGutter() {
        val avd = WorldSafeArea(1080, 2340, 2.75f, 0, 133, 0, 49,
            gestures = WorldGestureEdges(82,169,82,88))
        for (area in listOf(avd, WorldSafeArea(320,568,1f,0,24,0,24,
            gestures=WorldGestureEdges(30,24,30,48)),
            WorldSafeArea(2340,1080,2.75f,94,0,0,60,
                gestures=WorldGestureEdges(82,32,82,88)))) {
            for ((shot, ids) in listOf(
                WorldInterfaceShot.QUICK to listOf("clock/idle","clock/scale","clock/info"),
                WorldInterfaceShot.ARMED to listOf("clock/idle","clock/info","timer/start","cancel/prepared"),
                WorldInterfaceShot.OVERVIEW to listOf("overview/summary","overview/back") + links
            )) {
                val page = scene(shot, ids)
                val layout = WorldScreenLayout.arrange(page, area, WorldHorizon())
                inside(area, layout)
                assertEquals(ids.size,layout.targets.size)
                for (target in layout.targets) {
                    val g = area.gestures
                    assertTrue(target.toString(), target.left > g.left && target.top > g.top &&
                        target.right < area.width-g.right && target.bottom < area.height-g.bottom)
                }
            }
        }
    }

    @Test fun noClockSummaryOrActionEverSharesTheCameraTransform() {
        for ((shot, ids) in listOf(
            WorldInterfaceShot.QUICK to listOf("clock/idle","clock/scale","clock/info","message"),
            WorldInterfaceShot.ARMED to listOf("clock/idle","clock/info","timer/start","cancel/prepared","message"),
            WorldInterfaceShot.OVERVIEW to listOf("overview/summary","overview/back") + links
        )) for (area in configurations) {
            val page = scene(shot,ids)
            val horizon = WorldHorizon(false,listOf(WorldRoof("house",-33f,37f,432f,1980f,24f,81f)))
            val fixed = WorldScreenLayout.arrange(page,area,WorldHorizon())
            val spun = WorldScreenLayout.arrange(page,area,horizon)
            assertEquals(ids.toSet(),fixed.targets.map { it.id }.toSet())
            assertEquals(fixed.targets,spun.targets)
            assertEquals(shot == WorldInterfaceShot.OVERVIEW,spun.light)
            inside(area,spun)
            if (shot == WorldInterfaceShot.OVERVIEW) {
                val row = spun.targets.filter { it.id.startsWith("nav/") }.sortedBy { it.x }
                assertEquals(links,row.map { it.id })
                assertEquals(1,row.map { it.y }.distinct().size)
                for ((left,right) in row.zipWithNext()) {
                    assertTrue(right.x - left.x - spun.navigationInkWidth >= 12f * area.density)
                    assertEquals(left.right, right.left, .001f)
                }
            }
        }
    }

    @Test fun anOpeningContactCanFinishOnTheSameRulerAfterTheSceneArrives() {
        val items = listOf(
            WorldInterfaceObject("clock/idle",WorldInterfaceRole.DISPLAY,"Clock","45:00",action="open/plan"),
            WorldInterfaceObject("clock/scale",WorldInterfaceRole.ENTRY,"Time",action="time/arm"),
            WorldInterfaceObject("clock/info",WorldInterfaceRole.ENTRY,"Town",action="overview/open")
        )
        val scene = WorldInterfaceScene(WorldInterfaceSite.CLOCK, "", items, WorldInterfaceShot.QUICK,
            WorldInterfaceTimeScale(45, 1, 180, 1), "house")
        for (area in configurations) {
            val cold = WorldScreenLayout.arrange(scene, area, WorldHorizon(false))
            val live = WorldScreenLayout.arrange(scene, area, WorldHorizon(true))
            val targets = cold.openingClockTargets()
            assertEquals(listOf("clock/idle", "clock/scale"), targets.map { it.id })
            assertEquals(targets, live.openingClockTargets())
            for (target in targets) {
                val press = checkNotNull(cold.clockContact(target, target.x, target.y, 8f * area.density))
                val digits = target.id == "clock/idle"
                assertEquals(target.action, press.release(digits))
                press.move(target.x + (target.right-target.left) * .25f, target.y)
                assertEquals("time/commit/55", press.release(digits))
            }
            val ready = scene.copy(shot = WorldInterfaceShot.ARMED, objects = listOf(items.first(),items.last(),
                WorldInterfaceObject("timer/start", WorldInterfaceRole.ACTION, "Focus", action = "timer/start")))
            assertEquals(listOf("open/plan", "timer/start"),
                WorldScreenLayout.arrange(ready,area,WorldHorizon(false)).openingClockTargets().map { it.action })
            val overview = this.scene(WorldInterfaceShot.OVERVIEW, listOf("overview/summary","overview/back") + links)
            assertTrue(WorldScreenLayout.arrange(overview,area,WorldHorizon()).openingClockTargets().isEmpty())
        }
    }

    @Test fun savedClockStillOpensOnSwipeButNeverChangesTheApprovedDurationByDragging() {
        val digit = WorldInterfaceObject("clock/prepared",WorldInterfaceRole.DISPLAY,"Saved","64:00",action="open/plan")
        val page = WorldInterfaceScene(WorldInterfaceSite.CLOCK,"",listOf(digit),WorldInterfaceShot.ARMED)
        for (area in configurations) {
            val layout = WorldScreenLayout.arrange(page, area, WorldHorizon())
            val face = layout.targets.single { it.id == digit.id }
            fun press() = checkNotNull(layout.clockContact(layout.hit(face.x, face.y), face.x, face.y, 8f * area.density))
            val tap = press()
            assertFalse(tap.canScrub)
            assertEquals("open/plan",tap.release())
            val swipe = press()
            swipe.move(face.x, face.y - 45f * area.density)
            assertEquals("open/plan",swipe.release())
            val drag = press()
            drag.move(face.x + 60f * area.density, face.y)
            assertNull(drag.release())
        }
    }

    @Test fun statusAndRetryNeverOverwriteTheDialOnSmallOrWideScreens() {
        val ids = listOf("clock/idle","clock/info","timer/start","message","retry","clock/integrity","celebration/activity")
        for (area in configurations + WorldSafeArea(380,300,1f,0,6,0,24,1.5f)) {
            val layout = WorldScreenLayout.arrange(scene(WorldInterfaceShot.ARMED, ids), area, WorldHorizon())
            assertEquals(ids.take(5).toSet(), layout.targets.map { it.id }.toSet())
            inside(area, layout)
        }
    }

    @Test fun onlyCaptionFollowsTheHouseAndItFadesCompletelyBeforeCrossingTheEdge() {
        val page = scene(WorldInterfaceShot.GALLERY,listOf("gallery/subject","gallery/exit","gallery/track"))
        val area = WorldSafeArea(1080,1920,3f,30,54,30,90)
        fun frame(x: Float): WorldScreenLayout {
            val roof = WorldRoof("house",x-160,580f,x+160,1190f,x,880f)
            val layout = WorldScreenLayout.arrange(page,area,WorldHorizon(true,listOf(roof)))
            inside(area,layout)
            layout.targets.find { it.id=="gallery/subject" }?.let { assertTrue(it.top > roof.bottom || it.bottom < roof.top) }
            return layout
        }
        val normal = frame(540f)
        val edge = frame(108f)
        val outside = frame(20f)
        assertEquals(1f,normal.captionOpacity,0f)
        assertEquals(.5f,edge.captionOpacity,.001f)
        assertEquals(0f,outside.captionOpacity,0f)
        assertEquals(normal.targets.filterNot { it.id == "gallery/subject" },outside.targets)
        assertEquals(outside.targets,WorldScreenLayout.arrange(page,area,WorldHorizon()).targets)
    }

    @Test fun cameraArrivalOwnsTheCaptionAndNewClearanceCannotFlipItsSide() {
        val page = scene(WorldInterfaceShot.GALLERY,listOf("gallery/subject","gallery/exit","gallery/track"))
        val area = WorldSafeArea(1080,2340,2.75f,0,84,0,72)
        val roof = WorldRoof("house",50f,820f,1030f,2100f,540f,1350f)
        val flight = WorldHorizon(true, listOf(roof), "house", travelling = true)
        val stale = flight.copy(galleryId = "previous", travelling = false)
        for (frame in listOf(flight, stale)) {
            val screen = WorldScreenLayout.arrange(page, area, frame)
            assertNull(screen.caption)
            assertEquals(setOf("gallery/exit","gallery/track"),screen.targets.map { it.id }.toSet())
        }
        val parked = flight.copy(travelling = false)
        val first = checkNotNull(WorldScreenLayout.arrange(page,area,parked).caption)
        assertTrue(first.bottom < roof.top)
        val lowerGap = parked.copy(roofs = listOf(roof.copy(bottom = 1600f)))
        val next = WorldScreenLayout.arrange(page, area, lowerGap, first)
        assertTrue(next.continuesCaption(first))
        assertEquals(first.y,checkNotNull(next.caption).y,.001f)
        val onlyBelow = parked.copy(roofs = listOf(roof.copy(top = 230f,bottom = 1600f)))
        val forced = WorldScreenLayout.arrange(page,area,onlyBelow,next.caption)
        assertTrue(checkNotNull(forced.caption).top > 1600f)
        assertFalse(forced.continuesCaption(next.caption))
    }

    @Test fun captionNeverSpansANeighbourRoof() {
        val page = scene(WorldInterfaceShot.GALLERY,listOf("gallery/subject","gallery/exit","gallery/track"))
        val area = WorldSafeArea(360,760,1f)
        val house = WorldRoof("house",46f,285f,321f,510f,190f,416f)
        val near = WorldRoof("barn",70f,528f,288f,684f,195f,644f)
        val layout = WorldScreenLayout.arrange(page,area,WorldHorizon(true,listOf(house,near)))
        inside(area,layout)
        assertTrue(layout.targets.single { it.id == "gallery/subject" }.bottom < house.top)
    }
}
