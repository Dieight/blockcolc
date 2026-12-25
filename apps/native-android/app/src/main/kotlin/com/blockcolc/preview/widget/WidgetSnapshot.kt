package com.blockcolc.preview.widget

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal data class WidgetSubtaskItem(
    val ordinal: Int,
    val title: String,
    val progressPercent: Int,
)

/** Immutable, read-only derived snapshot shared across all home-screen AppWidgets.
 * Stored separately from the authoritative SQLite workspace so widget failures
 * or stale caches can never block focus, saving, or backup recovery. */
internal data class WidgetSnapshot(
    val savedAtMs: Long = 0L,
    val hasWorkspace: Boolean = false,
    val language: String = "zh-CN",
    val themeMode: String = "system",
    val todayDate: String = "",
    val environment: String = "ocean-island",
    val phase: String = "IDLE",
    val deadlineMs: Long? = null,
    val extensionStartedAtMs: Long? = null,
    val currentRound: Int = 0,
    val totalRounds: Int = 0,
    val activeProjectTitle: String? = null,
    val activeProjectHabit: Boolean = false,
    val activeProjectProgress: Int = 0,
    val activeProjectOrdinal: Int = 1,
    val activeSubtaskTitle: String? = null,
    val activeSubtaskProgress: Int = 0,
    val habitCycle: Int? = null,
    val habitCompleted: Int = 0,
    val habitTarget: Int = 0,
    val activeHabitAwaitingBuilding: Boolean = false,
    val todayDurationMs: Long = 0L,
    val todayCompletedRounds: Int = 0,
    val todayTargetRounds: Int = 8,
    val todayGoalEnabled: Boolean = true,
    val todayGoalReached: Boolean = false,
    val monumentCount: Int = 0,
    val totalFocusMs: Long = 0L,
    val todayQuarters: IntArray = IntArray(96) { -1 },
    val heatmapLevels: IntArray = IntArray(HEATMAP_DAYS) { 0 },
    val heatmapGoalMet: BooleanArray = BooleanArray(HEATMAP_DAYS) { false },
    val heatmapFestive: BooleanArray = BooleanArray(HEATMAP_DAYS) { false },
    val heatmapActiveDays: Int = 0,
    val notesEnabled: Boolean = false,
    val activeNotes: List<String> = emptyList(),
    val activeNotesTotal: Int = 0,
    val topSubtasks: List<WidgetSubtaskItem> = emptyList(),
    val countdownTitle: String? = null,
    val countdownDate: String? = null,
    val todayOccasionName: String? = null,
    val todayOccasionEmblem: String? = null,
) {
    /** Reconciles calendar rollover and expired deadlines purely at render time
     * so widgets never display yesterday's focus totals or negative countdowns. */
    fun normalizedFor(nowMs: Long, currentLocalDate: LocalDate): WidgetSnapshot {
        val expiredPhase = when (phase) {
            "FOCUS", "REST" -> extensionStartedAtMs == null && deadlineMs != null && deadlineMs <= nowMs - 1000L
            else -> false
        }
        val effectivePhase = if (expiredPhase) {
            if (phase == "FOCUS") "REPORT" else "WAITING"
        } else phase
        val effectiveDeadline = if (expiredPhase) null else deadlineMs

        val parsedToday = todayDate.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val dayShift = if (parsedToday != null) ChronoUnit.DAYS.between(parsedToday, currentLocalDate).toInt() else 0
        if (dayShift <= 0) {
            return if (effectivePhase == phase && effectiveDeadline == deadlineMs) this
            else copy(phase = effectivePhase, deadlineMs = effectiveDeadline)
        }
        val shiftedLevels = IntArray(HEATMAP_DAYS)
        val shiftedGold = BooleanArray(HEATMAP_DAYS)
        val shiftedFestive = BooleanArray(HEATMAP_DAYS)
        if (dayShift < HEATMAP_DAYS) {
            for (i in 0 until (HEATMAP_DAYS - dayShift)) {
                shiftedLevels[i] = heatmapLevels.getOrElse(i + dayShift) { 0 }
                shiftedGold[i] = heatmapGoalMet.getOrElse(i + dayShift) { false }
                shiftedFestive[i] = heatmapFestive.getOrElse(i + dayShift) { false }
            }
        }
        val nextDateStr = currentLocalDate.toString()
        val nextOccasion = com.blockcolc.presentation.HolidayEmblems.at(nextDateStr, 0, null).firstOrNull()
        return copy(
            todayDate = nextDateStr,
            phase = effectivePhase,
            deadlineMs = effectiveDeadline,
            todayDurationMs = 0L,
            todayCompletedRounds = 0,
            todayGoalReached = false,
            todayQuarters = IntArray(96) { -1 },
            heatmapLevels = shiftedLevels,
            heatmapGoalMet = shiftedGold,
            heatmapFestive = shiftedFestive,
            heatmapActiveDays = shiftedLevels.count { it > 0 },
            todayOccasionName = nextOccasion?.name,
            todayOccasionEmblem = nextOccasion?.emblem,
        )
    }

    fun peakHour(): Int? {
        var bestHour = -1
        var bestCount = 0
        for (h in 0 until 24) {
            var count = 0
            for (q in 0 until 4) {
                if (todayQuarters.getOrElse(h * 4 + q) { -1 } >= 0) count++
            }
            if (count > bestCount) {
                bestCount = count
                bestHour = h
            }
        }
        return bestHour.takeIf { it >= 0 }
    }

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("schema", SCHEMA_VERSION)
        obj.put("savedAtMs", savedAtMs)
        obj.put("hasWorkspace", hasWorkspace)
        obj.put("language", language)
        obj.put("themeMode", themeMode)
        obj.put("todayDate", todayDate)
        obj.put("environment", environment)
        obj.put("phase", phase)
        if (deadlineMs != null) obj.put("deadlineMs", deadlineMs)
        if (extensionStartedAtMs != null) obj.put("extensionStartedAtMs", extensionStartedAtMs)
        obj.put("currentRound", currentRound)
        obj.put("totalRounds", totalRounds)
        if (activeProjectTitle != null) obj.put("activeProjectTitle", activeProjectTitle)
        obj.put("activeProjectHabit", activeProjectHabit)
        obj.put("activeProjectProgress", activeProjectProgress)
        obj.put("activeProjectOrdinal", activeProjectOrdinal)
        if (activeSubtaskTitle != null) obj.put("activeSubtaskTitle", activeSubtaskTitle)
        obj.put("activeSubtaskProgress", activeSubtaskProgress)
        if (habitCycle != null) obj.put("habitCycle", habitCycle)
        obj.put("habitCompleted", habitCompleted)
        obj.put("habitTarget", habitTarget)
        obj.put("activeHabitAwaitingBuilding", activeHabitAwaitingBuilding)
        obj.put("todayDurationMs", todayDurationMs)
        obj.put("todayCompletedRounds", todayCompletedRounds)
        obj.put("todayTargetRounds", todayTargetRounds)
        obj.put("todayGoalEnabled", todayGoalEnabled)
        obj.put("todayGoalReached", todayGoalReached)
        obj.put("monumentCount", monumentCount)
        obj.put("totalFocusMs", totalFocusMs)
        obj.put("todayQuarters", encodeQuarters(todayQuarters))
        obj.put("heatmapLevels", encodeDigits(heatmapLevels, HEATMAP_DAYS))
        obj.put("heatmapGoalMet", encodeBits(heatmapGoalMet, HEATMAP_DAYS))
        obj.put("heatmapFestive", encodeBits(heatmapFestive, HEATMAP_DAYS))
        obj.put("heatmapActiveDays", heatmapActiveDays)
        obj.put("notesEnabled", notesEnabled)
        val notesArr = JSONArray()
        for (note in activeNotes) notesArr.put(note)
        obj.put("activeNotes", notesArr)
        obj.put("activeNotesTotal", activeNotesTotal)
        val subArr = JSONArray()
        for (item in topSubtasks) {
            subArr.put(
                JSONObject()
                    .put("o", item.ordinal)
                    .put("t", item.title)
                    .put("p", item.progressPercent),
            )
        }
        obj.put("topSubtasks", subArr)
        if (countdownTitle != null) obj.put("countdownTitle", countdownTitle)
        if (countdownDate != null) obj.put("countdownDate", countdownDate)
        if (todayOccasionName != null) obj.put("todayOccasionName", todayOccasionName)
        if (todayOccasionEmblem != null) obj.put("todayOccasionEmblem", todayOccasionEmblem)
        return obj.toString()
    }

    /** Stable fingerprint ignoring savedAtMs so identical publishes skip redundant redraws. */
    fun contentFingerprint(): String = copy(savedAtMs = 0L).toJson()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WidgetSnapshot) return false
        return savedAtMs == other.savedAtMs &&
            hasWorkspace == other.hasWorkspace &&
            language == other.language &&
            themeMode == other.themeMode &&
            todayDate == other.todayDate &&
            environment == other.environment &&
            phase == other.phase &&
            deadlineMs == other.deadlineMs &&
            extensionStartedAtMs == other.extensionStartedAtMs &&
            currentRound == other.currentRound &&
            totalRounds == other.totalRounds &&
            activeProjectTitle == other.activeProjectTitle &&
            activeProjectHabit == other.activeProjectHabit &&
            activeProjectProgress == other.activeProjectProgress &&
            activeProjectOrdinal == other.activeProjectOrdinal &&
            activeSubtaskTitle == other.activeSubtaskTitle &&
            activeSubtaskProgress == other.activeSubtaskProgress &&
            habitCycle == other.habitCycle &&
            habitCompleted == other.habitCompleted &&
            habitTarget == other.habitTarget &&
            activeHabitAwaitingBuilding == other.activeHabitAwaitingBuilding &&
            todayDurationMs == other.todayDurationMs &&
            todayCompletedRounds == other.todayCompletedRounds &&
            todayTargetRounds == other.todayTargetRounds &&
            todayGoalEnabled == other.todayGoalEnabled &&
            todayGoalReached == other.todayGoalReached &&
            monumentCount == other.monumentCount &&
            totalFocusMs == other.totalFocusMs &&
            todayQuarters.contentEquals(other.todayQuarters) &&
            heatmapLevels.contentEquals(other.heatmapLevels) &&
            heatmapGoalMet.contentEquals(other.heatmapGoalMet) &&
            heatmapFestive.contentEquals(other.heatmapFestive) &&
            heatmapActiveDays == other.heatmapActiveDays &&
            notesEnabled == other.notesEnabled &&
            activeNotes == other.activeNotes &&
            activeNotesTotal == other.activeNotesTotal &&
            topSubtasks == other.topSubtasks &&
            countdownTitle == other.countdownTitle &&
            countdownDate == other.countdownDate &&
            todayOccasionName == other.todayOccasionName &&
            todayOccasionEmblem == other.todayOccasionEmblem
    }

    override fun hashCode(): Int = toJson().hashCode()

    companion object {
        const val SCHEMA_VERSION = 1
        const val HEATMAP_WEEKS = 18
        const val HEATMAP_DAYS = HEATMAP_WEEKS * 7

        fun heatmapBand(durationMs: Long): Int = when {
            durationMs <= 0L -> 0
            durationMs < 3L * 3600_000L -> 1
            durationMs < 6L * 3600_000L -> 2
            durationMs < 9L * 3600_000L -> 3
            else -> 4
        }

        fun fromJson(raw: String?): WidgetSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                if (obj.optInt("schema", 0) != SCHEMA_VERSION) return null
                val notesArr = obj.optJSONArray("activeNotes")
                val notes = if (notesArr != null) List(notesArr.length()) { notesArr.optString(it, "") }.filter { it.isNotEmpty() } else emptyList()
                val subArr = obj.optJSONArray("topSubtasks")
                val subtasks = if (subArr != null) {
                    List(subArr.length()) { idx ->
                        val row = subArr.getJSONObject(idx)
                        WidgetSubtaskItem(row.optInt("o", idx + 1), row.optString("t", ""), row.optInt("p", 0))
                    }
                } else emptyList()
                val levels = decodeDigits(obj.optString("heatmapLevels", ""), HEATMAP_DAYS)
                val gold = decodeBits(obj.optString("heatmapGoalMet", ""), HEATMAP_DAYS)
                val festive = decodeBits(obj.optString("heatmapFestive", ""), HEATMAP_DAYS)
                WidgetSnapshot(
                    savedAtMs = obj.optLong("savedAtMs", 0L),
                    hasWorkspace = obj.optBoolean("hasWorkspace", false),
                    language = obj.optString("language", "zh-CN"),
                    themeMode = obj.optString("themeMode", "system"),
                    todayDate = obj.optString("todayDate", ""),
                    environment = obj.optString("environment", "ocean-island"),
                    phase = obj.optString("phase", "IDLE"),
                    deadlineMs = if (obj.has("deadlineMs") && !obj.isNull("deadlineMs")) obj.getLong("deadlineMs") else null,
                    extensionStartedAtMs = if (obj.has("extensionStartedAtMs") && !obj.isNull("extensionStartedAtMs")) obj.getLong("extensionStartedAtMs") else null,
                    currentRound = obj.optInt("currentRound", 0),
                    totalRounds = obj.optInt("totalRounds", 0),
                    activeProjectTitle = if (obj.has("activeProjectTitle") && !obj.isNull("activeProjectTitle")) obj.getString("activeProjectTitle") else null,
                    activeProjectHabit = obj.optBoolean("activeProjectHabit", false),
                    activeProjectProgress = obj.optInt("activeProjectProgress", 0),
                    activeProjectOrdinal = obj.optInt("activeProjectOrdinal", 1),
                    activeSubtaskTitle = if (obj.has("activeSubtaskTitle") && !obj.isNull("activeSubtaskTitle")) obj.getString("activeSubtaskTitle") else null,
                    activeSubtaskProgress = obj.optInt("activeSubtaskProgress", 0),
                    habitCycle = if (obj.has("habitCycle") && !obj.isNull("habitCycle")) obj.getInt("habitCycle") else null,
                    habitCompleted = obj.optInt("habitCompleted", 0),
                    habitTarget = obj.optInt("habitTarget", 0),
                    activeHabitAwaitingBuilding = obj.optBoolean("activeHabitAwaitingBuilding", false),
                    todayDurationMs = obj.optLong("todayDurationMs", 0L),
                    todayCompletedRounds = obj.optInt("todayCompletedRounds", 0),
                    todayTargetRounds = obj.optInt("todayTargetRounds", 8),
                    todayGoalEnabled = obj.optBoolean("todayGoalEnabled", true),
                    todayGoalReached = obj.optBoolean("todayGoalReached", false),
                    monumentCount = obj.optInt("monumentCount", 0),
                    totalFocusMs = obj.optLong("totalFocusMs", 0L),
                    todayQuarters = decodeQuarters(obj.optString("todayQuarters", "")),
                    heatmapLevels = levels,
                    heatmapGoalMet = gold,
                    heatmapFestive = festive,
                    heatmapActiveDays = obj.optInt("heatmapActiveDays", levels.count { it > 0 }),
                    notesEnabled = obj.optBoolean("notesEnabled", false),
                    activeNotes = notes,
                    activeNotesTotal = obj.optInt("activeNotesTotal", notes.size),
                    topSubtasks = subtasks,
                    countdownTitle = if (obj.has("countdownTitle") && !obj.isNull("countdownTitle")) obj.getString("countdownTitle") else null,
                    countdownDate = if (obj.has("countdownDate") && !obj.isNull("countdownDate")) obj.getString("countdownDate") else null,
                    todayOccasionName = if (obj.has("todayOccasionName") && !obj.isNull("todayOccasionName")) obj.getString("todayOccasionName") else null,
                    todayOccasionEmblem = if (obj.has("todayOccasionEmblem") && !obj.isNull("todayOccasionEmblem")) obj.getString("todayOccasionEmblem") else null,
                )
            }.getOrNull()
        }

        private fun encodeQuarters(values: IntArray): String = buildString(96) {
            for (i in 0 until 96) {
                val v = values.getOrElse(i) { -1 }
                append(if (v in 0..4) ('0' + v) else '.')
            }
        }

        private fun decodeQuarters(raw: String): IntArray = IntArray(96) { i ->
            val ch = raw.getOrNull(i) ?: '.'
            if (ch in '0'..'4') ch - '0' else -1
        }

        private fun encodeDigits(values: IntArray, size: Int): String = buildString(size) {
            for (i in 0 until size) append(('0' + values.getOrElse(i) { 0 }.coerceIn(0, 9)))
        }

        private fun decodeDigits(raw: String, size: Int): IntArray = IntArray(size) { i ->
            val ch = raw.getOrNull(i) ?: '0'
            if (ch in '0'..'9') ch - '0' else 0
        }

        private fun encodeBits(values: BooleanArray, size: Int): String = buildString(size) {
            for (i in 0 until size) append(if (values.getOrElse(i) { false }) '1' else '0')
        }

        private fun decodeBits(raw: String, size: Int): BooleanArray = BooleanArray(size) { i ->
            raw.getOrNull(i) == '1'
        }
    }
}
