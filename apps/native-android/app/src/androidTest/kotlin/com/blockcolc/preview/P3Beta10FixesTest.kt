package com.blockcolc.preview

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.blockcolc.domain.*
import com.blockcolc.focus.PlanRequest
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.storage.*
import com.blockcolc.weather.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalTestApi::class)
class P3Beta10FixesTest {
    @get:Rule(order = 0) val waiting = P3UiWaitDiagnostics()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val runtime get() = PreviewRuntime.get(context)
    private val outDir get() = File(context.filesDir, "beta10-verify").apply { mkdirs() }

    private fun screen(label: String) {
        compose.waitForIdle()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.waitForIdle(1000)
        SystemClock.sleep(250)
        val out = File(outDir, "$label.png")
        check(device.takeScreenshot(out)) { "takeScreenshot failed for ${out.name}" }
    }

    @Test fun coldStartWeatherSnapshotCachePersistsAndRespectsPermission() {
        val cache = AndroidWeatherSnapshotCache(context)
        val now = 1_767_225_600_000L
        val seedFile = File(context.noBackupFilesDir, "qweather-last-weather-v1")
        try {
            val seed = JSONObject()
                .put("schema", 1)
                .put("savedAt", now)
                .put("lat", 45.75)
                .put("lon", 126.63)
                .put("current", JSONObject()
                    .put("conditionCode", "402")
                    .put("conditionText", "中雪")
                    .put("cloudCover", 0.95)
                    .put("precipitationType", "snow")
                    .put("precipitationIntensity", JSONObject().put("value", 2.2).put("unit", "mm/h"))
                    .put("observedAt", "2026-12-18T12:00+08:00")
                    .put("fetchedAt", now - 60_000L)
                    .put("attributions", JSONArray().put("QWeather"))
                    .put("language", "zh-CN"))
            seedFile.writeText(seed.toString(), Charsets.UTF_8)
            val parsed = cache.readIfPermitted(permissionGranted = true, now = now + 5_000L)
            assertNotNull("Expected cold-start winter snow snapshot read", parsed)
            assertEquals("402", parsed!!.current?.conditionCode)

            // Clear then round-trip through cache.save() -> AtomicFile -> readIfPermitted()
            val clearedBeforeSave = CountDownLatch(1)
            cache.clear { clearedBeforeSave.countDown() }
            assertTrue(clearedBeforeSave.await(5, TimeUnit.SECONDS))
            assertNull(cache.readIfPermitted(permissionGranted = true, now = now + 5_000L))

            cache.save(parsed.location, parsed.current, parsed.calendar, now)
            var read: CachedWeatherSnapshot? = null
            val deadline = SystemClock.uptimeMillis() + 5_000L
            while (read == null && SystemClock.uptimeMillis() < deadline) {
                read = cache.readIfPermitted(permissionGranted = true, now = now + 10_000L)
                if (read == null) SystemClock.sleep(40)
            }
            assertNotNull("Expected persisted winter snow snapshot on cold start", read)
            assertEquals(45.75, read!!.location.coordinates.latitude, 1e-6)
            assertEquals("402", read.current?.conditionCode)
            assertEquals("snow", read.current?.precipitationType)
            assertNull("Permission-denied read must return null", cache.readIfPermitted(permissionGranted = false, now = now + 10_000L))
        } finally {
            val done = CountDownLatch(1)
            val cleared = AtomicReference<Boolean>()
            cache.clear { cleared.set(it); done.countDown() }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(true, cleared.get())
            cache.close()
        }
    }

