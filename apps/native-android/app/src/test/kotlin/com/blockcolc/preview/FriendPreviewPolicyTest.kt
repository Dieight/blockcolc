package com.blockcolc.preview

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FriendPreviewPolicyTest {
    private fun row() = JSONObject().put("id", "friend").put("status", "accepted")
        .put("village", JSONObject().put("canVisit", true).put("visit", false))

    private fun view() = CloudView(
        account = JSONObject().put("id", "reader").put("friendsEnabled", true)
            .put("sharing", JSONObject().put("status", false)),
        friends = listOf(row()),
    )

    @Test fun previewGrantIsDirectionalAndIndependentOfPresenceAndHouseVisibility() {
        val view = view()
        assertTrue(view.mayReadVillage("reader", "friend"))
        assertTrue(view.showFriendHouses)
        assertTrue(view.copy(showFriendHouses = false).mayReadVillage("reader", "friend"))
        val mineOnly = row().put("focusing", true).put("village", JSONObject()
            .put("visit", true).put("build", true).put("invited", true).put("progress", 10000))
        assertFalse(view.copy(friends = listOf(mineOnly)).mayReadVillage("reader", "friend"))
        assertEquals(VillagePermit(true, false), VillagePermit.read(mineOnly.getJSONObject("village")))
        assertFalse(VillagePermit.read(JSONObject().put("canVisit", "true")).canVisit)
    }

    @Test fun newerStateCancelsPendingPreviewWhenPermissionAccountOrNetworkIsLost() {
        val view = view()
        assertFalse(view.mayReadVillage("another", "friend"))
        assertFalse(view.mayReadVillage("reader", "different"))
        for (blocked in listOf(
            view.copy(friends = emptyList()),
            view.copy(friendsError = "NETWORK_UNAVAILABLE"),
            view.copy(error = "UNAUTHORIZED"),
            view.copy(account = null),
            view.copy(account = JSONObject().put("id", "reader").put("friendsEnabled", false)),
            view.copy(friends = listOf(row().put("status", "pending"))),
            view.copy(friends = listOf(row().put("readOnly", true))),
            view.copy(friends = listOf(row().put("village", JSONObject().put("canVisit", false)))),
        )) assertFalse(blocked.mayReadVillage("reader", "friend"))
    }

    @Test fun onlyAnExplicitPreviewChangeWritesTheRequiredLegacyFlagForOnePeer() {
        for (allowed in listOf(true, false)) {
            val request = VillagePermit.update("selected", allowed)
            assertEquals(setOf("id", "visit", "build"), request.keys().asSequence().toSet())
            assertEquals("selected", request.getString("id"))
            assertEquals(allowed, request.getBoolean("visit"))
            assertFalse(request.getBoolean("build"))
        }
    }
}
