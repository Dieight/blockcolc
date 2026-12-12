package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.CloudView
import org.json.JSONObject

/**
 * An in-panel navigation stack, not an ordinary account sheet on top of the
 * world. Keep IDs only; re-resolve both the row and its grant on every update.
 */
@Stable internal class GlassFriendState {
    var listing by mutableStateOf(false)
        private set
    var peer by mutableStateOf<String?>(null)
        private set
    var fromDirectory by mutableStateOf(false)
        private set
    val visible: Boolean get() = listing || peer != null

    fun showList() {
        listing = true
        peer = null
        fromDirectory = false
    }

    fun showPeer(id: String, fromList: Boolean = false, directory: Boolean = false) {
        listing = fromList
        peer = id
        fromDirectory = directory
    }

    fun dismiss() {
        listing = false
        peer = null
        fromDirectory = false
    }

    fun back() {
        if (peer != null && listing) showList() else dismiss()
    }
}

internal class GlassFriends(
    val state: GlassFriendState,
    val view: CloudView,
    val fetchHistory: suspend (String, String) -> JSONObject,
)

internal val LocalGlassFriends = compositionLocalOf<GlassFriends?> { null }

/** Per-field grants are independent. An older payload can arrive alongside
 * a new policy; never infer a time/task grant from an illuminated window.
 * Legacy and external summaries without a policy are projected server-side. */
internal fun JSONObject.forMinimalFriend(): JSONObject {
    val grants = optJSONObject("visible") ?: return this
    val summary = JSONObject()
    fun take(vararg fields: String) {
        for (field in fields) if (has(field)) summary.put(field, get(field))
    }
    take("id", "name", "status", "readOnly", "visible")
    if (grants.optBoolean("status")) take("focusing", "state", "focusState", "source")
    if (grants.optBoolean("name")) take("currentName")
    if (grants.optBoolean("time")) take("startedAt", "endsAt", "waitingForEnd", "estimated", "updatedAt")
    if (grants.optBoolean("daily")) take("historyRevision", "todayActualFocusMs")
    if (grants.optBoolean("status") || grants.optBoolean("name") || grants.optBoolean("time")) {
        take("stale", "statusExpiresAt")
    }
    return summary
}

@Composable internal fun GlassFriendPage(
    page: GlassFriends,
    modifier: Modifier,
    clock: String?,
) {
    val board = LocalFriendLanterns.current
    val state = page.state
    val account = page.view.account?.optString("id")
    val id = state.peer
    val peer = if (id != null) page.view.friends.firstOrNull {
        it.optString("id") == id && it.optString("status") == "accepted"
    } else null
    val available = board != null && board.account == account && when {
        id == null -> board.friends.isNotEmpty()
        peer == null -> false
        state.fromDirectory -> true
        else -> board.friends.any { it.id == id }
    }
    if (!available) {
        LaunchedEffect(state, id) { state.dismiss() }
        return
    }
    BackHandler { state.back() }
    val title = if (id == null) cloudText("好友灯牌", "Friends")
        else cloudText("好友资料", "Friend details")
    val listScroll = rememberScrollState()
    Column(modifier.semantics { paneTitle = title }
        .testTag(if (id == null) "minimal-friend-directory" else "minimal-friend-detail")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (id != null && state.listing) {
                NativeIconAction(cloudText("返回好友灯牌", "Back to friends"), "back", state::back)
            }
            if (id == null) NativeMinimalPanelLabel(title, "friends", Modifier.weight(1f))
            else Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (clock != null) Text(clock, style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            NativeIconAction(cloudText("关闭好友信息", "Close friends"), "close", state::dismiss)
        }
        if (peer == null) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(listScroll)) {
                FriendLanternRows(checkNotNull(board), glass = true, enabled = true) {
                    state.showPeer(it, fromList = true)
                }
            }
        } else key(account, id) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
            ) {
                NativeMinimalFriendRow(peer, account, true, page.fetchHistory, detail = true)
            }
        }
    }
}
