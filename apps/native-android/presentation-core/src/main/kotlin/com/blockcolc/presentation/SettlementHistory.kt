package com.blockcolc.presentation

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.domain.SettlementPlan
import com.blockcolc.focus.FocusProjection
import org.json.JSONObject
import java.time.LocalDate

data class ConstructionDay(
    val date: Long,
    val completion: Int,
    val durationMs: Long,
    val subjects: List<String>,
    val known: Boolean,
)

data class HistoryPlot(
    val index: Long,
    val buildingId: String,
    val title: String,
    val kind: String,
    val blueprintId: String,
    val born: Long,
    val days: List<ConstructionDay>,
) {
    fun at(date: Long): ConstructionDay? {
        val i = days.binarySearchBy(date) { it.date }
        return days.getOrNull(if (i >= 0) i else -i-2)
    }
    fun progress(date: Long) = at(date)?.completion ?: 0
    fun added(first: Long, last: Long) = (progress(last) - progress(first - 1)).coerceAtLeast(0)
}

data class SettlementHistory(
    val today: Long,
    val environment: String,
    val plan: SettlementPlan,
    val nextIndex: Long,
    val plots: List<HistoryPlot>,
    val pending: Map<String,Long> = emptyMap(),
) {
    val beginning = (plots.minOfOrNull { it.born } ?: today) - 1
    val incomplete = plots.any { plot -> plot.days.any { !it.known } }
    // Film time is distributed across days with construction, not across idle years.
    val milestones: List<Long> by lazy {
        (listOf(beginning, today) + plots.flatMap { plot ->
            listOf(plot.born) + plot.days.map { it.date }
        }).distinct().sorted()
    }

    companion object {
        private class Step(var progress: Int? = null, var time: Long = 0, var known: Boolean = true) {
            val subjects = linkedSetOf<String>()
        }

        /** Read only headers. Never parse voxel bodies or write state while scrubbing. */
        fun read(doc: DomainDocument, now: Long, history: Boolean = true): SettlementHistory {
            val root = doc.projectionJson()
            fun rows(key: String) = root.getJSONArray(key).let { a -> List(a.length()) { a.getJSONObject(it) } }
            val zone = root.getJSONObject("calendar").getString("timeZone")
            fun date(instant: String) = LocalDate.parse(DomainTime.localDate(instant, zone)).toEpochDay()
            val today = date(DomainTime.format(now))
            val settings = root.getJSONObject("worldSettings")
            val projects = rows("projects")
            val habits = rows("habitBuildings").filter { !it.optBoolean("deleted", false) }
            val visible = projects.filter { it.getString("status") != "deleted" && it.optJSONObject("habit")?.optBoolean("awaitingNextBuilding") != true }
            val steps = hashMapOf<String, MutableMap<Long, Step>>()
            fun step(id: String, day: Long) = steps.getOrPut(id) { sortedMapOf() }.getOrPut(minOf(day,today)) { Step() }
            val birth = projects.associate { it.getString("id") to date(it.getString("createdAt")) }
            if (history) {
                val attribution = FocusProjection.reportedAttribution(root).getJSONArray("sessions")
                for (i in 0 until attribution.length()) {
                    val row = attribution.getJSONObject(i)
                    val kind = row.getString("kind")
                    if (kind == "unallocated") continue
                    val id = row.getString(if (kind == "habit-building") "targetId" else "projectId")
                    val event = step(id, date(row.getString("endedAt")))
                    event.time += FocusProjection.reportedDuration(row)
                    if (!row.isNull("subtaskTitle")) event.subjects.add(row.getString("subtaskTitle"))
                }
                val byProject = rows("progressReports").groupBy { it.getString("projectId") }
                for (project in visible) {
                    if (project.getString("kind") != "finite") continue
                    val id = project.getString("id")
                    val tasks = project.getJSONArray("subtasks")
                    val titles = (0 until tasks.length()).associate {
                        val task = tasks.getJSONObject(it)
                        task.getString("id") to task.getString("title")
                    }
                    val progress = mutableMapOf<String, Int>()
                    var total = 0L
                    for (row in byProject[id].orEmpty().sortedBy { it.getString("reportedAt") }) {
                        val task = row.getString("subtaskId")
                        val next = row.getInt("progressBasisPoints")
                        total += next - (progress.put(task, next) ?: 0)
                        val event = step(id, date(row.getString("reportedAt")))
                        event.progress = (total / maxOf(1,tasks.length())).toInt().coerceIn(0,10000)
                        titles[task]?.let(event.subjects::add)
                        if (row.optBoolean("shared")) event.known = false
                    }
                }
                val sessions = rows("focusHistory").associateBy { it.getString("id") }
                fun habitGrowth(id: String, source: JSONObject, key: String) {
                    val ids = source.getJSONArray(key)
                    val phases = (0 until ids.length()).mapNotNull {
                        sessions[ids.getString(it)]?.let { session ->
                            val field = if (session.has("settledAt")) "settledAt" else if (session.has("completedAt")) "completedAt" else "interruptedAt"
                            date(session.getString(field))
                        }
                    }.sorted()
                    for ((i,day) in phases.withIndex()) {
                        val event = step(id, day)
                        event.progress = (i + 1) * 10000 / source.getInt("targetRounds")
                        if (phases.size != ids.length()) event.known = false
                    }
                }
                for (building in habits) habitGrowth(building.getString("id"), building,"focusSessionIds")
                for (project in visible) project.optJSONObject("habit")?.let {
                    habitGrowth(project.getString("id"), it, "completedFocusSessionIds")
                }
            }
            fun plot(owner: JSONObject, sealed: Boolean): HistoryPlot {
                val id = owner.getString("id")
                val trail = steps[id].orEmpty()
                val project = if (sealed) owner.getString("habitProjectId") else id
                val cycle = if (sealed) owner.getLong("cycleNumber") else owner.optJSONObject("habit")?.getLong("cycleNumber") ?: 1L
                val firstRecord = trail.keys.firstOrNull()
                val fallback = if (sealed) date(owner.getString("completedAt")) else today
                val first = if (cycle > 1) firstRecord ?: fallback else birth[project] ?: fallback
                val born = minOf(today, first, firstRecord ?: first)
                val actual = if (sealed) 10000 else DomainEngine.progress(owner)
                // Old backups may have a final value without the supporting reports.
                // Show that value only at a known endpoint, never spread it across earlier days.
                if ((trail.values.lastOrNull { it.progress != null }?.progress ?: 0) != actual) {
                    val event = step(id, maxOf(fallback,trail.keys.lastOrNull() ?: born))
                    event.progress = actual
                    event.known = !history
                }
                var progress = 0
                val days = steps[id].orEmpty().map { (day,event) ->
                    progress = event.progress ?: progress
                    ConstructionDay(day, progress, event.time, event.subjects.toList(), event.known)
                }
                return HistoryPlot(owner.getLong("settlementIndex"),id,
                    owner.getString(if(sealed) "habitTitle" else "title"),if(sealed) "habit" else owner.getString("kind"),
                    owner.getString("blueprintId"),born,days)
            }
            val next = (projects + habits).maxOfOrNull { it.getLong("settlementIndex") }?.plus(1) ?: 0L
            return SettlementHistory(today, settings.getString("environmentStyle"),SettlementPlan.fromSettings(settings),next,
                (visible.map { plot(it,false) } + habits.map { plot(it,true) }).sortedBy { it.index },
                projects.filter { it.optJSONObject("habit")?.optBoolean("awaitingNextBuilding")==true }.associate { it.getString("id") to it.getLong("settlementIndex") })
        }
    }
}
