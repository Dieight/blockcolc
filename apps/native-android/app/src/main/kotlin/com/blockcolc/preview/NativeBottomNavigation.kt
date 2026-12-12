package com.blockcolc.preview

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeMotionGlyph
import com.blockcolc.preview.ui.NativeTactileAudio
import com.blockcolc.preview.ui.nativePressMotion

private val NAV_TABS = listOf(
    Triple("timer", "计时", "clock"),
    Triple("tasks", "任务", "tasks"),
    Triple("statistics", "统计", "chart"),
    Triple("settings", "设置", "gear"),
)

@Composable internal fun NativeBottomNavigation(
    page: String,
    busy: Boolean,
    showSyncIssue: Boolean,
    safeSides: WindowInsets,
    soundContext: Context,
    onHeightChanged: (Int) -> Unit,
    onSelect: (String) -> Unit,
) {
    val ui = LocalNativeUi.current
    if (showSyncIssue) {
        Spacer(
            Modifier.fillMaxWidth().onSizeChanged { onHeightChanged(it.height) }
                .navigationBarsPadding().height(68.dp),
        )
        return
    }
    val navBorder = MaterialTheme.colorScheme.outlineVariant
    Row(
        Modifier
            .fillMaxWidth()
            .onSizeChanged { onHeightChanged(it.height) }
            .background(MaterialTheme.colorScheme.surface)
            .drawWithContent {
                drawContent()
                drawLine(navBorder, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
            }
            .windowInsetsPadding(safeSides)
            .navigationBarsPadding(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        for ((key, label, icon) in NAV_TABS) {
            var motion by remember { mutableIntStateOf(0) }
            val tint = if (page == key) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            val interaction = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .weight(1f)
                    .height(68.dp)
                    .semantics {
                        contentDescription = ui.text(label)
                        selected = page == key
                        role = Role.Tab
                    }
                    .clickable(enabled = !busy, interactionSource = interaction, indication = null) {
                        if (page != key) NativeTactileAudio.tick(soundContext, 1120f)
                        motion++
                        onSelect(key)
                    }
                    .nativePressMotion(interaction, !busy)
                    .drawWithContent {
                        drawContent()
                        if (page == key) {
                            drawRect(tint, Offset(size.width / 2 - 1.5.dp.toPx(), size.height - 9.dp.toPx()), Size(3.dp.toPx(), 3.dp.toPx()))
                        }
                    }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
            ) {
                NativeMotionGlyph(icon, motion, color = tint)
                val visibleLabel = if (key == "statistics" && ui.language == "en" && LocalDensity.current.fontScale > 1.3f) "Stats" else ui.text(label)
                Text(
                    visibleLabel,
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("navigation-label-$key"),
                    color = tint,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable internal fun NativeNavigationRail(
    page: String,
    busy: Boolean,
    railWidth: Dp,
    compactHeight: Boolean,
    soundContext: Context,
    onSelect: (String) -> Unit,
) {
    val ui = LocalNativeUi.current
    val navBorder = MaterialTheme.colorScheme.outlineVariant
    val railInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)
    Column(
        Modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .drawWithContent {
                drawContent()
                val stroke = 1.dp.toPx()
                drawLine(navBorder, Offset(size.width - stroke / 2f, 0f), Offset(size.width - stroke / 2f, size.height), stroke)
            }
            .windowInsetsPadding(railInsets)
            .consumeWindowInsets(railInsets)
            .width(railWidth)
            .testTag("navigation-rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compactHeight) 4.dp else 10.dp, Alignment.CenterVertically),
    ) {
        val itemHeight = if (compactHeight) 60.dp else 72.dp
        for ((key, label, icon) in NAV_TABS) {
            var motion by remember { mutableIntStateOf(0) }
            val active = page == key
            val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            val interaction = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(itemHeight)
                    .semantics {
                        contentDescription = ui.text(label)
                        selected = active
                        role = Role.Tab
                    }
                    .clickable(enabled = !busy, interactionSource = interaction, indication = null) {
                        if (!active) NativeTactileAudio.tick(soundContext, 1120f)
                        motion++
                        onSelect(key)
                    }
                    .nativePressMotion(interaction, !busy)
                    .drawWithContent {
                        drawContent()
                        if (active) {
                            val barW = 3.dp.toPx()
                            val barH = 20.dp.toPx()
                            drawRect(tint, Offset(0f, (size.height - barH) / 2f), Size(barW, barH))
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                NativeMotionGlyph(icon, motion, color = tint)
                val visibleLabel = if (key == "statistics" && ui.language == "en" && LocalDensity.current.fontScale > 1.2f) "Stats" else ui.text(label)
                Text(
                    visibleLabel,
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp).testTag("navigation-label-$key"),
                    color = tint,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
