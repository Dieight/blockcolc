package com.blockcolc.preview.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.TodayFocusSeries
import com.blockcolc.presentation.TimerSurface
import com.blockcolc.presentation.WorkspaceDetails
import com.blockcolc.preview.PreviewSnapshot
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Executors

/** Persists a derived read-only WidgetSnapshot and dispatches launcher updates
 * off the UI/actor critical paths. Skips all rendering when no widgets are pinned. */
internal object BlockcolcWidgets {
    private const val PREFS_NAME = "blockcolc-widget-snapshot"
    private const val KEY_SNAPSHOT = "snapshot_v1"
    private const val COUNTDOWN_PREFS = "date-countdown"
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "blockcolc-widgets").apply { isDaemon = true }
    }
    internal fun runAsync(task: () -> Unit) {
        worker.execute(task)
    }
    @Volatile private var lastFingerprint: String? = null

    private val providerClasses: List<Class<*>> = listOf(
        GalleryGoalSquareWidgetProvider::class.java,
        SplitPaperSmokeWidgetProvider::class.java,
        BlueprintHeatmapWidgetProvider::class.java,
        FrostedNotesWidgetProvider::class.java,
        CountdownSteleWidgetProvider::class.java,
    )

    fun hasAnyPinned(context: Context): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        providerClasses.any { cls ->
            manager.getAppWidgetIds(ComponentName(context, cls)).isNotEmpty()
        }
    }.getOrDefault(false)

    fun read(context: Context): WidgetSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = WidgetSnapshot.fromJson(prefs.getString(KEY_SNAPSHOT, null))
        val countdown = readCountdown(context.applicationContext)
        val base = stored ?: WidgetSnapshot(
            hasWorkspace = false,
            language = if (Locale.getDefault().language == "en") "en" else "zh-CN",
            todayDate = LocalDate.now().toString(),
        )
        return base.copy(countdownTitle = countdown?.first, countdownDate = countdown?.second)
            .normalizedFor(System.currentTimeMillis(), LocalDate.now())
    }

    fun publishFromRuntime(context: Context, state: PreviewSnapshot) {
        if (!state.ready || state.error != null) return
        val appContext = context.applicationContext
        worker.execute {
            runCatching {
                val existing = WidgetSnapshot.fromJson(
                    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SNAPSHOT, null),
                )
                val next = buildSnapshot(appContext, state, existing)
                val fp = next.contentFingerprint()
                if (fp == lastFingerprint) return@execute
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_SNAPSHOT, next.toJson())
                    .apply()
                lastFingerprint = fp
                if (hasAnyPinned(appContext)) {
                    updateAllNow(appContext, next)
                }
            }
        }
    }

    fun notifyCountdownChanged(context: Context) {
        val appContext = context.applicationContext
        worker.execute {
            runCatching {
                lastFingerprint = null
                if (hasAnyPinned(appContext)) {
                    updateAllNow(appContext, read(appContext))
                }
            }
        }
    }

    fun updateAllNow(context: Context, snapshot: WidgetSnapshot = read(context)) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        val normalized = snapshot.normalizedFor(System.currentTimeMillis(), LocalDate.now())
        for (cls in providerClasses) {
            val ids = manager.getAppWidgetIds(ComponentName(appContext, cls))
            if (ids.isEmpty()) continue
            val views = WidgetRenderer.renderFor(appContext, cls, normalized)
            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }
    }

    private fun readCountdown(context: Context): Pair<String, String>? = runCatching {
        val storage = context.getSharedPreferences(COUNTDOWN_PREFS, Context.MODE_PRIVATE)
        val rawDate = storage.getString("date", null) ?: return null
        LocalDate.parse(rawDate)
        storage.getString("title", "").orEmpty() to rawDate
    }.getOrNull()

    private fun buildSnapshot(
        context: Context,
        state: PreviewSnapshot,
        existing: WidgetSnapshot?,
    ): WidgetSnapshot {
        val now = System.currentTimeMillis()
        val workspace = state.workspace
        val todayStr = workspace?.today ?: LocalDate.now().toString()
        val todayLocal = runCatching { LocalDate.parse(todayStr) }.getOrDefault(LocalDate.now())
        val activeProjects = state.projects.filter { it.status != "deleted" }
        val active = activeProjects.find { it.id == state.activeProject }
            ?: activeProjects.firstOrNull { it.status == "active" }
        val activeOrdinal = active?.let { p ->
            activeProjects.indexOfFirst { it.id == p.id }.takeIf { it >= 0 }?.plus(1)
        } ?: 1
        val projectDetails = workspace?.projects?.find { it.id == active?.id }
        val timer = state.timer
        val currentSubtask = active?.takeIf { it.kind != "habit" }?.let { proj ->
            proj.tasks.find { it.id == timer?.subtaskId }
                ?: proj.tasks.firstOrNull { it.progress < 10000 }
        }
        val topSubtasks = active?.takeIf { it.kind != "habit" }?.tasks
            ?.mapIndexed { idx, row -> Triple(idx + 1, row.title, row.progress) }
            ?.filter { it.third < 10000 }
            ?.take(3)
            ?.map { (ord, title, progress) -> WidgetSubtaskItem(ord, title, (progress + 50) / 100) }
            .orEmpty()

        val todayGoal = workspace?.todayGoal
        val todayDay = workspace?.days?.find { it.date == todayStr }
        val timeline = workspace?.todayTimeline
        val detailsReady = workspace?.details == WorkspaceDetails.READY

        val quarters = when {
            timeline != null -> {
                val rows: List<TodayFocusSeries> = timeline.series.filter { !it.unallocated }
                    .sortedWith(compareByDescending<TodayFocusSeries> { it.totalMs }.thenBy { it.key }) +
                    timeline.series.filter { it.unallocated }
                IntArray(96) { slot ->
                    val best = rows.indices.maxByOrNull { rows[it].milliseconds[slot] }
                    if (best != null && rows[best].milliseconds[slot] > 0L) {
                        if (rows[best].unallocated) 4 else best % 4
                    } else -1
                }
            }
            existing != null && existing.todayDate == todayStr -> existing.todayQuarters
            else -> IntArray(96) { -1 }
        }

        val daysCount = WidgetSnapshot.HEATMAP_DAYS
        val heatmapLevels = IntArray(daysCount)
        val heatmapGold = BooleanArray(daysCount)
        val heatmapFestive = BooleanArray(daysCount)
        if (workspace != null) {
            val dayByDate = workspace.days.associateBy { it.date }
            val targetByDate = workspace.dailyTargets.associateBy { it.date }
            val festiveDates = workspace.memories.rewards
                .filter { it.kind == com.blockcolc.presentation.WorldAssetKind.HOLIDAY || it.kind == com.blockcolc.presentation.WorldAssetKind.BIRTHDAY }
                .mapTo(HashSet()) { it.date }
            for (i in 0 until daysCount) {
                val d = todayLocal.minusDays((daysCount - 1 - i).toLong()).toString()
                val dur = dayByDate[d]?.durationMs ?: 0L
                heatmapLevels[i] = WidgetSnapshot.heatmapBand(dur)
                heatmapGold[i] = targetByDate[d]?.isComplete == true
                heatmapFestive[i] = d in festiveDates
            }
        } else if (existing != null) {
            existing.heatmapLevels.copyInto(heatmapLevels, endIndex = minOf(existing.heatmapLevels.size, daysCount))
            existing.heatmapGoalMet.copyInto(heatmapGold, endIndex = minOf(existing.heatmapGoalMet.size, daysCount))
            existing.heatmapFestive.copyInto(heatmapFestive, endIndex = minOf(existing.heatmapFestive.size, daysCount))
        }

        val deadlineMs = timer?.deadline?.let { runCatching { DomainTime.millis(it) }.getOrNull() }
        val extensionMs = timer?.extensionStartedAt?.let { runCatching { DomainTime.millis(it) }.getOrNull() }
        val phase = when (timer?.surface) {
            TimerSurface.FOCUS -> "FOCUS"
            TimerSurface.REST -> "REST"
            TimerSurface.WAITING -> "WAITING"
            TimerSurface.REPORT -> "REPORT"
            TimerSurface.PREPARED -> "PREPARED"
            else -> if (state.reportPool != null) "REPORT" else "IDLE"
        }
        val activeNotesAll = state.notes.filter { !it.completed && it.text.isNotBlank() }
        val monumentCount = if (detailsReady) {
            workspace.memories.archives.size
        } else {
            existing?.monumentCount ?: state.projects.count { it.status == "monument" }
        }
        val countdown = workspace?.countdown?.let { it.title to it.targetDate } ?: readCountdown(context)
        val todayOccasion = com.blockcolc.presentation.HolidayEmblems.at(todayStr, 0, workspace?.settings?.birthday).firstOrNull()
        val todayDurMs = timeline?.totalMs ?: todayDay?.durationMs ?: 0L
        val completedRounds = todayGoal?.completed ?: todayDay?.completed ?: 0
        val targetRounds = todayGoal?.target ?: 8
        val goalEnabled = todayGoal?.enabled ?: false
        val goalReached = todayGoal?.isComplete ?: false

        return WidgetSnapshot(
            savedAtMs = now,
            hasWorkspace = state.projects.isNotEmpty() || state.millis > 0L || activeNotesAll.isNotEmpty() || countdown != null,
            language = state.preferences.language,
            themeMode = state.preferences.themeMode,
            todayDate = todayStr,
            environment = workspace?.settings?.environment ?: "ocean-island",
            phase = phase,
            deadlineMs = deadlineMs,
            extensionStartedAtMs = extensionMs,
            currentRound = if (timer != null && timer.totalRounds > 0) (timer.completedRounds + 1).coerceAtMost(timer.totalRounds) else state.round,
            totalRounds = timer?.totalRounds ?: state.rounds,
            activeProjectTitle = active?.title,
            activeProjectHabit = active?.kind == "habit",
            activeProjectProgress = active?.progress ?: 0,
            activeProjectOrdinal = activeOrdinal,
            activeSubtaskTitle = timer?.taskTitle?.takeIf { phase == "FOCUS" } ?: currentSubtask?.title,
            activeSubtaskProgress = currentSubtask?.progress ?: active?.progress ?: 0,
            habitCycle = projectDetails?.habitCycle,
            habitCompleted = projectDetails?.habitApplied ?: 0,
            habitTarget = projectDetails?.habitTarget ?: 0,
            activeHabitAwaitingBuilding = projectDetails?.awaitingBuilding == true,
            todayDurationMs = todayDurMs,
            todayCompletedRounds = completedRounds,
            todayTargetRounds = targetRounds,
            todayGoalEnabled = goalEnabled,
            todayGoalReached = goalReached,
            monumentCount = monumentCount,
            totalFocusMs = state.millis,
            todayQuarters = quarters,
            heatmapLevels = heatmapLevels,
            heatmapGoalMet = heatmapGold,
            heatmapFestive = heatmapFestive,
            heatmapActiveDays = heatmapLevels.count { it > 0 },
            notesEnabled = state.preferences.quickNotesEnabled,
            activeNotes = activeNotesAll.take(3).map { it.text.trim() },
            activeNotesTotal = activeNotesAll.size,
            topSubtasks = topSubtasks,
            countdownTitle = countdown?.first,
            countdownDate = countdown?.second,
            todayOccasionName = todayOccasion?.name,
            todayOccasionEmblem = todayOccasion?.emblem,
        )
    }
}
