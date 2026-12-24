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
import com.blockcolc.storage.BackupCodec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalTestApi::class)
class P3Beta10CountdownAndAchievementsTest {
    @get:Rule(order = 0) val waiting = P3UiWaitDiagnostics()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val runtime get() = PreviewRuntime.get(context)
    private val outDir get() = File(context.filesDir, "beta10-verify").apply { mkdirs() }

    private fun screen(label: String) {
        compose.waitForIdle()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.waitForIdle(1000)
        SystemClock.sleep(350)
        val out = File(outDir, "$label.png")
        check(device.takeScreenshot(out)) { "takeScreenshot failed for ${out.name}" }
    }

    @Test fun countdownSettlementCeremonyCabinetAndHiddenAchievementsUi() = verifySettlement(false)

    @Test fun upgradeLocalCountdownAndClaimOnce() = verifySettlement(true)

    private fun verifySettlement(legacy: Boolean) {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now()
        val start = today.minusDays(14)
        val baseNow = System.currentTimeMillis()
        var doc = DomainEngine.initial("Asia/Shanghai")
        fun step(type: String, vararg fields: Pair<String, Any?>) {
            val r = DomainEngine.execute(doc, DomainEngine.command(type, *fields), baseNow)
            check(r.ok) { "$type failed: ${r.error}" }
            doc = r.state
        }
        val projectCreated = DomainTime.millis("2025-01-01T00:00:00.000Z")
        val r0 = DomainEngine.execute(doc, DomainEngine.command("CreateProject", "projectId" to "study-main", "title" to "期末复习",
            "blueprintId" to "builtin-small-workshop",
            "subtasks" to JSONArray().put(JSONObject().put("id", "s1").put("title", "高数"))), projectCreated)
        check(r0.ok) { "CreateProject failed: ${r0.error}" }
        doc = r0.state
        if (!legacy) step("ConfigureCountdown", "countdown" to JSONObject()
            .put("id", "cd-beta10")
            .put("title", "冬季冲刺计划")
            .put("createdDate", start.toString())
            .put("targetDate", today.toString()))
        step("RecordDiscovery", "flag" to "egg-brand-sprout")
        step("RecordDiscovery", "flag" to "weather-snow-focus")

        // Add 22h (11 x 2h sessions) across 4 days in range so stage earns a Grand Gold Cup trophy.
        val raw = JSONObject(StrictJson.render(doc.json()))
        val history = raw.getJSONArray("focusHistory")
        val reportedIds = JSONArray()
        var lastCompletedAt = ""
        val slots = listOf(0L to 3, 4L to 3, 8L to 3, 12L to 2)
        for ((dIdx, count) in slots) {
            val day = start.plusDays(dIdx)
            repeat(count) { i ->
                val startInstant = day.atTime(9 + i * 3, 0).atZone(zone).toInstant().toEpochMilli()
                val dur = 2L * 3600_000L
                val sid = "cd-s-$dIdx-$i"
                val completedAt = DomainTime.format(startInstant + dur)
                reportedIds.put(sid)
                lastCompletedAt = completedAt
                history.put(JSONObject()
                    .put("id", sid)
                    .put("status", "completed")
                    .put("projectId", "study-main")
                    .put("subtaskId", "s1")
                    .put("startedAt", DomainTime.format(startInstant))
                    .put("endsAt", completedAt)
                    .put("completedAt", completedAt)
                    .put("completedLocalDate", day.toString())
                    .put("timeZoneAtStart", "Asia/Shanghai")
                    .put("plannedDurationMs", dur)
                    .put("actualDurationMs", dur)
                    .put("marathon", false))
            }
        }
        raw.getJSONArray("progressReports").put(JSONObject()
            .put("id", "cd-rep-1")
            .put("projectId", "study-main")
            .put("subtaskId", "s1")
            .put("focusSessionIds", reportedIds)
            .put("progressBasisPoints", 5000)
            .put("reportedAt", lastCompletedAt))
        raw.getJSONArray("projects").getJSONObject(0).apply {
            put("subtaskStructureLocked", true)
            getJSONArray("subtasks").getJSONObject(0).put("progressBasisPoints", 5000)
        }
        val seeded = DomainDocument.parse(StrictJson.render(raw))

        runtime.testDatabase(true).get(30, TimeUnit.SECONDS)
        var prefsIsolated = false
        var show by mutableStateOf(true)
        var mounted = false
        val prefs = context.getSharedPreferences("date-countdown", 0)
        val countdownKeys = listOf("date", "title", "id", "createdDate", "migratedToDomain", "snoozedOfferKey", "snoozedOfferDay")
        val previous = prefs.all.filterKeys { it in countdownKeys }
        try {
            if (legacy) {
                // Exactly the two keys written by beta 9, with no domain record.
                val event = prefs.edit()
                countdownKeys.forEach { event.remove(it) }
                event.putString("date", today.toString()).putString("title", "冬季冲刺计划").apply()
            }
            runtime.testClientPreferences(true).get(30, TimeUnit.SECONDS)
            prefsIsolated = true
            runtime.testOperation { c ->
                c.importBackup("beta10-cd", BackupCodec.read(BackupCodec.write(seeded, DomainTime.format(baseNow))), baseNow)
            }.get(30, TimeUnit.SECONDS)

            val desired = AtomicReference<ClientPreferences>()
            runtime.updatePreferences {
                it.copy(themeMode = "light", fontStyle = "pixel", lightingQuality = "performance", minimalMode = legacy).also(desired::set)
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
            // Dismiss tutorial if shown on fresh isolated DB
            compose.mainClock.autoAdvance = true
            val skipBtn = compose.onAllNodesWithText("跳过")
            if (skipBtn.fetchSemanticsNodes().isNotEmpty()) {
                skipBtn.onFirst().performClick()
                compose.waitForIdle()
            }

            // Auto-offer should open the Stage Settlement dialog for the due countdown!
            compose.waitUntil(20_000) {
                compose.onAllNodesWithTag("claim-countdown-trophy").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("阶段结算").assertIsDisplayed()
            compose.onAllNodesWithText("冬季冲刺计划").onLast().assertIsDisplayed()
            if (legacy) {
                val event = checkNotNull(runtime.latest.workspace?.countdown)
                assertEquals("cd-legacy-$today", event.id)
                assertEquals(start.toString(), event.createdDate)
                assertEquals(event.id, prefs.getString("id", null))
                assertTrue(prefs.getBoolean("migratedToDomain", false))
            }
            screen("beta10-countdown-settlement-ledger")

            // Claim trophy -> domain countdown becomes null, Act 2 ceremony MUST remain open!
            compose.onNodeWithTag("claim-countdown-trophy").performClick()
            compose.waitUntil(15_000) {
                runtime.latest.workspace?.countdown == null &&
                    runtime.latest.workspace?.countdownTrophies?.size == 1
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("灿金穹顶杯").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("第 1 座阶段奖杯已收入陈列柜").assertIsDisplayed()
            SystemClock.sleep(450)
            screen("beta10-countdown-trophy-ceremony")

            // Close ceremony -> open Statistics -> Trophy Cabinet
            compose.onNodeWithText("关闭").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("countdown-settlement-dialog").fetchSemanticsNodes().isEmpty()
            }
            if (legacy) {
                assertFalse(prefs.contains("date"))
                assertNull(com.blockcolc.preview.ui.CountdownPreference(context).reconcile(checkNotNull(runtime.latest.workspace)))
                assertEquals(1, runtime.latest.workspace?.countdownTrophies?.size)
                return
            }
            compose.onNodeWithContentDescription("统计").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("trophies-open").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("trophies-open").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("冬季冲刺计划").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("trophy-cabinet-summary").assertIsDisplayed()
            screen("beta10-trophy-cabinet")
            compose.onAllNodesWithContentDescription("返回").onLast().performClick()
            compose.waitForIdle()

            // Open Achievements sheet -> verify 38 total, Hidden filter tab progress counter & unlocked-first ordering
            compose.onNodeWithText("成就与书房陈设").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("/ 38").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodes(hasText("隐藏") and hasClickAction()).onFirst().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("achievements-hidden-summary").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("指尖嫩芽").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("隐藏成就 · ???").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("achievements-hidden-summary").assertIsDisplayed()
            screen("beta10-achievements-hidden")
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
