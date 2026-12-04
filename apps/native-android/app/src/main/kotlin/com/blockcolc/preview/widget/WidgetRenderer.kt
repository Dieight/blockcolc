package com.blockcolc.preview.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.blockcolc.preview.MainActivity
import com.blockcolc.preview.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Renders the 6 distinct Blockcolc home-screen AppWidgets from one read-only WidgetSnapshot.
 * Reuses the exact Gallery palette (matte warm paper, obsidian charcoal, pine green,
 * and muted matte champagne gold for fulfilled daily goals). */
internal object WidgetRenderer {
    // Palette tokens synchronized with NativePalette.kt
    private const val PAPER_LIGHT_INK = 0xFF151715.toInt()
    private const val PAPER_LIGHT_SUB = 0xFF535854.toInt()
    private const val PAPER_LIGHT_PINE = 0xFF256244.toInt()
    private const val PAPER_LIGHT_TRACK = 0xFFE0DED6.toInt()
    private const val PAPER_LIGHT_GOLD = 0xFF7D693D.toInt()
    private const val PAPER_LIGHT_GOLD_BAR = 0xFFA99259.toInt()
    private const val PAPER_LIGHT_GOLD_HI = 0xFFFAF6E8.toInt()

    private const val DARK_INK = 0xFFEFEEE9.toInt()
    private const val DARK_SUB = 0xFFA7B3AB.toInt()
    private const val DARK_PINE = 0xFF6FCE96.toInt()
    private const val DARK_TRACK = 0xFF28302B.toInt()
    private const val DARK_GOLD = 0xFFDFD0AA.toInt()
    private const val DARK_GOLD_BAR = 0xFFCBB88C.toInt()
    private const val DARK_GOLD_HI = 0xFFF7F1DE.toInt()
    private const val DARK_GOLD_DOT = 0xFFE8D9AC.toInt()

    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    fun renderFor(context: Context, provider: Class<*>, s: WidgetSnapshot): RemoteViews = when (provider) {
        SplitGlassFocusWidgetProvider::class.java -> renderSplitGlassFocus(context, s)
        SplitPaperSmokeWidgetProvider::class.java -> renderSplitPaperSmoke(context, s)
        BlueprintHeatmapWidgetProvider::class.java -> renderBlueprintHeatmap(context, s)
        GalleryGoalSquareWidgetProvider::class.java -> renderGalleryGoalSquare(context, s)
        FrostedNotesWidgetProvider::class.java -> renderFrostedNotes(context, s)
        CountdownSteleWidgetProvider::class.java -> renderCountdownStele(context, s)
        else -> renderSplitGlassFocus(context, s)
    }

