package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test

class WorldOrbitTouchTest {
    @Test fun oneSweepHasTheSameTravelAndVelocityAtEverySamplingRate() {
        for (density in listOf(1.0, 2.75, 3.5)) {
            var reference: Double? = null
            for (steps in listOf(1, 2, 4, 8, 16, 32)) {
                val contact = WorldOrbitTouch(120f, 180f, 0, density, (8 * density).toInt())
                var heading = 0.0
                for (step in 1..steps) {
                    contact.move((120 + 40 * density * step / steps).toFloat(), 180f, 160L * step / steps) { dx, dy ->
                        heading += dx
                        assertEquals(0.0, dy, 0.0)
                    }
                }
                assertEquals(32.0, heading, 1e-8)
                if (reference == null) reference = contact.velocityX
                else assertEquals(reference, contact.velocityX, 1e-7)
                assertTrue(contact.canCoast(170L))
                assertFalse(contact.canCoast(260L))
                contact.move(120f, 180f, 300L) { dx, _ -> heading += dx }
                assertEquals(0.0, heading, 1e-8)
                assertTrue(contact.moved)
                assertFalse(contact.canCoast(300L))
            }
        }
    }

    @Test fun tappingInsideSlopNeverMovesTheCameraOrStartsInertia() {
        val contact = WorldOrbitTouch(120f, 180f, 0, 2.75, 22)
        for (i in 1..10) contact.move(120f + i, 180f - i, i * 8L) { _, _ -> fail("inside slop") }
        assertFalse(contact.moved)
        assertFalse(contact.canCoast(88L))
    }
}
