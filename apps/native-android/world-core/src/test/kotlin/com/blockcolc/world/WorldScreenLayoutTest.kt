package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class WorldScreenLayoutTest {
    private val configurations = listOf(
        WorldSafeArea(320, 568, 1f, 0, 28, 0, 48),
        WorldSafeArea(640, 360, 1f, 35, 2, 20, 24, 1.3f),
        WorldSafeArea(1440, 2460, 3f, 42, 92, 42, 120),
        WorldSafeArea(2560, 1600, 2f, 0, 68, 0, 60, 1.5f),
        WorldSafeArea(1080, 1920, 3f, 0, 94, 0, 120, 1.5f)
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