    private fun isDark(context: Context, s: WidgetSnapshot): Boolean = when (s.themeMode) {
        "dark" -> true
        "light" -> false
        else -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun isEn(s: WidgetSnapshot): Boolean = s.language == "en"
    private fun tr(s: WidgetSnapshot, zh: String, en: String): String = if (isEn(s)) en else zh

    private fun openAppIntent(context: Context, page: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("blockcolc_widget_page", page)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun compactDuration(ms: Long, en: Boolean): String {
        val min = (ms / 60_000L).coerceAtLeast(0L)
        return when {
            ms in 1L..59_999L -> if (en) "<1m" else "<1分"
            min < 60L -> if (en) "${min}m" else "${min}分钟"
            min % 60L == 0L -> if (en) "${min / 60}h" else "${min / 60}小时"
            else -> if (en) "${min / 60}h ${min % 60}m" else "${min / 60}时${min % 60}分"
        }
    }

    private fun shortDate(s: WidgetSnapshot): String {
        val d = s.todayDate.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
        return if (isEn(s)) {
            val mon = d.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH).uppercase(Locale.ROOT)
            "$mon ${d.dayOfMonth}"
        } else {
            "${d.monthValue}月${d.dayOfMonth}日"
        }
    }

    private fun countdownInfo(s: WidgetSnapshot): Triple<String, String, Long>? {
        val raw = s.countdownDate ?: return null
        val target = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return null
        val today = LocalDate.now()
        val days = ChronoUnit.DAYS.between(today, target)
        val label = s.countdownTitle?.takeIf { it.isNotBlank() } ?: tr(s, "目标日", "Target day")
        val badge = when {
            days == 0L -> tr(s, "就是今天", "TODAY")
            days > 0L -> if (isEn(s)) "${days}d" else "${days} 天"
            else -> if (isEn(s)) "+${-days}d" else "已过 ${-days} 天"
        }
        return Triple(label, badge, days)
    }

    private fun bindLiveTimer(
        rv: RemoteViews,
        chronoId: Int,
        staticId: Int,
        s: WidgetSnapshot,
        fallbackText: String,
    ): Boolean {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        if (s.phase == "FOCUS" && s.extensionStartedAtMs != null) {
            val base = elapsed - (now - s.extensionStartedAtMs).coerceAtLeast(0L)
            if (Build.VERSION.SDK_INT >= 24) rv.setChronometerCountDown(chronoId, false)
            rv.setChronometer(chronoId, base, "+%s", true)
            rv.setViewVisibility(chronoId, View.VISIBLE)
            rv.setViewVisibility(staticId, View.GONE)
            return true
        }
        val deadline = s.deadlineMs
        if ((s.phase == "FOCUS" || s.phase == "REST") && deadline != null && deadline > now + 1000L) {
            if (Build.VERSION.SDK_INT >= 24) {
                val base = elapsed + (deadline - now)
                rv.setChronometerCountDown(chronoId, true)
                rv.setChronometer(chronoId, base, "%s", true)
                rv.setViewVisibility(chronoId, View.VISIBLE)
                rv.setViewVisibility(staticId, View.GONE)
                return true
            }
            val endText = Instant.ofEpochMilli(deadline).atZone(ZoneId.systemDefault()).format(TIME_FMT)
            rv.setTextViewText(staticId, endText)
            rv.setViewVisibility(chronoId, View.GONE)
            rv.setViewVisibility(staticId, View.VISIBLE)
            return true
        }
        rv.setChronometer(chronoId, elapsed, "%s", false)
        rv.setTextViewText(staticId, fallbackText)
        rv.setViewVisibility(chronoId, View.GONE)
        rv.setViewVisibility(staticId, View.VISIBLE)
        return false
    }

    private fun phaseLabel(s: WidgetSnapshot): String = when (s.phase) {
        "FOCUS" -> if (s.extensionStartedAtMs != null) tr(s, "加时专注", "OVERTIME") else tr(s, "专注中", "FOCUSING")
        "REST" -> tr(s, "休息中", "BREAK")
        "WAITING" -> tr(s, "待续轮", "READY")
        "REPORT" -> tr(s, "待汇报", "REPORT")
        "PREPARED" -> tr(s, "已安排", "PLANNED")
        else -> if (s.todayGoalReached) tr(s, "今日已达标", "GOAL MET") else tr(s, "今日专注", "TODAY")
    }

    private fun projectProgressInfo(s: WidgetSnapshot): Pair<Float, String> {
        if (s.activeProjectTitle == null) return 0f to "0%"
        return if (s.activeProjectHabit) {
            val target = s.habitTarget.coerceAtLeast(1)
            val frac = (s.habitCompleted.toFloat() / target.toFloat()).coerceIn(0f, 1f)
            frac to "${s.habitCompleted}/$target"
        } else {
            val pct = ((s.activeProjectProgress + 50) / 100).coerceIn(0, 100)
            (pct / 100f) to "$pct%"
        }
    }

    private fun roundSummary(s: WidgetSnapshot): String {
        if (s.phase in setOf("FOCUS", "REST", "WAITING") && s.totalRounds > 0) {
            return if (isEn(s)) "R${s.currentRound}/${s.totalRounds}" else "第 ${s.currentRound}/${s.totalRounds} 轮"
        }
        return if (s.todayGoalEnabled && s.todayTargetRounds > 0) {
            if (isEn(s)) "${s.todayCompletedRounds}/${s.todayTargetRounds} R" else "${s.todayCompletedRounds} / ${s.todayTargetRounds} 轮"
        } else {
            if (isEn(s)) "${s.todayCompletedRounds} R" else "${s.todayCompletedRounds} 轮"
        }
    }

    /** 1. Dual-Pane Rounded: Frosted translucent left pane + Solid obsidian black right pane. */
    private fun renderSplitGlassFocus(context: Context, s: WidgetSnapshot): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_split_glass_focus)
        val dark = isDark(context, s)
        val goal = s.todayGoalReached
        val leftInk = if (dark) DARK_INK else PAPER_LIGHT_INK
        val leftSub = if (dark) DARK_SUB else PAPER_LIGHT_SUB
        val leftAccent = when {
            goal -> if (dark) DARK_GOLD else PAPER_LIGHT_GOLD
            dark -> DARK_PINE
            else -> PAPER_LIGHT_PINE
        }
        val rightAccent = if (goal) DARK_GOLD else DARK_PINE

