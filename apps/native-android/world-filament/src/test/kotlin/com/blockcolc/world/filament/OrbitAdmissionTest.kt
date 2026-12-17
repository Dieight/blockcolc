package com.blockcolc.world.filament

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbitAdmissionTest {
    @Test fun onlyOrdinaryRejectedExteriorOrbitChanges() {
        val flags = listOf(false, true)
        for (gesture in CameraInput.entries)
        for (accepted in flags) for (room in flags) for (cached in flags)
        for (exterior in flags) for (opening in flags) for (transition in flags) for (primed in flags) {
            val moving = (cached && gesture != CameraInput.NONE) || (opening && primed && exterior)
            val stock = accepted || (moving && room)
            val target = gesture == CameraInput.ORBIT && cached && exterior && !opening && !transition
            val drawn = accepted || (moving && room && gesture.allowOverride(exterior, opening, transition))
            assertEquals(if (target) accepted else stock, drawn)
        }
    }

    @Test fun aNewDirectGestureCannotInheritAnEarlierOrbitRejection() {
        assertFalse(CameraInput.ORBIT.allowOverride(true, false, false))
        assertTrue(CameraInput.DIRECT.allowOverride(true, false, false))
        assertTrue(CameraInput.ORBIT.allowOverride(true, true, false))
        assertTrue(CameraInput.ORBIT.allowOverride(true, false, true))
        assertTrue(CameraInput.ORBIT.allowOverride(false, false, false))
    }
}
