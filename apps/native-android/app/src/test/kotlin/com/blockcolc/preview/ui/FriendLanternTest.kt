package com.blockcolc.preview.ui

import com.blockcolc.preview.CloudView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FriendLanternTest {
    private val account = JSONObject().put("id", "owner").put("friendsEnabled", true)
    private fun row(id: String, lit: Boolean = false) = JSONObject().put("id", id)
        .put("name", "name-$id").put("status", "accepted").put("focusing", lit)

    @Test fun glassRowsHonorEachCurrentGrantEvenWithOldSummaryFields() {
        val previous = row("reader", true).put("currentName", "Reading").put("historyRevision", "today")
            .put("todayActualFocusMs", 1234L).put("startedAt", "2026-12-12T14:00:00Z")
        fun withGrant(field: String) = JSONObject(previous.toString())
            .put("visible", JSONObject().put(field, true)).forMinimalFriend()
        val live = withGrant("status")
        assertTrue(live.getBoolean("focusing"))
        assertFalse(live.has("currentName") || live.has("todayActualFocusMs") || live.has("historyRevision") || live.has("startedAt"))
        val task = withGrant("name")
        assertEquals("Reading", task.getString("currentName"))
        assertFalse(task.has("focusing"))
        val time = withGrant("time")
        assertTrue(time.has("startedAt"))
        assertFalse(time.has("currentName") || time.has("focusing"))
        val daily = withGrant("daily")
        assertEquals(1234L, daily.getLong("todayActualFocusMs"))
        assertFalse(daily.has("currentName") || daily.has("focusing") || daily.has("startedAt"))
        assertSame(previous, previous.forMinimalFriend())
    }

    @Test fun glassDetailOnlyResolvesAcceptedPeersOnAnAvailableAccount() {
        val view = CloudView(account = account, friends = listOf(
            row("reader"), row("pending").put("status", "pending"),
        ))
        fun page(snapshot: CloudView) = GlassFriends(GlassFriendState(), snapshot) { _, _ ->
            error("Resolving the card must not fetch history")
        }
        assertNotNull(page(view).detail("reader"))
        assertNull(page(view).detail("pending"))
        assertNull(page(view.copy(friends = emptyList())).detail("reader"))
        assertNull(page(view.copy(account = null)).detail("reader"))
        assertNull(page(view.copy(account = JSONObject().put("id", "owner").put("friendsEnabled", false))).detail("reader"))
        assertNull(page(view.copy(friendsError = "OFFLINE")).detail("reader"))
        assertNull(page(view.copy(error = "UNAUTHORIZED")).detail("reader"))
    }

    @Test fun backRestoresOnlyTheOriginThatOpenedTheGlassCard() {
        val state = GlassFriendState()
        state.showList()
        state.showPeer("reader", fromList = true)
        state.back()
        assertTrue(state.listing && state.visible)
        assertNull(state.peer)
        state.back()
        assertFalse(state.visible)
        state.showPeer("reader", directory = true)
        state.back()
        assertFalse(state.visible || state.fromDirectory)
        state.showPeer("house")
        state.back()
        assertFalse(state.visible)
    }

    @Test fun onlySharedCurrentFocusLightsAWindow() {
        val view = CloudView(account = account, friends = listOf(
            row("real", true), row("public", true).put("readOnly", true),
            row("rest", true).put("state", "rest"),
            row("paused", true).put("focusState", "paused"),
            row("old", true).put("stale", true),
            row("expired", true).put("statusExpiresAt", "2026-12-12T14:01:01Z"),
            row("pending", true).put("status", "pending"),
            row("refused", true).put("visible", JSONObject().put("status", false)),
            row("other").apply { remove("focusing"); put("currentName", "private")
                put("village", JSONObject().put("canVisit", true)) },
        ))
        val rows = view.friendWindows(java.time.Instant.parse("2026-12-12T14:01:01Z").toEpochMilli())
        assertEquals(setOf("real", "public"), rows.filter { it.lit }.map { it.id }.toSet())
        assertEquals(setOf("rest", "paused", "old", "expired"), rows.filterNot { it.lit }.map { it.id }.toSet())
        assertTrue(view.copy(account = null).friendWindows(0).isEmpty())
        assertTrue(view.copy(friendsError = "OFFLINE").friendWindows(0).isEmpty())
        assertTrue(view.copy(error = "UNAUTHORIZED").friendWindows(0).isEmpty())
        assertTrue(view.copy(account = JSONObject().put("friendsEnabled", false)).friendWindows(0).isEmpty())
    }

    @Test fun sameNameSameRoofOrDelayedTapCannotOpenTheWrongPeer() {
        val opened = mutableListOf<String>()
        val first = FriendWindow("Aa", "Same", WindowStatus.FOCUS)
        val second = first.copy(id = "BB")
        val original = FriendLanterns("first", listOf(first, second), true, true) { opened += it }
        assertEquals(original.lights[0], original.lights[1])
        original.openHouse(0, original)
        assertEquals(listOf(first.id), opened)
        original.openHouse(0, null)
        original.openHouse(0, FriendLanterns("second", listOf(first), true, true) { fail() })
        original.openHouse(0, FriendLanterns("first", listOf(second), true, true) { fail() })
        original.openHouse(0, FriendLanterns("first", listOf(first), false, true) { fail() })
        original.openHouse(2, original)
        assertEquals(listOf(first.id), opened)
    }

    @Test fun offscreenFriendsRemainReachableEvenWithNoPhysicalHouses() {
        val order = (1..20).map { "peer-$it" }
        fun view(lit: String) = CloudView(account = account,
            friends = order.reversed().map { row(it, it == lit) }, friendOrder = order)
        val first = view(order.first()).friendWindows(0)
        val last = view(order.last()).friendWindows(0)
        val open = { _: String -> Unit }
        val initial = FriendLanterns("owner", first, true, false, open)
        val changed = FriendLanterns("owner", last, true, true, open)
        val hidden = FriendLanterns("owner", last, false, true, open)
        assertEquals(order.take(16), initial.residents.map { it.id })
        assertEquals(initial.residents.map { it.id }, changed.residents.map { it.id })
        assertEquals(order.last(), changed.active.single().id)
        assertTrue(initial.lights.first().lit && !initial.lights.first().together)
        assertTrue(hidden.residents.isEmpty() && hidden.lights.isEmpty())
        assertEquals(changed.active, hidden.active)
    }
}