        rv.setInt(
            R.id.w_split_left,
            "setBackgroundResource",
            if (dark) R.drawable.widget_bg_glass_left_dark else R.drawable.widget_bg_glass_left_light,
        )
        rv.setInt(
            R.id.w_split_right,
            "setBackgroundResource",
            if (goal) R.drawable.widget_bg_obsidian_right_gold else R.drawable.widget_bg_obsidian_right,
        )

        val leftIcon = if (goal && s.phase == "IDLE") "sparkle" else "clock"
        rv.setImageViewBitmap(R.id.w_split_left_icon, WidgetGraphics.glyph(leftIcon, leftAccent, 30))
        rv.setTextViewText(R.id.w_split_status, phaseLabel(s))
        rv.setTextColor(R.id.w_split_status, leftAccent)

        rv.setTextColor(R.id.w_split_chrono, leftInk)
        rv.setTextColor(R.id.w_split_hero, if (goal && s.phase == "IDLE") leftAccent else leftInk)
        bindLiveTimer(rv, R.id.w_split_chrono, R.id.w_split_hero, s, compactDuration(s.todayDurationMs, isEn(s)))

        val cd = countdownInfo(s)
        val foot = if (cd != null) {
            if (isEn(s)) "${cd.first} · ${cd.second}" else "${cd.first} · ${cd.second}"
        } else {
            shortDate(s)
        }
        rv.setTextViewText(R.id.w_split_left_foot, foot)
        rv.setTextColor(R.id.w_split_left_foot, leftSub)

        // Right solid black pane
        rv.setImageViewBitmap(R.id.w_split_right_icon, WidgetGraphics.glyph(if (goal) "sparkle" else "cube", rightAccent, 26))
        rv.setTextViewText(R.id.w_split_rounds, roundSummary(s))
        rv.setTextColor(R.id.w_split_rounds, rightAccent)

        val projTitle = s.activeProjectTitle ?: tr(s, "暂无待建任务", "No active building")
        val subTitle = when {
            s.activeProjectTitle == null -> tr(s, "轻点打开方块钟", "Tap to start building")
            s.activeProjectHabit -> tr(s, "习惯 · 第 ${s.habitCycle ?: 1} 座", "Habit · Building ${s.habitCycle ?: 1}")
            !s.activeSubtaskTitle.isNullOrBlank() -> s.activeSubtaskTitle
            else -> tr(s, "建筑施工中", "Under construction")
        }
        rv.setTextViewText(R.id.w_split_project, projTitle)
        rv.setTextColor(R.id.w_split_project, DARK_INK)
        rv.setTextViewText(R.id.w_split_subtask, subTitle)
        rv.setTextColor(R.id.w_split_subtask, DARK_SUB)

        val (frac, pctLabel) = projectProgressInfo(s)
        rv.setImageViewBitmap(
            R.id.w_split_bar,
            WidgetGraphics.segmentedBar(
                fraction = frac,
                segments = 12,
                fillColor = if (goal) DARK_GOLD_BAR else DARK_PINE,
                trackColor = DARK_TRACK,
                topHighlightColor = if (goal) DARK_GOLD_HI else null,
                widthPx = 240,
                heightPx = 10,
                gapPx = 4,
            ),
        )
        rv.setTextViewText(R.id.w_split_pct, pctLabel)
        rv.setTextColor(R.id.w_split_pct, rightAccent)

