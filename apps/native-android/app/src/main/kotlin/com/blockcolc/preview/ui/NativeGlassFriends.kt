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
    val detail = page.detail(id)
    val resident = houses?.residents?.firstOrNull { it.id == id }
    if (detail == null || houses == null || houses.focusing || houses.account != page.account || resident == null) {
        LaunchedEffect(state, id, houses?.focusing) { if (state.peer == id) state.dismiss() }
        return
    }
    BackHandler(onBack = state::dismiss)
    val title = cloudText("好友状态", "Friend status")
    val lightInk = LocalNativeGlassLightInk.current
    val paper = MaterialTheme.colorScheme.readingSurface(lightInk)
    val darkGlass = lightInk ?: (paper.surface.luminance() < .5f)
    val roofTint = Color(com.blockcolc.preview.world.VisitorLight.colour(id) or 0xff000000.toInt())
    val cardBg = paper.surface.copy(alpha = if (LocalNativeGlassLive.current) (if (darkGlass) .74f else .84f) else .94f)
    val cardBorder = if (resident.lit) roofTint.copy(alpha = .72f) else LocalContentColor.current.copy(alpha = .24f)

    Box(
        modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = state::dismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .background(cardBg)
                .border(1.dp, cardBorder)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .semantics { paneTitle = title }
                .testTag("minimal-friend-detail"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FriendHouse(id, resident.lit)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.labelLarge,
                        color = LocalContentColor.current,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (resident.lit) cloudText("专注中", "Focusing") else cloudText("当前空闲", "Idle"),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (resident.lit) Color(0xffffbd41) else LocalContentColor.current.copy(alpha = .72f),
                        maxLines = 1,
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
