package com.blockcolc.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.domain.*
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.blueprints.NativeBlueprintPreview
import com.blockcolc.preview.ui.NativeTheme
import com.blockcolc.storage.BackupCodec
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalTestApi::class)
class P3ResponsiveAndHabitPickerTest {
    @get:Rule(order = 0) val waiting = P3UiWaitDiagnostics()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val runtime get() = PreviewRuntime.get(context)

    private fun screen(label: String) {
        val group = InstrumentationRegistry.getArguments().getString("p3Viewport") ?: "default"
        require(group.matches(Regex("[a-z0-9-]{1,60}")))
        val outDir = File(context.filesDir, "beta15-audit").apply { mkdirs() }
        val output = File(outDir, "$group-$label.png")
        compose.waitForIdle()
        val device = androidx.test.uiautomator.UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.waitForIdle(1000)
        android.os.SystemClock.sleep(220)
        check(device.takeScreenshot(output)) { "takeScreenshot failed for ${output.name}" }
    }

    private fun richDocument(awaitingHabitTarget: Int = 16): DomainDocument {
        var state = DomainEngine.initial("Asia/Shanghai")
        var at = System.currentTimeMillis() - 90 * 60_000L
        var seq = 0
        fun step(cmd: JSONObject) {
            val r = DomainEngine.execute(state, cmd, at)
            check(r.ok) { r.error.orEmpty() }
            state = r.state
            at += 10
        }
        step(
            DomainEngine.command(
                "CreateProject",
                "projectId" to "work-main",
                "title" to "方块钟架构升级",
                "blueprintId" to "builtin-small-workshop",
                "subtasks" to JSONArray()
                    .put(JSONObject().put("id", "t1").put("title", "整理蓝图分类"))
                    .put(JSONObject().put("id", "t2").put("title", "横屏与平板适配"))
                    .put(JSONObject().put("id", "t3").put("title", "极简液态玻璃选建筑")),
            ),
        )
        step(
            DomainEngine.command(
                "CreateHabitProject",
                "projectId" to "habit-awaiting",
                "title" to "每日阅读",
                "blueprintId" to "builtin-timber-house",
                "targetRounds" to awaitingHabitTarget,
            ),
        )
        fun focus(projectId: String, subtaskId: String?) {
            step(DomainEngine.command("SwitchActiveProject", "projectId" to projectId))
            val id = "audit-focus-${++seq}"
            step(
                DomainEngine.command(
                    "StartFocus",
                    "sessionId" to id,
                    "subtaskId" to (subtaskId ?: JSONObject.NULL),
                    "plannedDurationMs" to 60_000,
                ),
            )
            at += 60_000
            step(DomainEngine.command("CompleteFocus"))
            if (subtaskId != null) {
                step(
                    DomainEngine.command(
                        "ReportSubtaskProgress",
                        "reportId" to "audit-rep-$seq",
                        "subtaskId" to subtaskId,
                        "focusSessionIds" to JSONArray(listOf(id)),
                        "progressBasisPoints" to 5000,
                    ),
                )
            }
        }
        focus("work-main", "t1")
        repeat(awaitingHabitTarget) { focus("habit-awaiting", null) }
        return state
    }

