package com.blockcolc.preview.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.CloudView
import com.blockcolc.preview.world.Neighbourhood
import com.blockcolc.preview.world.VisitorLight
import kotlinx.coroutines.delay

internal enum class WindowStatus { FOCUS, REST, PAUSED, IDLE, UNAVAILABLE }

internal data class FriendWindow(val id: String, val name: String, val state: WindowStatus) {
    val lit get() = state == WindowStatus.FOCUS
}

/** Only the UI knows whose window this is. The camera, scene, and animal
 * engine get an anonymous slot and its render facts. Never infer a live
 * status from a visible task, time, village visit, or an old grant. */
internal fun CloudView.friendWindows(now: Long): List<FriendWindow> {
    if (account?.optBoolean("friendsEnabled") != true || friendsError != null || error == "UNAUTHORIZED") return emptyList()
    return orderedFriends().mapNotNull { peer ->
        val allowed = peer.optJSONObject("visible")?.optBoolean("status") ?: (peer.opt("focusing") is Boolean)
        if (!allowed) return@mapNotNull null
        val live = friendLiveStatus(peer, now)
        val status = when {
            live.stale -> WindowStatus.UNAVAILABLE
            live.focusing -> WindowStatus.FOCUS
            live.idle -> WindowStatus.IDLE
            peer.optString("state") == "rest" -> WindowStatus.REST
            peer.optString("focusState") == "paused" -> WindowStatus.PAUSED
            else -> WindowStatus.UNAVAILABLE
        }
        FriendWindow(peer.getString("id"), peer.optString("name"), status)
    }
}

internal class FriendLanterns(
    val account: String,
    val friends: List<FriendWindow>,
    showHouses: Boolean,
    val focusing: Boolean,
    val open: (String) -> Unit,
) {
    // Keep the same neighbours in the same places when somebody starts or
    // pauses a timer. Their chosen order controls which 16 have a physical home.
    val residents = if (showHouses) friends.take(Neighbourhood.LIMIT) else emptyList()
    val lights = residents.map { VisitorLight(VisitorLight.colour(it.id), it.lit, it.lit && focusing) }
    val active = friends.filter { it.lit }

    fun openHouse(slot: Int, current: FriendLanterns?) {
        val peer = residents.getOrNull(slot)?.id ?: return
        if (current != null && account == current.account && current.residents.getOrNull(slot)?.id == peer) {
            current.open(peer)
        }
    }
}

internal val LocalFriendLanterns = compositionLocalOf<FriendLanterns?> { null }

@Composable internal fun rememberFriendLanterns(
    view: CloudView, visible: Boolean, showHouses: Boolean, focusing: Boolean,
    poll: Boolean, clock: () -> Long, refresh: () -> Unit, open: (String) -> Unit,
): FriendLanterns? {
    val account = view.account?.optString("id")?.takeIf { it.isNotBlank() }
    val enabled = visible && account != null && view.account?.optBoolean("friendsEnabled") == true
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
    return remember(enabled, account, view.friends, view.friendOrder, view.friendsError, view.error, showHouses, focusing, tick) {
        if (!enabled) null
        else FriendLanterns(account, view.friendWindows(tick), showHouses, focusing) { detail(it) }
    }
}

/** Ink stays in the timer's own reading surface. Neither this action nor its
 * expanded glass page changes the world viewport or intercepts map gestures. */
