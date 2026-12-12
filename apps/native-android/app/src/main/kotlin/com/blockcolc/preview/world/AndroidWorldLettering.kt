package com.blockcolc.preview.world

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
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
    private fun weightedFont(weight:Int):Typeface =
        if(Build.VERSION.SDK_INT>=28)Typeface.create(Typeface.DEFAULT,weight,false)
        else Typeface.create("sans-serif-light",Typeface.NORMAL)
    private val lightFont = weightedFont(300)
    private val captionFont = weightedFont(330)
    private val skyLabelFont = Typeface.DEFAULT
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

    private fun rows(text: String, type: WorldInkType, skyGuide: Boolean): List<Line> {
        val result = ArrayList<Line>()
        for ((index, paragraph) in text.split('\n').withIndex()) {
            val role = when {
                type == WorldInkType.SKY_CAPTION -> WorldInkType.CAPTION
                type == WorldInkType.SKY_METRIC -> WorldInkType.FIGURE
                type == WorldInkType.SKY_NAV -> WorldInkType.LABEL
                type == WorldInkType.NOTE -> if(index==0)WorldInkType.LABEL else WorldInkType.CAPTION
                type == WorldInkType.TITLE && index > 0 -> WorldInkType.CAPTION
                else -> type
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = originalFont ?: when (role) {
                    WorldInkType.TIMER, WorldInkType.TITLE, WorldInkType.FIGURE -> lightFont
                    else -> if (skyGuide) skyLabelFont else captionFont
                }
                if (!pixel && role in setOf(WorldInkType.TIMER, WorldInkType.DATE, WorldInkType.FIGURE))
                    fontFeatureSettings = "tnum"
                textSize = when (role) {
                    WorldInkType.TIMER -> 98f
                    WorldInkType.TITLE -> 72f
                    WorldInkType.CAPTION -> if(type==WorldInkType.NOTE)53f else 48f
                    WorldInkType.DATE -> 52f
                    else -> 60f
                }
                textAlign = Paint.Align.LEFT
            }
            val tracking = if (pixel) 0f else paint.textSize * when (role) {
                WorldInkType.CAPTION -> .083f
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
        val skyGuide = brightBackground && type in setOf(WorldInkType.NOTE,WorldInkType.SKY_CAPTION,
            WorldInkType.SKY_NAV,WorldInkType.SKY_METRIC)
        val rows = rows(content, type, skyGuide)
        val pad = 8
        val fullWidth = max(4, ceil(rows.maxOf { it.width }).toInt() + pad * 2)
        val fullHeight = max(4, rows.sumOf { it.height.toInt() } + pad * 2)
        val scale = if(pixel)1.0 else 1.65
        val density = minOf(scale, sqrt(512.0 * 1024 / (fullWidth.toDouble() * fullHeight)), 4096.0 / fullHeight)
        val width = max(4, (fullWidth * density).toInt())
        val height = max(4, (fullHeight * density).toInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap).apply { scale(density.toFloat(), density.toFloat()) }
            var top = pad.toFloat()
            val flushLeft=type==WorldInkType.TITLE || type==WorldInkType.NOTE
            for (row in rows) {
                val paint = row.paint
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                row.draw(canvas, if(flushLeft)pad+row.width*.5f else fullWidth*.5f, top)
                top += row.height
            }
            val colors = IntArray(width * height)
            bitmap.getPixels(colors, 0, width, 0, 0, width, height)
            val pixels = ByteBuffer.allocate(colors.size * 4)
            // Some Android fallback CJK families have only the regular master. A fractional
            // erosion at the supersampled coverage edge gives those strokes the intended
            // optical weight, preserving counters and the user's original pixel typeface.
            // At this size the sky captions resolve through mip levels. A pale fringe in
            // the colour channels averages into the dark strokes even at tiny alpha.
            val trim=if(!pixel && !skyGuide && content.any { it in '\u3400'..'\u9fff' }) .52f else 0f
            val edgeOpacity=when {
                skyGuide -> 0f
                brightBackground -> .69f
                type == WorldInkType.FIGURE -> .48f
                else -> .21f
            }
            val coreColor=when {
                skyGuide->intArrayOf(29,49,59)
                brightBackground->intArrayOf(216,219,216)
                else->intArrayOf(209,212,209)
            }
            val rimColor=intArrayOf(38,47,53)
            for(y in 0 until height)for(x in 0 until width){
                val i=y*width+x
                val alpha=Color.alpha(colors[i])
                val north=if(y==0)0 else Color.alpha(colors[i-width])
                val south=if(y+1==height)0 else Color.alpha(colors[i+width])
                val west=if(x==0)0 else Color.alpha(colors[i-1])
                val east=if(x+1==width)0 else Color.alpha(colors[i+1])
                val core=alpha-trim*(alpha-minOf(alpha,minOf(north,south),minOf(west,east)))
                val rim=(maxOf(alpha,maxOf(north,south),maxOf(west,east))-core)*edgeOpacity
                val total=core+rim
                fun channel(value:Int,edge:Int)=if(total>0f)((value*core+edge*rim)/total+.5f).toInt().toByte() else value.toByte()
                // World-space white stays below the intense landscape bloom knee. Its
                // anti-aliased core and single-pixel contrasting rim carry the letters.
                pixels.put(channel(coreColor[0],rimColor[0])).put(channel(coreColor[1],rimColor[1]))
                    .put(channel(coreColor[2],rimColor[2])).put((total+.5f).toInt().toByte())
            }
            pixels.flip()
            return NativePixelTexture(width, height, pixels, mipmaps = true, wrapS = 1001, wrapT = 1001,
                minFilter = 1008, magFilter = 1006, anisotropy = 1f).also { cache.put(key, it) }
        } finally {
            bitmap.recycle()
        }
    }
}
