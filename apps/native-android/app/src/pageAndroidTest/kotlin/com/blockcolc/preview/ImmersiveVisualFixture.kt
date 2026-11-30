package com.blockcolc.preview

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Two partial builds and a completed monument, all drawn from saved user projects. */
internal fun immersiveVisualFixture(activeProject: String = "glass-work"): DomainDocument {
    require(activeProject == "glass-work" || activeProject == "archive-house")
    val zone = ZoneId.of("Asia/Shanghai")
    val today = LocalDate.now(zone)
    var state = DomainEngine.initial(zone.id)
    fun apply(at: Long, type: String, vararg args: Pair<String, Any?>) {
        val result = DomainEngine.execute(state, DomainEngine.command(type, *args), at)
        check(result.ok) { "$type: ${result.error}" }
        state = result.state
    }
    val created = today.minusDays(9).atStartOfDay(zone).toInstant().toEpochMilli()
    apply(created, "ConfigureWorldEnvironment", "environmentStyle" to "mosaic-coast")
    apply(created + 25, "CreateProject", "projectId" to "village-memorial", "title" to "村口纪念堂",
        "blueprintId" to "builtin-village-chapel", "subtasks" to JSONArray()
            .put(JSONObject().put("id", "memorial-roof").put("title", "完成纪念堂")))
    apply(created + 50, "CreateProject", "projectId" to "archive-house", "title" to "河岸藏书室",
        "blueprintId" to "builtin-timber-house", "subtasks" to JSONArray()
            .put(JSONObject().put("id", "archive-shelf").put("title", "整理书架")))
    apply(created + 100, "CreateProject", "projectId" to "glass-work", "title" to "窗边的建筑手记",
        "blueprintId" to "builtin-small-workshop", "subtasks" to JSONArray()
            .put(JSONObject().put("id", "glass-chapter").put("title", "记录今天的施工细节")))
    var sequence = 0
    for ((index, hours) in listOf(1, 4, 7, 10).withIndex()) {
        val start = today.minusDays((5 - index).toLong()).atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        repeat(hours) { hour ->
            val at = start + hour * 3_600_100L
            val id = "glass-session-${++sequence}"
            val owner = when(sequence) { 1 -> "archive-house"; 2 -> "village-memorial"; else -> "glass-work" }
            val task = when(sequence) { 1 -> "archive-shelf"; 2 -> "memorial-roof"; else -> "glass-chapter" }
            val progress = when(sequence) { 1 -> 8250; 2 -> 10000; else -> sequence * 270 }
            if (sequence <= 3) apply(at - 50, "SwitchActiveProject", "projectId" to owner)
            apply(at, "StartFocus", "sessionId" to id, "subtaskId" to task, "plannedDurationMs" to 3_600_000)
            apply(at + 3_600_000, "CompleteFocus")
            apply(at + 3_600_010, "ReportSubtaskProgress", "reportId" to "glass-report-$sequence",
                "focusSessionIds" to JSONArray(listOf(id)), "subtaskId" to task, "progressBasisPoints" to progress)
        }
    }
    if (activeProject == "archive-house") {
        apply(today.atStartOfDay(zone).toInstant().toEpochMilli(), "SwitchActiveProject", "projectId" to activeProject)
    }
    return state
}
