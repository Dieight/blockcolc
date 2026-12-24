package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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

/** Lightweight frosted-glass floating friend card tailored for minimal mode
 * (idle / rest only; strictly blocked while actively focusing). */
@Composable internal fun GlassFriendPage(
    page: GlassFriends,
    modifier: Modifier,
    clock: String?,
) {
    val houses = LocalFriendHouses.current
    val state = page.state
    val id = state.peer ?: return
    val peer = page.peer(id)
    val detail = page.detail(id, showHeader = false)
    val resident = houses?.residents?.firstOrNull { it.id == id }
    if (peer == null || detail == null || houses == null || houses.focusing || houses.account != page.account || resident == null) {
        LaunchedEffect(state, id, houses?.focusing) { if (state.peer == id) state.dismiss() }
        return
    }
    BackHandler(onBack = state::dismiss)
    val paneLabel = cloudText("好友状态", "Friend status")
    val friendName = peer.optString("name").ifBlank { paneLabel }
    val live = rememberFriendLiveStatus(peer)
    val liveText = friendStatus(peer, live) ?: cloudText("好友未共享专注状态", "Focus status isn't shared")
    val lightInk = LocalNativeGlassLightInk.current
    val paper = MaterialTheme.colorScheme.readingSurface(lightInk)
    val darkGlass = lightInk ?: (paper.surface.luminance() < .5f)
    val roofTint = Color(com.blockcolc.preview.world.VisitorLight.colour(id) or 0xff000000.toInt())
    val focusingTint = if (darkGlass) Color(0xffffbd41) else Color(0xff9a5b00)
    val cardBg = paper.surface.copy(alpha = if (LocalNativeGlassLive.current) (if (darkGlass) .74f else .86f) else .94f)
    val cardBorder = if (live.focusing) roofTint.copy(alpha = .72f) else LocalContentColor.current.copy(alpha = .24f)

    Box(
        modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = state::dismiss,
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .background(cardBg)
                .border(1.dp, cardBorder)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .semantics { paneTitle = paneLabel }
                .testTag("minimal-friend-detail"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FriendHouse(id, live.focusing)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        friendName,
                        style = MaterialTheme.typography.titleMedium,
                        color = LocalContentColor.current,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        liveText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (live.focusing) focusingTint else LocalContentColor.current.copy(alpha = .76f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (clock != null) {
                    Text(
                        clock,
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalContentColor.current.copy(alpha = .78f),
                        maxLines = 1,
                    )
                }
                NativeIconAction(cloudText("关闭好友信息", "Close friends"), "close", state::dismiss)
            }
            HorizontalDivider(color = LocalContentColor.current.copy(alpha = .16f))
            key(page.account, id) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    detail()
                }
            }
        }
    }
}