    @Test fun reportNoteSettingAndHabitOverflowCarryoverAndBlueprintPickerUi() {
        var doc = DomainEngine.initial("Asia/Shanghai")
        var at = System.currentTimeMillis() - 90 * 60_000L
        fun step(cmd: JSONObject) {
            val r = DomainEngine.execute(doc, cmd, at)
            check(r.ok) { r.error.orEmpty() }
            doc = r.state
            at += 1000L
        }
        step(DomainEngine.command("CreateProject", "projectId" to "work-main", "title" to "木工坊任务",
            "blueprintId" to "builtin-small-workshop",
            "subtasks" to JSONArray().put(JSONObject().put("id", "t1").put("title", "第一步"))))
        step(DomainEngine.command("CreateHabitProject", "projectId" to "habit-walk", "title" to "每日阅读",
            "blueprintId" to "builtin-small-workshop", "targetRounds" to 10))
        // Pre-complete 8 rounds on habit-walk so 2 rounds remain on current building.
        step(DomainEngine.command("SwitchActiveProject", "projectId" to "habit-walk"))
        repeat(8) { i ->
            step(DomainEngine.command("StartFocus", "sessionId" to "pre-$i", "projectId" to "habit-walk",
                "subtaskId" to JSONObject.NULL, "plannedDurationMs" to 60_000L))
            at += 60_000L
            step(DomainEngine.command("CompleteFocus"))
        }

        runtime.testDatabase(true).get(30, TimeUnit.SECONDS)
        var prefsIsolated = false
        var show by mutableStateOf(true)
        var mounted = false
        try {
            runtime.testClientPreferences(true).get(30, TimeUnit.SECONDS)
            prefsIsolated = true
            runtime.testOperation { c ->
                val baseNow = System.currentTimeMillis()
                c.importBackup("beta10-test", BackupCodec.read(BackupCodec.write(doc, DomainTime.format(baseNow))), baseNow)
                // Run a genuine 5-round MINIMAL focus plan via FocusCoordinator so allocating all 5 overflows by 3 rounds.
                var t = baseNow - 60_000L
                c.begin("beta10-begin", PlanRequest("beta10-plan", "habit-walk", null, PlanMode.MINIMAL, 5, 1_000L, 0L), true, t)
                var lastOp = c.reconcile("beta10-r-0", t + 2_000L)
                for (idx in 1 until 5) {
                    t += 2_000L
                    lastOp = c.reconcile("beta10-r-$idx", t + 2_000L)
                }
                check(lastOp.state.recovery.plan?.phase == PlanPhase.REPORT) {
                    "Expected REPORT phase after 5 minimal rounds, got ${lastOp.state.recovery.plan?.phase}"
                }
                lastOp
            }.get(30, TimeUnit.SECONDS)

            // Start with reportNoteEnabled = false to verify Item #3 hides report-leave-note!
            val desiredOff = AtomicReference<ClientPreferences>()
            runtime.updatePreferences {
                it.copy(themeMode = "light", fontStyle = "pixel", lightingQuality = "performance", reportNoteEnabled = false, minimalMode = false).also(desiredOff::set)
            }
            compose.waitUntil(10_000) { runtime.latest.preferences == desiredOff.get() && !runtime.latest.preferencesSaving }

            compose.mainClock.autoAdvance = false
            compose.setContent { if (show) NativeApp(runtime) }
            mounted = true
            compose.waitUntil(10_000) { runtime.latest.ready }
            compose.waitUntil(180_000) {
                compose.mainClock.advanceTimeByFrame()
                SystemClock.sleep(10)
                compose.onAllNodesWithTag("workspace-ready").fetchSemanticsNodes().isNotEmpty()
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            // Wait for the lightweight performance world to finish compiling before submitting report,
            // so the post-report building celebration presents immediately instead of holding immersive view.
            compose.waitUntil(90_000) {
                compose.onAllNodes(
                    SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "世界已就绪"),
                ).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            SystemClock.sleep(300)

            // Report panel is open! Expand habit-walk and allocate 1 round -> verify report-leave-note is HIDDEN!
            compose.waitUntilAtLeastOneExists(hasText("每日阅读"), 15_000)
            compose.onNodeWithText("每日阅读").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("增加轮数").performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals("Report note button must be hidden when reportNoteEnabled=false",
                0, compose.onAllNodesWithTag("report-leave-note").fetchSemanticsNodes().size)
            screen("beta10-report-note-off")

            // Now enable reportNoteEnabled = true -> verify report-leave-note appears!
            val desiredOn = AtomicReference<ClientPreferences>()
            runtime.updatePreferences { it.copy(reportNoteEnabled = true).also(desiredOn::set) }
            compose.waitUntil(10_000) { runtime.latest.preferences == desiredOn.get() && !runtime.latest.preferencesSaving }
            compose.waitUntilAtLeastOneExists(hasTestTag("report-leave-note"), 10_000)

            // Allocate 4 more rounds (total 5 on an 8/10 habit -> completes + banks 3 overflow rounds!)
            repeat(4) {
                compose.onNodeWithContentDescription("增加轮数").performScrollTo().performClick()
                compose.waitForIdle()
            }
            compose.waitUntilAtLeastOneExists(hasText("将落成当前建筑，并暂存超出 3 轮（选定下一栋后自动计入）"), 10_000)
            assertEquals("Forced mid-report partial habit button must no longer exist",
                0, compose.onAllNodesWithTag("report-habit-continue-habit-walk").fetchSemanticsNodes().size)
            screen("beta10-report-habit-overflow")

            // Submit directly!
            compose.onNodeWithText("一次提交本次推进").performScrollTo().performClick()
            compose.waitUntil(20_000) { runtime.latest.reportPool == null }
            // Advance Compose virtual clock past the 2000ms "材料已送达！" hold and dismiss any milestone/achievement plaques.
            compose.mainClock.autoAdvance = false
            try {
                val settleDeadline = SystemClock.uptimeMillis() + 30_000L
                while (SystemClock.uptimeMillis() < settleDeadline) {
                    compose.mainClock.advanceTimeBy(250)
                    SystemClock.sleep(30)
                    if (compose.onAllNodesWithText("选择下一栋建筑").fetchSemanticsNodes().isNotEmpty()) break
                    if (compose.onAllNodesWithTag("milestone-celebration-plaque").fetchSemanticsNodes().isNotEmpty()) {
                        compose.onNodeWithTag("milestone-celebration-plaque").performClick()
                        repeat(4) { compose.mainClock.advanceTimeBy(200); SystemClock.sleep(20) }
                        continue
                    }
                    if (compose.onAllNodesWithText("全部关闭").fetchSemanticsNodes().isNotEmpty()) {
                        compose.onNodeWithText("全部关闭").performClick()
                        repeat(4) { compose.mainClock.advanceTimeBy(200); SystemClock.sleep(20) }
                        continue
                    }
                }
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.waitForIdle()

            // Verify outside-report workbench shows awaiting + 3 banked rounds!
            screen("beta10-post-submit-check")
            compose.waitUntilAtLeastOneExists(hasText("选择下一栋建筑"), 10_000)
            compose.waitUntilAtLeastOneExists(hasText("已暂存 3 轮", substring = true), 10_000)
            screen("beta10-workbench-banked")

            // Tap the existing "选择下一栋建筑" button outside the report!
            compose.onNodeWithText("选择下一栋建筑").performClick()
            compose.waitUntilAtLeastOneExists(hasTestTag("blueprint-last-selected"), 10_000)
            compose.waitUntilAtLeastOneExists(hasText("已暂存 3 轮，选定后将自动计入新建筑（3 / 10 轮）"), 10_000)
            compose.waitUntilAtLeastOneExists(hasText("已有 2 栋", substring = true), 10_000)

            // Tap the "上次选择" banner to select the previous blueprint, expand 村史第一卷 to inspect row count + tag, then confirm!
            compose.onNodeWithTag("blueprint-last-selected").performScrollTo().performClick()
            compose.waitForIdle()
            compose.waitUntilAtLeastOneExists(hasText("已有 2 栋（含 1 栋建造中）"), 10_000)
            compose.onNodeWithText("村史第一卷").performScrollTo().performClick()
            compose.waitForIdle()
            compose.waitUntilAtLeastOneExists(hasText("上次选择", substring = true), 10_000)
            screen("beta10-picker-counts-and-last")
            compose.onNodeWithText("确认选择").performClick()
            compose.waitUntil(15_000) {
                val habit = runtime.latest.workspace?.projects?.find { it.id == "habit-walk" }
                habit != null && !habit.awaitingBuilding && habit.habitApplied == 3 && habit.habitCycle == 2
            }
            compose.waitForIdle()
            screen("beta10-after-carryover-selected")

            // Also verify Settings page shows the new "汇报时留一句话" toggle!
            compose.onNodeWithContentDescription("设置").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("专注节律与护航").performScrollTo().performClick()
            compose.waitUntilAtLeastOneExists(hasText("汇报时留一句话"), 10_000)
            compose.onNodeWithText("汇报时留一句话").performScrollTo()
            compose.waitForIdle()
            screen("beta10-settings-report-note")
        } finally {
            try {
                compose.mainClock.autoAdvance = true
                if (mounted) {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync { show = false }
                    compose.waitForIdle()
                }
            } finally {
                try {
                    if (prefsIsolated) runtime.testClientPreferences(false).get(30, TimeUnit.SECONDS)
                } finally {
                    runtime.testDatabase(false).get(30, TimeUnit.SECONDS)
                }
            }
        }
    }
}
