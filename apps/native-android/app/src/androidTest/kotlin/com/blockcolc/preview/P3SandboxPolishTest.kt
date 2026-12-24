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
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.preview.ui.CountdownPreference
import com.blockcolc.storage.BackupCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalTestApi::class)
class P3SandboxPolishTest {
    @get:Rule(order = 0) val waiting = P3UiWaitDiagnostics()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val runtime get() = PreviewRuntime.get(context)
    private val outDir get() = File(context.filesDir, "polish-verify").apply { mkdirs() }

    private fun screen(label: String) {
        compose.waitForIdle()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.waitForIdle(1000)
        SystemClock.sleep(350)
        val out = File(outDir, "$label.png")
        check(device.takeScreenshot(out)) { "takeScreenshot failed for ${out.name}" }
    }

    @Test fun sandboxRedesignHudGuardTasks2DAndCountdownDailySnooze() {
        val today = LocalDate.now()
        val baseNow = System.currentTimeMillis()
        var doc = DomainEngine.initial("Asia/Shanghai")
        fun step(type: String, at: Long = baseNow, vararg fields: Pair<String, Any?>) {
            val r = DomainEngine.execute(doc, DomainEngine.command(type, *fields), at)
            check(r.ok) { "$type failed: ${r.error}" }
            doc = r.state
        }
        val created = DomainTime.millis("2025-01-01T00:00:00.000Z")
        step(
            "CreateProject", created,
            "projectId" to "proj-alpha",
            "title" to "林间木工坊",
            "blueprintId" to "builtin-small-workshop",
            "subtasks" to JSONArray().put(JSONObject().put("id", "t1").put("title", "打地基")),
        )
        step(
            "CreateProject", created + 10_000L,
            "projectId" to "proj-beta",
            "title" to "桥头小栈",
            "blueprintId" to "builtin-timber-house",
            "subtasks" to JSONArray().put(JSONObject().put("id", "t2").put("title", "立框架")),
        )
        step(
            "ConfigureCountdown", baseNow,
            "countdown" to JSONObject()
                .put("id", "cd-snooze-check")
                .put("title", "阶段复盘")
                .put("createdDate", today.minusDays(5).toString())
                .put("targetDate", today.toString()),
        )

        runtime.testDatabase(true).get(30, TimeUnit.SECONDS)
        var prefsIsolated = false
        var show by mutableStateOf(true)
        var mounted = false
        val prefs = context.getSharedPreferences("date-countdown", 0)
        val countdownKeys = listOf("date", "title", "id", "createdDate", "migratedToDomain", "snoozedOfferKey", "snoozedOfferDay")
        val previous = prefs.all.filterKeys { it in countdownKeys }
        try {
            val clean = prefs.edit()
            countdownKeys.forEach { clean.remove(it) }
            clean.apply()

            runtime.testClientPreferences(true).get(30, TimeUnit.SECONDS)
            prefsIsolated = true
            runtime.testOperation { c ->
                c.importBackup("polish-seed", BackupCodec.read(BackupCodec.write(doc, DomainTime.format(baseNow))), baseNow)
            }.get(30, TimeUnit.SECONDS)

            val desired = AtomicReference<ClientPreferences>()
            runtime.updatePreferences {
                it.copy(
                    themeMode = "light",
                    fontStyle = "pixel",
                    lightingQuality = "performance",
                    worldDisplayMode = "settlement",
                    minimalMode = false,
                ).also(desired::set)
            }
            compose.waitUntil(10_000) { runtime.latest.preferences == desired.get() && !runtime.latest.preferencesSaving }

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
            val skipBtn = compose.onAllNodesWithText("跳过")
            if (skipBtn.fetchSemanticsNodes().isNotEmpty()) {
                skipBtn.onFirst().performClick()
                compose.waitForIdle()
            }

            // 1. Due countdown auto-offers -> tap "暂不结算" -> persisted snooze for today!
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("claim-countdown-trophy").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("暂不结算").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("countdown-settlement-dialog").fetchSemanticsNodes().isEmpty()
            }
            val cp = CountdownPreference(context)
            assertTrue(
                "Tapping Later must snooze auto-offer for today",
                cp.isAutoOfferSnoozed("cd-snooze-check:$today", today.toString()),
            )

            // Remount app (simulates cold restart on the same day): must NOT auto-pop again!
            compose.runOnUiThread { show = false }
            compose.waitForIdle()
            compose.runOnUiThread { show = true }
            compose.waitUntil(30_000) {
                compose.onAllNodesWithTag("workspace-ready").fetchSemanticsNodes().isNotEmpty()
            }
            SystemClock.sleep(1_200)
            compose.waitForIdle()
            compose.onAllNodesWithTag("countdown-settlement-dialog").assertCountEquals(0)

            // 2. Normal timer HUD must NOT overlay a 3D sandbox button on the 3D world
            val waitEnd = SystemClock.uptimeMillis() + 10_000L
            while (SystemClock.uptimeMillis() < waitEnd &&
                compose.onAllNodesWithText("准备世界…").fetchSemanticsNodes().isNotEmpty()
            ) {
                SystemClock.sleep(250)
            }
            compose.onAllNodesWithTag("timer-open-sandbox").assertCountEquals(0)
            screen("polish-timer-hud")

            // 3. Enter 3D sandbox via Tasks -> 聚落规划 -> 3D 沙盘
            compose.onAllNodesWithText("任务").onFirst().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("聚落规划").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodesWithContentDescription("聚落规划").onFirst().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("3D 沙盘").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodesWithText("3D 沙盘").onFirst().performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("world-sandbox-topbar").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("world-sandbox-rail").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("world-sandbox-dock").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("sandbox-nudge-east").fetchSemanticsNodes().isNotEmpty()
            }
            screen("polish-sandbox-building")

