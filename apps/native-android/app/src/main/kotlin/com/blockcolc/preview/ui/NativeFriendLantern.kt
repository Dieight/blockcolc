package com.blockcolc.preview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
        if (!enabled || account == null) null
        else FriendLanterns(account, view.friendWindows(tick), showHouses, focusing) { detail(it) }
    }
}

/** A fixed-size sign in both narratives, independently of world scale or the
 * number of safe lots. It never participates in model framing or hit rays. */
@Composable internal fun BoxScope.NativeFriendLantern(wide: Boolean, worldWidth: Dp, immersive: Boolean) {
    val board = LocalFriendLanterns.current ?: return
    if (board.friends.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val active = board.active
    val lead = active.firstOrNull() ?: board.friends.first()
    val count = active.size
    val title = cloudText("好友灯牌", "Friends")
    val quiet = board.focusing || LocalDensity.current.fontScale >= 1.6f || wide && worldWidth < 280.dp
    val label = when {
        count == 0 -> cloudText("好友 · ${board.friends.size}", "Friends · ${board.friends.size}")
        quiet -> cloudText("$count 人专注中", "$count focusing")
        else -> {
            val names = active.take(2).joinToString(cloudText("、", ", ")) { it.name }
            if (count > 2) cloudText("$names 等 $count 人专注中", "$names +${count - 2} focusing")
            else cloudText("$names 专注中", "$names focusing")
        }
    }
    var expanded by remember(board.account) { mutableStateOf(false) }
    var requested by remember(board.account) { mutableStateOf<String?>(null) }
    val placement = if (wide) Modifier.width(worldWidth) else Modifier.fillMaxWidth()
    // Leave the task title / camera controls and the timer panel untouched.
    Box(placement.align(Alignment.TopStart)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .padding(start = 20.dp, end = if (immersive) 64.dp else 20.dp, top = if (immersive) 8.dp else 56.dp)) {
        Box(Modifier.widthIn(max = 264.dp).heightIn(min = 44.dp)
            .testTag("friend-lantern")
            .clickable(role = Role.Button) {
                if (board.friends.size == 1) board.open(lead.id) else expanded = true
            }.semantics { contentDescription = title },
            contentAlignment = Alignment.CenterStart) {
            Row(
                Modifier.background(colors.surface.copy(alpha = .94f))
                    .border(1.dp, colors.outlineVariant.copy(alpha = .72f))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                FriendHouse(lead.id, lead.lit)
                Text(label, Modifier.weight(1f, fill = false), color = if (count > 0) colors.primary else colors.onSurfaceVariant,
                    style = type.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                PixelGlyph("chevron", Modifier.size(10.dp), colors.onSurfaceVariant)
            }
        }
    }
    // Only IDs from the current authorized list are routable, including after
    // a server refresh or user switch while the sheet is closing.
    NativeSheet(Unit.takeIf { expanded }, { title }, { expanded = false }, onHidden = {
        val id = requested
        requested = null
        if (id != null && board.friends.any { it.id == id }) board.open(id)
    }, contentSpacing = 0.dp) {
        for (friend in board.friends.sortedByDescending { it.lit }) key(friend.id) {
            val status = when (friend.state) {
                WindowStatus.FOCUS -> if (board.focusing) cloudText("一起专注中", "Focusing together") else cloudText("专注中", "Focusing")
                WindowStatus.REST -> cloudText("休息中", "Resting")
                WindowStatus.PAUSED -> cloudText("已暂停", "Paused")
                WindowStatus.IDLE -> cloudText("暂未专注", "Not focusing")
                WindowStatus.UNAVAILABLE -> cloudText("等待同步", "Waiting for sync")
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .clickable(role = Role.Button, enabled = expanded) { requested = friend.id; expanded = false }
                .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FriendHouse(friend.id, friend.lit)
                Column(Modifier.weight(1f)) {
                    Text(friend.name, style = type.titleMedium)
                    Text(status, style = type.bodySmall, color = if (friend.lit) colors.primary else colors.onSurfaceVariant)
                }
                PixelGlyph("chevron", Modifier.size(12.dp), colors.onSurfaceVariant)
            }
            NativeSeparator()
        }
    }
}
