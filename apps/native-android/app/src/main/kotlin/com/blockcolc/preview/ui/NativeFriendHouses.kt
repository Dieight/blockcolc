package com.blockcolc.preview.ui

import androidx.compose.runtime.*
import com.blockcolc.preview.CloudView
import com.blockcolc.preview.world.Neighbourhood
import com.blockcolc.preview.world.VisitorLight
import kotlinx.coroutines.delay

internal data class FriendWindow(val id: String, val lit: Boolean)

/** Only the UI knows whose window this is. The camera, scene, and animal
 * engine get an anonymous slot and its render facts. Never infer a live
 * status from a visible task, time, village visit, or an old grant. */
internal fun CloudView.friendWindows(now: Long): List<FriendWindow> {
    if (account?.optBoolean("friendsEnabled") != true || friendsError != null || error == "UNAUTHORIZED") return emptyList()
    return orderedFriends().mapNotNull { peer ->
        val allowed = peer.optJSONObject("visible")?.optBoolean("status") ?: (peer.opt("focusing") is Boolean)
        if (!allowed) return@mapNotNull null
        val live = friendLiveStatus(peer, now)
        FriendWindow(peer.getString("id"), !live.stale && live.focusing)
    }
}

internal class FriendHouses(
    val account: String,
    friends: List<FriendWindow>,
    val focusing: Boolean,
    private val open: (String) -> Unit,
) {
    // Keep the same neighbours in the same places when somebody starts or
    // pauses a timer. Their chosen order controls which 16 have a physical home.
    val residents = friends.take(Neighbourhood.LIMIT)
    val lights = residents.map { VisitorLight(VisitorLight.colour(it.id), it.lit, it.lit && focusing) }

    fun openHouse(slot: Int, current: FriendHouses?) {
        val peer = residents.getOrNull(slot)?.id ?: return
        if (current != null && account == current.account && current.residents.getOrNull(slot)?.id == peer) {
            current.open(peer)
        }
    }
}

internal val LocalFriendHouses = compositionLocalOf<FriendHouses?> { null }

@Composable internal fun rememberFriendHouses(
    view: CloudView, visible: Boolean, showHouses: Boolean, focusing: Boolean,
    poll: Boolean, clock: () -> Long, refresh: () -> Unit, open: (String) -> Unit,
): FriendHouses? {
    val account = view.account?.optString("id")?.takeIf { it.isNotBlank() }
    val enabled = visible && showHouses && account != null && view.account?.optBoolean("friendsEnabled") == true
    val reload by rememberUpdatedState(refresh)
    val now by rememberUpdatedState(clock)
    val detail by rememberUpdatedState(open)
    var tick by remember(account) { mutableLongStateOf(clock()) }
    LaunchedEffect(enabled, poll, account) {
        if (enabled && poll) while (true) {
            reload()
            tick = now()
            delay(15_000L)
        }
    }
    // Expiration is a local state transition, not an extra network request.
    LaunchedEffect(enabled, account, view.friends) {
        if (enabled) {
            tick = now()
            val endpoints = view.friends.mapNotNull { friend ->
                val expires = friend.optString("statusExpiresAt").ifEmpty {
                    if (friend.optBoolean("estimated")) friend.optString("endsAt") else ""
                }
                if (expires.isEmpty()) null else runCatching { java.time.Instant.parse(expires).toEpochMilli() }.getOrNull()
            }.distinct().sorted()
            for (until in endpoints) {
                val wait = until - now()
                if (wait > 0) delay(wait.coerceAtMost(24 * 60 * 60_000L))
                tick = now()
            }
        }
    }
    return remember(enabled, account, view.friends, view.friendOrder, view.friendsError, view.error, focusing, tick) {
        if (!enabled) null
        else FriendHouses(account, view.friendWindows(tick), focusing) { detail(it) }
    }
}
