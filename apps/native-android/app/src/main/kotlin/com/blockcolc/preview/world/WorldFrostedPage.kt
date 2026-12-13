package com.blockcolc.preview.world

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.LocalNativeSheetPortal
import com.blockcolc.preview.ui.NativeBackdrop
import com.blockcolc.preview.ui.NativePalette
import com.blockcolc.preview.ui.withGlassInk
import com.blockcolc.world.NativeGlassMaterial
import com.blockcolc.world.WorldInterfaceObject
import com.blockcolc.world.WorldInterfaceRole
import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldInterfaceSite

internal enum class WorldPageDepth(val frost: Float) {
    WORLD(0f), INDEX(1f), DETAIL(2f), EDITOR(3f);

    companion object {
        fun from(scene: WorldInterfaceScene, section: String, editing: Boolean, cloudDetail: Boolean): WorldPageDepth = when {
            editing || section == "confirm" || scene.shot == WorldInterfaceShot.REPORT -> EDITOR
            cloudDetail -> DETAIL
            // Gallery readouts replace the caption in place, not the building behind it.
            scene.shot == WorldInterfaceShot.OVERVIEW || scene.shot == WorldInterfaceShot.GALLERY -> WORLD
            section.isNotEmpty() -> DETAIL
            scene.site in setOf(WorldInterfaceSite.TASKS, WorldInterfaceSite.STATISTICS, WorldInterfaceSite.SETTINGS, WorldInterfaceSite.FRIENDS) -> INDEX
            else -> WORLD
        }
    }
}

/** One world-space blur rectangle for the active hierarchy. The viewport remains mounted
 * while the material returns to zero, so there is no screenshot behind the controls. */
