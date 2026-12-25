package com.blockcolc.preview

import com.blockcolc.presentation.TimerSurface
import com.blockcolc.storage.PlanMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedFocusModelTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun parsesSharedFocusSnapshotAndSynthesizesColdStartTimer() {
        val now = 1_766_650_000_000L
        val raw = JSONObject()
            .put("schema", 1)
            .put("epoch", "epoch-01")
            .put("version", 7)
            .put("serverTime", now)
            .put("phase", "focus")
            .put("planId", "plan-123")
            .put("sessionId", "session-1")
            .put("origin", "device-phone")
            .put("projectId", "proj-1")
            .put("projectTitle", "海边书屋")
            .put("projectKind", "finite")
            .put("subtaskId", "sub-1")
            .put("taskTitle", "整理读书笔记")
            .put("mode", "ROUNDS")
            .put("round", 2)
            .put("totalRounds", 3)
            .put("completedRounds", 1)
            .put("unsettledRounds", 0)
            .put("startedAt", now - 120_000L)
            .put("endsAt", now + 1_380_000L)
            .put("exactEndAt", JSONObject.NULL)
            .put("extensionStartedAt", JSONObject.NULL)
            .put("extensionRounds", 0)
            .put("automatic", true)
            .put("focusMs", 1_500_000L)
            .put("restMs", 300_000L)
            .put("terminalRest", false)
            .put("cancelled", false)
            .put("extendAfterPlan", false)
            .put("effectiveExcursions", 0)

        val snap = SharedFocusSnapshot.parse(raw)
        assertTrue(snap.isActivePlan)
        assertTrue(snap.isOrigin("device-phone"))
        assertFalse(snap.isOrigin("device-ipad"))
        assertEquals("海边书屋", snap.projectTitle)
        assertEquals("整理读书笔记", snap.taskTitle)

        val timer = snap.toTimerPresentation(now)
        assertNotNull(timer)
        assertEquals(TimerSurface.FOCUS, timer!!.surface)
        assertEquals("plan-123", timer.planId)
        assertEquals(1, timer.completedRounds)
        assertEquals(3, timer.totalRounds)
        assertEquals(1_380_000L, timer.remainingMs)
        assertTrue(timer.mayCancelRunning)
        assertEquals("整理读书笔记", timer.taskTitle)
    }

    @Test fun idleAndExternalSnapshotsProduceNoActiveOverlayTimer() {
        val base = JSONObject()
            .put("schema", 1).put("epoch", "e1").put("version", 0).put("serverTime", 1000L)
            .put("planId", JSONObject.NULL).put("sessionId", JSONObject.NULL).put("origin", JSONObject.NULL)
            .put("projectId", JSONObject.NULL).put("subtaskId", JSONObject.NULL).put("taskTitle", JSONObject.NULL)
            .put("mode", JSONObject.NULL).put("round", 0).put("totalRounds", 0).put("completedRounds", 0)
            .put("startedAt", JSONObject.NULL).put("endsAt", JSONObject.NULL)
        val idle = SharedFocusSnapshot.parse(JSONObject(base.toString()).put("phase", "idle"))
        assertTrue(idle.isIdle)
        assertFalse(idle.isActivePlan)
        assertNull(idle.toTimerPresentation(1000L))

        val ext = SharedFocusSnapshot.parse(JSONObject(base.toString()).put("phase", "external"))
        assertTrue(ext.isExternal)
        assertFalse(ext.isActivePlan)
        assertNull(ext.toTimerPresentation(1000L))
    }

    @Test fun offlineStorePersistsReceiptsCommandsAndRecordsAcrossRestarts() {
        val file = temp.newFile("shared-offline.json")
        file.delete()
        val store = SharedFocusOfflineStore(file)
        val record = OfflineFocusRecord(
            localId = "offline:rec-1",
            accountId = "acct-1",
            deviceName = "Pixel",
            projectId = "proj-1",
            subtaskId = "sub-1",
            projectTitle = "工坊",
            taskTitle = "写笔记",
            mode = PlanMode.ROUNDS,
            startedAt = 1_766_650_000_000L,
            endedAt = null,
            plannedDurationMs = 1_500_000L,
            restMs = 300_000L,
            rounds = 2,
            automatic = true,
            extendAfterPlan = false,
            exactEndAt = null,
            status = "running",
        )
        store.update {
            it.copy(
                receipts = listOf(PendingFocusReceipt("req-start-01", "start", "e1", null, null, 1000L)),
                commands = listOf(QueuedFocusCommand("req-cancel-01", "e1", 3L, "plan-1", "sess-1", "cancel", "{\"category\":\"other\"}", 2000L)),
                records = listOf(record),
                localStoppedPlanId = "plan-1",
            )
        }

        // Re-open fresh instance simulating cold restart after process death.
        val reloaded = SharedFocusOfflineStore(file).read()
        assertEquals(1, reloaded.receipts.size)
        assertEquals("req-start-01", reloaded.receipts.first().requestId)
        assertEquals(1, reloaded.commands.size)
        assertEquals("cancel", reloaded.commands.first().action)
        assertEquals(4L, reloaded.commands.first().toCommandJson(4L).getLong("version"))
        assertEquals("plan-1", reloaded.localStoppedPlanId)
        assertEquals(1, reloaded.records.size)
        assertTrue(reloaded.records.first().isRunning)
        assertEquals(1_766_650_000_000L, reloaded.records.first().toStartSpec().offlineStartedAt)
    }

    @Test fun parsesOfflineConflictWithImpactAndUnsafeReason() {
        val raw = JSONObject()
            .put("localId", "offline-overlap-002")
            .put(
                "local",
                JSONObject()
                    .put("localId", "offline-overlap-002")
                    .put("deviceName", "iPad")
                    .put("projectTitle", "海边书屋")
                    .put("taskTitle", "习题")
                    .put("startedAt", 1000L)
                    .put("endedAt", 1_501_000L)
                    .put("actualDurationMs", 1_500_000L)
                    .put("status", "completed"),
            )
            .put(
                "remote",
                JSONArray().put(
                    JSONObject()
                        .put("sessionId", "remote-1")
                        .put("projectTitle", "海边书屋")
                        .put("taskTitle", "整理读书笔记")
                        .put("startedAt", 0L)
                        .put("endedAt", 1_500_000L)
                        .put("actualDurationMs", 1_500_000L)
                        .put("status", "completed"),
                ),
            )
            .put(
                "impact",
                JSONObject()
                    .put("safeToReplace", true)
                    .put("affectsReport", true)
                    .put("affectsGoalOrReward", true)
                    .put("affectsMonument", false),
            )

        val conflict = OfflineFocusConflict.parse(raw)
        assertEquals("offline-overlap-002", conflict.localId)
        assertEquals("iPad", conflict.local.deviceName)
        assertEquals(1, conflict.remote.size)
        assertTrue(conflict.safeToReplace)
        assertTrue(conflict.affectsReport)
        assertTrue(conflict.affectsGoalOrReward)
        assertFalse(conflict.affectsMonument)
    }

    @Test fun sharedFocusFilterAllowsIdleMonumentPurgeWithOrdinalShiftsOnly() {
        val projectDelete = JSONObject().put("key", "projects/monument-1").put("before", "h1").put("canonical", "{\"ordinal\":0}")
        val historyDelete = JSONObject().put("key", "focusHistory/s1").put("before", "h2").put("canonical", JSONObject.NULL)
        val historyShift = JSONObject().put("key", "focusHistory/s2").put("before", "h3").put("canonical", "{\"ordinal\":0,\"value\":{}}")
        val reportShift = JSONObject().put("key", "progressReports/r2").put("before", "h4").put("canonical", "{\"ordinal\":0,\"value\":{}}")
        val planStale = JSONObject().put("key", "@plan").put("before", "h5").put("canonical", "{\"plan\":null}")

        val purged = CloudSyncEngine.filterSharedFocusChanges(
            rawChanges = listOf(projectDelete, historyDelete, historyShift, reportShift, planStale),
            sharedFocus = true,
            hasActivePlan = false,
        )
        val purgedKeys = purged.map { it.getString("key") }
        assertEquals(listOf("projects/monument-1", "focusHistory/s1", "focusHistory/s2", "progressReports/r2"), purgedKeys)

        // While a plan is active or when a brand-new focusHistory row (before == null) is present,
        // focus-package keys must still be stripped from sync/commit.
        val newHistory = JSONObject().put("key", "focusHistory/s-new").put("before", JSONObject.NULL).put("canonical", "{\"ordinal\":1}")
        val blockedNew = CloudSyncEngine.filterSharedFocusChanges(
            rawChanges = listOf(projectDelete, historyDelete, newHistory),
            sharedFocus = true,
            hasActivePlan = false,
        ).map { it.getString("key") }
        assertEquals(listOf("projects/monument-1"), blockedNew)

        val blockedActive = CloudSyncEngine.filterSharedFocusChanges(
            rawChanges = listOf(projectDelete, historyDelete, historyShift),
            sharedFocus = true,
            hasActivePlan = true,
        ).map { it.getString("key") }
        assertEquals(listOf("projects/monument-1"), blockedActive)
    }
}
