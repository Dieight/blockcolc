package com.blockcolc.preview

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.blockcolc.domain.*
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.ui.*
import com.blockcolc.storage.BackupCodec
import com.blockcolc.world.generation.BlockPoint
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalTestApi::class)
class P3Beta13VerificationTest {
    @get:Rule(order = 0) val waiting = P3UiWaitDiagnostics()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val runtime get() = PreviewRuntime.get(context)
    private val outDir get() = File(context.filesDir, "beta13-verify").apply { mkdirs() }

    private fun screen(label: String) {
        compose.waitForIdle()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.waitForIdle(1000)
        SystemClock.sleep(400)
        val out = File(outDir, "$label.png")
        check(device.takeScreenshot(out)) { "takeScreenshot failed for ${out.name}" }
    }

    @Test fun interactiveTutorialDemoAndVisualFlowsAndMonumentDeletion() {
        val baseNow = DomainTime.millis("2026-10-01T08:00:00.000Z")
        var doc = DomainEngine.initial("Asia/Shanghai")
        fun step(type: String, at: Long, vararg fields: Pair<String, Any?>) {
            val r = DomainEngine.execute(doc, DomainEngine.command(type, *fields), at)
            check(r.ok) { "$type failed: ${r.error}" }
            doc = r.state
        }
        // Seed 1 decoration blueprint for daily reward
        val deco = JSONObject()
            .put("schemaVersion", 1).put("id", "deco-lantern").put("title", "石灯笼")
            .put("bounds", JSONObject().put("minX", 0).put("maxX", 0).put("minY", 0).put("maxY", 0).put("minZ", 0).put("maxZ", 0))
            .put("voxels", JSONArray().put(JSONObject().put("x", 0).put("y", 0).put("z", 0).put("materialId", "stone").put("stage", "foundation").put("buildOrder", 0)))
        step("ImportDecorationBlueprint", baseNow - 5000L, "blueprint" to deco)
        step("SetDailyGoal", baseNow - 4000L, "date" to "2026-10-01", "targetPomodoros" to 1)
        // Completed monument project (will test deletion)
        step(
            "CreateProject", baseNow,
            "projectId" to "proj-monument",
            "title" to "桥头钟楼",
            "blueprintId" to "builtin-timber-house",
            "subtasks" to JSONArray().put(JSONObject().put("id", "m1").put("title", "封顶")),
        )
        step("StartFocus", baseNow + 1000L, "sessionId" to "sf-m1", "subtaskId" to "m1", "plannedDurationMs" to 25 * 60_000L)
        step("CompleteFocus", baseNow + 25 * 60_000L + 1000L)
        step("ReportSubtaskProgress", baseNow + 25 * 60_000L + 2000L, "reportId" to "rep-m1", "subtaskId" to "m1",
            "focusSessionIds" to JSONArray().put("sf-m1"), "progressBasisPoints" to 10000)
        // Unfinished active project with 1 completed round & 50% progress (will test Building Memory layout)
        step(
            "CreateProject", baseNow + 26 * 60_000L,
            "projectId" to "proj-wip",
            "title" to "林间木工坊",
            "blueprintId" to "builtin-small-workshop",
            "subtasks" to JSONArray()
                .put(JSONObject().put("id", "w1").put("title", "立柱框架"))
                .put(JSONObject().put("id", "w2").put("title", "铺设屋顶")),
        )
        step("StartFocus", baseNow + 27 * 60_000L, "sessionId" to "sf-w1", "subtaskId" to "w1", "plannedDurationMs" to 45 * 60_000L)
        step("CompleteFocus", baseNow + 72 * 60_000L)
        step("ReportSubtaskProgress", baseNow + 72 * 60_000L + 1000L, "reportId" to "rep-w1", "subtaskId" to "w1",
            "focusSessionIds" to JSONArray().put("sf-w1"), "progressBasisPoints" to 10000)

        runtime.testDatabase(true).get(30, TimeUnit.SECONDS)
        var prefsIsolated = false
        var show by mutableStateOf(true)
        var mounted = false
        try {
            runtime.testClientPreferences(true).get(30, TimeUnit.SECONDS)
            prefsIsolated = true
            runtime.testOperation { c ->
                c.importBackup("beta13-seed", BackupCodec.read(BackupCodec.write(doc, DomainTime.format(baseNow + 73 * 60_000L))), baseNow + 73 * 60_000L)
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

            // 1. Wait for Timer ready; confirm 3D sandbox button is gone from Timer world
            compose.waitUntil(25_000) {
                compose.onAllNodesWithText("林间木工坊").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals("Timer world must not host 3D sandbox button", 0, compose.onAllNodesWithTag("timer-open-sandbox").fetchSemanticsNodes().size)
            SystemClock.sleep(1500)

            // 2. Open Settings -> inspect unified copy + bubbles, enable Visual Debug Rain, return to Timer
            compose.onAllNodesWithText("设置").onFirst().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("世界展示").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("世界展示").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("单体背景").performScrollTo().assertIsDisplayed()
            screen("09-settings-world-copy")

            // Open Tutorial replay from Settings to test Interactive Quick-Build Demo!
            compose.onNodeWithText("新手教程").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("首次使用").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("下一页").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("tutorial-quick-build-demo").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("0%").fetchSemanticsNodes().isNotEmpty()
            }
            SystemClock.sleep(1800) // Allow Filament 3D wireframe preview stage to render
            screen("01-tutorial-demo-0pct")

            compose.onNode(hasText("普通任务") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("tutorial-demo-action").performScrollTo().performClick()
            compose.onNodeWithTag("tutorial-demo-action").performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("50%").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("转动视角").performClick()
            SystemClock.sleep(900)
            screen("02-tutorial-demo-50pct")

            compose.onNodeWithTag("tutorial-demo-action").performClick()
            compose.onNodeWithTag("tutorial-demo-action").performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("100%").fetchSemanticsNodes().isNotEmpty() }
            SystemClock.sleep(700)
            screen("03-tutorial-demo-100pct")
            compose.onNode(hasContentDescription("返回") and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithTag("tutorial-quick-build-demo").fetchSemanticsNodes().isEmpty() }

            // 3. Turn on Visual Debug -> Rain (Light mode) -> screenshot normal timer gallery paper rain
            // Tutorial page 2 navigated to Timer, so return to Settings first
            compose.onAllNodesWithText("设置").onFirst().performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("画面调试").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("画面调试").performScrollTo().performClick()
            compose.waitUntil(6_000) { compose.onAllNodesWithText("小雨").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("小雨").performScrollTo().performClick()
            compose.onAllNodesWithText("计时").onFirst().performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("林间木工坊").fetchSemanticsNodes().isNotEmpty() }
            SystemClock.sleep(1500)
            screen("04-timer-rain-light")

            // Switch to Dark mode + Snow -> screenshot normal timer gallery paper snow
            compose.onAllNodesWithText("设置").onFirst().performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("深色").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("深色").performScrollTo().performClick()
            compose.onNodeWithText("雪").performScrollTo().performClick()
            compose.onAllNodesWithText("计时").onFirst().performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("林间木工坊").fetchSemanticsNodes().isNotEmpty() }
            SystemClock.sleep(1500)
            screen("05-timer-snow-dark")

            // Back to light mode and disable visual debug for crisp UI screenshots
            compose.onAllNodesWithText("设置").onFirst().performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("浅色").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("浅色").performScrollTo().performClick()
            compose.onNodeWithText("画面调试").performScrollTo().performClick()

            // 4. Tasks page -> 2D Planner (verify "3D 沙盘" button) & New Task Habit custom rounds
            compose.onAllNodesWithText("任务").onFirst().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("聚落规划").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("聚落规划").performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("3D 沙盘").fetchSemanticsNodes().isNotEmpty() }
            screen("07-tasks-2d-planner")
            compose.onNode(hasContentDescription("返回") and hasAnyAncestor(isDialog())).performClick()
            compose.waitForIdle()

            // New task -> Habit custom rounds editor
            compose.onNodeWithContentDescription("新增任务").performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("习惯任务").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("习惯任务").onLast().performClick()
            compose.waitUntil(6_000) { compose.onAllNodesWithText("每座建筑", substring = true).fetchSemanticsNodes().isNotEmpty() }
            screen("08-habit-rounds-editor")
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
            compose.waitUntil(6_000) { compose.onAllNodesWithText("统计").fetchSemanticsNodes().isNotEmpty() }

            // 5. Statistics page -> verify Achievements medal + Trophy Cabinet monochrome trophy + Monument Delete two-tier sheet
            compose.onAllNodesWithText("统计").onFirst().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("trophies-open").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("trophies-open").performScrollTo()
            screen("10-stats-icons")

            compose.onNodeWithTag("monuments-open").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("桥头钟楼").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("桥头钟楼").performScrollTo().performClick()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("拆除").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("拆除").performScrollTo().performClick()
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("仅拆除建筑").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("连同专注记录一并清除").fetchSemanticsNodes().isNotEmpty()
            }
            screen("11-monument-delete-sheet")

