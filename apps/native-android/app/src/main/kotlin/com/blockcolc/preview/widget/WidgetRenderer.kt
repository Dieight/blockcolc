package com.blockcolc.preview.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.blockcolc.preview.BlockcolcWidgetRouter
import com.blockcolc.preview.MainActivity
import com.blockcolc.preview.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Unified Gallery-family AppWidget renderer. All 5 widgets share the exact
 * paper/ink surfaces, pine green primary, muted matte champagne gold fulfilled
 * daily-goal state, Fusion Pixel display numerals, and ColorOS/Android 12+
 * adaptive rounded outer corners. */
internal object WidgetRenderer {
    // Synchronized with NativePalette.kt (Direction A · Matte Champagne Gold)
    private const val LIGHT_INK = 0xFF151715.toInt()
    private const val LIGHT_SUB = 0xFF535854.toInt()
    private const val LIGHT_DIV = 0xFFE0DED6.toInt()
    private const val LIGHT_PINE = 0xFF256244.toInt()
    private const val LIGHT_GOLD_INK = 0xFF7D693D.toInt()
    private const val LIGHT_GOLD_BAR = 0xFFA99259.toInt()
    private const val LIGHT_GOLD_HI = 0xFFFAF6E8.toInt()

    private const val DARK_INK = 0xFFEFEEE9.toInt()
    private const val DARK_SUB = 0xFFA7B3AB.toInt()
    private const val DARK_DIV = 0xFF222824.toInt()
    private const val DARK_PINE = 0xFF6FCE96.toInt()
    private const val DARK_GOLD_INK = 0xFFDFD0AA.toInt()
    private const val DARK_GOLD_BAR = 0xFFCBB88C.toInt()
    private const val DARK_GOLD_HI = 0xFFF7F1DE.toInt()

