package com.blockcolc.preview.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.ImmersiveReadingMaterial
import com.blockcolc.presentation.ReadingAtmosphere
import com.blockcolc.world.NativeWeatherKind

internal val LocalImmersiveMaterial = compositionLocalOf<ImmersiveReadingMaterial?> { null }

internal class ImmersiveOverlays {
    private val windows = mutableStateListOf<Any>()
    val open: Boolean get() = windows.isNotEmpty()
    fun enter(key: Any) { windows.add(key) }
    fun leave(key: Any) { windows.remove(key) }
}
internal val LocalImmersiveOverlays = staticCompositionLocalOf<ImmersiveOverlays?> { null }

@Composable
internal fun ObserveImmersiveOverlay(visible: Boolean = true) {
    val overlays = LocalImmersiveOverlays.current
    val token = remember { Any() }
    val shown = visible && LocalImmersiveMaterial.current != null
    DisposableEffect(overlays, shown) {
        if (shown) overlays?.enter(token)
        onDispose { if (shown) overlays?.leave(token) }
    }
}

internal enum class ImmersivePanelRole(val radius: Int) {
    WORKSPACE(14), NAVIGATION(12), SHEET(12), CARD(8),
}

private fun rgb(value: Int) = Color(value or 0xff000000.toInt())

/** Keep one call site for the content so a style change does not dispose
 * active fields, nested sheets or remembered gestures. No surface readback. */
@Composable
internal fun NativeImmersiveTheme(enabled: Boolean, clarity: Int, indoors: Boolean = false, content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val atmosphere = if (enabled) LocalNativeAtmosphere.current else null
    val weather = atmosphere?.weather?.kind
    val scene = when {
        indoors -> ReadingAtmosphere.STUDY
        (atmosphere?.sun?.nightFactor ?: 0.0) >= .58 -> ReadingAtmosphere.NIGHT
        weather == NativeWeatherKind.SNOW -> ReadingAtmosphere.SNOW
        weather == NativeWeatherKind.CLOUDY || weather == NativeWeatherKind.RAIN || weather == NativeWeatherKind.MIST -> ReadingAtmosphere.OVERCAST
        atmosphere?.sun?.phase == "dusk" || atmosphere?.sun?.phase == "dawn" -> ReadingAtmosphere.TWILIGHT
        else -> ReadingAtmosphere.DAYLIGHT
    }
    val reduced = LocalNativeUi.current.reduceTransparency
    val material = remember(base, enabled, clarity, reduced, scene) {
        if (enabled) ImmersiveReadingMaterial.resolve(base.background.luminance() < .5f, scene, clarity, reduced) else null
    }
    val scheme = remember(base, material) {
        if (material == null) base else {
            val ink = material.ink
            base.copy(
                onBackground = rgb(ink.body), onSurface = rgb(ink.body), onSurfaceVariant = rgb(ink.secondary),
                primary = rgb(ink.accent), secondary = rgb(ink.accent), tertiary = rgb(ink.accent), error = rgb(ink.error),
            )
        }
    }
    val overlays = remember { ImmersiveOverlays() }
    CompositionLocalProvider(LocalImmersiveMaterial provides material, LocalContentColor provides scheme.onBackground,
        LocalImmersiveOverlays provides overlays) {
        MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content)
    }
}

/** Nested cards carry a subtle second face; workspaces and modals each
 * protect their complete reading area, even on renderers without blur. */
@Composable
internal fun Modifier.immersivePanel(role: ImmersivePanelRole = ImmersivePanelRole.WORKSPACE): Modifier {
    val material = LocalImmersiveMaterial.current ?: return this
    val corners = role.radius.dp
    val shape = remember(corners) { RoundedCornerShape(corners) }
    val drawing = clip(shape).drawWithCache {
        val radius = CornerRadius(corners.toPx())
        val stroke = 1.dp.toPx()
        val faceOpacity = when (role) {
            ImmersivePanelRole.CARD -> .28f
            ImmersivePanelRole.NAVIGATION, ImmersivePanelRole.SHEET -> (material.opacity + .05f).coerceAtMost(1f)
            ImmersivePanelRole.WORKSPACE -> material.opacity
        }
        val face = Brush.verticalGradient(listOf(
            rgb(material.top).copy(alpha = (faceOpacity + .06f).coerceAtMost(1f)),
            rgb(material.bottom).copy(alpha = faceOpacity),
        ))
        val rim = Brush.verticalGradient(listOf(
            Color.White.copy(alpha = if (material.dark) .32f else .80f),
            rgb(material.ink.secondary).copy(alpha = if (material.dark) .12f else .22f),
        ))
        onDrawBehind {
            drawRoundRect(face, cornerRadius = radius)
            if (size.width >= stroke && size.height >= stroke) {
                drawRoundRect(rim, Offset(stroke / 2, stroke / 2),
                    Size(size.width - stroke, size.height - stroke),
                    CornerRadius((radius.x - stroke / 2).coerceAtLeast(0f)), style = Stroke(stroke))
            }
        }
    }
    if (role == ImmersivePanelRole.CARD) return drawing
    // Participate in sibling hit testing without consuming child clicks,
    // parent scrolling or the minimal panel's horizontal and double taps.
    return drawing.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
}

@Composable
internal fun immersiveHeatmapColors(): List<Color>? {
    val ink = LocalImmersiveMaterial.current?.ink ?: return null
    return remember(ink) { listOf(Color.Transparent) + ink.heatmap.map(::rgb) }
}
