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
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeMotionGlyph
import com.blockcolc.preview.ui.NativeTactileAudio
import com.blockcolc.preview.ui.nativePressMotion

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
        val tabs = listOf(
            Triple("timer", "计时", "clock"),
            Triple("tasks", "任务", "tasks"),
            Triple("statistics", "统计", "chart"),
            Triple("settings", "设置", "gear"),
        )
        for ((key, label, icon) in tabs) {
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
