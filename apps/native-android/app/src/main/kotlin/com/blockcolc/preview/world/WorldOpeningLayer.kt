package com.blockcolc.preview.world

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import com.blockcolc.preview.BuildConfig
import com.blockcolc.world.WorldInterfaceScene
import kotlinx.coroutines.delay

/** Cold-start controls and artwork share a single transform. The native world has
 * already submitted a GPU frame when the black field starts to become transparent. */
@Composable internal fun WorldOpeningLayer(
    cached: WorldOpeningArt?,
    prepared: WorldOpeningArt? = null,
    scene: WorldInterfaceScene? = null,
    geometryReady: Boolean = false,
    frameReady: Boolean = false,
    foreground: Boolean = true,
    reduceMotion: Boolean = false,
    english: Boolean = false,
    showReadouts: Boolean = true,
    onSettings: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onHandoff: () -> Unit = {}
) {
    val latestHandoff by rememberUpdatedState(onHandoff)
    val reveal = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    val settle = remember { Animatable(if (reduceMotion) 1f else .965f) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) settle.snapTo(1f) else settle.animateTo(1f, tween(380))
    }
    LaunchedEffect(geometryReady, foreground, reduceMotion) {
        if (!foreground) return@LaunchedEffect
        if (!geometryReady || reduceMotion) reveal.snapTo(if (geometryReady) 1f else 0f)
        else reveal.animateTo(1f, tween(190))
    }
    LaunchedEffect(frameReady, foreground, reduceMotion) {
        if (!frameReady || !foreground) return@LaunchedEffect
        openingPoint("opening-world-frame")
        if (reduceMotion) {
            reveal.snapTo(1f)
        } else {
            delay(225)
            fade.animateTo(1f, tween(280))
        }
        openingPoint("opening-gpu-handoff")
        latestHandoff()
    }
    val current = cached ?: prepared
    val ink = if (reveal.value > .5f) prepared ?: current else current
    val buildings = remember(ink) { path(ink?.outline?.building) }
    val skyline = remember(prepared, current) { path((prepared ?: current)?.outline?.settlement) }
    val opacity = 1f - fade.value
    val contourStrength by animateFloatAsState(if(showReadouts)1f else .24f,
        if(reduceMotion)snap()else tween(220),label="opening contour depth")
    Box(
        Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = opacity }
            .background(Color.Black).testTag("immersive-opening")
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
    ) {
        val camera = Modifier.fillMaxSize().graphicsLayer {
            scaleX = settle.value
            scaleY = settle.value
        }
        BoxWithConstraints(camera) {
            val visibleArt = ink?.takeIf { it.fits(maxWidth.value,maxHeight.value) }
            Canvas(Modifier.fillMaxSize()) {
                fun draw(path: Path?, art: WorldOpeningArt?, weight: Float, alpha: Float) {
                    val outline = art?.outline ?: return
                    if (path == null || alpha <= .005f) return
                    if (!art.fits(size.width,size.height)) return
                    scale(size.width / outline.width, size.height / outline.height, Offset.Zero) {
                        drawPath(path, Color.White.copy(alpha = alpha), style = Stroke(weight, cap = StrokeCap.Round))
                    }
                }
                draw(skyline, prepared ?: current, .36f, reveal.value * .55f * contourStrength)
                draw(buildings, ink, .85f, (.96f - .34f * reveal.value) * contourStrength)
            }
            val clock = scene?.objects?.firstOrNull { it.id in setOf("clock/idle", "clock/focus", "clock/rest") }
            val summary = scene?.objects?.firstOrNull { it.id == "clock/info" }
            val clockAt = visibleArt?.clock ?: WorldOpeningPosition(310, 760)
            val summaryAt = visibleArt?.summary ?: WorldOpeningPosition(702, 185)
            if (clock != null && showReadouts) Column(
                Modifier.offset(maxWidth * (clockAt.x / 1000f) - 64.dp, maxHeight * (clockAt.y / 1000f) - 31.dp)
                    .width(156.dp).graphicsLayer { rotationY = -7f; rotationX = 2f },
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (clock.text.isNotBlank()) Text(clock.text, color = Color.White.copy(alpha = .78f), style = MaterialTheme.typography.labelSmall)
                Text(clock.value, color = Color.White, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Light)
            }
            if (summary != null && showReadouts) Column(
                Modifier.offset(maxWidth * (summaryAt.x / 1000f) - 28.dp, maxHeight * (summaryAt.y / 1000f) - 17.dp)
                    .graphicsLayer { rotationY = 8f; rotationX = -2f }
            ) {
                Text(summary.text, color = Color.White, style = MaterialTheme.typography.labelMedium)
                if (summary.value.isNotBlank()) Text(summary.value, color = Color.White.copy(alpha = .72f), style = MaterialTheme.typography.labelSmall)
            }
        }
        if (!frameReady && (onSettings != null || onRetry != null)) Column(
            Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 20.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.End
        ) {
            if (onRetry != null) TextButton(onRetry) {
                Text(if (english) "Retry settlement" else "重新加载聚落", color = Color.White)
            }
            if (onSettings != null) TextButton(onSettings) {
                Text(if (english) "Settings" else "设置", color = Color.White)
            }
        }
    }
}

private fun openingPoint(stage:String) {
    if (BuildConfig.DEBUG) android.util.Log.i("BlockcolcOpening", "point=$stage atNs=${android.os.SystemClock.elapsedRealtimeNanos()}")
}

private fun path(data: String?): Path? = data?.takeIf(String::isNotBlank)?.let {
    PathParser.createPathFromPathData(it)?.asComposePath()
}
