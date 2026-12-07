package com.blockcolc.preview.world

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.RoomPresentation
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeMotionGlyph
import com.blockcolc.preview.ui.NativeText
import com.blockcolc.preview.ui.NativeTextRole
import kotlinx.coroutines.delay

@Composable internal fun BoxScope.NativeWorldHud(
    hudReady: Boolean,
    immersive: Boolean,
    projectionTop: Int,
    environment: String?,
    labels: Map<String, String>,
    targetCount: Int,
    room: RoomPresentation?,
    narrative: WorldDisplayNarrative,
    interaction: NativeWorldInteractionState,
) {
    val ui = LocalNativeUi.current
    val density = LocalDensity.current
    var showedColdControls by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    var lastReveal by remember { mutableLongStateOf(0) }
    var revealSequence by remember { mutableIntStateOf(0) }
    LaunchedEffect(hudReady, immersive) {
        val initial = hudReady && !showedColdControls
        if (initial) showedColdControls = true
        show = initial && !immersive
        lastReveal = 0
        if (show) revealSequence++
    }
    LaunchedEffect(revealSequence) {
        if (revealSequence > 0 && show) {
            delay(5000)
            show = false
        }
    }
    if (hudReady && !immersive) {
        val alpha by animateFloatAsState(if (show) 1f else 0f, tween(if (ui.reduceMotion) 0 else 180), label = "world-hud")
        val top = maxOf(12.dp + with(density) { projectionTop.toDp() }, WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
        val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(sides)
                .padding(top = top)
                .size(112.dp, 88.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    if (show) show = false else {
                        show = true
                        lastReveal = SystemClock.uptimeMillis()
                        revealSequence++
                    }
                }
                .semantics { contentDescription = ui.text("显示世界操作") },
        )
        if (alpha > 0f) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(sides)
                    .padding(start = 12.dp, end = 12.dp, top = top)
                    .graphicsLayer { this.alpha = alpha },
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val settlement = ui.text(
                    when (environment) {
                        "natural-valley" -> "山谷"
                        "ocean-island" -> "海岛"
                        "mosaic-coast" -> "海岸"
                        else -> "空岛"
                    },
                )
                val title = interaction.selected?.let { labels[it] }
                Box(Modifier.weight(1f)) {
                    NativeText(
                        if (title != null) ui.text("正在查看 · {0}", title) else ui.text("{0}聚落 · {1} 栋", settlement, targetCount),
                        NativeTextRole.CAPTION,
                        Modifier.background(Color(0xe6141d19)).padding(horizontal = 10.dp, vertical = 7.dp),
                        Color.White,
                        maxLines = 2,
                    )
                }
                fun run(action: () -> Unit) {
                    if (show && (lastReveal == 0L || SystemClock.uptimeMillis() - lastReveal >= 400)) action()
                }
                if (room != null && narrative == WorldDisplayNarrative.SETTLEMENT) {
                    FormalWorldAction(
                        ui.text(if (interaction.indoors) "返回聚落" else "室内视角"),
                        if (interaction.indoors) "map" else "study",
                    ) { run(interaction::toggleInterior) }
                }
                if (!interaction.indoors && interaction.selected != null) {
                    FormalWorldAction(ui.text("重置地图"), "map") { run(interaction::resetMap) }
                }
                FormalWorldAction(ui.text("重置视角"), "reset") { run(interaction::resetView) }
            }
        }
    }
}

@Composable private fun FormalWorldAction(title: String, icon: String, onClick: () -> Unit) {
    var motion by remember { mutableIntStateOf(0) }
    Box(
        Modifier
            .size(36.dp)
            .background(Color(0xe6141d19))
            .clickable(role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                motion++
                onClick()
            }
            .semantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        NativeMotionGlyph(icon, motion, Modifier.size(18.dp), Color.White)
    }
}
