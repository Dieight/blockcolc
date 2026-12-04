package com.blockcolc.preview.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.floor
import kotlin.math.roundToInt

/** Compact, integer-snapped Canvas bitmap primitives for Android RemoteViews.
 * Each bitmap stays intentionally lightweight (< 32 KB) so Binder transactions
 * remain fast and well below OEM launcher limits. */
internal object WidgetGraphics {

    private val SPARKLE_12 = listOf(
        "000000000000",
        "000001100000",
        "001001100100",
        "000001100000",
        "000011110000",
        "011111111110",
        "011111111110",
        "000011110000",
        "000001100000",
        "001001100100",
        "000001100000",
        "000000000000",
    )

    private val FALLBACK_GLYPHS = mapOf(
        "clock" to listOf(
            "000111111000",
            "001000000100",
            "010001100010",
            "100001100001",
            "100001100001",
            "100001111001",
            "100000000001",
            "100000000001",
            "010000000010",
            "001000000100",
            "000111111000",
            "000000000000",
        ),
        "flag" to listOf(
            "001000000000",
            "001111111100",
            "001111111000",
            "001111110000",
            "001111111000",
            "001111111100",
            "001000000000",
            "001000000000",
            "001000000000",
            "001000000000",
            "011100000000",
            "000000000000",
        ),
        "cube" to listOf(
            "000011110000",
            "001111111100",
            "011100001110",
            "110011110011",
            "101001100101",
            "100101101001",
            "100011110001",
            "100001100001",
            "011001100110",
            "000111111000",
            "000001100000",
            "000000000000",
        ),
        "target" to listOf(
            "000111111000",
            "001000000100",
            "010011110010",
            "100100001001",
            "101001100101",
            "101001100101",
            "100100001001",
            "010011110010",
            "001000000100",
            "000111111000",
            "000000000000",
            "000000000000",
        ),
        "note" to listOf(
            "011111111000",
            "010000001100",
            "010111101010",
            "010000001110",
            "010111111010",
            "010000000010",
            "010111110010",
            "010000000010",
            "010111000010",
            "010000000010",
            "011111111110",
            "000000000000",
        ),
        "chart" to listOf(
            "000000000000",
            "000000001100",
            "000000001100",
            "000001101100",
            "000001101100",
            "001101101100",
            "001101101100",
            "001101101100",
            "001101101100",
            "111111111111",
            "000000000000",
            "000000000000",
        ),
        "calendar" to listOf(
            "001000000100",
            "011111111110",
            "010000000010",
            "011111111110",
            "010110110010",
            "010110110010",
            "010000000010",
            "010110110010",
            "010110110010",
            "010000000010",
            "011111111110",
            "000000000000",
        ),
        "sparkle" to SPARKLE_12,
    )

    fun glyph(name: String, color: Int, sizePx: Int = 36, externalRows: List<String>? = null): Bitmap {
        val side = sizePx.coerceIn(12, 72)
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val rows = externalRows ?: FALLBACK_GLYPHS[name] ?: SPARKLE_12
        val unit = floor(side / 12f).coerceAtLeast(1f)
        val ox = ((side - unit * 12f) / 2f).roundToInt().toFloat()
        val oy = ((side - unit * 12f) / 2f).roundToInt().toFloat()
        val paint = Paint().apply {
            this.color = color
            isAntiAlias = false
            style = Paint.Style.FILL
        }
        for (y in rows.indices.take(12)) {
            val row = rows[y]
            for (x in row.indices.take(12)) {
                if (row[x] == '1') {
                    canvas.drawRect(ox + x * unit, oy + y * unit, ox + (x + 1) * unit, oy + (y + 1) * unit, paint)
                }
            }
        }
        return bmp
    }

    fun segmentedBar(
        fraction: Float,
        segments: Int,
        fillColor: Int,
        trackColor: Int,
        topHighlightColor: Int? = null,
        widthPx: Int = 320,
        heightPx: Int = 10,
        gapPx: Int = 4,
    ): Bitmap {
        val w = widthPx.coerceIn(48, 480)
        val h = heightPx.coerceIn(4, 24)
        val count = segments.coerceIn(1, 24)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val gap = gapPx.toFloat().coerceAtMost((w / count.toFloat()) * 0.4f)
        val segW = ((w - gap * (count - 1)) / count).coerceAtLeast(1f)
        val filled = fraction.coerceIn(0f, 1f) * count
        val trackPaint = Paint().apply { color = trackColor; isAntiAlias = false }
        val fillPaint = Paint().apply { color = fillColor; isAntiAlias = false }
        val hiPaint = topHighlightColor?.let { Paint().apply { color = it; isAntiAlias = false } }
        val hiH = (h * 0.36f).coerceAtLeast(1f)
        for (i in 0 until count) {
            val left = i * (segW + gap)
            canvas.drawRect(left, 0f, left + segW, h.toFloat(), trackPaint)
            val part = (filled - i).coerceIn(0f, 1f)
            if (part > 0f) {
                val right = left + segW * part
                canvas.drawRect(left, 0f, right, h.toFloat(), fillPaint)
                if (hiPaint != null) {
                    canvas.drawRect(left, 0f, right, hiH, hiPaint)
                }
            }
        }
        return bmp
    }

