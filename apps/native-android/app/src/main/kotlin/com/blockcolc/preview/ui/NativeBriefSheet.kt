package com.blockcolc.preview.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.updates.UpdateBrief

/** Wait for the actual host window. Nested sheets, system prompts and other
 * activities own focus even if their parent still has a "ready" workspace. */
@Composable internal fun NativeBriefSheet(
    issue: UpdateBrief,
    eligible: Boolean,
    showing: MutableState<Boolean>,
    claim: () -> Boolean,
    onVisible: () -> Unit,
    onClosed: () -> Unit,
) {
    if (!showing.value) {
        val focused = LocalWindowInfo.current.isWindowFocused
        val host = LocalView.current
        LaunchedEffect(eligible, focused, host, issue.build) {
            if (!eligible || !focused) return@LaunchedEffect
            // Let an outgoing dialog disappear, and any higher-priority
            // notice or focus action triggered in this frame take precedence.
            withFrameNanos {}
            withFrameNanos {}
            if (host.hasWindowFocus() && host.isShown && claim()) showing.value = true
        }
        return
    }
    val english = LocalNativeUi.current.language == "en"
    val headingText = if (english) "What’s new" else "新功能速递"
    val colors = MaterialTheme.colorScheme
    var closing by remember { mutableStateOf(false) }
    NativeSheet(
        model = issue.takeUnless { closing },
        title = { headingText },
        heading = { edition ->
            Column(
                Modifier.weight(1f).testTag("update-brief").onGloballyPositioned {
                    if (!it.boundsInWindow().isEmpty) onVisible()
                },
            ) {
                NativeText(headingText, NativeTextRole.TITLE, Modifier.semantics { heading() })
                NativeText("v${edition.build.version}", NativeTextRole.CAPTION, color = colors.primary, accent = true)
            }
        },
        initiallyExpanded = true,
        onClose = { closing = true },
        onHidden = {
            showing.value = false
            onClosed()
        },
        contentSpacing = 16.dp,
    ) { edition ->
        edition.items.forEachIndexed { index, change ->
            if (index > 0) NativeSeparator()
            val copy = if (english) change.en else change.zh
            val label = if (english) change.kind.en else change.kind.zh
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NativeText(label, NativeTextRole.CAPTION, color = colors.primary, accent = true)
                NativeText(copy.title, NativeTextRole.SECTION)
                NativeText(copy.sentence, NativeTextRole.BODY, color = colors.onSurfaceVariant)
            }
        }
        NativeAction(
            if (english) "Got it" else "知道了",
            { closing = true },
            Modifier.fillMaxWidth().testTag("update-brief-dismiss"),
            enabled = !closing,
        )
    }
}
