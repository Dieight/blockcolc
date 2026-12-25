package com.blockcolc.preview.widget

import android.content.Context
import android.graphics.*
import androidx.core.content.res.ResourcesCompat
import com.blockcolc.preview.R
import kotlin.math.*

/** High-DPI integer-snapped Canvas renderers for Blockcolc's unified Gallery
 * home-screen AppWidgets. Uses the app's bundled Fusion Pixel 12px typeface
 * for display numerals so OEM launchers cannot strip our typography. */
internal object WidgetGraphics {
    @Volatile private var cachedPixelFont: Typeface? = null
    @Volatile private var fontLoaded = false

    private fun pixelTypeface(context: Context): Typeface {
        if (!fontLoaded) {
            cachedPixelFont = runCatching {
                ResourcesCompat.getFont(context.applicationContext, R.font.fusion_pixel_12px_zh_hans)
            }.getOrNull()
            fontLoaded = true
        }
        return cachedPixelFont ?: Typeface.MONOSPACE
    }

    /** Renders crisp Fusion Pixel display text (hero percentages, durations, days, indices). */
    fun pixelText(
        context: Context,
        text: String,
        color: Int,
        textSizePx: Float,
        heightPx: Int,
        align: Paint.Align = Paint.Align.CENTER,
        minWidthPx: Int = 1,
        maxWidthPx: Int = 560,
    ): Bitmap {
        val paint = Paint().apply {
            isAntiAlias = false
            isSubpixelText = false
            this.color = color
            typeface = pixelTypeface(context)
            textSize = textSizePx
            textAlign = Paint.Align.LEFT
        }
        val measured = ceil(paint.measureText(text).toDouble()).toInt().coerceAtLeast(1)
        val scaleDown = if (measured > maxWidthPx - 4) (maxWidthPx - 4).toFloat() / measured else 1f
        if (scaleDown < 1f) paint.textSize = textSizePx * scaleDown
        val finalTextW = ceil(paint.measureText(text).toDouble()).toInt().coerceAtLeast(1)
        val w = maxOf(minWidthPx, finalTextW + 4).coerceAtMost(maxWidthPx)
        val h = heightPx.coerceAtLeast(12)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fm = paint.fontMetrics
        val x = when (align) {
            Paint.Align.LEFT -> 1f
            Paint.Align.RIGHT -> (w - finalTextW - 1).toFloat().coerceAtLeast(0f)
            Paint.Align.CENTER -> ((w - finalTextW) / 2f).coerceAtLeast(0f)
        }
        val baseline = (h - (fm.ascent + fm.descent)) / 2f
        c.drawText(text, x, baseline, paint)
        return bmp
    }

    /** Exact concentric radial dot-matrix sculpture echoing Tasks page GalleryRadialDotSculpture. */
    fun radialDotRing(
        fraction: Float,
        accent: Int,
        track: Int,
        goldReached: Boolean,
        highlight: Int,
        sizePx: Int = 260,
    ): Bitmap {
        val clamped = fraction.coerceIn(0f, 1f)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val maxR = sizePx * 0.455f
        val innerR = sizePx * 0.285f
        val rings = 4
        val rays = 32
        for (ray in 0 until rays) {
            val rayFrac = ray.toFloat() / rays.toFloat()
            val angle = -PI / 2.0 + rayFrac * 2.0 * PI
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            val filled = clamped > 0f && (clamped >= 0.999f || rayFrac < clamped)
            val edgeRay = clamped in 0.001f..0.998f && abs(rayFrac - clamped) < (1.2f / rays)
            for (ring in 0 until rings) {
                val t = ring.toFloat() / (rings - 1).toFloat()
                val r = innerR + (maxR - innerR) * t
                val x = cx + cosA * r
                val y = cy + sinA * r
                val dotSide = sizePx * (if (filled) 0.017f + 0.006f * t else 0.011f + 0.004f * t)
                p.color = when {
                    edgeRay && ring == rings - 1 -> if (goldReached) highlight else accent
                    filled -> withAlpha(accent, (150 + (105 * t)).toInt().coerceIn(0, 255))
                    else -> withAlpha(track, (130 + (60 * t)).toInt().coerceIn(0, 255))
                }
                c.drawRect(x - dotSide, y - dotSide, x + dotSide, y + dotSide, p)
            }
        }
        return bmp
    }