    /** Authentic 24-hour 15-minute stacked pixel skyline chart echoing NativeTodayFocusPanel. */
    fun miniTimeline(
        quarters96: IntArray,
        goalReached: Boolean,
        palette: IntArray,
        unallocatedColor: Int,
        outlineColor: Int,
        axisColor: Int,
        starColor: Int,
        highlightTopColor: Int?,
        widthPx: Int = 320,
        heightPx: Int = 92,
    ): Bitmap {
        val w = widthPx.coerceIn(120, 420)
        val h = heightPx.coerceIn(48, 140)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val padX = 4f
        val topPad = 14f
        val bottomPad = 12f
        val chartW = w - padX * 2f
        val colW = chartW / 24f
        val baseY = h - bottomPad
        val stepH = (baseY - topPad) / 4f

        val dashPaint = Paint().apply {
            color = axisColor
            alpha = 90
            strokeWidth = 1f
            style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(4f, 5f), 0f)
        }
        for (hour in intArrayOf(6, 12, 18)) {
            val x = padX + hour * colW
            canvas.drawLine(x, topPad, x, baseY, dashPaint)
        }

        val occupied = Array(24) { hour ->
            val list = IntArray(4)
            var n = 0
            for (q in 0 until 4) {
                val owner = quarters96.getOrElse(hour * 4 + q) { -1 }
                if (owner >= 0) list[n++] = owner
            }
            list.copyOf(n)
        }
        val fillPaint = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
        val hiPaint = highlightTopColor?.let { Paint().apply { color = it; isAntiAlias = false } }
        val strokePaint = Paint().apply {
            color = outlineColor
            alpha = if (goalReached) 110 else 72
            strokeWidth = 1f
            style = Paint.Style.STROKE
        }
        var peakHour = -1
        var peakCount = 0
        for (hour in 0 until 24) {
            val owners = occupied[hour]
            if (owners.size > peakCount) {
                peakCount = owners.size
                peakHour = hour
            }
            val left = padX + hour * colW + 1f
            val right = padX + (hour + 1) * colW - 1f
            for (level in owners.indices) {
                val owner = owners[level]
                val top = baseY - (level + 1) * stepH + 1f
                val bottom = baseY - level * stepH - 1f
                fillPaint.color = if (owner == 4) unallocatedColor else palette[owner % palette.size]
                fillPaint.alpha = if (goalReached) 224 else 208
                canvas.drawRect(left, top, right, bottom, fillPaint)
                if (goalReached && hiPaint != null) {
                    canvas.drawRect(left, top, right, top + ((bottom - top) * 0.28f).coerceAtLeast(1.5f), hiPaint)
                }
                canvas.drawRect(left, top, right, bottom, strokePaint)
            }
        }

        // Skyline silhouette path
        if (peakCount > 0) {
            val path = Path()
            for (hour in 0 until 24) {
                val x = padX + hour * colW
                val y = baseY - occupied[hour].size * stepH
                if (hour == 0) path.moveTo(x, y) else path.lineTo(x, y)
                path.lineTo(x + colW, y)
            }
            val linePaint = Paint().apply {
                color = outlineColor
                alpha = if (goalReached) 215 else 180
                strokeWidth = if (goalReached) 2f else 1.5f
                style = Paint.Style.STROKE
                isAntiAlias = false
            }
            canvas.drawPath(path, linePaint)
        }

        // Peak hour pixel sparkle when daily goal reached
        if (goalReached && peakHour >= 0) {
            val cx = padX + (peakHour + 0.5f) * colW
            val cy = (baseY - peakCount * stepH - 6f).coerceAtLeast(4f)
            val u = 2f
            val starPaint = Paint().apply { color = starColor; isAntiAlias = false }
            canvas.drawRect(cx - u * 0.5f, cy - u * 2f, cx + u * 0.5f, cy + u * 2f, starPaint)
            canvas.drawRect(cx - u * 2f, cy - u * 0.5f, cx + u * 2f, cy + u * 0.5f, starPaint)
        }

