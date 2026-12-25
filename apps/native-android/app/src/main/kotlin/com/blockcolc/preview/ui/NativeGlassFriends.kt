package com.blockcolc.preview.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.blockcolc.world.generation.BlockPoint
import kotlin.math.roundToInt

/** Keep only the picked house ID and its 3D world anchor; recheck visibility on every snapshot. */
@Stable internal class GlassFriendState {
    var peer by mutableStateOf<String?>(null)
        private set
    var anchor by mutableStateOf<BlockPoint?>(null)
        private set
    var projectedX by mutableStateOf<Float?>(null)
        private set
    var projectedY by mutableStateOf<Float?>(null)
        private set
    val visible: Boolean get() = peer != null

    fun showPeer(
        id: String,
        worldAnchor: BlockPoint? = null,
        initialX: Float? = null,
        initialY: Float? = null,
    ) {
        peer = id
        anchor = worldAnchor
        projectedX = initialX
        projectedY = initialY
    }

    fun updateProjection(x: Float?, y: Float?) {
        projectedX = x
        projectedY = y
    }

    fun dismiss() {
        peer = null
        anchor = null
        projectedX = null
        projectedY = null
    }
}

internal val LocalGlassFriends = compositionLocalOf<GlassFriends?> { null }

/** Compact world-anchored floating callout hovering over a tapped friend cottage or
 * gallery study lamp. Tracks live 3D camera movement, clamps inside the world viewport,
 * and adapts its chrome between gallery paper (normal) and frosted glass (minimal). */