    private fun runApp(
        initialDocument: DomainDocument = richDocument(),
        configure: (ClientPreferences) -> ClientPreferences = {
            it.copy(themeMode = "light", fontStyle = "pixel", focusMinutes = 25, breakMinutes = 5, habitTargetRounds = 10, quickNotesEnabled = false)
        },
        block: () -> Unit,
    ) {
        runtime.testDatabase(true).get(30, TimeUnit.SECONDS)
        var prefsIsolated = false
        var show by mutableStateOf(true)
        var mounted = false
        try {
            runtime.testClientPreferences(true).get(30, TimeUnit.SECONDS)
            prefsIsolated = true
            runtime.testOperation { c ->
                c.importBackup("beta15-audit", BackupCodec.read(BackupCodec.write(initialDocument, DomainTime.format(System.currentTimeMillis()))), System.currentTimeMillis())
            }.get(30, TimeUnit.SECONDS)
            val desired = AtomicReference<ClientPreferences>()
            runtime.updatePreferences { configure(it).also(desired::set) }
            compose.waitUntil(10_000) { desired.get()?.let { runtime.latest.preferences == it && !runtime.latest.preferencesSaving } == true }

            compose.mainClock.autoAdvance = false
            compose.setContent { if (show) NativeApp(runtime) }
            mounted = true
            compose.waitUntil(10_000) { runtime.latest.ready }
            compose.waitUntil(180_000) {
                compose.mainClock.advanceTimeByFrame()
                android.os.SystemClock.sleep(10)
                compose.onAllNodesWithTag("workspace-ready").fetchSemanticsNodes().isNotEmpty()
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            android.os.SystemClock.sleep(400)
            dismissCelebrationIfAny()
            block()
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

    private fun dismissCelebrationIfAny() {
        compose.waitForIdle()
        if (compose.onAllNodesWithText("全部关闭").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("全部关闭").performClick()
            compose.waitUntilDoesNotExist(hasTestTag("achievement-celebration-plaque"), 10_000)
            compose.waitForIdle()
        }
    }

    private fun nav(label: String) {
        compose.onNodeWithContentDescription(label).performClick()
        compose.waitForIdle()
        dismissCelebrationIfAny()
    }

    @Test fun customHabitRoundsAndSupplementalCollections() = runApp {
        nav("任务")
        compose.onNodeWithContentDescription("新增任务").performClick()
        compose.waitUntilAtLeastOneExists(hasText("习惯任务"), 10_000)
        compose.onNodeWithText("习惯任务").performScrollTo().performClick()
        compose.waitForIdle()

        // Default habit rounds = 10 from settings; bump to 16 without mutating settings.
        compose.onNodeWithText("每座建筑").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("habit-target-rounds-value").assertTextContains("10 轮")
        repeat(6) {
            compose.onNodeWithTag("habit-target-rounds-plus").performScrollTo().performClick()
        }
        compose.onNodeWithTag("habit-target-rounds-value").assertTextContains("16 轮")

        // The built-in section opens to its collections. The individual collections start collapsed.
        compose.onNodeWithText("原生蓝图").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("微缩瓶景").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Dieight和他的朋友们的神秘建筑").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("哈基米的猫爪小馆").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("暮云星廊").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("青瓦竹院").performScrollTo().assertIsDisplayed()
        // Collapsed by default: child building must not exist before expanding!
        compose.onNodeWithText("哈基米的猫爪小馆·猫耳咖啡屋").assertDoesNotExist()

        compose.onNodeWithText("哈基米的猫爪小馆").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("哈基米的猫爪小馆·猫耳咖啡屋").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("重置预览视角"), 60_000)
        screen("create-habit-custom-rounds")

        compose.onNodeWithContentDescription("任务名称").performScrollTo().performTextReplacement("晨间猫咖")
        compose.onNodeWithText("开始建造").performClick()
        compose.waitUntil(15_000) {
            runtime.latest.projects.any { it.title == "晨间猫咖" }
        }
        val created = runtime.latest.projects.first { it.title == "晨间猫咖" }
        assertEquals("habit", created.kind)
        assertEquals("builtin-local-hakimi-catcafe-espresso", created.blueprint)
        val details = runtime.latest.workspace!!.projects.first { it.id == created.id }
        assertEquals(16, details.habitTarget)
        assertEquals(10, runtime.latest.preferences.habitTargetRounds)
    }

    @Test fun minimalModeLiquidGlassHabitPickerFlow() = runApp(
        initialDocument = richDocument(awaitingHabitTarget = 16),
        configure = {
            it.copy(
                themeMode = "light",
                fontStyle = "pixel",
                minimalMode = true,
                focusMinutes = 25,
                breakMinutes = 5,
                habitTargetRounds = 10,
                quickNotesEnabled = false,
            )
        },
    ) {
        compose.waitUntilAtLeastOneExists(hasText("选择下一栋建筑"), 15_000)
        compose.onNodeWithText("选择下一栋建筑").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("minimal-habit-picker"), 10_000)

        // Must stay in native liquid-glass picker (not opaque full-screen editor).
        compose.onNodeWithText("开始建造").assertDoesNotExist()
        compose.onNodeWithText("为「每日阅读」选下一栋").assertIsDisplayed()
        compose.onNodeWithText("第 2 座 · 16 轮专注").assertIsDisplayed()

        // Supplemental collections collapsed by default.
        compose.onNodeWithTag("minimal-habit-blueprint-builtin-local-hakimi-catcafe-espresso").assertDoesNotExist()
        compose.onNodeWithTag("minimal-habit-list").performScrollToNode(hasTestTag("minimal-habit-section-native/hakimi-catcafe"))
        compose.onNodeWithTag("minimal-habit-section-native/hakimi-catcafe").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("minimal-habit-list").performScrollToNode(hasTestTag("minimal-habit-blueprint-builtin-local-hakimi-catcafe-espresso"))
        compose.onNodeWithTag("minimal-habit-blueprint-builtin-local-hakimi-catcafe-espresso").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("重置预览视角"), 60_000)
        android.os.SystemClock.sleep(350)
        screen("minimal-habit-picker-3d")
        compose.onNodeWithTag("minimal-habit-site").assertIsDisplayed().performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("village-map"), 20_000)
        val map = compose.onNodeWithTag("village-map").performScrollTo()
        map.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .84f, height * .16f)) }
        compose.waitUntilAtLeastOneExists(hasText("在这里建造") and isEnabled(), 20_000)
        screen("minimal-habit-site")
        compose.onNodeWithText("在这里建造").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntilDoesNotExist(hasTestTag("village-map"), 20_000)
        compose.onNodeWithTag("minimal-habit-site").assertIsDisplayed()

        compose.onNodeWithTag("minimal-habit-picker-confirm").performClick()
        compose.waitUntilDoesNotExist(hasTestTag("minimal-habit-picker"), 15_000)
        val updated = runtime.latest.projects.first { it.id == "habit-awaiting" }
        assertEquals("builtin-local-hakimi-catcafe-espresso", updated.blueprint)
        val details = runtime.latest.workspace!!.projects.first { it.id == "habit-awaiting" }
        assertFalse(details.awaitingBuilding)
        assertEquals(16, details.habitTarget)
        assertEquals(2, details.habitCycle)
        val settings = runtime.testRead().get(30, TimeUnit.SECONDS).domain.json().getJSONObject("worldSettings")
        val saved = SettlementPlan.fromSettings(settings).sites.values.single()
        assertTrue("Placed on the selected north-east plot: $saved", saved.x > 0 && saved.z < 0)
    }

    @Test fun responsiveViewportAudit() = runApp {
        val viewport = InstrumentationRegistry.getArguments().getString("p3Viewport") ?: "default"
        val expectRail = viewport in setOf("phone-landscape", "tablet-portrait", "tablet-landscape")
        val expectMasterDetail = viewport in setOf("phone-landscape", "tablet-landscape")

        // 1. Timer
        if (expectRail) {
            compose.onNodeWithTag("navigation-rail").assertIsDisplayed()
        }
        android.os.SystemClock.sleep(500)
        screen("01-timer")

        // 2. Tasks
        nav("任务")
        android.os.SystemClock.sleep(250)
        screen("02-tasks")

        // 3. New habit editor (shows 2-col on wide + custom rounds + collapsed collections)
        compose.onNodeWithContentDescription("新增任务").performClick()
        compose.waitUntilAtLeastOneExists(hasText("习惯任务"), 10_000)
        compose.onNodeWithText("习惯任务").performScrollTo().performClick()
        compose.waitForIdle()
        compose.waitUntilAtLeastOneExists(hasContentDescription("重置预览视角"), 30_000)
        android.os.SystemClock.sleep(250)
        screen("03-editor-habit")
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()

        // 4. Statistics
        nav("统计")
        android.os.SystemClock.sleep(250)
        screen("04-stats")

        // 5. Settings (Master-Detail check on wide)
        nav("设置")
        android.os.SystemClock.sleep(250)
        if (expectMasterDetail) {
            compose.onNodeWithTag("settings-group-tab-appearance").assertIsDisplayed()
            compose.onNodeWithTag("settings-group-tab-world").assertIsDisplayed()
            screen("05-settings-appearance")
            compose.onNodeWithTag("settings-group-tab-world").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("蓝图库").performScrollTo().performClick()
            compose.waitForIdle()
            screen("06-settings-blueprints")
        } else {
            screen("05-settings")
        }

        // 6. Minimal mode liquid-glass habit picker in this viewport
        nav("计时")
        runtime.updatePreferences { it.copy(minimalMode = true) }
        compose.waitUntil(10_000) { runtime.latest.preferences.minimalMode && !runtime.latest.preferencesSaving }
        compose.waitForIdle()
        if (compose.onAllNodesWithContentDescription("极简").fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithContentDescription("显示世界操作").performClick()
            compose.waitUntilAtLeastOneExists(hasContentDescription("极简"), 10_000)
            android.os.SystemClock.sleep(450)
        }
        compose.onNodeWithContentDescription("极简").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("formal-minimal-panel"), 15_000)
        compose.waitUntilAtLeastOneExists(hasText("选择下一栋建筑"), 15_000)
        compose.onNodeWithText("选择下一栋建筑").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("minimal-habit-picker"), 10_000)
        compose.onNodeWithTag("minimal-habit-list").performScrollToNode(hasTestTag("minimal-habit-section-native/hakimi-bamboo"))
        compose.onNodeWithTag("minimal-habit-section-native/hakimi-bamboo").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("minimal-habit-list").performScrollToNode(hasTestTag("minimal-habit-blueprint-builtin-local-hakimi-bamboo-pavilion"))
        compose.onNodeWithTag("minimal-habit-blueprint-builtin-local-hakimi-bamboo-pavilion").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription("重置预览视角"), 60_000)
        android.os.SystemClock.sleep(350)
        screen("07-minimal-habit-picker")
    }

    @Test fun blueprintPreviewsAudit() {
        val library = NativeBlueprintLibrary.from(DomainEngine.initial("Asia/Shanghai"), BuiltinBlueprintCatalog.load())
        val resources = UiResources.load()
        val targets = listOf(
            "builtin-local-dieight-christmas-tree" to "00-christmas-tree",
            "builtin-local-hakimi-catcafe-espresso" to "01-catcafe-espresso",
            "builtin-local-hakimi-catcafe-tower" to "02-catcafe-tower",
            "builtin-local-hakimi-catcafe-koipavilion" to "03-catcafe-koipavilion",
            "builtin-local-hakimi-astral-orrery" to "04-astral-orrery",
            "builtin-local-hakimi-astral-belltower" to "05-astral-belltower",
            "builtin-local-hakimi-astral-conservatory" to "06-astral-conservatory",
            "builtin-local-hakimi-bamboo-pavilion" to "07-bamboo-pavilion",
            "builtin-local-hakimi-bamboo-teahouse" to "08-bamboo-teahouse",
            "builtin-local-hakimi-bamboo-apothecary" to "09-bamboo-apothecary",
        )
        var currentIndex by mutableIntStateOf(0)
        compose.setContent {
            NativeTheme(ClientPreferences(themeMode = "light", fontStyle = "pixel"), resources) {
                val (id, _) = targets[currentIndex]
                val item = library.items.first { it.id == id }
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "${item.displayName} (${item.width}×${item.height}×${item.depth} · ${item.voxelCount} blocks)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        item.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    key(id) {
                        NativeBlueprintPreview(
                            source = item,
                            modifier = Modifier.fillMaxWidth().testTag("audit-preview-$id"),
                            previewHeight = 460.dp,
                        )
                    }
                }
            }
        }
        for ((index, entry) in targets.withIndex()) {
            val (id, slug) = entry
            android.util.Log.i("Beta15Audit", "Rendering blueprint $slug ($id)")
            compose.runOnIdle { currentIndex = index }
            compose.waitUntilAtLeastOneExists(hasTestTag("audit-preview-$id"), 10_000)
            compose.waitUntilAtLeastOneExists(hasContentDescription("重置预览视角"), 60_000)
            android.os.SystemClock.sleep(350)
            screen("bp-$slug")
        }
    }
}