            // Execute Tier 1 deletion ("仅拆除建筑") -> verify monument removed while focus history count stays 2!
            compose.onNodeWithText("确认拆除").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("桥头钟楼").fetchSemanticsNodes().isEmpty() }
            val saved = runtime.testRead().get(10, TimeUnit.SECONDS).domain
            assertEquals("Tier 1 deletion must retain all focus history", 2, saved.json().getJSONArray("focusHistory").length())
            assertEquals("deleted", saved.json().getJSONArray("projects").getJSONObject(0).getString("status"))
        } finally {
            if (mounted) {
                compose.runOnIdle { show = false }
                compose.waitForIdle()
            }
            if (prefsIsolated) runtime.testClientPreferences(false).get(30, TimeUnit.SECONDS)
            runtime.testDatabase(false).get(30, TimeUnit.SECONDS)
        }
    }

    @Test fun unfinishedBuildingMemoryAndFloatingFriendCalloutsRenderCleanly() {
        val resources = UiResources.load()
        val now = Instant.now()
        // Part A: Unfinished Building Memory on compact phone height (verifying zero big-number clipping!)
        val baseNow = DomainTime.millis("2026-10-01T08:00:00.000Z")
        var doc = DomainEngine.initial("Asia/Shanghai")
        fun step(type: String, at: Long, vararg fields: Pair<String, Any?>) {
            val r = DomainEngine.execute(doc, DomainEngine.command(type, *fields), at)
            check(r.ok) { "$type failed: ${r.error}" }
            doc = r.state
        }
        step(
            "CreateProject", baseNow,
            "projectId" to "proj-wip",
            "title" to "林间木工坊",
            "blueprintId" to "builtin-small-workshop",
            "subtasks" to JSONArray()
                .put(JSONObject().put("id", "w1").put("title", "立柱框架"))
                .put(JSONObject().put("id", "w2").put("title", "铺设屋顶")),
        )
        step("StartFocus", baseNow + 1000L, "sessionId" to "sf-w1", "subtaskId" to "w1", "plannedDurationMs" to 45 * 60_000L)
        step("CompleteFocus", baseNow + 45 * 60_000L + 1000L)
        step("ReportSubtaskProgress", baseNow + 45 * 60_000L + 2000L, "reportId" to "rep-w1", "subtaskId" to "w1",
            "focusSessionIds" to JSONArray().put("sf-w1"), "progressBasisPoints" to 10000)

        runtime.testDatabase(true).get(30, TimeUnit.SECONDS)
        var mode by mutableStateOf("memory")
        try {
            runtime.testOperation { c ->
                c.importBackup("beta13-mem", BackupCodec.read(BackupCodec.write(doc, DomainTime.format(baseNow + 46 * 60_000L))), baseNow + 46 * 60_000L)
            }.get(30, TimeUnit.SECONDS)

            val account = JSONObject().put("id", "owner").put("friendsEnabled", true)
            val peer = JSONObject()
                .put("id", "ink")
                .put("name", "小满")
                .put("status", "accepted")
                .put("focusing", true)
                .put("currentName", "半导体物理")
                .put("startedAt", now.minusSeconds(600).toString())
                .put("endsAt", now.plusSeconds(900).toString())
                .put("todayActualFocusMs", 4_500_000L)
                .put("sharing", JSONObject().put("status", true).put("time", true))
            val view = CloudView(ready = true, account = account, friends = listOf(peer))
            val houses = FriendHouses("owner", view.friendWindows(now.toEpochMilli()), false) {}
            val calloutState = GlassFriendState().apply {
                showPeer("ink", BlockPoint(4.0, 6.0, -3.0), initialX = 540f, initialY = 560f)
            }
            val friends = GlassFriends(calloutState, view) { _, _ -> JSONObject().put("days", JSONArray()) }

            compose.setContent {
                var uiState by remember { mutableStateOf(runtime.latest.forWorkspace()) }
                DisposableEffect(runtime) {
                    val unsubscribe = runtime.subscribe { uiState = it.forWorkspace() }
                    onDispose { unsubscribe() }
                }
                val dark = mode == "friend-minimal"
                NativeTheme(ClientPreferences(language = "zh-CN", themeMode = if (dark) "dark" else "light", fontStyle = "pixel"), resources, reduceMotion = true) {
                    when (mode) {
                        "memory" -> Box(Modifier.fillMaxSize().background(Color(0xFFDDE5DC))) {
                            // Constrain to realistic bottom workbench height (~350dp) where clipping previously happened!
                            NativeBuildingMemory(
                                s = uiState,
                                runtime = runtime,
                                id = "proj-wip",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth().height(350.dp).align(Alignment.BottomCenter),
                            )
                        }
                        "friend-normal" -> Box(Modifier.fillMaxSize().background(Color(0xFFDDE5DC))) {
                            CompositionLocalProvider(
                                LocalFriendHouses provides houses,
                                LocalGlassFriends provides friends,
                                LocalOpenFriendCenter provides {},
                            ) {
                                NativeWorldFriendCallout(
                                    immersive = false,
                                    wide = false,
                                    wideWorld = 0.dp,
                                    normalWorldHeight = 520.dp,
                                    focusPanelHeight = 220.dp,
                                )
                            }
                        }
                        else -> Box(Modifier.fillMaxSize().background(Color(0xFF101815))) {
                            CompositionLocalProvider(
                                LocalFriendHouses provides houses,
                                LocalGlassFriends provides friends,
                                LocalOpenFriendCenter provides {},
                            ) {
                                NativeWorldFriendCallout(
                                    immersive = true,
                                    wide = false,
                                    wideWorld = 0.dp,
                                    normalWorldHeight = 520.dp,
                                    focusPanelHeight = 220.dp,
                                )
                            }
                        }
                    }
                }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("继续专注").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("45").assertIsDisplayed()
            compose.onNodeWithText("50%").assertIsDisplayed()
            screen("06-unfinished-building-memory")

            compose.runOnIdle { mode = "friend-normal" }
            compose.waitUntil(6_000) { compose.onAllNodesWithTag("world-friend-callout").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("小满").assertIsDisplayed()
            compose.onNodeWithText("好友中心").assertIsDisplayed()
            screen("12-friend-callout-normal")

            compose.runOnIdle { mode = "friend-minimal" }
            compose.waitUntil(6_000) { compose.onAllNodesWithTag("minimal-friend-detail").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("小满").assertIsDisplayed()
            compose.onNodeWithText("好友中心").assertIsDisplayed()
            screen("13-friend-callout-minimal")
        } finally {
            runtime.testDatabase(false).get(30, TimeUnit.SECONDS)
        }
    }
}
