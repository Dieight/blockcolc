package com.blockcolc.preview

import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Four distinct calendar bands, a partly built workshop, and the snow coast
 * on which the native night-sky model can actually display the aurora. */
internal fun immersiveVisualFixture(): DomainDocument {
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
    apply(created + 100, "CreateProject", "projectId" to "glass-work", "title" to "窗边的建筑手记",
        "blueprintId" to "builtin-small-workshop", "subtasks" to JSONArray()
            .put(JSONObject().put("id", "glass-chapter").put("title", "记录今天的施工细节")))
    var sequence = 0
    for ((index, hours) in listOf(1, 4, 7, 10).withIndex()) {
        val start = today.minusDays((5 - index).toLong()).atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        repeat(hours) { hour ->
            val at = start + hour * 3_600_100L
            val id = "glass-session-${++sequence}"
            apply(at, "StartFocus", "sessionId" to id, "subtaskId" to "glass-chapter", "plannedDurationMs" to 3_600_000)
            apply(at + 3_600_000, "CompleteFocus")
            apply(at + 3_600_010, "ReportSubtaskProgress", "reportId" to "glass-report-$sequence",
                "focusSessionIds" to JSONArray(listOf(id)), "subtaskId" to "glass-chapter", "progressBasisPoints" to sequence * 270)
        }
    }
    return state
}
