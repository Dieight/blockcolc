package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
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

/** Keep only the picked house ID; recheck its visibility on every snapshot. */
@Stable internal class GlassFriendState {
    var peer by mutableStateOf<String?>(null)
        private set
    val visible: Boolean get() = peer != null

    fun showPeer(id: String) { peer = id }
    fun dismiss() { peer = null }
}

internal val LocalGlassFriends = compositionLocalOf<GlassFriends?> { null }

@Composable internal fun GlassFriendPage(
    page: GlassFriends,
    modifier: Modifier,
    clock: String?,
) {
    val houses = LocalFriendHouses.current
    val state = page.state
    val id = state.peer ?: return
    val detail = page.detail(id)
    if (detail == null || houses == null || houses.account != page.account || houses.residents.none { it.id == id }) {
        LaunchedEffect(state, id) { if (state.peer == id) state.dismiss() }
        return
    }
    BackHandler(onBack = state::dismiss)
    val title = cloudText("好友资料", "Friend details")
    val lightInk = LocalNativeGlassLightInk.current
    val paper = MaterialTheme.colorScheme.readingSurface(lightInk)
    val shield = if (LocalNativeGlassLive.current) Modifier
        .background(paper.surface.copy(alpha = if (lightInk == true) .60f else .72f))
        .padding(horizontal = 12.dp) else Modifier
    Column(modifier.then(shield).semantics { paneTitle = title }.testTag("minimal-friend-detail")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NativeMinimalPanelLabel(title, "friends", Modifier.weight(1f))
            if (clock != null) Text(clock, style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            NativeIconAction(cloudText("关闭好友信息", "Close friends"), "close", state::dismiss)
        }
        HorizontalDivider(color = LocalContentColor.current.copy(alpha = .18f))
        key(page.account, id) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
            ) {
                detail()
            }
        }
    }
}
