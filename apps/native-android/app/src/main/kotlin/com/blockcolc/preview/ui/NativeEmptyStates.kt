package com.blockcolc.preview.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal enum class NativeEmptyMotif { CLOUD_SKY, NOTE_SHEET, FRIENDS_BRIDGE }

/** Quiet integer-snapped dotted-pixel empty-state plates echoing EmptyMonumentsStele.
 * Pure static composition: schedules zero redraws and adapts to both Gallery paper and live glass. */
@Composable internal fun NativeEmptyStatePlate(
    motif: NativeEmptyMotif,
    title: String,
    caption: String? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onGlass: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val glassInk = LocalContentColor.current
    val baseColor = if (onGlass) glassInk.copy(alpha = 0.34f) else colors.outlineVariant
    val accentColor = if (onGlass) glassInk.copy(alpha = 0.62f) else colors.primary.copy(alpha = 0.58f)
    val jewelColor = if (onGlass) glassInk.copy(alpha = 0.88f) else colors.primary
    val titleColor = if (onGlass) glassInk.copy(alpha = 0.88f) else colors.onBackground
    val captionColor = if (onGlass) glassInk.copy(alpha = 0.66f) else colors.onSurfaceVariant
    val glyphSize = if (compact) 40.dp else 56.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 12.dp else 22.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp),
    ) {
        Canvas(Modifier.size(glyphSize)) {
            val u = nativePixelCell(size.minDimension / 16f)
            val ox = nativePixelOrigin(size.width, u * 16f)
            val oy = nativePixelOrigin(size.height, u * 16f)
            fun px(x: Int, y: Int, w: Int = 1, h: Int = 1, color: Color) {
                drawRect(color, Offset(ox + x * u, oy + y * u), Size(w * u, h * u))
            }
            when (motif) {
                NativeEmptyMotif.CLOUD_SKY -> {
                    // Floating stepped voxel cloud over a dotted foundation horizon
                    px(5, 4, 6, 1, accentColor)
                    px(4, 5, 8, 1, baseColor)
                    px(3, 6, 10, 2, baseColor)
                    px(5, 5, 2, 1, jewelColor)
                    px(2, 8, 12, 1, accentColor)
                    // Dotted horizon plinth waiting for next foundation
                    for (x in listOf(2, 4, 6, 8, 10, 12, 14)) px(x, 12, 1, 1, baseColor)
                    px(6, 11, 4, 1, accentColor)
                }
                NativeEmptyMotif.NOTE_SHEET -> {
                    // Dotted square note frame with corner fold and quiet text ticks
                    for (x in 3..12 step 2) {
                        px(x, 2, 1, 1, accentColor)
                        px(x, 13, 1, 1, baseColor)
                    }
                    for (y in 4..11 step 2) {
                        px(3, y, 1, 1, accentColor)
                        px(12, y, 1, 1, baseColor)
                    }
                    px(11, 2, 2, 2, jewelColor)
                    px(5, 6, 5, 1, baseColor)
                    px(5, 8, 6, 1, baseColor)
                    px(5, 10, 3, 1, accentColor)
                }
                NativeEmptyMotif.FRIENDS_BRIDGE -> {
                    // Two tiny pixel cottages connected by a dotted path
                    px(3, 7, 1, 1, accentColor); px(2, 8, 3, 1, accentColor)
                    px(2, 9, 3, 3, baseColor); px(3, 10, 1, 1, jewelColor)
                    px(12, 7, 1, 1, accentColor); px(11, 8, 3, 1, accentColor)
                    px(11, 9, 3, 3, baseColor); px(12, 10, 1, 1, accentColor)
                    for (x in listOf(6, 8, 10)) px(x, 11, 1, 1, accentColor)
                    px(8, 5, 1, 1, jewelColor)
                }
            }
        }
        androidx.compose.material3.Text(
            text = title,
            style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
            color = titleColor,
            textAlign = TextAlign.Center,
        )
        if (!caption.isNullOrBlank()) {
            androidx.compose.material3.Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = captionColor,
                textAlign = TextAlign.Center,
            )
        }
    }
}
