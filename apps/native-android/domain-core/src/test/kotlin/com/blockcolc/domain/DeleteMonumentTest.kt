package com.blockcolc.domain

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeleteMonumentTest {
    private val baseNow = DomainTime.millis("2026-10-01T08:00:00.000Z")

    private fun run(doc: DomainDocument, command: JSONObject, now: Long): DomainDocument {
        val res = DomainEngine.execute(doc, command, now)
        assertTrue("Command ${command.getString("type")} failed: ${res.error}", res.ok)
        DomainValidation.validate(res.state.json())
        return res.state
    }

    private fun decorationBlueprint(): JSONObject = JSONObject()
        .put("schemaVersion", 1)
        .put("id", "deco-1")
        .put("title", "Lantern")
        .put("bounds", JSONObject().put("minX", 0).put("maxX", 0).put("minY", 0).put("maxY", 0).put("minZ", 0).put("maxZ", 0))
        .put("voxels", JSONArray().put(JSONObject().put("x", 0).put("y", 0).put("z", 0).put("materialId", "stone").put("stage", "foundation").put("buildOrder", 0)))

    @Test fun tierOneDeletesFinishedFiniteMonumentWhileKeepingHistoryGoalsAndRewards() {
        var doc = DomainEngine.initial("UTC")
        doc = run(doc, JSONObject().put("type", "ImportDecorationBlueprint").put("blueprint", decorationBlueprint()), baseNow - 500)
        doc = run(doc, JSONObject().put("type", "SetDailyGoal").put("date", "2026-10-01").put("targetPomodoros", 1), baseNow)
        doc = run(doc, JSONObject()
            .put("type", "CreateProject")
            .put("projectId", "p1")
            .put("title", "Finished Tower")
            .put("blueprintId", "builtin-small-workshop")
            .put("subtasks", JSONArray().put(JSONObject().put("id", "s1").put("title", "Build"))), baseNow + 1000)
        doc = run(doc, JSONObject().put("type", "StartFocus").put("sessionId", "f1").put("subtaskId", "s1").put("plannedDurationMs", 60_000), baseNow + 2000)
        doc = run(doc, JSONObject().put("type", "CompleteFocus"), baseNow + 62_000)
        doc = run(doc, JSONObject().put("type", "ReportSubtaskProgress").put("reportId", "r1").put("focusSessionIds", JSONArray().put("f1")).put("subtaskId", "s1").put("progressBasisPoints", 10000), baseNow + 63_000)

        val before = doc.json()
        assertEquals("monument", before.getJSONArray("projects").getJSONObject(0).getString("status"))
        assertEquals(1, before.getJSONArray("focusHistory").length())
        assertEquals(1, before.getJSONArray("decorationRewards").length())

        doc = run(doc, JSONObject().put("type", "DeleteMonument").put("buildingId", "p1").put("purgeHistory", false), baseNow + 64_000)
        val after = doc.json()
        assertEquals("deleted", after.getJSONArray("projects").getJSONObject(0).getString("status"))
        assertEquals(1, after.getJSONArray("focusHistory").length())
        assertEquals(1, after.getJSONArray("progressReports").length())
        assertEquals(1, after.getJSONArray("decorationRewards").length())
        assertFalse(after.getJSONArray("dailyGoals").getJSONObject(0).isNull("reachedAt"))
    }

    @Test fun tierTwoPurgesExclusiveHistoryCascadesRewardsAndPreservesSharedMarathon() {
        var doc = DomainEngine.initial("UTC")
        doc = run(doc, JSONObject().put("type", "ImportDecorationBlueprint").put("blueprint", decorationBlueprint()), baseNow - 500)
        doc = run(doc, JSONObject().put("type", "SetDailyGoal").put("date", "2026-10-01").put("targetPomodoros", 1), baseNow)
        doc = run(doc, JSONObject()
            .put("type", "CreateProject")
            .put("projectId", "p1")
            .put("title", "Tower One")
            .put("blueprintId", "builtin-small-workshop")
            .put("subtasks", JSONArray()
                .put(JSONObject().put("id", "s1").put("title", "Base"))
                .put(JSONObject().put("id", "s2").put("title", "Roof"))), baseNow + 1000)
        doc = run(doc, JSONObject()
            .put("type", "CreateProject")
            .put("projectId", "p2")
            .put("title", "Tower Two")
            .put("blueprintId", "builtin-small-workshop")
            .put("subtasks", JSONArray().put(JSONObject().put("id", "s3").put("title", "Walls"))), baseNow + 2000)
        doc = run(doc, JSONObject().put("type", "SwitchActiveProject").put("projectId", "p1"), baseNow + 3000)

        // Exclusive focus on p1 -> reaches daily goal and grants decoration + National Day holiday reward (Oct 1).
        doc = run(doc, JSONObject().put("type", "StartFocus").put("sessionId", "f1").put("subtaskId", "s1").put("plannedDurationMs", 60_000), baseNow + 4000)
        doc = run(doc, JSONObject().put("type", "CompleteFocus"), baseNow + 64_000)
        doc = run(doc, JSONObject().put("type", "ReportSubtaskProgress").put("reportId", "r1").put("focusSessionIds", JSONArray().put("f1")).put("subtaskId", "s1").put("progressBasisPoints", 10000), baseNow + 65_000)

        // Shared marathon round hosted by p1, reported to p2 AND p1 (so f2 is shared with p2 and must be preserved).
        val dayTwo = DomainTime.millis("2026-10-02T08:00:00.000Z")
        doc = run(doc, JSONObject().put("type", "SetDailyGoal").put("date", "2026-10-02").put("targetPomodoros", 1), dayTwo - 1000)
        doc = run(doc, JSONObject().put("type", "StartFocus").put("sessionId", "f2").put("subtaskId", JSONObject.NULL).put("plannedDurationMs", 60_000).put("marathon", true).put("deferredSettlement", true), dayTwo)
        doc = run(doc, JSONObject().put("type", "CompleteFocus"), dayTwo + 60_000)
        doc = run(doc, JSONObject().put("type", "StartFocus").put("sessionId", "f3").put("subtaskId", JSONObject.NULL).put("plannedDurationMs", 60_000).put("marathon", true).put("deferredSettlement", true), dayTwo + 61_000)
        doc = run(doc, JSONObject().put("type", "CompleteFocus"), dayTwo + 121_000)
        doc = run(doc, JSONObject()
            .put("type", "ReportMarathonFocus")
            .put("focusSessionIds", JSONArray().put("f2").put("f3"))
            .put("entries", JSONArray()
                .put(JSONObject().put("projectId", "p2").put("subtaskId", "s3").put("reportId", "r2").put("progressBasisPoints", 5000).put("rounds", 1))
                .put(JSONObject().put("projectId", "p1").put("subtaskId", "s2").put("reportId", "r3").put("progressBasisPoints", 10000).put("rounds", 1)))
            .put("habitAllocations", JSONArray()), dayTwo + 122_000)

        val before = doc.json()
        assertEquals("monument", before.getJSONArray("projects").getJSONObject(0).getString("status"))
        assertEquals(3, before.getJSONArray("focusHistory").length())
        assertTrue(before.getJSONArray("decorationRewards").length() >= 1)
        assertTrue(before.getJSONArray("holidayRewards").length() >= 1)

        doc = run(doc, JSONObject().put("type", "DeleteMonument").put("buildingId", "p1").put("purgeHistory", true), dayTwo + 130_000)
        val after = doc.json()
        assertEquals("deleted", after.getJSONArray("projects").getJSONObject(0).getString("status"))
        // f1 and f3 were exclusive to p1; f2 was reported to p2 and MUST remain!
        val remainingIds = (0 until after.getJSONArray("focusHistory").length()).map { after.getJSONArray("focusHistory").getJSONObject(it).getString("id") }
        assertEquals(listOf("f2"), remainingIds)
        // Only r2 (for p2) remains in progressReports
        val remainingReports = (0 until after.getJSONArray("progressReports").length()).map { after.getJSONArray("progressReports").getJSONObject(it).getString("id") }
        assertEquals(listOf("r2"), remainingReports)
        // Oct 1 daily goal & decoration reward & holiday reward referencing f1 are cleared; Oct 2 remains intact
        val goals = (0 until after.getJSONArray("dailyGoals").length()).map { after.getJSONArray("dailyGoals").getJSONObject(it) }
        assertTrue(goals.first { it.getString("date") == "2026-10-01" }.isNull("reachedAt"))
        assertFalse(goals.first { it.getString("date") == "2026-10-02" }.isNull("reachedAt"))
        assertTrue((0 until after.getJSONArray("decorationRewards").length()).none { after.getJSONArray("decorationRewards").getJSONObject(it).getString("date") == "2026-10-01" })
        assertTrue((0 until after.getJSONArray("holidayRewards").length()).none { after.getJSONArray("holidayRewards").getJSONObject(it).getString("sourceSessionId") == "f1" })
    }

    @Test fun habitMonumentSupportsTierOneSoftDeleteAndTierTwoSplicePurge() {
        var doc = DomainEngine.initial("UTC")
        doc = run(doc, JSONObject()
            .put("type", "CreateHabitProject")
            .put("projectId", "h1")
            .put("title", "Reading")
            .put("blueprintId", "builtin-small-workshop")
            .put("targetRounds", 10), baseNow)
        var t = baseNow + 1000
        for (i in 1..10) {
            doc = run(doc, JSONObject().put("type", "StartFocus").put("sessionId", "hf$i").put("subtaskId", JSONObject.NULL).put("plannedDurationMs", 60_000), t)
            t += 60_000
            doc = run(doc, JSONObject().put("type", "CompleteFocus"), t)
            t += 1000
        }
        val buildingId = doc.json().getJSONArray("habitBuildings").getJSONObject(0).getString("id")

        // Tier 1 soft-deletes the habit building while preserving all 10 focus sessions
        val tierOne = run(doc, JSONObject().put("type", "DeleteMonument").put("buildingId", buildingId).put("purgeHistory", false), t + 1000)
        assertTrue(tierOne.json().getJSONArray("habitBuildings").getJSONObject(0).getBoolean("deleted"))
        assertEquals(10, tierOne.json().getJSONArray("focusHistory").length())

        // Re-deleting an already-deleted habit monument fails cleanly
        val dup = DomainEngine.execute(tierOne, JSONObject().put("type", "DeleteMonument").put("buildingId", buildingId).put("purgeHistory", false), t + 2000)
        assertFalse(dup.ok)

        // Tier 2 splices the habit building out and clears all 10 exclusive sessions
        val tierTwo = run(doc, JSONObject().put("type", "DeleteMonument").put("buildingId", buildingId).put("purgeHistory", true), t + 1000)
        assertEquals(0, tierTwo.json().getJSONArray("habitBuildings").length())
        assertEquals(0, tierTwo.json().getJSONArray("focusHistory").length())
    }

    @Test fun rejectsActiveFocusOrIncompleteProject() {
        var doc = DomainEngine.initial("UTC")
        doc = run(doc, JSONObject()
            .put("type", "CreateProject")
            .put("projectId", "p1")
            .put("title", "WIP")
            .put("blueprintId", "builtin-small-workshop")
            .put("subtasks", JSONArray().put(JSONObject().put("id", "s1").put("title", "Work"))), baseNow)
        val notDone = DomainEngine.execute(doc, JSONObject().put("type", "DeleteMonument").put("buildingId", "p1").put("purgeHistory", false), baseNow + 1000)
        assertFalse(notDone.ok)
        assertEquals("PROJECT_NOT_FOUND", notDone.error)
    }
}
