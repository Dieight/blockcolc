package com.blockcolc.preview.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun immersiveWorkWidth(width: Dp): Dp =
    (width * .48f).coerceIn(minOf(width * .58f, 310.dp), 560.dp)

internal fun Modifier.floatingWorkspace(wide: Boolean, width: Dp): Modifier {
    val frame = if (wide) width(immersiveWorkWidth(width)).fillMaxHeight()
        else fillMaxWidth().fillMaxHeight(.69f)
    return frame.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp)
}

/** Drawn above the independent world surface. It owns no pointer or accessibility input. */
@Composable internal fun ImmersiveStageShade(detail: Boolean, reducedMotion: Boolean) {
    val shade by animateFloatAsState(if (detail) .32f else .075f,
        tween(if (reducedMotion) 0 else 240), label = "world detail lighting")
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0xff111c21).copy(alpha = shade)),
            center = Offset(size.width * .42f, size.height * .33f), radius = size.maxDimension * .82f))
    }
}