    private val DATE_CN = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
    private val DATE_EN = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)

    fun renderFor(context: Context, provider: Class<*>, s: WidgetSnapshot): RemoteViews = when (provider) {
        GalleryGoalSquareWidgetProvider::class.java -> renderProjectDial(context, s)
        SplitPaperSmokeWidgetProvider::class.java -> renderTodayRhythm(context, s)
        BlueprintHeatmapWidgetProvider::class.java -> renderHeatmap(context, s)
        FrostedNotesWidgetProvider::class.java -> renderNotes(context, s)
        CountdownSteleWidgetProvider::class.java -> renderCountdown(context, s)
        else -> renderTodayRhythm(context, s)
    }

    private fun isDark(context: Context, s: WidgetSnapshot): Boolean = when (s.themeMode) {
        "dark" -> true
        "light" -> false
        else -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun isEn(s: WidgetSnapshot): Boolean = s.language == "en"

    private fun openApp(context: Context, page: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "com.blockcolc.widget.OPEN_$page"
            putExtra(BlockcolcWidgetRouter.EXTRA_TARGET_PAGE, page)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun bindSurface(views: RemoteViews, dark: Boolean, gold: Boolean, frosted: Boolean = false) {
        val bg = when {
            frosted && dark && gold -> R.drawable.widget_bg_frosted_dark_gold
            frosted && dark -> R.drawable.widget_bg_frosted_dark
            frosted && gold -> R.drawable.widget_bg_frosted_light_gold
            frosted -> R.drawable.widget_bg_frosted_light
            dark && gold -> R.drawable.widget_bg_gallery_dark_gold
            dark -> R.drawable.widget_bg_gallery_dark
            gold -> R.drawable.widget_bg_gallery_light_gold
            else -> R.drawable.widget_bg_gallery_light
        }
        views.setInt(android.R.id.background, "setBackgroundResource", bg)
    }

    private fun plaqueDrawable(dark: Boolean, gold: Boolean): Int = when {
        dark && gold -> R.drawable.widget_plaque_dark_gold
        dark -> R.drawable.widget_plaque_dark
        gold -> R.drawable.widget_plaque_light_gold
        else -> R.drawable.widget_plaque_light
    }

    private fun configureChronometer(views: RemoteViews, id: Int, s: WidgetSnapshot): Boolean {
        val now = System.currentTimeMillis()
        val elapsedNow = SystemClock.elapsedRealtime()
        val ext = s.extensionStartedAtMs
        if (ext != null && s.phase == "FOCUS") {
            val base = elapsedNow - (now - ext).coerceAtLeast(0L)
            if (Build.VERSION.SDK_INT >= 24) views.setBoolean(id, "setCountDown", false)
            views.setChronometer(id, base, null, true)
            return true
        }
        val deadline = s.deadlineMs
        if (deadline != null && (s.phase == "FOCUS" || s.phase == "REST") && deadline > now) {
            val base = elapsedNow + (deadline - now)
            if (Build.VERSION.SDK_INT >= 24) views.setBoolean(id, "setCountDown", true)
            views.setChronometer(id, base, null, true)
            return true
        }
        return false
    }

    private fun formatShortDuration(ms: Long, en: Boolean): String {
        val min = (ms / 60_000.0 + 0.5).toLong().coerceAtLeast(0L)
        if (ms in 1..29_999L) return if (en) "<1m" else "<1分"
        val h = min / 60
        val m = min % 60
        return if (en) {
            when {
                h <= 0 -> "${m}m"
                m == 0L -> "${h}h"
                else -> "${h}h ${m}m"
            }
        } else {
            when {
                h <= 0 -> "${m}分"
                m == 0L -> "${h}小时"
                else -> "${h}时${m}分"
            }
        }
    }

    private fun formatClockDuration(ms: Long): String {
        val min = (ms / 60_000L).coerceAtLeast(0L)
        return String.format(Locale.ROOT, "%d:%02d", min / 60, min % 60)
    }

    private fun formatRounds(s: WidgetSnapshot, en: Boolean): String = when {
        s.todayGoalEnabled && s.todayTargetRounds > 0 ->
            if (en) "${s.todayCompletedRounds} / ${s.todayTargetRounds}" else "${s.todayCompletedRounds} / ${s.todayTargetRounds} 轮"
        else ->
            if (en) "${s.todayCompletedRounds} rds" else "${s.todayCompletedRounds} 轮"
    }

    private fun countdownDays(dateStr: String?): Long? {
        if (dateStr.isNullOrBlank()) return null
        val target = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: return null
        return ChronoUnit.DAYS.between(LocalDate.now(), target)
    }

    /** 1. 2x2 Gallery · Project Dot-Matrix Dial */
    private fun renderProjectDial(context: Context, s: WidgetSnapshot): RemoteViews {
        val dark = isDark(context, s)
        val en = isEn(s)
        val gold = s.todayGoalEnabled && s.todayGoalReached
        val ink = if (dark) DARK_INK else LIGHT_INK
        val sub = if (dark) DARK_SUB else LIGHT_SUB
        val track = if (dark) DARK_DIV else LIGHT_DIV
        val accent = if (gold) (if (dark) DARK_GOLD_INK else LIGHT_GOLD_INK) else (if (dark) DARK_PINE else LIGHT_PINE)
        val barFill = if (gold) (if (dark) DARK_GOLD_BAR else LIGHT_GOLD_BAR) else (if (dark) DARK_PINE else LIGHT_PINE)
        val hi = if (dark) DARK_GOLD_HI else LIGHT_GOLD_HI

        val views = RemoteViews(context.packageName, R.layout.widget_gallery_goal_square)
        bindSurface(views, dark, gold)
        views.setOnClickPendingIntent(android.R.id.background, openApp(context, "tasks", 201))

        val awaitingNext = s.activeProjectHabit && s.activeHabitAwaitingBuilding
        val pct = if (awaitingNext) {
            100
        } else if (s.activeProjectHabit && s.habitTarget > 0) {
            ((s.habitCompleted * 100f) / s.habitTarget).toInt().coerceIn(0, 100)
        } else {
            ((s.activeProjectProgress + 50) / 100).coerceIn(0, 100)
        }
        val fraction = pct / 100f
        val title = s.activeProjectTitle?.takeIf { it.isNotBlank() } ?: if (en) "blockcolc" else "方块钟"

        views.setImageViewBitmap(R.id.wg_icon, WidgetGraphics.glyph(if (s.activeProjectHabit) "house" else "cube", accent, 32))
        views.setTextViewText(R.id.wg_title, title)
        views.setTextColor(R.id.wg_title, ink)
        val festiveBmp = s.todayOccasionEmblem?.let { WidgetGraphics.holidayGlyph(it, 28) }
        if (gold) {
            views.setViewVisibility(R.id.wg_sparkle, View.VISIBLE)
            views.setImageViewBitmap(R.id.wg_sparkle, WidgetGraphics.glyph("sparkle", accent, 28))
        } else if (festiveBmp != null) {
            views.setViewVisibility(R.id.wg_sparkle, View.VISIBLE)
            views.setImageViewBitmap(R.id.wg_sparkle, festiveBmp)
        } else {
            views.setViewVisibility(R.id.wg_sparkle, View.GONE)
        }

        views.setImageViewBitmap(R.id.wg_dial, WidgetGraphics.radialDotRing(fraction, barFill, track, gold, hi, 240))

        val live = configureChronometer(views, R.id.wg_chrono, s)
        if (live) {
            views.setViewVisibility(R.id.wg_percent_bmp, View.GONE)
            views.setViewVisibility(R.id.wg_chrono, View.VISIBLE)
            views.setTextColor(R.id.wg_chrono, accent)
            views.setTextViewText(R.id.wg_sub_center, when {
                s.extensionStartedAtMs != null -> if (en) "EXT" else "加时"
                s.phase == "REST" -> if (en) "BREAK" else "休息中"
                else -> if (en) "FOCUS" else "专注中"
            })
        } else {
            views.setViewVisibility(R.id.wg_chrono, View.GONE)
            views.setViewVisibility(R.id.wg_percent_bmp, View.VISIBLE)
            views.setImageViewBitmap(
                R.id.wg_percent_bmp,
                WidgetGraphics.pixelText(context, "$pct%", if (gold) accent else ink, 52f, 64, Paint.Align.CENTER, 120, 200),
            )
            views.setTextViewText(
                R.id.wg_sub_center,
                when {
                    awaitingNext -> if (en) "PICK NEXT" else "选下一栋"
                    s.activeProjectHabit && s.habitTarget > 0 -> "${s.habitCompleted}/${s.habitTarget}"
                    gold -> if (en) "GOAL MET" else "已达标"
                    else -> if (en) "BUILT" else "施工进度"
                },
            )
        }
        views.setTextColor(R.id.wg_sub_center, sub)

        val segTarget = if (s.todayGoalEnabled && s.todayTargetRounds > 0) s.todayTargetRounds else maxOf(4, s.todayCompletedRounds)
        views.setImageViewBitmap(R.id.wg_bar, WidgetGraphics.segmentedBar(s.todayCompletedRounds, segTarget, barFill, track, hi, gold, 280, 10))
        views.setTextViewText(R.id.wg_rounds, formatRounds(s, en))
        views.setTextColor(R.id.wg_rounds, accent)
        views.setTextViewText(R.id.wg_duration, formatShortDuration(s.todayDurationMs, en))
        views.setTextColor(R.id.wg_duration, sub)
        return views
    }

    /** 2. 4x2 Gallery · Today Rhythm & 24h Pixel Skyline */
    private fun renderTodayRhythm(context: Context, s: WidgetSnapshot): RemoteViews {
        val dark = isDark(context, s)
        val en = isEn(s)
        val gold = s.todayGoalEnabled && s.todayGoalReached
        val ink = if (dark) DARK_INK else LIGHT_INK
        val sub = if (dark) DARK_SUB else LIGHT_SUB
        val div = if (dark) DARK_DIV else LIGHT_DIV
        val accent = if (gold) (if (dark) DARK_GOLD_INK else LIGHT_GOLD_INK) else (if (dark) DARK_PINE else LIGHT_PINE)
        val barFill = if (gold) (if (dark) DARK_GOLD_BAR else LIGHT_GOLD_BAR) else (if (dark) DARK_PINE else LIGHT_PINE)
        val hi = if (dark) DARK_GOLD_HI else LIGHT_GOLD_HI

        val views = RemoteViews(context.packageName, R.layout.widget_split_paper_smoke)
        bindSurface(views, dark, gold)
        views.setOnClickPendingIntent(R.id.wr_left, openApp(context, "timer", 202))
        views.setOnClickPendingIntent(R.id.wr_right, openApp(context, "statistics", 203))

        val live = configureChronometer(views, R.id.wr_chrono, s)
        val eyebrow = when {
            live && s.extensionStartedAtMs != null -> if (en) "Extended" else "加时专注"
            live && s.phase == "REST" -> if (en) "Break" else "休息中"
            live -> if (en) "Focus ${s.currentRound}/${maxOf(1, s.totalRounds)}" else "专注 ${s.currentRound}/${maxOf(1, s.totalRounds)}"
            s.phase == "REPORT" -> if (en) "Ready to report" else "待汇报"
            else -> if (en) "Today" else "今日专注"
        }
        views.setImageViewBitmap(R.id.wr_icon, WidgetGraphics.glyph(if (live) "clock" else "chart", accent, 30))
        views.setTextViewText(R.id.wr_eyebrow, eyebrow)
        views.setTextColor(R.id.wr_eyebrow, if (live || gold) accent else sub)

        if (live) {
            views.setViewVisibility(R.id.wr_hero_bmp, View.GONE)
            views.setViewVisibility(R.id.wr_chrono, View.VISIBLE)
            views.setTextColor(R.id.wr_chrono, if (gold) accent else ink)
        } else {
            views.setViewVisibility(R.id.wr_chrono, View.GONE)
            views.setViewVisibility(R.id.wr_hero_bmp, View.VISIBLE)
            views.setImageViewBitmap(
                R.id.wr_hero_bmp,
                WidgetGraphics.pixelText(context, formatShortDuration(s.todayDurationMs, en), if (gold) accent else ink, 54f, 70, Paint.Align.LEFT, 160, 320),
            )
        }

        views.setImageViewBitmap(R.id.wr_goal_glyph, WidgetGraphics.glyph(if (gold) "sparkle" else "flag", accent, 26))
        val roundsLabel = if (gold) {
            if (en) "${formatRounds(s, true)} · Met" else "${formatRounds(s, false)} · 已达标"
        } else formatRounds(s, en)
        views.setTextViewText(R.id.wr_rounds, roundsLabel)
        views.setTextColor(R.id.wr_rounds, accent)

        views.setInt(R.id.wr_h_divider, "setBackgroundColor", div)
        views.setInt(R.id.wr_v_divider, "setBackgroundColor", div)

        val proj = s.activeProjectTitle?.takeIf { it.isNotBlank() } ?: if (en) "No active project" else "暂无进行中任务"
        val pct = when {
            s.activeProjectHabit && s.activeHabitAwaitingBuilding -> if (en) "100% · Pick next" else "100% · 选下一栋"
            s.activeProjectHabit && s.habitTarget > 0 -> "${s.habitCompleted}/${s.habitTarget}"
            else -> "${(s.activeProjectProgress + 50) / 100}%"
        }
        val taskLine = s.activeSubtaskTitle?.takeIf { it.isNotBlank() }?.let { "$it · $pct" } ?: pct
        views.setTextViewText(R.id.wr_project, proj)
        views.setTextColor(R.id.wr_project, ink)
        views.setTextViewText(R.id.wr_subtask, taskLine)
        views.setTextColor(R.id.wr_subtask, sub)

        val peak = s.peakHour()
        views.setTextColor(R.id.wr_axis_label, sub)
        views.setTextViewText(
            R.id.wr_peak,
            peak?.let { String.format(Locale.ROOT, if (en) "PEAK %02d:00" else "高峰 %02d:00", it) } ?: "",
        )
        views.setTextColor(R.id.wr_peak, accent)

        views.setImageViewBitmap(R.id.wr_skyline, WidgetGraphics.todaySkyline(s.todayQuarters, peak, dark, gold, 440, 158))
        val segTarget = if (s.todayGoalEnabled && s.todayTargetRounds > 0) s.todayTargetRounds else maxOf(6, s.todayCompletedRounds)
        views.setImageViewBitmap(R.id.wr_bar, WidgetGraphics.segmentedBar(s.todayCompletedRounds, segTarget, barFill, div, hi, gold, 360, 8))
        return views
    }

    /** 3. 4x2 Gallery · 18-Week Pixel Focus Heatmap */
    private fun renderHeatmap(context: Context, s: WidgetSnapshot): RemoteViews {
        val dark = isDark(context, s)
        val en = isEn(s)
        val gold = s.todayGoalEnabled && s.todayGoalReached
        val ink = if (dark) DARK_INK else LIGHT_INK
        val sub = if (dark) DARK_SUB else LIGHT_SUB
        val div = if (dark) DARK_DIV else LIGHT_DIV
        val accent = if (gold) (if (dark) DARK_GOLD_INK else LIGHT_GOLD_INK) else (if (dark) DARK_PINE else LIGHT_PINE)

        val views = RemoteViews(context.packageName, R.layout.widget_blueprint_heatmap)
        bindSurface(views, dark, gold)
        views.setOnClickPendingIntent(android.R.id.background, openApp(context, "statistics", 204))

        views.setImageViewBitmap(R.id.wh_icon, WidgetGraphics.glyph("chart", accent, 30))
        views.setTextViewText(R.id.wh_title, if (en) "Focus Heatmap · 18w" else "专注热力图 · 18周")
        views.setTextColor(R.id.wh_title, ink)

        val dateObj = runCatching { LocalDate.parse(s.todayDate) }.getOrDefault(LocalDate.now())
        val dateText = dateObj.format(if (en) DATE_EN else DATE_CN)
        val festiveBmp = s.todayOccasionEmblem?.let { WidgetGraphics.holidayGlyph(it, 24) }
        val festiveTint = if (dark) 0xFFE8B66C.toInt() else 0xFFB84336.toInt()
        views.setInt(R.id.wh_seal, "setBackgroundResource", plaqueDrawable(dark, gold))
        if (gold) {
            views.setViewVisibility(R.id.wh_seal_icon, View.VISIBLE)
            views.setImageViewBitmap(R.id.wh_seal_icon, festiveBmp ?: WidgetGraphics.glyph("sparkle", accent, 24))
            views.setTextViewText(R.id.wh_date, if (en) "Goal met" else "今日已达标")
            views.setTextColor(R.id.wh_date, accent)
        } else if (festiveBmp != null && !s.todayOccasionName.isNullOrBlank()) {
            views.setViewVisibility(R.id.wh_seal_icon, View.VISIBLE)
            views.setImageViewBitmap(R.id.wh_seal_icon, festiveBmp)
            val occTitle = com.blockcolc.presentation.UiResources.load().text(if (en) "en" else "zh-CN", s.todayOccasionName)
            views.setTextViewText(R.id.wh_date, occTitle)
            views.setTextColor(R.id.wh_date, festiveTint)
        } else {
            views.setViewVisibility(R.id.wh_seal_icon, View.GONE)
            views.setTextViewText(R.id.wh_date, dateText)
            views.setTextColor(R.id.wh_date, sub)
        }

        val todayWeekdayIndex = (dateObj.dayOfWeek.value - 1).coerceIn(0, 6)
        views.setImageViewBitmap(R.id.wh_grid, WidgetGraphics.heatmap(s.heatmapLevels, s.heatmapGoalMet, dark, 680, 196, s.heatmapFestive, todayWeekdayIndex))
        views.setInt(R.id.wh_divider, "setBackgroundColor", div)

        val todayStr = formatShortDuration(s.todayDurationMs, en)
        val summary = if (en) {
            "Today $todayStr  ·  ${s.heatmapActiveDays}d active  ·  ${s.monumentCount} built"
        } else {
            "今日 $todayStr  ·  活跃 ${s.heatmapActiveDays} 天  ·  落成 ${s.monumentCount} 座"
        }
        views.setTextViewText(R.id.wh_summary, summary)
        views.setTextColor(R.id.wh_summary, sub)
        views.setImageViewBitmap(R.id.wh_legend, WidgetGraphics.heatmapLegend(dark, 128, 16))
        return views
    }

    /** 4. 4x2 Gallery · Notes & Build Checklist */
    private fun renderNotes(context: Context, s: WidgetSnapshot): RemoteViews {
        val dark = isDark(context, s)
        val en = isEn(s)
        val gold = s.todayGoalEnabled && s.todayGoalReached
        val ink = if (dark) DARK_INK else LIGHT_INK
        val sub = if (dark) DARK_SUB else LIGHT_SUB
        val div = if (dark) DARK_DIV else LIGHT_DIV
        val accent = if (gold) (if (dark) DARK_GOLD_INK else LIGHT_GOLD_INK) else (if (dark) DARK_PINE else LIGHT_PINE)

        val views = RemoteViews(context.packageName, R.layout.widget_frosted_notes)
        bindSurface(views, dark, gold, frosted = true)
        views.setOnClickPendingIntent(android.R.id.background, openApp(context, "tasks", 205))

        val showNotes = s.notesEnabled && s.activeNotes.isNotEmpty()
        views.setImageViewBitmap(R.id.wn_icon, WidgetGraphics.glyph(if (showNotes) "note" else "flag", accent, 30))
        views.setTextViewText(
            R.id.wn_title,
            when {
                showNotes -> if (en) "Quick Notes" else "简易便签"
                s.activeProjectTitle != null -> s.activeProjectTitle
                else -> if (en) "Checklist" else "施工清单"
            },
        )
        views.setTextColor(R.id.wn_title, ink)
        val totalCount = if (showNotes) s.activeNotesTotal else s.topSubtasks.size
        views.setTextViewText(R.id.wn_count, if (totalCount > 0) "$totalCount" else "")
        views.setTextColor(R.id.wn_count, accent)
        views.setTextViewText(R.id.wn_meta, "${formatShortDuration(s.todayDurationMs, en)} · ${formatRounds(s, en)}")
        views.setTextColor(R.id.wn_meta, if (gold) accent else sub)

        views.setInt(R.id.wn_div_top, "setBackgroundColor", div)
        views.setInt(R.id.wn_div_1, "setBackgroundColor", div)
        views.setInt(R.id.wn_div_2, "setBackgroundColor", div)

        val rowIds = intArrayOf(R.id.wn_row_0, R.id.wn_row_1, R.id.wn_row_2)
        val markIds = intArrayOf(R.id.wn_mark_0, R.id.wn_mark_1, R.id.wn_mark_2)
        val textIds = intArrayOf(R.id.wn_text_0, R.id.wn_text_1, R.id.wn_text_2)
        val pctIds = intArrayOf(R.id.wn_pct_0, R.id.wn_pct_1, R.id.wn_pct_2)
        val divIds = intArrayOf(R.id.wn_div_1, R.id.wn_div_2)

        val items: List<Pair<String, String?>> = if (showNotes) {
            s.activeNotes.take(3).map { it to null }
        } else {
            s.topSubtasks.take(3).map { it.title to "${it.progressPercent}%" }
        }

        if (items.isEmpty()) {
            views.setViewVisibility(R.id.wn_list, View.GONE)
            views.setViewVisibility(R.id.wn_empty, View.VISIBLE)
            views.setTextViewText(R.id.wn_empty, if (en) "All clear — tap to add" else "暂无待办，轻点记录")
            views.setTextColor(R.id.wn_empty, sub)
        } else {
            views.setViewVisibility(R.id.wn_empty, View.GONE)
            views.setViewVisibility(R.id.wn_list, View.VISIBLE)
            for (i in 0 until 3) {
                val entry = items.getOrNull(i)
                if (entry == null) {
                    views.setViewVisibility(rowIds[i], View.GONE)
                    if (i > 0) views.setViewVisibility(divIds[i - 1], View.GONE)
                } else {
                    views.setViewVisibility(rowIds[i], View.VISIBLE)
                    if (i > 0) views.setViewVisibility(divIds[i - 1], View.VISIBLE)
                    val markBmp = if (showNotes) {
                        WidgetGraphics.glyph("checkbox", if (i == 0) accent else sub, 28)
                    } else {
                        val ord = s.topSubtasks.getOrNull(i)?.ordinal ?: (i + 1)
                        WidgetGraphics.pixelText(context, String.format(Locale.ROOT, "%02d", ord), if (i == 0) accent else sub, 24f, 30, Paint.Align.LEFT, 36, 44)
                    }
                    views.setImageViewBitmap(markIds[i], markBmp)
                    views.setTextViewText(textIds[i], entry.first)
                    views.setTextColor(textIds[i], ink)
                    if (entry.second != null) {
                        views.setViewVisibility(pctIds[i], View.VISIBLE)
                        views.setTextViewText(pctIds[i], entry.second)
                        views.setTextColor(pctIds[i], if (i == 0) accent else sub)
                    } else {
                        views.setViewVisibility(pctIds[i], View.GONE)
                    }
                }
            }
        }
        return views
    }

    /** 5. 4x1 Gallery · Countdown & Live Focus Nameplate */
    private fun renderCountdown(context: Context, s: WidgetSnapshot): RemoteViews {
        val dark = isDark(context, s)
        val en = isEn(s)
        val gold = s.todayGoalEnabled && s.todayGoalReached
        val ink = if (dark) DARK_INK else LIGHT_INK
        val sub = if (dark) DARK_SUB else LIGHT_SUB
        val accent = if (gold) (if (dark) DARK_GOLD_INK else LIGHT_GOLD_INK) else (if (dark) DARK_PINE else LIGHT_PINE)

        val views = RemoteViews(context.packageName, R.layout.widget_countdown_stele)
        bindSurface(views, dark, gold)
        views.setOnClickPendingIntent(android.R.id.background, openApp(context, "timer", 206))
        views.setInt(R.id.wc_plaque, "setBackgroundResource", plaqueDrawable(dark, gold))

        val live = configureChronometer(views, R.id.wc_chrono, s)
        if (live) {
            views.setImageViewBitmap(R.id.wc_icon, WidgetGraphics.glyph("clock", accent, 38))
            views.setTextViewText(R.id.wc_title, s.activeProjectTitle ?: if (en) "Focusing" else "专注中")
            val phaseLabel = when {
                s.extensionStartedAtMs != null -> if (en) "Extended focus" else "加时专注"
                s.phase == "REST" -> if (en) "Break" else "休息中"
                else -> if (en) "Round ${s.currentRound}/${maxOf(1, s.totalRounds)}" else "第 ${s.currentRound}/${maxOf(1, s.totalRounds)} 轮"
            }
            views.setTextViewText(R.id.wc_sub, s.activeSubtaskTitle?.let { "$phaseLabel · $it" } ?: phaseLabel)
            views.setViewVisibility(R.id.wc_value_bmp, View.GONE)
            views.setViewVisibility(R.id.wc_unit, View.GONE)
            views.setViewVisibility(R.id.wc_chrono, View.VISIBLE)
            views.setTextColor(R.id.wc_chrono, accent)
        } else {
            views.setViewVisibility(R.id.wc_chrono, View.GONE)
            views.setViewVisibility(R.id.wc_value_bmp, View.VISIBLE)
            val days = countdownDays(s.countdownDate)
            val todayPart = formatShortDuration(s.todayDurationMs, en)
            if (days != null && s.countdownDate != null) {
                views.setImageViewBitmap(R.id.wc_icon, WidgetGraphics.glyph(if (gold) "sparkle" else "calendar", accent, 38))
                val label = s.countdownTitle?.takeIf { it.isNotBlank() } ?: if (en) "Countdown" else "日期倒计时"
                views.setTextViewText(R.id.wc_title, label)
                val dueSuffix = if (days <= 0L) (if (en) " · Settle" else " · 可结算") else ""
                views.setTextViewText(R.id.wc_sub, "${s.countdownDate.replace('-', '.')}  ·  $todayPart$dueSuffix")
                val numText = when {
                    days > 0L -> "$days"
                    days == 0L -> if (en) "TODAY" else "今天"
                    else -> "+${-days}"
                }
                val unitText = if (days == 0L) "" else if (en) "d" else "天"
                views.setImageViewBitmap(
                    R.id.wc_value_bmp,
                    WidgetGraphics.pixelText(context, numText, if (gold || days <= 0L) accent else ink, 38f, 48, Paint.Align.CENTER, 32, 160),
                )
                views.setViewVisibility(R.id.wc_unit, if (unitText.isEmpty()) View.GONE else View.VISIBLE)
                views.setTextViewText(R.id.wc_unit, unitText)
            } else {
                val festiveBmp = s.todayOccasionEmblem?.let { WidgetGraphics.holidayGlyph(it, 38) }
                views.setImageViewBitmap(R.id.wc_icon, festiveBmp ?: WidgetGraphics.glyph(if (gold) "sparkle" else "house", accent, 38))
                val occTitle = s.todayOccasionName?.let { com.blockcolc.presentation.UiResources.load().text(if (en) "en" else "zh-CN", it) }
                views.setTextViewText(R.id.wc_title, s.activeProjectTitle ?: occTitle ?: if (en) "blockcolc" else "方块钟")
                val tail = when {
                    gold -> if (en) "Goal reached" else "今日已达标"
                    occTitle != null -> occTitle
                    else -> if (en) "Tap to focus" else "轻点开始专注"
                }
                views.setTextViewText(R.id.wc_sub, "${formatRounds(s, en)}  ·  $tail")
                views.setImageViewBitmap(
                    R.id.wc_value_bmp,
                    WidgetGraphics.pixelText(context, formatClockDuration(s.todayDurationMs), accent, 36f, 48, Paint.Align.CENTER, 64, 160),
                )
                views.setViewVisibility(R.id.wc_unit, View.GONE)
            }
            views.setTextColor(R.id.wc_unit, sub)
        }
        views.setTextColor(R.id.wc_title, ink)
        views.setTextColor(R.id.wc_sub, sub)
        return views
    }
}