        // Baseline & tick marks
        val axisPaint = Paint().apply { color = axisColor; alpha = 180; strokeWidth = 1.2f }
        canvas.drawLine(padX, baseY, w - padX, baseY, axisPaint)
        for (hour in 0..24) {
            val x = padX + hour * colW
            val tick = if (hour % 6 == 0) 6f else 3f
            canvas.drawLine(x, baseY, x, baseY + tick, axisPaint)
        }
        return bmp
    }

    /** 18-week (126-day) crisp pixel focus heatmap echoing NativeStatisticsPage. */
    fun miniHeatmap(
        levels: IntArray,
        goalMet: BooleanArray,
        bandColors: IntArray,
        goldDotColor: Int,
        todayRingColor: Int,
        widthPx: Int = 396,
        heightPx: Int = 116,
    ): Bitmap {
        val cols = WidgetSnapshot.HEATMAP_WEEKS
        val rows = 7
        val total = cols * rows
        val w = widthPx.coerceIn(180, 480)
        val h = heightPx.coerceIn(64, 160)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val gap = 4f
        val cellW = (w - gap * (cols - 1)) / cols
        val cellH = (h - gap * (rows - 1)) / rows
        val cell = floor(minOf(cellW, cellH)).coerceAtLeast(4f)
        val totalW = cell * cols + gap * (cols - 1)
        val totalH = cell * rows + gap * (rows - 1)
        val ox = ((w - totalW) / 2f).roundToInt().toFloat()
        val oy = ((h - totalH) / 2f).roundToInt().toFloat()

        val fillPaint = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
        val goldPaint = Paint().apply { color = goldDotColor; isAntiAlias = false; style = Paint.Style.FILL }
        val ringPaint = Paint().apply {
            color = todayRingColor
            strokeWidth = 2f
            style = Paint.Style.STROKE
            isAntiAlias = false
        }
        val dot = (cell * 0.30f).coerceAtLeast(2f).roundToInt().toFloat()
        for (idx in 0 until total) {
            val col = idx / rows
            val row = idx % rows
            val left = ox + col * (cell + gap)
            val top = oy + row * (cell + gap)
            val level = levels.getOrElse(idx) { 0 }.coerceIn(0, 4)
            fillPaint.color = bandColors[level]
            canvas.drawRect(left, top, left + cell, top + cell, fillPaint)
            if (goalMet.getOrElse(idx) { false }) {
                val dl = left + ((cell - dot) / 2f).roundToInt()
                val dt = top + ((cell - dot) / 2f).roundToInt()
                canvas.drawRect(dl, dt, dl + dot, dt + dot, goldPaint)
            }
            if (idx == total - 1) {
                canvas.drawRect(left + 1f, top + 1f, left + cell - 1f, top + cell - 1f, ringPaint)
            }
        }
        return bmp
    }

    /** Subtle architectural dot-grid canvas with 4-corner Gallery framing brackets. */
    fun blueprintBackdrop(
        dotColor: Int,
        bracketColor: Int,
        widthPx: Int = 360,
        heightPx: Int = 180,
        stepPx: Int = 18,
    ): Bitmap {
        val w = widthPx.coerceIn(120, 420)
        val h = heightPx.coerceIn(72, 240)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val dotPaint = Paint().apply { color = dotColor; isAntiAlias = false }
        val step = stepPx.coerceAtLeast(8)
        var y = step / 2
        while (y < h) {
            var x = step / 2
            while (x < w) {
                canvas.drawRect(x.toFloat(), y.toFloat(), x + 2f, y + 2f, dotPaint)
                x += step
            }
            y += step
        }
        drawCornerBrackets(canvas, w.toFloat(), h.toFloat(), bracketColor, len = 12f, thick = 3f, inset = 2f)
        return bmp
    }

    fun cornerBrackets(bracketColor: Int, widthPx: Int = 200, heightPx: Int = 200): Bitmap {
        val w = widthPx.coerceIn(64, 320)
        val h = heightPx.coerceIn(64, 320)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawCornerBrackets(canvas, w.toFloat(), h.toFloat(), bracketColor, len = 12f, thick = 3f, inset = 2f)
        return bmp
    }

    private fun drawCornerBrackets(
        canvas: Canvas,
        w: Float,
        h: Float,
        color: Int,
        len: Float,
        thick: Float,
        inset: Float,
    ) {
        val p = Paint().apply { this.color = color; isAntiAlias = false }
        canvas.drawRect(inset, inset, inset + len, inset + thick, p)
        canvas.drawRect(inset, inset, inset + thick, inset + len, p)
        canvas.drawRect(w - inset - len, inset, w - inset, inset + thick, p)
        canvas.drawRect(w - inset - thick, inset, w - inset, inset + len, p)
        canvas.drawRect(inset, h - inset - thick, inset + len, h - inset, p)
        canvas.drawRect(inset, h - inset - len, inset + thick, h - inset, p)
        canvas.drawRect(w - inset - len, h - inset - thick, w - inset, h - inset, p)
        canvas.drawRect(w - inset - thick, h - inset - len, w - inset, h - inset, p)
    }
}
