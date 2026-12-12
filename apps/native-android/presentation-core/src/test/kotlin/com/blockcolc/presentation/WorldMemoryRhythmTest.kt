package com.blockcolc.presentation

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WorldMemoryRhythmTest {
    @Test fun computesEarliestStartDateAndPeakHourForFiniteMonumentAndHalfHourZone() {
        val state = JSONObject()
            .put("calendar", JSONObject().put("timeZone", "Asia/Shanghai"))
            .put("activeProjectId", JSONObject.NULL)
            .put("worldSettings", JSONObject().put("environmentStyle", "ocean-island"))
            .put("decorationBlueprintResources", JSONArray())
            .put("birthdayRewards", JSONArray())
            .put("holidayRewards", JSONArray())
            .put("decorationRewards", JSONArray())
            .put("habitBuildings", JSONArray())
            .put(
                "projects",
                JSONArray().put(
                    JSONObject()
                        .put("id", "p1")
                        .put("kind", "finite")
                        .put("status", "monument")
                        .put("title", "Lighthouse")
                        .put("blueprintId", "bp1")
                        .put("settlementIndex", 0)
                        .put(
                            "subtasks",
                            JSONArray().put(
                                JSONObject().put("id", "t1").put("title", "Tower").put("progressBasisPoints", 10000),
                            ),
                        ),
                ),
            )
            .put(
                "projectConditions",
                JSONArray().put(JSONObject().put("projectId", "p1").put("conditionBasisPoints", 10000)),
            )
            .put(
                "progressReports",
                JSONArray().put(
                    JSONObject()
                        .put("projectId", "p1")
                        .put("subtaskId", "t1")
                        .put("progressBasisPoints", 10000)
                        .put("reportedAt", "2026-12-04T12:00:00.000Z")
                        .put("focusSessionIds", JSONArray().put("s1").put("s2").put("s3")),
                ),
            )
            .put(
                "focusHistory",
                JSONArray()
                    // 2026-12-01 09:00 +08:00 (25 min)
                    .put(
                        JSONObject()
                            .put("id", "s1")
                            .put("projectId", "p1")
                            .put("status", "completed")
                            .put("startedAt", "2026-12-01T01:00:00.000Z")
                            .put("completedLocalDate", "2026-12-01")
                            .put("timeZoneAtStart", "Asia/Shanghai")
                            .put("actualDurationMs", 25 * 60_000L),
                    )
                    // 2026-12-03 21:00 +08:00 (50 min)
                    .put(
                        JSONObject()
                            .put("id", "s2")
                            .put("projectId", "p1")
                            .put("status", "completed")
                            .put("startedAt", "2026-12-03T13:00:00.000Z")
                            .put("completedLocalDate", "2026-12-03")
                            .put("timeZoneAtStart", "Asia/Shanghai")
                            .put("actualDurationMs", 50 * 60_000L),
                    )
                    // 2026-12-04 21:15 +05:30 (Asia/Kolkata half-hour timezone, 30 min -> hour 21)
                    .put(
                        JSONObject()
                            .put("id", "s3")
                            .put("projectId", "p1")
                            .put("status", "completed")
                            .put("startedAt", "2026-12-04T15:45:00.000Z")
                            .put("completedLocalDate", "2026-12-04")
                            .put("timeZoneAtStart", "Asia/Kolkata")
                            .put("actualDurationMs", 30 * 60_000L),
                    ),
            )
        val attribution = listOf("s1" to 25, "s2" to 50, "s3" to 30).map { (sid, mins) ->
            JSONObject()
                .put("sessionId", sid)
                .put("kind", "finite-subtask")
                .put("projectId", "p1")
                .put("targetId", "t1")
                .put("subtaskId", "t1")
                .put("status", "completed")
                .put("actualDurationMs", mins * 60_000L)
                .put("countedRound", true)
        }
        val memories = WorldMemoryProjection.from(state, attribution)
        val archive = memories.archives.single()
        assertEquals("2026-12-01", archive.startedAt)
        assertEquals(21, archive.peakHour)
    }
}