        rv.setOnClickPendingIntent(R.id.w_split_left, openAppIntent(context, "timer", 3101))
        rv.setOnClickPendingIntent(R.id.w_split_right, openAppIntent(context, "tasks", 3102))
        return rv
    }

    /** 2. Reversed Dual-Pane Sharp Gallery: Warm solid paper left + Translucent smoked glass right with 24h timeline. */
    private fun renderSplitPaperSmoke(context: Context, s: WidgetSnapshot): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_split_paper_smoke)
        val dark = isDark(context, s)
        val goal = s.todayGoalReached

        val leftInk = if (dark) DARK_INK else PAPER_LIGHT_INK
        val leftSub = if (dark) DARK_SUB else PAPER_LIGHT_SUB
        val leftAccent = when {
            goal -> if (dark) DARK_GOLD else PAPER_LIGHT_GOLD
            dark -> DARK_PINE
            else -> PAPER_LIGHT_PINE
        }
        val leftBarFill = if (goal) (if (dark) DARK_GOLD_BAR else PAPER_LIGHT_GOLD_BAR) else leftAccent
        val leftTrack = if (dark) DARK_TRACK else PAPER_LIGHT_TRACK

        rv.setInt(
            R.id.w_ps_left,
            "setBackgroundResource",
            if (dark) R.drawable.widget_bg_paper_left_dark else R.drawable.widget_bg_paper_left_light,
        )
        rv.setInt(
            R.id.w_ps_right,
            "setBackgroundResource",
            if (goal) R.drawable.widget_bg_smoke_right_gold else R.drawable.widget_bg_smoke_right,
        )

        val tag = when {
            s.activeProjectTitle == null -> "IDLE"
            s.activeProjectHabit -> String.format(Locale.ROOT, "HB.%02d", s.habitCycle ?: 1)
            else -> String.format(Locale.ROOT, "NO.%02d", s.activeProjectOrdinal)
        }
        rv.setTextViewText(R.id.w_ps_tag, tag)
        rv.setTextColor(R.id.w_ps_tag, leftAccent)

        val (frac, pctLabel) = projectProgressInfo(s)
        rv.setTextViewText(R.id.w_ps_pct, pctLabel)
        rv.setTextColor(R.id.w_ps_pct, if (goal) leftAccent else leftInk)
        rv.setTextViewText(R.id.w_ps_project, s.activeProjectTitle ?: tr(s, "待建新工程", "Ready to build"))
        rv.setTextColor(R.id.w_ps_project, leftInk)
        rv.setTextViewText(
            R.id.w_ps_subtask,
            s.activeSubtaskTitle ?: if (s.activeProjectHabit) tr(s, "习惯周期", "Habit cycle") else tr(s, "方块钟", "blockcolc"),
        )
        rv.setTextColor(R.id.w_ps_subtask, leftSub)
        rv.setImageViewBitmap(
            R.id.w_ps_bar,
            WidgetGraphics.segmentedBar(
                fraction = frac,
                segments = 10,
                fillColor = leftBarFill,
                trackColor = leftTrack,
                topHighlightColor = if (goal) (if (dark) DARK_GOLD_HI else PAPER_LIGHT_GOLD_HI) else null,
                widthPx = 200,
                heightPx = 8,
                gapPx = 3,
            ),
        )

        // Right translucent smoke pane: 24h stacked pixel skyline chart
        val smokeAccent = if (goal) DARK_GOLD else DARK_PINE
        rv.setTextViewText(R.id.w_ps_axis_label, "00—24")
        rv.setTextColor(R.id.w_ps_axis_label, DARK_SUB)
        val peak = s.peakHour()
        rv.setTextViewText(
            R.id.w_ps_peak,
            peak?.let { String.format(Locale.ROOT, if (isEn(s)) "PK %02d:00" else "高峰 %02d:00", it) }
                ?: tr(s, "今日静候", "QUIET"),
        )
        rv.setTextColor(R.id.w_ps_peak, if (peak != null) smokeAccent else DARK_SUB)

        val palette = if (goal) {
            intArrayOf(0xFFDFD0A8.toInt(), 0xFFC7B486.toInt(), 0xFFAE9B6E.toInt(), 0xFFD5C59B.toInt())
        } else {
            intArrayOf(0xFF9FC1AD.toInt(), 0xFF8EAB99.toInt(), 0xFF7F9789.toInt(), 0xFF6F8376.toInt())
        }
        rv.setImageViewBitmap(
            R.id.w_ps_timeline,
            WidgetGraphics.miniTimeline(
                quarters96 = s.todayQuarters,
                goalReached = goal,
                palette = palette,
                unallocatedColor = if (goal) DARK_GOLD else DARK_INK,
                outlineColor = if (goal) DARK_GOLD else 0xFFD7E3DC.toInt(),
                axisColor = DARK_SUB,
                starColor = DARK_GOLD_HI,
                highlightTopColor = if (goal) DARK_GOLD_HI else null,
                widthPx = 300,
                heightPx = 86,
            ),
        )
        rv.setTextViewText(R.id.w_ps_today_dur, compactDuration(s.todayDurationMs, isEn(s)))
        rv.setTextColor(R.id.w_ps_today_dur, if (goal) DARK_GOLD else DARK_INK)
        rv.setTextViewText(R.id.w_ps_today_rounds, roundSummary(s))
        rv.setTextColor(R.id.w_ps_today_rounds, smokeAccent)

        rv.setOnClickPendingIntent(R.id.w_ps_left, openAppIntent(context, "timer", 3201))
        rv.setOnClickPendingIntent(R.id.w_ps_right, openAppIntent(context, "statistics", 3202))
        return rv
    }

    /** 3. Dark Architectural Blueprint Dot-Grid Heatmap (4x2, sharp with 4-corner Gallery brackets). */
    private fun renderBlueprintHeatmap(context: Context, s: WidgetSnapshot): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_blueprint_heatmap)
        val goal = s.todayGoalReached
        val accent = if (goal) DARK_GOLD else DARK_PINE
        rv.setInt(
            R.id.w_bp_root,
            "setBackgroundResource",
            if (goal) R.drawable.widget_bg_blueprint_gold else R.drawable.widget_bg_blueprint,
        )
        rv.setImageViewBitmap(
            R.id.w_bp_grid,
            WidgetGraphics.blueprintBackdrop(
                dotColor = if (goal) 0x26DFD0AA else 0x246FCE96,
                bracketColor = if (goal) 0xCCDFD0AA.toInt() else 0xC86FCE96.toInt(),
                widthPx = 380,
                heightPx = 180,
                stepPx = 18,
            ),
        )
        rv.setImageViewBitmap(R.id.w_bp_icon, WidgetGraphics.glyph(if (goal) "sparkle" else "chart", accent, 28))
        rv.setTextViewText(R.id.w_bp_title, tr(s, "专注热力图 · 18周", "HEATMAP · 18W"))
        rv.setTextColor(R.id.w_bp_title, DARK_INK)
        rv.setTextViewText(
            R.id.w_bp_badge,
            if (goal) tr(s, "今日已达标", "GOAL MET") else shortDate(s),
        )
        rv.setTextColor(R.id.w_bp_badge, accent)

        val bands = intArrayOf(
            0xFF1A2420.toInt(),
            0xFF3A6E52.toInt(),
            0xFF4A8A62.toInt(),
            0xFF5BA671.toInt(),
            0xFF87D59C.toInt(),
        )
        rv.setImageViewBitmap(
            R.id.w_bp_heatmap,
            WidgetGraphics.miniHeatmap(
                levels = s.heatmapLevels,
                goalMet = s.heatmapGoalMet,
                bandColors = bands,
                goldDotColor = DARK_GOLD_DOT,
                todayRingColor = if (goal) DARK_GOLD_HI else DARK_INK,
                widthPx = 416,
                heightPx = 122,
            ),
        )

        rv.setTextViewText(R.id.w_bp_kpi1_val, compactDuration(s.todayDurationMs, isEn(s)))
        rv.setTextColor(R.id.w_bp_kpi1_val, if (goal) DARK_GOLD else DARK_INK)
        rv.setTextViewText(R.id.w_bp_kpi1_lbl, tr(s, "今日投入", "TODAY"))

        rv.setTextViewText(R.id.w_bp_kpi2_val, if (isEn(s)) "${s.heatmapActiveDays}d" else "${s.heatmapActiveDays} 天")
        rv.setTextColor(R.id.w_bp_kpi2_val, DARK_INK)
        rv.setTextViewText(R.id.w_bp_kpi2_lbl, tr(s, "活跃日", "ACTIVE"))

        rv.setTextViewText(R.id.w_bp_kpi3_val, if (isEn(s)) "${s.monumentCount}" else "${s.monumentCount} 座")
        rv.setTextColor(R.id.w_bp_kpi3_val, accent)
        rv.setTextViewText(R.id.w_bp_kpi3_lbl, tr(s, "已落成", "BUILT"))

        rv.setOnClickPendingIntent(R.id.w_bp_root, openAppIntent(context, "statistics", 3301))
        return rv
    }

    /** 4. Pure Matte Gallery Paper Square (2x2, follows theme, switches to champagne seal on goal reached). */
    private fun renderGalleryGoalSquare(context: Context, s: WidgetSnapshot): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_gallery_goal_square)
        val dark = isDark(context, s)
        val goal = s.todayGoalReached
        val ink = if (dark) DARK_INK else PAPER_LIGHT_INK
        val sub = if (dark) DARK_SUB else PAPER_LIGHT_SUB
        val accent = when {
            goal -> if (dark) DARK_GOLD else PAPER_LIGHT_GOLD
            dark -> DARK_PINE
            else -> PAPER_LIGHT_PINE
        }
        val bgRes = when {
            goal && dark -> R.drawable.widget_bg_gallery_dark_gold
            goal -> R.drawable.widget_bg_gallery_light_gold
            dark -> R.drawable.widget_bg_gallery_dark
            else -> R.drawable.widget_bg_gallery_light
        }
        rv.setInt(R.id.w_sq_root, "setBackgroundResource", bgRes)
        rv.setImageViewBitmap(
            R.id.w_sq_brackets,
            WidgetGraphics.cornerBrackets(
                bracketColor = if (goal) (if (dark) DARK_GOLD_BAR else PAPER_LIGHT_GOLD_BAR) else (if (dark) 0x886FCE96.toInt() else 0x88256244.toInt()),
                widthPx = 200,
                heightPx = 200,
            ),
        )
        rv.setImageViewBitmap(R.id.w_sq_icon, WidgetGraphics.glyph(if (goal) "sparkle" else "target", accent, 28))
        rv.setTextViewText(
            R.id.w_sq_label,
            when {
                s.phase == "FOCUS" -> tr(s, "专注中", "FOCUS")
                s.phase == "REST" -> tr(s, "休息中", "BREAK")
                goal -> tr(s, "今日已达标", "GOAL MET")
                else -> tr(s, "今日目标", "DAILY GOAL")
            },
        )
        rv.setTextColor(R.id.w_sq_label, accent)

        val live = bindLiveTimer(rv, R.id.w_sq_chrono, R.id.w_sq_num, s, s.todayCompletedRounds.toString())
        rv.setTextColor(R.id.w_sq_chrono, accent)
        rv.setTextColor(R.id.w_sq_num, if (goal) accent else ink)
        if (live) {
            rv.setViewVisibility(R.id.w_sq_denom, View.GONE)
        } else {
            rv.setViewVisibility(R.id.w_sq_denom, View.VISIBLE)
            rv.setTextViewText(
                R.id.w_sq_denom,
                if (s.todayGoalEnabled && s.todayTargetRounds > 0) {
                    if (isEn(s)) "/ ${s.todayTargetRounds} R" else "/ ${s.todayTargetRounds} 轮"
                } else {
                    tr(s, "轮", "R")
                },
            )
            rv.setTextColor(R.id.w_sq_denom, sub)
        }

        val brickTotal = if (s.todayGoalEnabled && s.todayTargetRounds > 0) s.todayTargetRounds.coerceIn(1, 20) else 8
        val brickFrac = if (s.todayGoalEnabled && s.todayTargetRounds > 0) {
            (s.todayCompletedRounds.toFloat() / s.todayTargetRounds.toFloat()).coerceIn(0f, 1f)
        } else {
            (s.todayCompletedRounds.coerceAtMost(8) / 8f)
        }
        rv.setImageViewBitmap(
            R.id.w_sq_bar,
            WidgetGraphics.segmentedBar(
                fraction = brickFrac,
                segments = brickTotal.coerceAtMost(12),
                fillColor = if (goal) (if (dark) DARK_GOLD_BAR else PAPER_LIGHT_GOLD_BAR) else accent,
                trackColor = if (dark) DARK_TRACK else PAPER_LIGHT_TRACK,
                topHighlightColor = if (goal) (if (dark) DARK_GOLD_HI else PAPER_LIGHT_GOLD_HI) else null,
                widthPx = 220,
                heightPx = 10,
                gapPx = 4,
            ),
        )
        rv.setTextViewText(R.id.w_sq_dur, compactDuration(s.todayDurationMs, isEn(s)))
        rv.setTextColor(R.id.w_sq_dur, ink)
        rv.setTextViewText(R.id.w_sq_proj, s.activeProjectTitle ?: shortDate(s))
        rv.setTextColor(R.id.w_sq_proj, sub)

        rv.setOnClickPendingIntent(R.id.w_sq_root, openAppIntent(context, "timer", 3401))
        return rv
    }

    /** 5. Full Translucent Frosted Mist Glass: Quick Notes or Current Subtasks Ledger (4x2). */
    private fun renderFrostedNotes(context: Context, s: WidgetSnapshot): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_frosted_notes)
        val dark = isDark(context, s)
        val goal = s.todayGoalReached
        val ink = if (dark) DARK_INK else PAPER_LIGHT_INK
        val sub = if (dark) DARK_SUB else PAPER_LIGHT_SUB
        val accent = when {
            goal -> if (dark) DARK_GOLD else PAPER_LIGHT_GOLD
            dark -> DARK_PINE
            else -> PAPER_LIGHT_PINE
        }
        rv.setInt(
            R.id.w_fn_root,
            "setBackgroundResource",
            if (dark) R.drawable.widget_bg_frosted_dark else R.drawable.widget_bg_frosted_light,
        )
        rv.setInt(
            R.id.w_fn_top_bar,
            "setBackgroundColor",
            if (goal) (if (dark) DARK_GOLD_BAR else PAPER_LIGHT_GOLD_BAR) else accent,
        )

        val showNotes = s.notesEnabled && s.activeNotes.isNotEmpty()
        rv.setImageViewBitmap(R.id.w_fn_icon, WidgetGraphics.glyph(if (showNotes) "note" else "flag", accent, 28))
        rv.setTextViewText(
            R.id.w_fn_title,
            if (showNotes) tr(s, "简易便签", "QUICK NOTES") else tr(s, "施工清单", "CHECKLIST"),
        )
        rv.setTextColor(R.id.w_fn_title, ink)
        rv.setTextViewText(
            R.id.w_fn_count,
            if (showNotes) "${s.activeNotesTotal}" else "${s.topSubtasks.size}",
        )
        rv.setTextColor(R.id.w_fn_count, accent)
        rv.setTextViewText(
            R.id.w_fn_summary,
            "${compactDuration(s.todayDurationMs, isEn(s))} · ${roundSummary(s)}",
        )
        rv.setTextColor(R.id.w_fn_summary, if (goal) accent else sub)

        val rowIds = intArrayOf(R.id.w_fn_row1, R.id.w_fn_row2, R.id.w_fn_row3)
        val tagIds = intArrayOf(R.id.w_fn_row1_tag, R.id.w_fn_row2_tag, R.id.w_fn_row3_tag)
        val textIds = intArrayOf(R.id.w_fn_row1_text, R.id.w_fn_row2_text, R.id.w_fn_row3_text)
        val metaIds = intArrayOf(R.id.w_fn_row1_meta, R.id.w_fn_row2_meta, R.id.w_fn_row3_meta)
        val divIds = intArrayOf(R.id.w_fn_div1, R.id.w_fn_div2)
        val divColor = if (dark) 0x2EECEBE6 else 0x26151715
        for (d in divIds) rv.setInt(d, "setBackgroundColor", divColor)

        val items: List<Triple<String, String, String>> = when {
            showNotes -> s.activeNotes.take(3).map { note -> Triple("□", note, "") }
            s.topSubtasks.isNotEmpty() -> s.topSubtasks.take(3).map { item ->
                Triple(String.format(Locale.ROOT, "%02d", item.ordinal), item.title, "${item.progressPercent}%")
            }
            else -> emptyList()
        }

        if (items.isEmpty()) {
            for (id in rowIds) rv.setViewVisibility(id, View.GONE)
            for (id in divIds) rv.setViewVisibility(id, View.GONE)
            rv.setViewVisibility(R.id.w_fn_empty, View.VISIBLE)
            rv.setTextViewText(
                R.id.w_fn_empty,
                if (s.notesEnabled) tr(s, "记下眼前的念头 · 轻点打开方块钟", "Jot down a note · Tap to open blockcolc")
                else tr(s, "暂无待办小任务 · 轻点查看工程", "No pending subtasks · Tap to open tasks"),
            )
            rv.setTextColor(R.id.w_fn_empty, sub)
        } else {
            rv.setViewVisibility(R.id.w_fn_empty, View.GONE)
            for (i in 0 until 3) {
                if (i < items.size) {
                    val (badge, line, meta) = items[i]
                    rv.setViewVisibility(rowIds[i], View.VISIBLE)
                    rv.setTextViewText(tagIds[i], badge)
                    rv.setTextColor(tagIds[i], if (i == 0) accent else sub)
                    rv.setTextViewText(textIds[i], line)
                    rv.setTextColor(textIds[i], ink)
                    rv.setTextViewText(metaIds[i], meta)
                    rv.setTextColor(metaIds[i], if (i == 0) accent else sub)
                    rv.setViewVisibility(metaIds[i], if (meta.isEmpty()) View.GONE else View.VISIBLE)
                    if (i > 0) rv.setViewVisibility(divIds[i - 1], View.VISIBLE)
                } else {
                    rv.setViewVisibility(rowIds[i], View.GONE)
                    if (i > 0) rv.setViewVisibility(divIds[i - 1], View.GONE)
                }
            }
        }

        rv.setOnClickPendingIntent(R.id.w_fn_root, openAppIntent(context, "tasks", 3501))
        return rv
    }

    /** 6. Compact Charcoal Stele Plaque + Left Accent Pillar + Right Translucent Metric Badge (4x1). */
    private fun renderCountdownStele(context: Context, s: WidgetSnapshot): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_countdown_stele)
        val goal = s.todayGoalReached
        val livePhase = s.phase == "FOCUS" || s.phase == "REST"
        val accent = if (goal) DARK_GOLD else DARK_PINE
        rv.setInt(
            R.id.w_cs_pillar,
            "setBackgroundColor",
            if (goal) DARK_GOLD_BAR else DARK_PINE,
        )
        rv.setInt(
            R.id.w_cs_badge_box,
            "setBackgroundResource",
            if (goal) R.drawable.widget_bg_stele_badge_gold else R.drawable.widget_bg_stele_badge,
        )

        val cd = countdownInfo(s)
        when {
            livePhase -> {
                rv.setImageViewBitmap(R.id.w_cs_icon, WidgetGraphics.glyph("clock", accent, 28))
                rv.setTextViewText(R.id.w_cs_title, s.activeSubtaskTitle ?: s.activeProjectTitle ?: phaseLabel(s))
                rv.setTextViewText(R.id.w_cs_sub, "${phaseLabel(s)} · ${roundSummary(s)}")
                rv.setTextColor(R.id.w_cs_badge_chrono, accent)
                rv.setTextColor(R.id.w_cs_badge_text, accent)
                bindLiveTimer(rv, R.id.w_cs_badge_chrono, R.id.w_cs_badge_text, s, phaseLabel(s))
            }
            cd != null -> {
                rv.setImageViewBitmap(R.id.w_cs_icon, WidgetGraphics.glyph(if (goal) "sparkle" else "calendar", accent, 28))
                rv.setTextViewText(R.id.w_cs_title, cd.first)
                val targetDate = s.countdownDate.orEmpty().replace("-", " / ")
                rv.setTextViewText(R.id.w_cs_sub, "$targetDate · ${compactDuration(s.todayDurationMs, isEn(s))}")
                rv.setViewVisibility(R.id.w_cs_badge_chrono, View.GONE)
                rv.setViewVisibility(R.id.w_cs_badge_text, View.VISIBLE)
                rv.setTextViewText(R.id.w_cs_badge_text, cd.second)
                rv.setTextColor(R.id.w_cs_badge_text, if (cd.third == 0L || goal) DARK_GOLD else DARK_INK)
            }
            else -> {
                rv.setImageViewBitmap(R.id.w_cs_icon, WidgetGraphics.glyph(if (goal) "sparkle" else "cube", accent, 28))
                rv.setTextViewText(R.id.w_cs_title, s.activeProjectTitle ?: tr(s, "方块钟", "blockcolc"))
                rv.setTextViewText(
                    R.id.w_cs_sub,
                    "${shortDate(s)} · ${roundSummary(s)}",
                )
                rv.setViewVisibility(R.id.w_cs_badge_chrono, View.GONE)
                rv.setViewVisibility(R.id.w_cs_badge_text, View.VISIBLE)
                rv.setTextViewText(R.id.w_cs_badge_text, compactDuration(s.todayDurationMs, isEn(s)))
                rv.setTextColor(R.id.w_cs_badge_text, accent)
            }
        }
        rv.setTextColor(R.id.w_cs_title, DARK_INK)
        rv.setTextColor(R.id.w_cs_sub, DARK_SUB)

        rv.setOnClickPendingIntent(R.id.w_cs_root, openAppIntent(context, "timer", 3601))
        return rv
    }
}