@Composable internal fun BoxScope.NativeWorldFriendCallout(
    immersive: Boolean,
    wide: Boolean,
    wideWorld: Dp,
    normalWorldHeight: Dp,
    focusPanelHeight: Dp,
) {
    val page = LocalGlassFriends.current ?: return
    val houses = LocalFriendHouses.current
    val openFriendCenter = LocalOpenFriendCenter.current
    val state = page.state
    val id = state.peer ?: return
    val peer = page.peer(id)
    val resident = houses?.residents?.firstOrNull { it.id == id }
    if (peer == null || houses == null || houses.focusing || houses.account != page.account || resident == null) {
        LaunchedEffect(state, id, houses?.focusing) { if (state.peer == id) state.dismiss() }
        return
    }
    BackHandler(onBack = state::dismiss)

    val density = LocalDensity.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val ui = LocalNativeUi.current
    LaunchedEffect(id) {
        NativeTactileAudio.tick(context, 1260f)
        NativeHaptics.softTap(view)
    }
    val colors = MaterialTheme.colorScheme
    val paneLabel = cloudText("好友状态", "Friend status")
    val friendName = peer.optString("name").ifBlank { paneLabel }
    val live = rememberFriendLiveStatus(peer)
    val liveText = friendStatus(peer, live) ?: cloudText("好友未共享专注状态", "Focus status isn't shared")
    val currentTask = peer.optString("currentName").takeIf { it.isNotBlank() }
    val todayMs = peer.optLong("todayActualFocusMs", -1L).takeIf { it >= 0L }
    val roofTint = Color(com.blockcolc.preview.world.VisitorLight.colour(id) or 0xff000000.toInt())

    val dark = colors.background.luminance() < .5f
    val cardBg = if (immersive) {
        (if (dark) Color(0xCC121916) else Color(0xE0F6F5F1))
    } else {
        colors.surface.copy(alpha = 0.96f)
    }
    val cardInk = if (immersive) {
        if (dark) Color(0xFFF3F6F4) else Color(0xFF141B17)
    } else {
        colors.onSurface
    }
    val mutedInk = cardInk.copy(alpha = 0.68f)
    val focusingTint = if (dark) Color(0xFFFFC857) else Color(0xFF9A5B00)
    val cardBorder = if (live.focusing) roofTint.copy(alpha = 0.85f) else colors.outlineVariant

    val statusTopPx = with(density) { (WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 52.dp).toPx() }
    val marginPx = with(density) { 12.dp.toPx() }
    val caretW = 12.dp
    val caretH = 6.dp
    val caretHPx = with(density) { caretH.toPx() }
    val caretGapPx = with(density) { 4.dp.toPx() }

    val worldContainerMod = when {
        immersive && wide && wideWorld > 0.dp -> Modifier.width(wideWorld).fillMaxHeight().align(Alignment.TopStart)
        immersive -> Modifier.fillMaxSize()
        wide -> Modifier.width(wideWorld).fillMaxHeight().align(Alignment.TopStart)
        else -> Modifier.fillMaxWidth().height(normalWorldHeight.coerceAtLeast(160.dp)).align(Alignment.TopStart)
    }

    BoxWithConstraints(worldContainerMod) {
        val worldW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val rawWorldH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val bottomReservePx = if (immersive && !wide) with(density) { focusPanelHeight.toPx() + 12.dp.toPx() } else marginPx
        val usableBottomPx = (rawWorldH - bottomReservePx).coerceAtLeast(statusTopPx + with(density) { 120.dp.toPx() })

        val ax = state.projectedX
        val ay = state.projectedY
        val hasAnchor = state.anchor != null
        // Hide cleanly if the anchored cottage/lamp rotates behind the camera or far off-screen.
        if (hasAnchor && (ax == null || ay == null || ax < -36f || ax > worldW + 36f || ay < -36f || ay > rawWorldH + 36f)) {
            return@BoxWithConstraints
        }
        val anchorX = ax ?: (worldW * 0.5f)
        val anchorY = ay ?: ((statusTopPx + usableBottomPx) * 0.5f)

        var cardSize by remember { mutableStateOf(IntSize.Zero) }
        val cardW = cardSize.width.toFloat().coerceAtLeast(with(density) { 236.dp.toPx() })
        val cardH = cardSize.height.toFloat().coerceAtLeast(with(density) { 108.dp.toPx() })

        val cardX = (anchorX - cardW * 0.5f).coerceIn(marginPx, (worldW - cardW - marginPx).coerceAtLeast(marginPx))
        val preferAboveY = anchorY - cardH - caretHPx - caretGapPx
        val placeAbove = preferAboveY >= statusTopPx
        val cardY = if (placeAbove) {
            preferAboveY.coerceIn(statusTopPx, (usableBottomPx - cardH).coerceAtLeast(statusTopPx))
        } else {
            (anchorY + caretHPx + caretGapPx).coerceIn(statusTopPx, (usableBottomPx - cardH).coerceAtLeast(statusTopPx))
        }
        val caretLocalX = (anchorX - cardX).coerceIn(with(density) { 16.dp.toPx() }, (cardW - with(density) { 16.dp.toPx() }).coerceAtLeast(with(density) { 16.dp.toPx() }))

        Column(
            Modifier
                .offset { IntOffset(cardX.roundToInt(), (if (placeAbove) cardY else cardY - caretHPx).roundToInt()) }
                .widthIn(min = 216.dp, max = 258.dp)
                .semantics { paneTitle = paneLabel }
                .testTag(if (immersive) "minimal-friend-detail" else "world-friend-callout"),
        ) {
            if (!placeAbove) {
                Canvas(Modifier.fillMaxWidth().height(caretH).offset(y = 1.dp)) {
                    val hw = caretW.toPx() * 0.5f
                    val path = Path().apply {
                        moveTo(caretLocalX, 0f)
                        lineTo(caretLocalX - hw, size.height)
                        lineTo(caretLocalX + hw, size.height)
                        close()
                    }
                    drawPath(path, cardBg)
                    drawLine(cardBorder, Offset(caretLocalX, 0f), Offset(caretLocalX - hw, size.height), 1.dp.toPx())
                    drawLine(cardBorder, Offset(caretLocalX, 0f), Offset(caretLocalX + hw, size.height), 1.dp.toPx())
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { cardSize = it }
                    .background(cardBg)
                    .border(1.dp, cardBorder),
            ) {
                // Seamlessly bridge the 1dp border right underneath the caret base.
                Canvas(Modifier.matchParentSize()) {
                    val hw = (caretW.toPx() * 0.5f - 1.dp.toPx()).coerceAtLeast(2f)
                    val seamY = if (placeAbove) size.height - 1.5.dp.toPx() else 0f
                    drawRect(cardBg, Offset(caretLocalX - hw, seamY), Size(hw * 2f, 1.5.dp.toPx()))
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FriendHouse(id, live.focusing)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                friendName,
                                style = MaterialTheme.typography.titleSmall,
                                color = cardInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                liveText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (live.focusing) focusingTint else mutedInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val closeLabel = cloudText("关闭好友信息", "Close friends")
                        Box(
                            Modifier
                                .size(38.dp)
                                .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = state::dismiss)
                                .semantics { contentDescription = closeLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            PixelGlyph("close", Modifier.size(14.dp), mutedInk)
                        }
                    }
                    val distinctTask = currentTask?.takeIf { !liveText.contains(it) }
                    if (distinctTask != null || todayMs != null) {
                        val summaryParts = buildList {
                            if (distinctTask != null) add(distinctTask)
                            if (todayMs != null) {
                                add(
                                    if (todayMs > 0L) cloudText("今日专注 ${formatDuration(todayMs)}", "Today ${formatDuration(todayMs)}")
                                    else cloudText("今日尚无专注", "No focus today"),
                                )
                            }
                        }
                        Text(
                            summaryParts.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = mutedInk,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (openFriendCenter != null) {
                        HorizontalDivider(color = cardBorder.copy(alpha = 0.55f))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 36.dp)
                                .clickable(
                                    role = Role.Button,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    state.dismiss()
                                    openFriendCenter()
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PixelGlyph("friends", Modifier.size(14.dp), colors.primary)
                            Text(
                                cloudText("好友中心", "Friends"),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.primary,
                                maxLines = 1,
                            )
                            Text(
                                ui.text("详情"),
                                style = MaterialTheme.typography.labelSmall,
                                color = mutedInk,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            if (placeAbove) {
                Canvas(Modifier.fillMaxWidth().height(caretH).offset(y = (-1).dp)) {
                    val hw = caretW.toPx() * 0.5f
                    val path = Path().apply {
                        moveTo(caretLocalX - hw, 0f)
                        lineTo(caretLocalX + hw, 0f)
                        lineTo(caretLocalX, size.height)
                        close()
                    }
                    drawPath(path, cardBg)
                    drawLine(cardBorder, Offset(caretLocalX - hw, 0f), Offset(caretLocalX, size.height), 1.dp.toPx())
                    drawLine(cardBorder, Offset(caretLocalX + hw, 0f), Offset(caretLocalX, size.height), 1.dp.toPx())
                }
            }
        }
    }
}

/** Lightweight frosted-glass floating friend card retained for standalone detail previews and tests. */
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
