package com.blockcolc.preview.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.*
import androidx.compose.ui.unit.Dp

/** An immersive workspace owns one fullscreen surface, including dialogs
 * requested by settings controls. Entries stay composed under nested dialogs. */
internal class NativeSheetPortal {
    internal class Entry(
        val key: Any,
        val floating: Boolean,
        val editing: () -> Boolean,
        val dismissible: () -> Boolean,
        val dismiss: () -> Unit,
        val title: () -> String,
        val customHeading: () -> Boolean,
        val heading: @Composable RowScope.() -> Unit,
        val contentScroll: () -> ScrollState?,
        val contentSpacing: () -> Dp,
        val content: @Composable ColumnScope.() -> Unit
    )

    private val open = mutableStateListOf<Entry>()
    val entries: List<Entry> get() = open
    val top: Entry? get() = open.lastOrNull()
    fun add(entry: Entry) { open.add(entry) }
    fun remove(entry: Entry) { open.remove(entry) }
}

internal val LocalNativeSheetPortal = staticCompositionLocalOf<NativeSheetPortal?> { null }

@Composable internal fun <T : Any> NativePortalSheet(
    portal: NativeSheetPortal,
    model: T?,
    title: (T) -> String,
    onClose: () -> Unit,
    dismissible: Boolean,
    onHidden: () -> Unit,
    heading: (@Composable RowScope.(T) -> Unit)?,
    contentSpacing: Dp,
    scroll: ScrollState?,
    editing: Boolean, floating: Boolean,
    content: @Composable ColumnScope.(T) -> Unit
) {
    val active = LocalNativePageActive.current
    val value by rememberUpdatedState(model)
    val canClose by rememberUpdatedState(dismissible)
    val close by rememberUpdatedState(onClose)
    val hidden by rememberUpdatedState(onHidden)
    val currentTitle by rememberUpdatedState(title)
    val currentHeading by rememberUpdatedState(heading)
    val currentBody by rememberUpdatedState(content)
    val inset by rememberUpdatedState(contentSpacing)
    val currentScroll by rememberUpdatedState(scroll)
    val currentEditing by rememberUpdatedState(editing)
    var suppressed by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(model) { if (model == null) suppressed = null }
    if (model == null || model == suppressed || !active) return
    val entry = remember(portal, floating) {
        NativeSheetPortal.Entry(Any(), floating, { currentEditing }, { canClose }, {
            if (canClose) {
                suppressed = value
                close()
            }
        }, { value?.let(currentTitle).orEmpty() }, { currentHeading != null }, {
            val present = value
            val header = currentHeading
            if (header != null && present != null) header(present)
        }, { currentScroll }, { inset }, {
            value?.let { present -> currentBody(present) }
        })
    }
    DisposableEffect(portal, entry) {
        portal.add(entry)
        onDispose {
            portal.remove(entry)
            if (active) hidden()
        }
    }
}
