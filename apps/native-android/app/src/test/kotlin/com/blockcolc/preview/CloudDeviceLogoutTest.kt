package com.blockcolc.preview

import com.blockcolc.cloud.CloudFailure
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class CloudDeviceLogoutTest {
    @Test fun remoteFailuresLeaveDeviceDetached() {
        for (error in listOf(IOException("offline"), CloudFailure("HTTP_503"), CloudFailure("UNAUTHORIZED"))) {
            var attached = true
            val confirmed = signOutCloudDevice("session", { attached = false }) { token ->
                assertFalse(attached)
                assertEquals("session", token)
                throw error
            }
            assertFalse(attached)
            assertEquals(error is CloudFailure && error.code == "UNAUTHORIZED", confirmed)
        }
    }

    @Test fun noSessionStillClearsLocallyAndNeedsNoRequest() {
        var cleared = false
        assertTrue(signOutCloudDevice(null, { cleared = true }) { error("unexpected request") })
        assertTrue(cleared)
    }

    @Test fun normalLogoutRevokesOnceAfterDetachAndLocalFailureIsNotSwallowed() {
        val calls = mutableListOf<String>()
        assertTrue(signOutCloudDevice("session", { calls += "clear" }) { calls += it })
        assertEquals(listOf("clear", "session"), calls)
        assertThrows(IOException::class.java) {
            signOutCloudDevice("session", { throw IOException("storage") }) { error("unexpected request") }
        }
    }
}