    /** Crisp segmented bar matching FormalProgress in the main app. */
    fun segmentedBar(
        completed: Int,
        target: Int,
        fillColor: Int,
        trackColor: Int,
        highlightColor: Int,
        gilded: Boolean,
        widthPx: Int = 360,
        heightPx: Int = 12,
    ): Bitmap {
        val segs = target.coerceIn(1, 20)
        val maxVal = target.coerceAtLeast(1)
        val filled = (completed.toFloat() / maxVal * segs).coerceIn(0f, segs.toFloat())
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint().apply { isAntiAlias = false }
        val gap = maxOf(3f, widthPx * 0.011f)
        val segW = ((widthPx - gap * (segs - 1)) / segs).coerceAtLeast(2f)
        for (i in 0 until segs) {
            val left = i * (segW + gap)
            p.color = trackColor
            c.drawRect(left, 0f, left + segW, heightPx.toFloat(), p)
            val frac = (filled - i).coerceIn(0f, 1f)
            if (frac > 0f) {
                val w = segW * frac
                p.color = fillColor
                c.drawRect(left, 0f, left + w, heightPx.toFloat(), p)
                if (gilded) {
                    p.color = withAlpha(highlightColor, 130)
                    c.drawRect(left, 0f, left + w, maxOf(2f, heightPx * 0.34f), p)
                }
            }
        }
        return bmp
    }

