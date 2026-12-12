package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class WorldGalleryTouchTest {
    @Test fun swipesAreDirectionalButDiagonalsAndWobblesNeverTurnIntoTaps() {
        for (density in listOf(1f,2.75f,3.5f)) {
            fun touch(id: String? = null) = WorldGalleryTouch(id,8*density,density)
            assertNull(touch().finish(5*density,2*density))
            assertNull(touch().finish(-3*density,1*density))
            assertEquals("gesture/next",touch().finish(-22*density,2*density))
            assertEquals("gesture/previous",touch().finish(25*density,6*density))
            assertEquals("gallery/exit",touch().finish(3*density,55*density))
            assertNull(touch("a").finish(3*density,55*density))
            assertEquals("building/tap/a",touch("a").finish(0f,0f))
            assertEquals("gesture/next",touch("a").finish(-39*density,6*density))
            assertEquals("gesture/previous",touch("a").finish(40*density,4*density))
            assertNull(touch().finish(12*density,3*density))
            assertNull(touch("a").finish(22*density,20*density))
            assertNull(touch("a").apply { move(-15*density,2*density) }.finish(1f,1f))
        }
    }
}
