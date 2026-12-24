package com.blockcolc.preview.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.*
import com.blockcolc.preview.*
import com.blockcolc.preview.world.NativeWorldInteractionState
import kotlinx.coroutines.delay

@Composable internal fun BoxScope.NativeTimerNormalWorldHud(
    project: ProjectChoice,
    projectRow: ProjectRow?,
    details: ProjectDetails?,
    orderedChoiceCount: Int,
    busy: Boolean,
    hasPlan: Boolean,
    minimalModeEnabled: Boolean,
    singleMode: Boolean,
    maquetteMode: Boolean,
    wide: Boolean,
    wideWorld: Dp,
    hasRoom: Boolean,
    panelMotion: Modifier,
    worldInteraction: NativeWorldInteractionState?,
    onOpenProjectSheet: () -> Unit,
    onMinimal: (Boolean) -> Unit,
) {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val overSky = !maquetteMode
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp
    val hudWidthMod = if (wide) Modifier.width(wideWorld) else Modifier.fillMaxWidth()
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val titleInk = if (overSky) Color(0xFFF8F8F5) else colors.onBackground
    val pctInk = if (overSky) Color(0xFF9CF0BE) else colors.primary
    val textShadow = if (overSky) Shadow(Color(0x70000000), Offset(0f, 2f), 10f) else Shadow.None
    val progressPct = if (project.habit) {
        val t = (details?.habitTarget ?: 10).coerceAtLeast(1)
        val a = if (details?.awaitingBuilding == true) t else details?.habitApplied ?: 0
        "${(a * 100 / t).coerceIn(0, 100)}%"
    } else "${((projectRow?.progress ?: 0) + 50) / 100}%"

    Box(hudWidthMod.align(Alignment.TopStart).then(panelMotion)) {
        if (overSky) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(topInset + 64.dp)
                    .background(Brush.verticalGradient(0f to Color(0x660A0E0C), 0.65f to Color(0x280A0E0C), 1f to Color.Transparent)),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(sides)
                .padding(start = 24.dp, end = 18.dp, top = topInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier
                    .weight(1f, fill = false)
                    .padding(end = 12.dp)
                    .heightIn(min = 40.dp)
                    .clickable(enabled = !busy && !hasPlan && orderedChoiceCount > 0, role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        NativeTactileAudio.tick(context, 1160f)
                        onOpenProjectSheet()
                    }
                    .semantics { contentDescription = ui.text("切换任务") }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    project.title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleLarge.copy(shadow = textShadow),
                    color = titleInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    progressPct,
                    style = MaterialTheme.typography.labelMedium.copy(shadow = textShadow),
                    color = pctInk,
                    maxLines = 1,
                )
                if (orderedChoiceCount > 1 && !hasPlan) {
                    PixelGlyph("chevron", Modifier.size(12.dp), titleInk.copy(alpha = 0.72f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (worldInteraction != null && worldInteraction.cameraMoved) {
                    GalleryWorldIcon(ui.text("重置视角"), "reset", overSky) {
                        NativeTactileAudio.tick(context, 1080f)
                        worldInteraction.resetView()
                    }
                }
                if (worldInteraction != null && !singleMode && !worldInteraction.indoors && worldInteraction.selected != null) {
                    GalleryWorldIcon(ui.text("重置地图"), "map", overSky) {
                        NativeTactileAudio.tick(context, 1080f)
                        worldInteraction.resetMap()
                    }
                }
                if (worldInteraction != null && !singleMode && hasRoom) {
                    GalleryWorldIcon(ui.text(if (worldInteraction.indoors) "返回聚落" else "室内视角"), if (worldInteraction.indoors) "map" else "study", overSky) {
                        NativeTactileAudio.tick(context, 1120f)
                        worldInteraction.toggleInterior()
                    }
                }
                if (minimalModeEnabled) {
                    GalleryWorldIcon(ui.text("极简"), "expand", overSky) {
                        NativeTactileAudio.tick(context, 1180f)
                        onMinimal(true)
                    }
                }
            }
        }
    }
}

/** Dedicated 3D sandbox entry anchored cleanly at the bottom-right corner of the
 * normal-mode 3D settlement viewport, keeping the top HUD bar spacious and thumb-reachable. */
@Composable internal fun BoxScope.NativeTimerWorldSandboxEntry(
    visible: Boolean,
    wide: Boolean,
    wideWorld: Dp,
    normalWorldHeight: Dp,
    panelMotion: Modifier,
    onOpenSandbox: () -> Unit,
) {
    if (!visible) return
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val interaction = remember { MutableInteractionSource() }
    var motion by remember { mutableIntStateOf(0) }
    val bg = if (dark) Color(0xC8141A18) else colors.background.copy(alpha = 0.88f)
    val border = if (dark) Color(0x4AFFFFFF) else colors.outlineVariant
    val tint = if (dark) Color(0xFFF6F8F6) else colors.onBackground
    val containerMod = if (wide) {
        Modifier.width(wideWorld).fillMaxHeight().align(Alignment.TopStart)
    } else {
        Modifier.fillMaxWidth().height(normalWorldHeight.coerceAtLeast(120.dp)).align(Alignment.TopStart)
    }
    Box(containerMod.then(panelMotion)) {
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(sides)
                .then(if (wide) Modifier.navigationBarsPadding() else Modifier)
                .padding(end = 18.dp, bottom = if (wide) 18.dp else 14.dp)
                .height(34.dp)
                .background(bg)
                .border(1.dp, border)
                .clickable(role = Role.Button, interactionSource = interaction, indication = null) {
                    motion++
                    NativeTactileAudio.tick(context, 1140f)
                    onOpenSandbox()
                }
                .nativePressMotion(interaction)
                .padding(horizontal = 10.dp)
                .testTag("timer-open-sandbox")
                .semantics { contentDescription = ui.text("3D 沙盘") },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NativeMotionGlyph("cube", motion, Modifier.size(15.dp), colors.primary)
            Text(
                ui.text("3D 沙盘"),
                style = MaterialTheme.typography.labelMedium,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Composable internal fun BoxScope.NativeTimerFocusWorldHud(
    allowed: Boolean,
    planId: String?,
    singleMode: Boolean,
    maquetteMode: Boolean,
    hasRoom: Boolean,
    worldInteraction: NativeWorldInteractionState?,
    wide: Boolean = false,
    worldWidth: Dp = Dp.Unspecified,
) {
    val ui = LocalNativeUi.current
    val context = LocalContext.current
    val enabled = allowed && worldInteraction != null
    var visible by remember(enabled, planId) { mutableStateOf(false) }
    var serial by remember(enabled, planId) { mutableIntStateOf(0) }
    var lastSeenTap by remember(enabled, planId) { mutableIntStateOf(worldInteraction?.worldTapSerial ?: 0) }
    LaunchedEffect(worldInteraction?.worldTapSerial, enabled) {
        val tapSerial = worldInteraction?.worldTapSerial ?: 0
        if (enabled && tapSerial != lastSeenTap) {
            lastSeenTap = tapSerial
            visible = true
            serial++
        } else {
            lastSeenTap = tapSerial
        }
    }
    LaunchedEffect(visible, serial, enabled) {
        if (enabled && visible) {
            delay(5000L)
            visible = false
        }
    }
    if (!enabled) return
    val interaction = worldInteraction
    val overSky = !maquetteMode
    val topInset = maxOf(
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
        WindowInsets.displayCutout.asPaddingValues().calculateTopPadding(),
        24.dp,
    ) + 8.dp
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val regionMod = if (wide && worldWidth != Dp.Unspecified) {
        Modifier.width(worldWidth.coerceAtLeast(0.dp)).fillMaxHeight().align(Alignment.TopStart)
    } else {
        Modifier.fillMaxSize()
    }
    Box(regionMod) {
        if (!visible) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(sides)
                    .padding(top = topInset, end = 18.dp)
                    .size(48.dp)
                    .semantics {
                        contentDescription = ui.text("显示世界操作")
                        onClick { visible = true; serial++; true }
                    },
            )
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(sides).padding(top = topInset, end = 18.dp).testTag("focus-world-controls"),
            enter = if (ui.reduceMotion) EnterTransition.None else fadeIn(tween(180)),
            exit = if (ui.reduceMotion) ExitTransition.None else fadeOut(tween(240)),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                GalleryWorldIcon(ui.text("重置视角"), "reset", overSky) {
                    NativeTactileAudio.tick(context, 1080f)
                    interaction.resetView()
                    serial++
                }
                if (!singleMode && !interaction.indoors && interaction.selected != null) {
                    GalleryWorldIcon(ui.text("重置地图"), "map", overSky) {
                        NativeTactileAudio.tick(context, 1080f)
                        interaction.resetMap()
                        serial++
                    }
                }
                if (!singleMode && hasRoom) {
                    GalleryWorldIcon(ui.text(if (interaction.indoors) "返回聚落" else "室内视角"), if (interaction.indoors) "map" else "study", overSky) {
                        NativeTactileAudio.tick(context, 1120f)
                        interaction.toggleInterior()
                        serial++
                    }
                }
            }
        }
    }
}

@Composable private fun GalleryWorldIcon(title: String, icon: String, overSky: Boolean, onClick: () -> Unit) {
    var motion by remember { mutableIntStateOf(0) }
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val bg = if (overSky) Color(0x5A0E1412) else colors.background.copy(alpha = 0.82f)
    val border = if (overSky) Color(0x48FFFFFF) else colors.outlineVariant
    val tint = if (overSky) Color(0xFFF8F8F5) else colors.onBackground
    Box(
        Modifier
            .size(36.dp)
            .background(bg)
            .border(1.dp, border)
            .clickable(role = Role.Button, interactionSource = interaction, indication = null) { motion++; onClick() }
            .nativePressMotion(interaction)
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        NativeMotionGlyph(icon, motion, Modifier.size(17.dp), tint)
    }
}
