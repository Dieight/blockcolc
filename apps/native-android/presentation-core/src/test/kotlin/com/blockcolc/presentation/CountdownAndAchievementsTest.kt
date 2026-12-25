package com.blockcolc.presentation

import com.blockcolc.domain.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CountdownAndAchievementsTest {
    private val baseNow = DomainTime.millis("2026-12-18T08:00:00.000Z")

    private fun exec(doc: DomainDocument, type: String, now: Long = baseNow, vararg fields: Pair<String, Any?>): DomainDocument {
        val result = DomainEngine.execute(doc, DomainEngine.command(type, *fields), now)
        assertTrue("$type failed: ${result.error}", result.ok)
        return result.state
    }

    @Test fun countdownTierThresholdsMatchSpec() {
        assertEquals("stone", CountdownStageSummary.tierFor(0L, 0, 0))
        assertEquals("stone", CountdownStageSummary.tierFor(2L * 3600_000L - 1L, 3, 0))
        assertEquals("bronze", CountdownStageSummary.tierFor(2L * 3600_000L, 0, 0))
        assertEquals("bronze", CountdownStageSummary.tierFor(0L, 4, 0))
        assertEquals("bronze", CountdownStageSummary.tierFor(0L, 0, 1))
        assertEquals("silver", CountdownStageSummary.tierFor(8L * 3600_000L, 0, 0))
        assertEquals("silver", CountdownStageSummary.tierFor(0L, 16, 0))
        assertEquals("silver", CountdownStageSummary.tierFor(0L, 0, 2))
        assertEquals("gold", CountdownStageSummary.tierFor(20L * 3600_000L, 0, 0))
        assertEquals("gold", CountdownStageSummary.tierFor(0L, 40, 0))
        assertEquals("gold", CountdownStageSummary.tierFor(0L, 0, 3))
    }

    @Test fun countdownConfigureSettleAndProjectionWorkEndToEnd() {
        var doc = DomainEngine.initial("Asia/Shanghai")
        val projectCreated = DomainTime.millis("2025-01-01T00:00:00.000Z")
        doc = exec(doc, "CreateProject", projectCreated, "projectId" to "p1", "title" to "Study", "blueprintId" to "cottage",
            "subtasks" to JSONArray().put(JSONObject().put("id", "t1").put("title", "Read")))
        doc = exec(doc, "ConfigureCountdown", baseNow, "countdown" to JSONObject()
            .put("id", "cd-exam")
            .put("title", "Final Exam")
            .put("createdDate", "2026-12-01")
            .put("targetDate", "2026-12-18"))
        val dayMs = 2L * 3600_000L + 15L * 60_000L
        val s1 = DomainTime.millis("2026-12-05T02:00:00.000Z")
        val s2 = DomainTime.millis("2026-12-19T02:00:00.000Z")
        val raw = JSONObject(StrictJson.render(doc.json()))
        raw.getJSONArray("focusHistory").put(JSONObject()
            .put("id", "s-in")
            .put("status", "completed")
            .put("projectId", "p1")
            .put("subtaskId", "t1")
            .put("startedAt", DomainTime.format(s1 - dayMs))
            .put("endsAt", DomainTime.format(s1))
            .put("completedAt", DomainTime.format(s1))
            .put("completedLocalDate", "2026-12-05")
            .put("timeZoneAtStart", "Asia/Shanghai")
            .put("plannedDurationMs", dayMs)
            .put("actualDurationMs", dayMs)
            .put("marathon", false))
        raw.getJSONArray("focusHistory").put(JSONObject()
            .put("id", "s-after")
            .put("status", "completed")
            .put("projectId", "p1")
            .put("subtaskId", "t1")
            .put("startedAt", DomainTime.format(s2 - 3600_000L))
            .put("endsAt", DomainTime.format(s2))
            .put("completedAt", DomainTime.format(s2))
            .put("completedLocalDate", "2026-12-19")
            .put("timeZoneAtStart", "Asia/Shanghai")
            .put("plannedDurationMs", 3600_000L)
            .put("actualDurationMs", 3600_000L)
            .put("marathon", false))
        val parsed = DomainDocument.parse(StrictJson.render(raw))
        val proj = WorkspaceProjection.from(parsed, DomainTime.millis("2026-12-20T04:00:00.000Z"))
        val cd = checkNotNull(proj.countdown)
        assertEquals("cd-exam", cd.id)
        val trophy = CountdownStageSummary.compute(proj, cd, "2026-12-20T04:00:00.000Z")
        assertEquals("bronze", trophy.tier)
        assertEquals(dayMs, trophy.durationMs)
        assertEquals(1, trophy.completedRounds)
        assertEquals(1, trophy.activeDays)
        assertEquals("2026-12-05", trophy.longestDayDate)

        val settled = exec(parsed, "SettleCountdown", DomainTime.millis("2026-12-20T04:00:00.000Z"), "trophy" to trophy.json())
        val after = WorkspaceProjection.from(settled, DomainTime.millis("2026-12-20T04:00:00.000Z"))
        assertNull(after.countdown)
        assertEquals(1, after.countdownTrophies.size)
        assertEquals("cd-exam", after.countdownTrophies.single().id)
        assertTrue(after.achievements.single { it.definition.id == "countdown-first" }.unlocked)
    }

    @Test fun newAndHiddenAchievementsUnlockFromDiscoveryTimeHolidaysAndMarathon() {
        var doc = DomainEngine.initial("Asia/Shanghai")
        val projectCreated = DomainTime.millis("2025-01-01T00:00:00.000Z")
        doc = exec(doc, "CreateProject", projectCreated, "projectId" to "p1", "title" to "Study", "blueprintId" to "cottage",
            "subtasks" to JSONArray().put(JSONObject().put("id", "t1").put("title", "Read")))
        doc = exec(doc, "ConfigureBirthday", baseNow, "enabled" to true, "month" to 10, "day" to 1)
        doc = exec(doc, "RecordDiscovery", baseNow, "flag" to "egg-brand-sprout")
        doc = exec(doc, "RecordDiscovery", baseNow, "flag" to "weather-snow-focus")
        val raw = JSONObject(StrictJson.render(doc.json()))
        fun addSession(id: String, completedAt: String, localDate: String, durationMs: Long, marathon: Boolean = false) {
            val endMs = DomainTime.millis(completedAt)
            raw.getJSONArray("focusHistory").put(JSONObject()
                .put("id", id)
                .put("status", "completed")
                .put("projectId", "p1")
                .put("subtaskId", "t1")
                .put("startedAt", DomainTime.format(endMs - durationMs))
                .put("endsAt", completedAt)
                .put("completedAt", completedAt)
                .put("completedLocalDate", localDate)
                .put("timeZoneAtStart", "Asia/Shanghai")
                .put("plannedDurationMs", durationMs)
                .put("actualDurationMs", durationMs)
                .put("marathon", marathon))
        }
        // 06:15 Asia/Shanghai on Jan 1 (early-bird + holiday #1)
        addSession("s-h1", "2025-12-31T22:15:00.000Z", "2026-01-01", 25L * 60_000L)
        // 02:30 Asia/Shanghai on Jan 2 (night-owl + deep-flow-hour + marathon 4 rounds)
        addSession("session:m1:1:a", "2026-01-01T18:30:00.000Z", "2026-01-02", 60L * 60_000L, marathon = true)
        addSession("session:m1:2:b", "2026-01-01T19:30:00.000Z", "2026-01-02", 25L * 60_000L, marathon = true)
        addSession("session:m1:3:c", "2026-01-01T20:30:00.000Z", "2026-01-02", 25L * 60_000L, marathon = true)
        addSession("session:m1:4:d", "2026-01-01T21:30:00.000Z", "2026-01-02", 25L * 60_000L, marathon = true)
        // Extra 4 rounds on 2026-01-02 to hit day-rounds-eight (4 + 4 = 8)
        for (i in 1..4) {
            addSession("s-d-$i", "2026-01-02T0${i + 1}:00:00.000Z", "2026-01-02", 25L * 60_000L)
        }
        // Oct 1 (birthday + holiday #2)
        addSession("s-h2", "2026-10-01T04:00:00.000Z", "2026-10-01", 25L * 60_000L)
        // Dec 25 (holiday #3)
        addSession("s-h3", "2026-12-25T04:00:00.000Z", "2026-12-25", 25L * 60_000L)
        // 5 distinct blueprints via completed habit buildings (evaluate directly via projection JSON for concise fixtures)
        val state = DomainDocument.parse(StrictJson.render(raw)).projectionJson()
        val blueprints = listOf("b1", "b2", "b3", "b4", "b5")
        blueprints.forEachIndexed { idx, bp ->
            state.getJSONArray("habitBuildings").put(JSONObject()
                .put("id", "hb-$idx")
                .put("habitProjectId", "hp-$idx")
                .put("habitTitle", "Habit $idx")
                .put("blueprintId", bp)
                .put("importedBlueprint", JSONObject.NULL)
                .put("completedAt", "2026-02-0${idx + 1}T05:00:00.000Z")
                .put("cycleNumber", idx + 1)
                .put("settlementIndex", idx)
                .put("targetRounds", 10)
                .put("focusSessionIds", JSONArray()))
        }
        val progress = AchievementProjection.from(state).associateBy { it.definition.id }
        assertEquals(42, progress.size)
        assertTrue(progress.getValue("egg-brand-sprout").unlocked)
        assertTrue(progress.getValue("weather-snow-focus").unlocked)
        assertFalse(progress.getValue("weather-rain-focus").unlocked)
        assertFalse(progress.getValue("egg-stats-clock").unlocked)
        assertTrue(progress.getValue("night-owl").unlocked)
        assertTrue(progress.getValue("early-bird").unlocked)
        assertTrue(progress.getValue("deep-flow-hour").unlocked)
        assertTrue(progress.getValue("marathon-four").unlocked)
        assertTrue(progress.getValue("day-rounds-eight").unlocked)
        assertTrue(progress.getValue("blueprints-five").unlocked)
        assertTrue(progress.getValue("birthday-focus").unlocked)
        assertTrue(progress.getValue("holiday-first").unlocked)
        assertTrue(progress.getValue("holiday-three").unlocked)
        assertTrue(progress.getValue("year-end-flame").unlocked)
        assertTrue(progress.getValue("year-end-flame").definition.hidden)
        assertFalse(progress.getValue("streak-seven").unlocked)
        assertTrue(progress.getValue("egg-brand-sprout").definition.hidden)
        assertFalse(progress.getValue("marathon-four").definition.hidden)
        assertEquals("座奖杯", progress.getValue("countdown-first").definition.unit)
    }
}
