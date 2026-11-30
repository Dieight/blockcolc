package com.blockcolc.preview.world

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import com.blockcolc.preview.R
import com.blockcolc.world.NativePixelTexture
import com.blockcolc.world.WorldInkType
import com.blockcolc.world.WorldLetterRasterizer
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** Rasterize the native font once per inscription and light treatment. The resulting
 * texture contains the strokes and their soft rim. Perspective and depth belong to the mesh. */
internal class AndroidWorldLettering(context: Context, style: String) : WorldLetterRasterizer {
    private val pixel = style == "pixel"
    private val originalFont = if (pixel) requireNotNull(ResourcesCompat.getFont(context, R.font.fusion_pixel_12px_zh_hans)) else null
    private val lightFont = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val regularFont = Typeface.create("sans-serif", Typeface.NORMAL)
    private val softEdge = BlurMaskFilter(2.4f, BlurMaskFilter.Blur.NORMAL)
    private val cache = object : LruCache<String, NativePixelTexture>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: NativePixelTexture) = value.width * value.height * 4
    }

    // Letter spacing is safe for plain Latin and CJK labels. All other scripts are given
    // intact to Android's shaper, including joining glyphs, accents and emoji sequences.
    private fun trackable(c: Char) = c in ' '..'~' || c in '\u3000'..'\u303f' ||
        c in '\u3040'..'\u30ff' || c in '\u3400'..'\u9fff' || c in '\uac00'..'\ud7af'

    private data class Line(val text: String, val paint: Paint, val width: Float, val height: Float,
                            val baseline: Float, val advances: FloatArray?, val tracking: Float) {
        fun draw(canvas: Canvas, center: Float, top: Float) {
            var x = center - width * .5f
            val y = top + baseline
            if (advances == null) {
                canvas.drawText(text, x, y, paint)
                return
            }
            for (i in text.indices) {
                canvas.drawText(text, i, i + 1, x, y, paint)
                x += advances[i] + tracking
            }
        }
    }

    private fun rows(text: String, type: WorldInkType): List<Line> {
        val result = ArrayList<Line>()
        for ((index, paragraph) in text.split('\n').withIndex()) {
            val role = if (type == WorldInkType.TITLE && index > 0) WorldInkType.CAPTION else type
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = originalFont ?: when (role) {
                    WorldInkType.TIMER, WorldInkType.TITLE, WorldInkType.FIGURE -> lightFont
                    else -> regularFont
                }
                if (!pixel && role in setOf(WorldInkType.TIMER, WorldInkType.DATE, WorldInkType.FIGURE))
                    fontFeatureSettings = "tnum"
                textSize = when (role) {
                    WorldInkType.TIMER -> 98f
                    WorldInkType.TITLE -> 72f
                    WorldInkType.CAPTION -> 47f
                    WorldInkType.DATE -> 52f
                    else -> 60f
                }
                textAlign = Paint.Align.LEFT
            }
            val tracking = if (pixel) 0f else paint.textSize * when (role) {
                WorldInkType.CAPTION -> .078f
                WorldInkType.LABEL -> .045f
                WorldInkType.TITLE -> .025f
                else -> 0f
            }
            val metrics = paint.fontMetrics
            val height = ceil(metrics.descent - metrics.ascent)
            var start = 0
            do {
                var end = (start + paint.breakText(paragraph, start, paragraph.length, true, 850f, null)).coerceAtLeast(start + 1)
                    .coerceAtMost(paragraph.length)
                if (end < paragraph.length && Character.isLowSurrogate(paragraph[end])) end++
                val line = paragraph.substring(start, end)
                val advances = if (tracking > 0f && line.length > 1 && line.all(::trackable))
                    FloatArray(line.length).also { paint.getTextWidths(line, it) } else null
                val width = advances?.let { it.sum() + (it.size - 1) * tracking } ?: paint.measureText(line)
                result += Line(line, paint, width, height, -metrics.ascent, advances, tracking)
                start = end
            } while (start < paragraph.length)
        }
        return result
    }

    override fun lettering(text: String) = lettering(text, false, WorldInkType.LABEL)
    override fun lettering(text: String, brightBackground: Boolean) = lettering(text, brightBackground, WorldInkType.LABEL)

    override fun lettering(text: String, brightBackground: Boolean, type: WorldInkType): NativePixelTexture {
        val content = text.take(512)
        val key = "${type.name}/$brightBackground/$content"
        cache.get(key)?.let { return it }
        val rows = rows(content, type)
        val pad = 8
        val fullWidth = max(4, ceil(rows.maxOf { it.width }).toInt() + pad * 2)
        val fullHeight = max(4, rows.sumOf { it.height.toInt() } + pad * 2)
        val density = minOf(1.0, sqrt(512.0 * 1024 / (fullWidth.toDouble() * fullHeight)), 4096.0 / fullHeight)
        val width = max(4, (fullWidth * density).toInt())
        val height = max(4, (fullHeight * density).toInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap).apply { scale(density.toFloat(), density.toFloat()) }
            var top = pad.toFloat()
            for (row in rows) {
                val paint = row.paint
                paint.style = Paint.Style.STROKE
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = if (brightBackground) 2.25f else 1.55f
                paint.maskFilter = softEdge
                paint.color = if (brightBackground) Color.argb(205, 27, 42, 49) else Color.argb(68, 211, 232, 242)
                row.draw(canvas, fullWidth * .5f, top)
                paint.maskFilter = null
                paint.strokeWidth = if (brightBackground) 1.55f else .75f
                paint.color = Color.argb(if (brightBackground) 149 else 83, 38, 55, 60)
                row.draw(canvas, fullWidth * .5f, top)
                paint.style = Paint.Style.FILL
                paint.color = Color.rgb(250, 251, 247)
                row.draw(canvas, fullWidth * .5f, top)
                top += row.height
            }
            val colors = IntArray(width * height)
            bitmap.getPixels(colors, 0, width, 0, 0, width, height)
            val pixels = ByteBuffer.allocate(colors.size * 4)
            for (c in colors) {
                pixels.put(Color.red(c).toByte()).put(Color.green(c).toByte())
                    .put(Color.blue(c).toByte()).put(Color.alpha(c).toByte())
            }
            pixels.flip()
            return NativePixelTexture(width, height, pixels, mipmaps = true, wrapS = 1001, wrapT = 1001,
                minFilter = 1008, magFilter = 1006, anisotropy = 1f).also { cache.put(key, it) }
        } finally {
            bitmap.recycle()
        }
    }
}
