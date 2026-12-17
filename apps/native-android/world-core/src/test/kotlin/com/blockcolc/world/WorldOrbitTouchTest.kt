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

    @Test fun waitingBeforeLiftDoesNotLaunchTheLastFastSample() {
        val contact = WorldOrbitTouch(0f, 0f, 0L, 1.0, 8)
        contact.move(40f, 0f, 100L) { _, _ -> }
        assertTrue(contact.velocityX > 390.0)
        contact.move(40f, 0f, 170L) { _, _ -> fail("stationary fingers cannot turn the camera") }
        assertTrue(contact.velocityX in 0.0..20.0)
    }

    @Test fun tappingInsideSlopNeverMovesTheCameraOrStartsInertia() {
        val contact = WorldOrbitTouch(120f, 180f, 0, 2.75, 22)
        for (i in 1..10) contact.move(120f + i, 180f - i, i * 8L) { _, _ -> fail("inside slop") }
        assertFalse(contact.moved)
        assertFalse(contact.canCoast(88L))
    }
}
