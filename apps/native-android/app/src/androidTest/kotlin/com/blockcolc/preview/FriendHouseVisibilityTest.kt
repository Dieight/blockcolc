package com.blockcolc.preview

import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.cloud.CloudSession
import com.blockcolc.cloud.CloudTransport
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class FriendHouseVisibilityTest {
    @Test fun localHouseSwitchSurvivesReopenWithoutChangingOtherAccountsOrSharing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "friend-house-test-" + UUID.randomUUID()
        val prefs = context.getSharedPreferences(name, 0)
        fun login(id: String) = CloudSession("unused", id, "test", "test-device")
        fun account(id: String) = JSONObject().put("id", id).put("friendsEnabled", true)
            .put("sharing", JSONObject().put("status", true))
        val friend = JSONObject().put("id", "friend").put("status", "accepted")
            .put("village", JSONObject().put("visit", true).put("canVisit", true).put("build", true))
        val original = friend.toString()
        var session: CloudSession? = login("A")
        var view = CloudView(account = account("A"), friends = listOf(friend))
        fun client() = CloudSocialClient(
            CloudTransport(context, base = "https://127.0.0.1"), { prefs },
            { session }, { view }, { false }, { "OFFLINE" }, { update -> view = update(view) },
        )
        val first = client()
        val reopened = client()
        try {
            assertTrue(first.readFriendHouses("A"))
            first.setShowFriendHouses("A", false)
            assertFalse(view.showFriendHouses)
            assertTrue(view.mayReadVillage("A", "friend"))
            assertTrue(view.account!!.getJSONObject("sharing").getBoolean("status"))
            assertEquals(original, friend.toString())
            first.networkLost("B")
            assertTrue(view.mayReadVillage("A", "friend"))
            first.networkLost("A")
            assertFalse(view.mayReadVillage("A", "friend"))
            assertEquals("NETWORK_UNAVAILABLE", view.friendsError)
            assertFalse(reopened.readFriendHouses("A"))
            assertTrue(reopened.readFriendHouses("B"))

            session = login("B")
            // A event after sign-in changed, and a B event before the new view arrived.
            first.setShowFriendHouses("A", true)
            reopened.setShowFriendHouses("B", false)
            assertFalse(reopened.readFriendHouses("A"))
            assertTrue(reopened.readFriendHouses("B"))
            view = CloudView(account = account("B"), showFriendHouses = reopened.readFriendHouses("B"))
            first.setShowFriendHouses("A", true)
            assertTrue(view.showFriendHouses)
            assertFalse(view.mayReadVillage("A", "friend"))
            session = null
            reopened.setShowFriendHouses("B", false)
            assertTrue(view.showFriendHouses)
            assertTrue(reopened.readFriendHouses("B"))
            assertFalse(reopened.readFriendHouses("A"))
            assertEquals(1, prefs.all.size)
        } finally {
            first.shutdownNow()
            reopened.shutdownNow()
            context.deleteSharedPreferences(name)
        }
    }
}