@Composable internal fun WorldFrostedPage(
    depth: WorldPageDepth,
    route: String,
    scene: WorldInterfaceScene,
    backdrop: NativeBackdrop,
    edit: WorldHostAction?,
    text: String,
    onText: (String) -> Unit,
    onAction: (String) -> Unit,
    changingWorld: Boolean, controls: com.blockcolc.world.WorldInterfaceControls?,
    retryWorld: (() -> Unit)?,
    clarity: Int,
    editIssue: String,
    content: (@Composable () -> Unit)? = null
) {
    val ui = LocalNativeUi.current
    val portal = LocalNativeSheetPortal.current
    val topSheet = portal?.top
    val effectiveDepth = when {
        topSheet == null -> depth
        topSheet.floating -> WorldPageDepth.WORLD
        portal?.entries.orEmpty().any { it.editing() } -> WorldPageDepth.EDITOR
        else -> maxOf(depth, WorldPageDepth.DETAIL)
    }
    val region = remember(backdrop) { Any() }
    val transitionFrost = when {
        retryWorld != null -> WorldPageDepth.DETAIL.frost
        changingWorld -> 2.55f
        else -> 0f
    }
    val frost by animateFloatAsState(maxOf(effectiveDepth.frost,transitionFrost),
        if (ui.reduceMotion) snap() else tween(if(changingWorld)160 else 300), label = "workspace frost")
    val samplesWorld = !ui.reduceTransparency && frost > .005f
    val normalized = frost / WorldPageDepth.EDITOR.frost
    val diffusion = 1f - clarity.coerceIn(0,100) / 100f
    // Index pages place small white text over the noon sky. Keep a readable
    // base even at maximum clarity; preserve the deeper detail and editing tiers.
    val glassShade = (.07f * frost + .49f * minOf(frost, 1f)).coerceAtMost(.70f)
    val material = NativeGlassMaterial(
        blur = (29f + 16f * diffusion) * normalized, saturation = 1f - .44f * normalized, brightness = 1f - .42f * normalized,
        tintAlpha = 0f, highlightAlpha = 0f, ceiling = 1f - .55f * normalized,
    )
    DisposableEffect(backdrop, region) { onDispose { backdrop.remove(region) } }
    SideEffect {
        backdrop.requested = samplesWorld
        if (samplesWorld) backdrop.panel(region, null, material) else backdrop.remove(region)
    }
    if (topSheet == null && effectiveDepth == WorldPageDepth.WORLD && transitionFrost == 0f && frost < .005f) return
    val arrival = remember(route, depth, topSheet?.key, ui.reduceMotion) {
        Animatable(if (ui.reduceMotion) 1f else 0f)
    }
    LaunchedEffect(arrival) {
        if (!ui.reduceMotion) arrival.animateTo(1f, tween(220, easing = LinearOutSlowInEasing))
    }
    val arrivingInk = Modifier.graphicsLayer {
        val glassFraction=if(ui.reduceTransparency||effectiveDepth.frost==0f)1f else (frost/effectiveDepth.frost).coerceIn(0f,1f)
        alpha = (.64f + .36f * arrival.value)*(.33f + .67f * glassFraction)
        translationY = 5.dp.toPx() * (1f - arrival.value)
    }
    val opacity = when {
        ui.reduceTransparency -> if (effectiveDepth == WorldPageDepth.WORLD && transitionFrost == 0f) 0f else 1f
        else -> glassShade + (.90f - glassShade) * diffusion * normalized
    }
    Box(
        Modifier.fillMaxSize()
            .background(Color(0xff101719).copy(alpha = opacity))
            .then(if (effectiveDepth == WorldPageDepth.WORLD) Modifier else Modifier.pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent() }
            })
    ) {
        val title = scene.objects.firstOrNull { it.role == WorldInterfaceRole.DISPLAY && it.action == null }
        val pageTitle = edit?.label ?: title?.text ?: scene.title
        val rows = scene.objects.filterNot { it === title || it.action == "back" }
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            val glassTheme = NativePalette.dark.withGlassInk(Color.White).copy(
                primary = Color(0xffa9decf), onPrimary = Color(0xff10201c),
                surface = Color(0xff162320), surfaceVariant = Color(0xff22322f),
                outlineVariant = Color.White.copy(alpha = .16f)
            )
            MaterialTheme(colorScheme = glassTheme) {
                if (depth != WorldPageDepth.WORLD) Column(
                    Modifier.fillMaxSize().testTag("world-page-${depth.name.lowercase()}")
                        .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                        .then(if (topSheet == null) arrivingInk else Modifier.alpha(0f).clearAndSetSemantics {})
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { onAction("gesture/back") }, modifier = Modifier.semantics {
                            contentDescription = ui.text("返回")
                        }) { Text("‹", color = Color.White, style = MaterialTheme.typography.headlineMedium) }
                        Text(pageTitle, style = MaterialTheme.typography.headlineSmall)
                    }
                    if (content != null) {
                        content()
                    } else key(route) {
                        val calendar = rows.filter { it.role == WorldInterfaceRole.CELL }
                        LazyColumn(
                            Modifier.widthIn(max = 760.dp).fillMaxSize().align(Alignment.CenterHorizontally),
                            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 36.dp)
                        ) {
                            if (edit != null) item("editor") { WorldPageEditor(edit, text, editIssue, onText, onAction) }
                            if (edit == null && !title?.value.isNullOrBlank()) item("summary") {
                                Text(title!!.value, style = MaterialTheme.typography.bodyLarge,
                                    color = Color.White.copy(alpha = .90f), modifier = Modifier.padding(bottom = 22.dp))
                            }
                            if (calendar.isNotEmpty()) {
                                items(calendar.chunked(7)) { week -> WorldCalendarRow(week, onAction) }
                                item { Spacer(Modifier.height(12.dp)) }
                            }
                            val entries = rows.filterNot {
                                it.role == WorldInterfaceRole.CELL || edit != null && (it.id == "input" || it.id in setOf("input/previous", "input/next"))
                            }
                            items(entries, key = { it.id }) { entry -> WorldPageRow(entry, onAction) }
                        }
                    }
                }
                if (topSheet != null) {
                    BackHandler { if (topSheet.dismissible()) topSheet.dismiss() }
                    for (entry in portal?.entries.orEmpty()) key(entry.key) {
                        val active = entry === topSheet
                        if (entry.floating) {
                            // A nested editor must not dispose its parent (e.g. birthday → date).
                            Box(Modifier.fillMaxSize().then(if (active) Modifier
                                else Modifier.alpha(0f).clearAndSetSemantics {})) {
                                WorldFloatingPanel(controls.takeIf { active }, entry.title(), entry.dismiss,
                                    heading = entry.heading.takeIf { entry.customHeading() }) {
                                    Column(Modifier.fillMaxWidth().weight(1f, fill = false)
                                        .verticalScroll(entry.contentScroll() ?: rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(entry.contentSpacing())
                                    ) { entry.content(this) }
                                }
                            }
                        } else Column(
                            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                                .then(if (active) arrivingInk.pointerInput(Unit) {
                                    awaitPointerEventScope { while (true) awaitPointerEvent() }
                                } else Modifier.alpha(0f).clearAndSetSemantics {})
                                .testTag("world-page-${effectiveDepth.name.lowercase()}-sheet")
                        ) {
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (entry.dismissible()) TextButton(entry.dismiss,
                                    modifier = Modifier.semantics { contentDescription = ui.text("返回") }
                                ) { Text("‹", color = Color.White, style = MaterialTheme.typography.headlineMedium) }
                                if (entry.customHeading()) entry.heading(this)
                                else Text(entry.title(), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                            }
                            Column(
                                Modifier.widthIn(max = 760.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                                    .verticalScroll(entry.contentScroll() ?: rememberScrollState()).padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(entry.contentSpacing())
                            ) { entry.content(this) }
                        }
                    }
                }
                if (retryWorld != null && depth == WorldPageDepth.WORLD && topSheet == null) {
                    TextButton(retryWorld, Modifier.align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 24.dp)) {
                        Text(ui.text("世界暂未准备好") + " · " + ui.text("重试"), color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable private fun WorldPageEditor(edit: WorldHostAction, text: String, issue: String, onText: (String) -> Unit, onAction: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val password = edit.id == "cloud/password"
    OutlinedTextField(
        text, onText,
        Modifier.fillMaxWidth().padding(vertical = 12.dp).focusRequester(focus).testTag("world-page-editor"),
        isError = issue.isNotBlank(),
        supportingText = if (issue.isBlank()) null else ({
            Text(issue, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }),
        label = { Text(edit.label) }, minLines = if (password) 1 else 2, maxLines = if (password) 1 else 7,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onAction("input/save") })
    )
    LaunchedEffect(focus) { focus.requestFocus() }
}

@Composable private fun WorldCalendarRow(days: List<WorldInterfaceObject>, onAction: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        days.forEach { day ->
            val amount = day.level.coerceIn(0, 4)
            val color = Color(0xff8ed9c6).copy(alpha = if (day.selected) .56f else .09f + .073f * amount)
            Box(
                Modifier.weight(1f).heightIn(min = 43.dp).background(color)
                    .semantics { contentDescription = listOf(day.text, day.value).filter { it.isNotBlank() }.joinToString(", ") }
                    .then(day.action?.let { action -> Modifier.clickable { onAction(action) } } ?: Modifier),
                contentAlignment = Alignment.Center
            ) { Text(day.text, style = MaterialTheme.typography.labelLarge) }
        }
        repeat(7 - days.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable internal fun WorldPageRow(item: WorldInterfaceObject, onAction: (String) -> Unit) {
    val action = item.action
    val foreground = Color.White.copy(alpha = if (item.selected) 1f else .91f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .then(if (action != null) Modifier.clickable { onAction(action) } else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(item.text, style = MaterialTheme.typography.bodyLarge, color = foreground)
            if (item.value.isNotBlank()) Text(item.value, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .75f))
        }
        if (action != null) Text("›", color = Color.White.copy(alpha = .65f))
    }
    HorizontalDivider(color = Color.White.copy(alpha = .1f))
}
