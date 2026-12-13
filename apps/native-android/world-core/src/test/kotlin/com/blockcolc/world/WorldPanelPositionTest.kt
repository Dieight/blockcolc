package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class WorldPanelPositionTest {
    private val roof = WorldRoof("a", 148f, 350f, 272f, 510f, 210f, 430f)

    @Test fun followsTheSubjectNotTheViewportAndStaysWithinSafeEdges() {
        val upper = WorldPanelPosition.place(392, 824, 320, 200, 12, roof, 10, 10)
        assertEquals(WorldPanelPosition(40, 128), upper)
        val lower = WorldPanelPosition.place(392, 824, 320, 200, 12,
            roof.copy(left = 5f, right = 66f, x = 35f, top = 35f, bottom = 140f, y = 90f))
        assertEquals(WorldPanelPosition(0, 152), lower)
        val side = WorldPanelPosition.place(824, 392, 320, 252, 12, roof)
        assertEquals(WorldPanelPosition(284, 140), side)
        assertEquals(WorldPanelPosition(36, 312), WorldPanelPosition.place(392, 824, 320, 200, 12, null))
    }

    @Test fun clipsNeitherControlsNorLongListsWhenThereIsNoUnobstructedSide() {
        for ((w, h) in listOf(308 to 220, 220 to 308, 1080 to 1860, 2400 to 1440)) {
            for (panelW in listOf(w / 2, w)) for (panelH in listOf(h / 2, h)) {
                for (x in listOf(-40f, w * .6f, w * 1.4f)) for (y in listOf(-20f, h * .4f, h * 1.2f)) {
                    val point = WorldPanelPosition.place(w, h, panelW, panelH, 16,
                        WorldRoof("a", x - 110, y - 85, x + 110, y + 85, x, y))
                    assertTrue(point.left in 0..w - panelW)
                    assertTrue(point.top in 0..h - panelH)
                }
            }
        }
    }
}
