package com.blockcolc.preview.world

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.ui.*
import com.blockcolc.world.*

/** Only short, reversible lists. Long collections, input and confirmation stay on their own page. */
internal fun WorldInterfaceScene.isFloatingChoice(section: String): Boolean =
    section in setOf("owner", "subtasks", "end", "reasons", "setting", "settings-group", "furniture", "blueprints") &&
        objects.none { it.id == "prev" || it.id == "next" || it.role == WorldInterfaceRole.CELL } &&
        objects.count { it.action != null && it.action != "back" } in 1..7

/** The renderer supplies only a placement anchor. Contents live in one accessible
 * screen-aligned pane; no full-screen shade, world blur, screenshot or second window. */
@Composable internal fun WorldFloatingPanel(
    controls: WorldInterfaceControls?, title: String, dismiss: () -> Unit,
    width: Dp = 332.dp, heading: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val ui = LocalNativeUi.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.union(WindowInsets.ime)
    val roof = remember(controls) { mutableStateOf<WorldRoof?>(null) }
    DisposableEffect(controls) {
        val stop = controls?.observePanelAnchor { roof.value = it }
        onDispose { stop?.invoke() }
    }
    val entrance = remember(ui.reduceMotion) { Animatable(if (ui.reduceMotion) 1f else 0f) }
    LaunchedEffect(entrance) {
        if (!ui.reduceMotion) entrance.animateTo(1f, tween(160))
    }
    val palette = NativePalette.dark.withGlassInk(Color.White).copy(
        primary = Color(0xffa9decf), onPrimary = Color(0xff10201c),
        surface = Color(0xff162320), surfaceVariant = Color(0xff22322f),
        onSurfaceVariant = Color(0xffc7d9d2)
    )
    val shell = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxSize()) {
        // Intercept outside taps without erasing the world, or dispatching an
        // accidental camera touch / start command through the gap.
        Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClick = dismiss)
            .clearAndSetSemantics {})
        CompositionLocalProvider(
            LocalContentColor provides palette.onSurface,
            LocalNativeGlassLightInk provides null, LocalNativeGlassLive provides false,
            LocalNativeSettingsActions provides true
        ) {
            MaterialTheme(colorScheme = palette) {
                Layout(content = {
                    Column(Modifier.graphicsLayer {
                        alpha = entrance.value
                        translationY = 6.dp.toPx() * (1f - entrance.value)
                    }.clip(shell).background(palette.surface.copy(alpha = if (ui.reduceTransparency) 1f else .96f))
                        .border(1.dp, palette.primary.copy(alpha = .27f), shell)
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                        .semantics { paneTitle = title; isTraversalGroup = true }
                        .testTag("world-floating-panel").padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (heading == null) Text(title, Modifier.weight(1f),
                                color = palette.onSurface, style = MaterialTheme.typography.titleLarge)
                            else heading()
                            NativeIconAction(ui.text("返回"), "close", dismiss)
                        }
                        content()
                    }
                }, modifier = Modifier.fillMaxSize()) { children, limits ->
                    val gap = 12.dp.roundToPx()
                    val left = safe.getLeft(density, direction) + gap
                    val top = safe.getTop(density) + gap
                    val availableW = (limits.maxWidth - left - safe.getRight(density, direction) - gap).coerceAtLeast(0)
                    val availableH = (limits.maxHeight - top - safe.getBottom(density) - gap).coerceAtLeast(0)
                    val panelW = minOf(width.roundToPx(), availableW)
                    val panelH = if (availableH < 530.dp.roundToPx()) availableH else availableH * 4 / 5
                    val panel = children.single().measure(Constraints(panelW, panelW, 0, panelH))
                    layout(limits.maxWidth, limits.maxHeight) {
                        // Read during placement only: the camera never re-composes controls.
                        val point = WorldPanelPosition.place(availableW, availableH, panel.width, panel.height,
                            gap, roof.value, left, top)
                        panel.place(left + point.left, top + point.top)
                    }
                }
            }
        }
    }
}

@Composable internal fun WorldFloatingChoices(
    scene: WorldInterfaceScene, controls: WorldInterfaceControls?, onAction: (String) -> Unit
) {
    val title = scene.objects.firstOrNull { it.role == WorldInterfaceRole.DISPLAY && it.action == null }
    WorldFloatingPanel(controls, title?.text ?: scene.title, { onAction("gesture/back") }) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (title != null && title.value.isNotBlank()) Text(title.value, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (item in scene.objects) if (item !== title && item.action != "back") key(item.id) {
                WorldPageRow(item, onAction)
            }
        }
    }
}