            // 4. Fine ±1 nudge, Undo, Redo, Camera rail Pan/Center
            compose.onNodeWithTag("sandbox-undo").assertIsNotEnabled()
            compose.onNodeWithTag("sandbox-redo").assertIsNotEnabled()
            compose.onNodeWithTag("sandbox-save").assertIsNotEnabled()

            compose.onNodeWithTag("sandbox-nudge-east").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("sandbox-undo").fetchSemanticsNodes().firstOrNull() != null
            }
            compose.onNodeWithTag("sandbox-undo").assertIsEnabled()
            compose.onNodeWithTag("sandbox-save").assertIsEnabled()

            compose.onNodeWithTag("sandbox-undo").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("sandbox-redo").assertIsEnabled()
            compose.onNodeWithTag("sandbox-redo").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("sandbox-undo").assertIsEnabled()

            compose.onNodeWithTag("sandbox-pan-toggle").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("sandbox-center").performClick()
            compose.waitForIdle()

            // Capture Road & Terrain FlowRow layouts
            compose.onNodeWithContentDescription("道路").performClick()
            compose.waitForIdle()
            screen("polish-sandbox-road")

            compose.onNodeWithContentDescription("地形").performClick()
            compose.waitForIdle()
            screen("polish-sandbox-terrain")

            // 5. Cancel while dirty triggers unsaved-changes confirmation modal
            compose.onNodeWithTag("sandbox-cancel").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("sandbox-discard-dialog").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("sandbox-discard-dialog").assertIsDisplayed()
            screen("polish-sandbox-discard-modal")

            compose.onNodeWithText("放弃修改").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("world-sandbox-topbar").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithTag("mode-transition").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithContentDescription("任务").fetchSemanticsNodes().isNotEmpty()
            }

            // 6. Tasks page "聚落规划" restores 2D village-map compatibility
            compose.onNodeWithContentDescription("任务").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("聚落规划").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("聚落规划").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("village-map").fetchSemanticsNodes().isNotEmpty()
            }
            screen("polish-tasks-2d-planner")
        } finally {
            compose.mainClock.autoAdvance = true
            if (mounted) {
                compose.runOnUiThread { show = false }
                compose.waitForIdle()
            }
            val restore = prefs.edit()
            countdownKeys.forEach { restore.remove(it) }
            previous.forEach { (key, value) ->
                when (value) {
                    is String -> restore.putString(key, value)
                    is Boolean -> restore.putBoolean(key, value)
                }
            }
            restore.apply()
            if (prefsIsolated) runtime.testClientPreferences(false).get(30, TimeUnit.SECONDS)
            runtime.testDatabase(false).get(30, TimeUnit.SECONDS)
        }
    }
}