    /** 24-hour stacked 15-min pixel skyline matching NativeTodayFocusPanel.kt. */
    fun todaySkyline(
        quarters: IntArray,
        peakHour: Int?,
        dark: Boolean,
        goalReached: Boolean,
        widthPx: Int = 460,
        heightPx: Int = 164,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sx = widthPx / 400f
        val sy = heightPx / 128f
        val strokeScale = minOf(sx, sy)
        val ink = if (dark) 0xFFEFEEE9.toInt() else 0xFF151715.toInt()
        val muted = if (dark) 0xFFA7B3AB.toInt() else 0xFF535854.toInt()
        val goalInk = if (dark) 0xFFDFD0AA.toInt() else 0xFF7D693D.toInt()
        val goalBright = if (dark) 0xFFF7F1DE.toInt() else 0xFFFAF6E8.toInt()
        val palette = when {
            goalReached && dark -> intArrayOf(0xFFDFD0A8.toInt(), 0xFFC7B486.toInt(), 0xFFAE9B6E.toInt(), 0xFFD5C59B.toInt())
            goalReached -> intArrayOf(0xFFA99259.toInt(), 0xFFBCA66E.toInt(), 0xFF8E7743.toInt(), 0xFFCBB882.toInt())
            dark -> intArrayOf(0xFF9FC1AD.toInt(), 0xFF8EAB99.toInt(), 0xFF7F9789.toInt(), 0xFF6F8376.toInt())
            else -> intArrayOf(0xFF557262.toInt(), 0xFF6D8378.toInt(), 0xFF87978D.toInt(), 0xFF9EACA3.toInt())
        }
        val outlineInk = if (goalReached) goalInk else ink
        val left = 8f
        val cellW = 384f / 24f
        val base = 98f
        val step = 18f

        // Dashed vertical 06 / 12 / 18 guides
        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(muted, if (dark) 82 else 68)
            strokeWidth = 1f * strokeScale
            style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(3f * strokeScale, 4f * strokeScale), 0f)
        }
        for (h in intArrayOf(6, 12, 18)) {
            val x = (left + h * cellW) * sx
            c.drawLine(x, 18f * sy, x, base * sy, dashPaint)
        }

        val hours = Array(24) { h ->
            (0..3).mapNotNull { q -> quarters.getOrElse(h * 4 + q) { -1 }.takeIf { it >= 0 } }
        }
        val fillPaint = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
        val strokePaint = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeWidth = 0.6f * strokeScale
            color = withAlpha(outlineInk, if (goalReached) 96 else 56)
        }
        for (h in 0 until 24) {
            val occupied = hours[h]
            occupied.forEachIndexed { level, owner ->
                val x0 = (left + h * cellW + 0.6f) * sx
                val y0 = (base - (level + 1) * step + 0.6f) * sy
                val x1 = (left + (h + 1) * cellW - 0.6f) * sx
                val y1 = (base - level * step - 0.6f) * sy
                val block = if (owner >= 4) outlineInk else palette[owner % palette.size]
                fillPaint.color = withAlpha(block, if (goalReached) 222 else 198)
                c.drawRect(x0, y0, x1, y1, fillPaint)
                if (goalReached) {
                    fillPaint.color = withAlpha(goalBright, 108)
                    c.drawRect(x0, y0, x1, y0 + minOf((y1 - y0) * 0.28f, 2.5f * sy), fillPaint)
                }
                c.drawRect(x0, y0, x1, y1, strokePaint)
            }
        }

        // Peak pixel 4-point star when daily goal reached
        if (goalReached && peakHour != null && peakHour in 0..23 && hours[peakHour].isNotEmpty()) {
            val count = hours[peakHour].size
            val px = (left + (peakHour + 0.5f) * cellW) * sx
            val py = (base - count * step - 8f) * sy
            val u = 2f * strokeScale
            fillPaint.color = if (dark) goalBright else goalInk
            c.drawRect(px - u * 0.5f, py - u * 2f, px + u * 0.5f, py + u * 2f, fillPaint)
            c.drawRect(px - u * 2f, py - u * 0.5f, px + u * 2f, py + u * 0.5f, fillPaint)
        }

        // Stepped silhouette outline
        if (hours.any { it.isNotEmpty() }) {
            val path = Path()
            for (h in 0 until 24) {
                val x = (left + h * cellW) * sx
                val y = (base - hours[h].size * step) * sy
                if (h == 0) path.moveTo(x, y) else path.lineTo(x, y)
                path.lineTo(x + cellW * sx, y)
            }
            val linePaint = Paint().apply {
                isAntiAlias = false
                style = Paint.Style.STROKE
                strokeWidth = (if (goalReached) 1.2f else 0.9f) * strokeScale
                color = withAlpha(outlineInk, 180)
            }
            c.drawPath(path, linePaint)
        }

        // Baseline & ticks
        val axisPaint = Paint().apply {
            isAntiAlias = false
            color = withAlpha(outlineInk, 140)
            strokeWidth = 0.9f * strokeScale
        }
        c.drawLine(left * sx, base * sy, (left + 384f) * sx, base * sy, axisPaint)
        axisPaint.color = withAlpha(muted, 150)
        for (h in 0..24) {
            val x = (left + h * cellW) * sx
            val tick = if (h % 6 == 0) 5.5f else 2.2f
            c.drawLine(x, base * sy, x, (base + tick) * sy, axisPaint)
        }

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 13.5f * strokeScale
            typeface = Typeface.MONOSPACE
        }
        for (h in intArrayOf(0, 6, 12, 18, 24)) {
            labelPaint.textAlign = when (h) {
                0 -> Paint.Align.LEFT
                24 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            c.drawText(h.toString().padStart(2, '0'), (left + h * cellW) * sx, 121f * sy, labelPaint)
        }
        return bmp
    }

    /** 18-week pixel focus heatmap strictly honoring Statistics rules:
     * 0-minute cells stay BLANK, 4-band brand pine green, goal-reached days
     * display the champagne jewel, and weekday rows align cleanly Mon..Sun. */
    fun heatmap(
        levels: IntArray,
        goalMet: BooleanArray,
        dark: Boolean,
        widthPx: Int = 720,
        heightPx: Int = 216,
        festive: BooleanArray = BooleanArray(0),
        todayWeekdayIndex: Int = 6,
    ): Bitmap {
        val cols = 18
        val rows = 7
        val clampedTodayRow = todayWeekdayIndex.coerceIn(0, 6)
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
        val stroke = Paint().apply { isAntiAlias = false; style = Paint.Style.STROKE }

        val bands = if (dark) {
            intArrayOf(0, 0xFF3A6E52.toInt(), 0xFF4A8A62.toInt(), 0xFF5BA671.toInt(), 0xFF87D59C.toInt())
        } else {
            intArrayOf(0, 0xFF77A88E.toInt(), 0xFF569476.toInt(), 0xFF3C7C5E.toInt(), 0xFF256244.toInt())
        }
        val goalJewel = if (dark) 0xFFE8D9AC.toInt() else 0xFFC9B374.toInt()
        val goalBright = if (dark) 0xFFF7F1DE.toInt() else 0xFFFAF6E8.toInt()
        val festiveMark = if (dark) 0xFFE96E5A.toInt() else 0xFFC94538.toInt()
        val todayRing = if (dark) 0xFFEFEEE9.toInt() else 0xFF151715.toInt()
        val blankDot = if (dark) 0x24A7B3AB else 0x24535854

        val pad = 6f
        val gapRatio = 0.28f
        val cellByW = (widthPx - pad * 2f) / (cols + (cols - 1) * gapRatio)
        val cellByH = (heightPx - pad * 2f) / (rows + (rows - 1) * gapRatio)
        val side = floor(minOf(cellByW, cellByH).toDouble()).toFloat().coerceAtLeast(6f)
        val gap = floor((side * gapRatio).toDouble()).toFloat().coerceAtLeast(2f)
        val gridW = cols * side + (cols - 1) * gap
        val gridH = rows * side + (rows - 1) * gap
        val startX = floor(((widthPx - gridW) / 2f).toDouble()).toFloat()
        val startY = floor(((heightPx - gridH) / 2f).toDouble()).toFloat()

        val lastDataIdx = levels.size - 1
        val todaySlot = (cols - 1) * rows + clampedTodayRow
        for (col in 0 until cols) {
            for (row in 0 until rows) {
                val slot = col * rows + row
                val daysAgo = todaySlot - slot
                if (daysAgo < 0) continue // Future days in current week remain cleanly blank
                val idx = lastDataIdx - daysAgo
                val level = if (idx in levels.indices) levels[idx].coerceIn(0, 4) else 0
                val met = if (idx in goalMet.indices) goalMet[idx] else false
                val isFestiveDay = if (idx in festive.indices) festive[idx] else false
                val x = startX + col * (side + gap)
                val y = startY + row * (side + gap)
                if (level > 0) {
                    p.color = bands[level]
                    c.drawRect(x, y, x + side, y + side, p)
                    if (met) {
                        val cap = maxOf(2f, floor((side * 0.24f).toDouble()).toFloat())
                        val jewel = maxOf(3f, floor((side * 0.38f).toDouble()).toFloat())
                        p.color = goalJewel
                        c.drawRect(x, y, x + side, y + cap, p)
                        p.color = goalBright
                        c.drawRect(x + side - jewel, y, x + side, y + jewel, p)
                    }
                } else {
                    val d = maxOf(1.5f, side * 0.09f)
                    val cx = x + side / 2f
                    val cy = y + side / 2f
                    p.color = blankDot
                    c.drawRect(cx - d / 2f, cy - d / 2f, cx + d / 2f, cy + d / 2f, p)
                }
                if (isFestiveDay) {
                    val fSize = maxOf(3f, floor((side * 0.34f).toDouble()).toFloat())
                    p.color = festiveMark
                    c.drawRect(x, y + side - fSize, x + fSize, y + side, p)
                }
                if (daysAgo == 0) {
                    stroke.color = if (met) goalJewel else todayRing
                    stroke.strokeWidth = maxOf(2f, side * 0.11f)
                    val inset = stroke.strokeWidth / 2f + 1.5f
                    c.drawRect(x - inset, y - inset, x + side + inset, y + side + inset, stroke)
                }
            }
        }
        return bmp
    }

    /** Crisp integer-snapped multicolor pixel emblem from HolidayPixels for festive widgets. */
    fun holidayGlyph(emblem: String, sizePx: Int = 36): Bitmap? {
        val glyph = runCatching { com.blockcolc.preview.ui.HolidayPixels.glyph(emblem) }.getOrNull() ?: return null
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
        val cols = glyph.rows.maxOfOrNull { it.length }?.coerceAtLeast(10) ?: 10
        val grid = maxOf(cols + 1, glyph.rows.size + 1, 11)
        val cell = floor(sizePx.toDouble() / grid).toFloat().coerceAtLeast(1f)
        val ox = floor((sizePx - cols * cell) / 2.0).toFloat()
        val oy = floor((sizePx - glyph.rows.size * cell) / 2.0).toFloat()
        glyph.rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch in 'a'..'c') {
                    p.color = glyph.colors[ch - 'a'].toInt()
                    c.drawRect(ox + x * cell, oy + y * cell, ox + (x + 1) * cell, oy + (y + 1) * cell, p)
                }
            }
        }
        return bmp
    }

    /** Compact 4-band + champagne-mark legend matching Statistics page. */
    fun heatmapLegend(dark: Boolean, widthPx: Int = 140, heightPx: Int = 18): Bitmap {
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint().apply { isAntiAlias = false }
        val bands = if (dark) {
            intArrayOf(0xFF3A6E52.toInt(), 0xFF4A8A62.toInt(), 0xFF5BA671.toInt(), 0xFF87D59C.toInt())
        } else {
            intArrayOf(0xFF77A88E.toInt(), 0xFF569476.toInt(), 0xFF3C7C5E.toInt(), 0xFF256244.toInt())
        }
        val side = heightPx.toFloat() * 0.78f
        val gap = side * 0.42f
        val totalW = bands.size * side + (bands.size - 1) * gap
        var x = widthPx - totalW
        val y = (heightPx - side) / 2f
        for (col in bands) {
            p.color = col
            c.drawRect(x, y, x + side, y + side, p)
            x += side + gap
        }
        return bmp
    }

    /** Crisp 12x12 integer-snapped pixel glyphs matching PixelGlyph & PixelSparkleGlyph. */
    fun glyph(kind: String, color: Int, sizePx: Int = 36): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint().apply { isAntiAlias = false; this.color = color }
        val u = sizePx / 12f
        fun px(x: Int, y: Int, w: Int = 1, h: Int = 1, alpha: Int = 255) {
            p.color = withAlpha(color, alpha)
            c.drawRect(x * u, y * u, (x + w) * u, (y + h) * u, p)
        }
        when (kind) {
            "sparkle" -> {
                px(5, 1, 2, 10); px(1, 5, 10, 2); px(4, 4, 4, 4)
                px(2, 2, 1, 1, 160); px(9, 2, 1, 1, 160); px(2, 9, 1, 1, 160); px(9, 9, 1, 1, 160)
            }
            "clock" -> {
                px(4, 1, 4, 1); px(2, 2, 2, 1); px(8, 2, 2, 1)
                px(1, 4, 1, 4); px(10, 4, 1, 4)
                px(2, 9, 2, 1); px(8, 9, 2, 1); px(4, 10, 4, 1)
                px(5, 3, 1, 4); px(6, 6, 3, 1)
            }
            "chart" -> {
                px(1, 7, 2, 4); px(5, 4, 2, 7); px(9, 2, 2, 9)
                px(1, 11, 10, 1)
            }
            "flag" -> {
                px(2, 1, 1, 10); px(3, 2, 7, 1); px(3, 3, 6, 3); px(3, 6, 7, 1)
            }
            "note" -> {
                px(2, 1, 7, 1); px(2, 1, 1, 10); px(9, 3, 1, 8); px(2, 10, 8, 1)
                px(8, 2, 1, 1); px(4, 4, 4, 1); px(4, 6, 4, 1); px(4, 8, 3, 1)
            }
            "calendar" -> {
                px(3, 1, 1, 2); px(8, 1, 1, 2)
                px(1, 2, 10, 1); px(1, 4, 10, 1); px(1, 2, 1, 9); px(10, 2, 1, 9); px(1, 10, 10, 1)
                px(3, 6, 2, 2); px(7, 6, 2, 2)
            }
            "checkbox" -> {
                px(2, 2, 8, 1); px(2, 9, 8, 1); px(2, 2, 1, 8); px(9, 2, 1, 8)
            }
            "house" -> {
                px(5, 1, 2, 1); px(4, 2, 4, 1); px(3, 3, 6, 1); px(2, 4, 8, 1); px(1, 5, 10, 1)
                px(2, 6, 8, 5)
            }
            else -> { // cube
                px(4, 1, 4, 1); px(2, 2, 2, 1); px(8, 2, 2, 1)
                px(1, 3, 1, 6); px(10, 3, 1, 6)
                px(2, 4, 2, 1); px(8, 4, 2, 1); px(4, 5, 4, 1)
                px(5, 6, 2, 5); px(2, 9, 2, 1); px(8, 9, 2, 1); px(4, 10, 4, 1)
            }
        }
        return bmp
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)
}
