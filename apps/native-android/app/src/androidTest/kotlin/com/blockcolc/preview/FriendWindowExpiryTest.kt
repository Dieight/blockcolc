package com.blockcolc.preview

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.blockcolc.preview.ui.rememberFriendWindows
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.Instant

class FriendWindowExpiryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun taskBadgeExpiresLocallyAndClearsOnOfflineWithoutHouseDisplay() {
        val row = JSONObject().put("id", "peer").put("status", "accepted")
            .put("focusing", true).put("statusExpiresAt", Instant.ofEpochMilli(5000).toString())
        val initial = CloudView(account = JSONObject().put("id", "owner").put("friendsEnabled", true),
            friends = listOf(row), showFriendHouses = false)
        val view = mutableStateOf(initial)
        var now = 1000L
        var indicator = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            indicator = rememberFriendWindows(view.value, visible = true, poll = false, clock = { now }) {
                error("A local expiration must not require polling")
            }.any { it.lit }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertTrue(indicator); view.value = initial.copy(friendsError = "NETWORK_UNAVAILABLE") }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertFalse(indicator); view.value = initial }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertTrue(indicator); now = 5000L }
        compose.mainClock.advanceTimeBy(4100)
        compose.runOnIdle { assertFalse(indicator) }
    }
}
