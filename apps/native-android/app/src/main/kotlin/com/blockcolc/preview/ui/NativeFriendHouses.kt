package com.blockcolc.preview.ui

import androidx.compose.runtime.*
import com.blockcolc.preview.CloudView
import com.blockcolc.preview.world.Neighbourhood
import com.blockcolc.preview.world.VisitorLight
import kotlinx.coroutines.delay

internal data class FriendWindow(
    val id: String,
    val lit: Boolean,
    val variant: Int = 0,
    val goalReached: Boolean = false,
)

/** Only the UI knows whose window this is. The camera, scene, and animal
 * engine get an anonymous slot and its render facts. Never infer a live
 * status from a visible task, time, village visit, or an old grant. */
internal fun CloudView.friendWindows(now: Long): List<FriendWindow> {
    if (account?.optBoolean("friendsEnabled") != true || friendsError != null || error == "UNAUTHORIZED") return emptyList()
    return orderedFriends().mapNotNull { peer ->
        val allowed = peer.optJSONObject("visible")?.optBoolean("status") ?: (peer.opt("focusing") is Boolean)
        if (!allowed) return@mapNotNull null
        val id = peer.getString("id")
        val live = friendLiveStatus(peer, now)
        val env = peer.optJSONObject("village")?.optString("environment")?.takeIf(String::isNotBlank)
        val dailyAllowed = peer.optJSONObject("visible")?.optBoolean("daily") != false
        val todayMs = if (dailyAllowed) {
            peer.optLong("todayActualFocusMs", -1L).takeIf { it >= 0L }
                ?: peer.optLong("todayDurationMs", -1L).takeIf { it >= 0L }
                ?: peer.optLong("todayMs", -1L).takeIf { it >= 0L }
        } else null
        FriendWindow(
            id = id,
            lit = !live.stale && live.focusing,
            variant = VisitorLight.variantFor(id, env),
            goalReached = (todayMs ?: 0L) >= 60 * 60_000L,
        )
    }
}

internal class FriendHouses(
    val account: String,
    friends: List<FriendWindow>,
    val focusing: Boolean,
    private val openAt: (String, com.blockcolc.world.generation.BlockPoint?, Float?, Float?) -> Unit,
) {
    constructor(
        account: String,
        friends: List<FriendWindow>,
        focusing: Boolean,
        open: (String) -> Unit,
    ) : this(account, friends, focusing, { peer, _, _, _ -> open(peer) })

    // Keep the same neighbours in the same places when somebody starts or
    // pauses a timer. Their chosen order controls which 16 have a physical home.
    val residents = friends.take(Neighbourhood.LIMIT)
    val lights = residents.map {
        VisitorLight(
            roof = VisitorLight.colour(it.id),
            lit = it.lit,
            together = it.lit && focusing,
            variant = it.variant,
            goalReached = it.goalReached,
        )
    }

    fun openHouse(
        slot: Int,
        current: FriendHouses?,
        anchor: com.blockcolc.world.generation.BlockPoint? = null,
        screenX: Float? = null,
        screenY: Float? = null,
    ) {
        // Never open any friend card during active focus in any world mode.
        if (focusing || current?.focusing == true) return
        val peer = residents.getOrNull(slot)?.id ?: return
        if (current != null && account == current.account && current.residents.getOrNull(slot)?.id == peer) {
            current.openAt(peer, anchor, screenX, screenY)
        }
    }
}

internal val LocalFriendHouses = compositionLocalOf<FriendHouses?> { null }

@Composable internal fun rememberFriendHouses(
    view: CloudView, visible: Boolean, showHouses: Boolean, focusing: Boolean,
    poll: Boolean, clock: () -> Long, refresh: () -> Unit,
    open: (String, com.blockcolc.world.generation.BlockPoint?, Float?, Float?) -> Unit,
): FriendHouses? {
    val account = view.account?.optString("id")?.takeIf { it.isNotBlank() }
    val enabled = visible && showHouses && account != null && view.account?.optBoolean("friendsEnabled") == true
    val detail by rememberUpdatedState(open)
    val windows = rememberFriendWindows(view, enabled, poll, clock, refresh)
    return remember(enabled, account, windows, focusing) {
        if (!enabled) null
        else FriendHouses(checkNotNull(account), windows, focusing) { peer, anchor, sx, sy -> detail(peer, anchor, sx, sy) }
    }
}

/** A task badge and a house window use identical grants, clock and expiry.
 * The task badge is independent of the local switch for displaying houses. */
@Composable internal fun rememberFriendWindows(
    view: CloudView, visible: Boolean, poll: Boolean, clock: () -> Long, refresh: () -> Unit,
): List<FriendWindow> {
    val account = view.account?.optString("id")
    if (!visible || account.isNullOrBlank() || view.account?.optBoolean("friendsEnabled") != true) return emptyList()
    val reload by rememberUpdatedState(refresh)
    val now by rememberUpdatedState(clock)
    var tick by remember(account) { mutableLongStateOf(clock()) }
    LaunchedEffect(poll, account) {
        if (poll) while (true) {
            reload()
            tick = now()
            delay(15_000L)
        }
    }
    LaunchedEffect(account, view.friends) {
        tick = now()
        val endpoints = view.friends.mapNotNull { friend ->
            fun instant(key: String) = (friend.opt(key) as? String)?.let {
                runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
            }
            instant("statusExpiresAt") ?: if (friend.optBoolean("estimated"))
                instant("endsAt") ?: instant("updatedAt")?.plus(3 * 60 * 60_000L + 90_000L) else null
        }.distinct().sorted()
        for (until in endpoints) {
            while (until > now()) delay((until - now()).coerceIn(1L, 24 * 60 * 60_000L))
            tick = now()
        }
    }
    return remember(account, view.friends, view.friendOrder, view.friendsError, view.error, tick) {
        view.friendWindows(tick)
    }
}