@Composable internal fun NativeFriendLantern(
    glass: Boolean = false, modifier: Modifier = Modifier, compact: Boolean = false,
) {
    val board = LocalFriendLanterns.current ?: return
    if (board.friends.isEmpty()) return
    val pane = LocalGlassFriends.current
    if (glass && pane == null) return
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val count = board.active.size
    val largeType = LocalDensity.current.fontScale >= 1.4f
    val title = cloudText("好友灯牌", "Friends")
    val names = board.active.take(2).joinToString(cloudText("、", ", ")) { it.name }
    val status = when {
        count == 0 -> cloudText("好友 · ${board.friends.size}", "Friends · ${board.friends.size}")
        board.focusing -> cloudText("$count 人一起专注", "$count focusing with you")
        else -> cloudText("$count 人专注中", "$count focusing")
    }
    val ink = when {
        glass -> LocalContentColor.current
        count > 0 -> colors.primary
        else -> colors.onSurfaceVariant
    }
    var expanded by remember(board.account) { mutableStateOf(false) }
    var requested by remember(board.account) { mutableStateOf<String?>(null) }
    val press = remember { MutableInteractionSource() }
    Row(
        modifier.widthIn(min = 44.dp, max = when {
            compact -> 72.dp
            glass -> 300.dp
            largeType -> 224.dp
            else -> 152.dp
        }).heightIn(min = 44.dp)
            .testTag(if (glass) "minimal-friend-lantern" else "friend-lantern")
            .clickable(interactionSource = press, indication = null, role = Role.Button) {
                when {
                    board.friends.size == 1 -> board.open(board.friends.first().id)
                    glass -> pane?.state?.showList()
                    else -> expanded = true
                }
            }.semantics {
                contentDescription = title
                stateDescription = listOf(status, names).filter(String::isNotEmpty).joinToString(" · ")
            }.nativePressMotion(press),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        PixelGlyph("friends", Modifier.size(18.dp), ink)
        if (compact) {
            if (count > 0) Text(count.toString(), style = type.labelLarge, color = ink, maxLines = 1)
        } else if (glass) {
            if (count in 1..2 && !board.focusing && !largeType) {
                Text(names, Modifier.weight(1f, fill = false), style = type.bodySmall,
                    color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(status, style = type.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.End) {
                Text(status, style = type.labelLarge, color = ink, maxLines = if (largeType) 2 else 1,
                    overflow = TextOverflow.Ellipsis)
                if (names.isNotBlank() && !largeType) {
                    Text(names, style = type.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (!compact) PixelGlyph("chevron", Modifier.size(10.dp), ink)
    }
    if (glass) return
    // Resolve against the current board, including after a refresh, revocation,
    // or account change while the sheet animates out.
    NativeSheet(Unit.takeIf { expanded }, { title }, { expanded = false }, onHidden = {
        val id = requested
        requested = null
        if (id != null && board.friends.any { it.id == id }) board.open(id)
    }, contentSpacing = 0.dp) {
        FriendLanternRows(board, glass = false, enabled = expanded) { requested = it; expanded = false }
    }
}

@Composable internal fun FriendLanternRows(
    board: FriendLanterns, glass: Boolean, enabled: Boolean, onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val muted = if (glass) LocalContentColor.current.copy(alpha = .8f) else colors.onSurfaceVariant
    val ordered = remember(board.friends) { board.friends.sortedByDescending { it.lit } }
    for (friend in ordered) key(friend.id) {
        val status = when (friend.state) {
            WindowStatus.FOCUS -> if (board.focusing) cloudText("一起专注中", "Focusing together") else cloudText("专注中", "Focusing")
            WindowStatus.REST -> cloudText("休息中", "Resting")
            WindowStatus.PAUSED -> cloudText("已暂停", "Paused")
            WindowStatus.IDLE -> cloudText("暂未专注", "Not focusing")
            WindowStatus.UNAVAILABLE -> cloudText("等待同步", "Waiting for sync")
        }
        val interaction = remember { MutableInteractionSource() }
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, enabled = enabled) { onSelect(friend.id) }
            .nativePressMotion(interaction).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FriendHouse(friend.id, friend.lit)
            Column(Modifier.weight(1f)) {
                Text(friend.name, style = type.titleMedium)
                Text(status, style = type.bodySmall, color = when {
                    !friend.lit -> muted
                    glass -> LocalContentColor.current
                    else -> colors.primary
                })
            }
            PixelGlyph("chevron", Modifier.size(12.dp), muted)
        }
        if (glass) androidx.compose.material3.HorizontalDivider(color = muted.copy(alpha = .18f))
        else NativeSeparator()
    }
}
