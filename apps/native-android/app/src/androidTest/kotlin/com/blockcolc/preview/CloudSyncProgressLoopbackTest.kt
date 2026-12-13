package com.blockcolc.preview

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.blockcolc.cloud.CloudSessionStorage
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.*
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.ui.NativeCloudPanels
import com.blockcolc.preview.ui.NativeTheme
import com.blockcolc.storage.CloudWorkspace
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.Proxy
import java.util.UUID
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Run tools/start-mock-community.mjs --sync-progress before assembling
 * androidTest. Use -e mockSyncProgress true and reverse tcp:17823 only. */
class CloudSyncProgressLoopbackTest {
    @get:Rule val compose = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val api by lazy { CloudTransport(inst.context, "https://127.0.0.1:17823", Proxy.NO_PROXY) }

    private fun gate(mode: String) {
        val result = api.request("/v1/test/sync-progress/$mode", "POST", body = "{}")
        check(result.getBoolean("localOnly") && result.getString("fixture") == "sync-progress-v1")
    }

    private fun largeWorkspace(): CloudWorkspace {
        val anchor = DomainTime.millis("2026-08-01T00:00:00.000Z")
        val command = DomainEngine.command("CreateProject", "projectId" to "lab", "title" to "合成数据",
            "blueprintId" to "builtin-small-workshop", "subtasks" to JSONArray().put(
                JSONObject().put("id", "study").put("title", "Study")))
        val result = DomainEngine.execute(DomainEngine.initial("UTC"), command, anchor)
        check(result.ok)
        val root = result.state.json()
        val history = root.getJSONArray("focusHistory")
        repeat(430) { i ->
            val at = anchor + i * 3_600_000L
            val end = DomainTime.format(at + 1_500_000L)
            history.put(JSONObject().put("id", "focus-$i").put("projectId", "lab").put("subtaskId", "study")
                .put("startedAt", DomainTime.format(at)).put("endsAt", end).put("plannedDurationMs", 1_500_000)
                .put("status", "completed").put("actualDurationMs", 1_500_000).put("completedAt", end)
                .put("completedLocalDate", end.take(10)).put("timeZoneAtStart", "UTC").put("nextStep", "复习第 $i 条笔记 🌱"))
        }
        val catalog = BuiltinBlueprintCatalog.load()
        val resources = root.getJSONArray("buildingBlueprintResources")
        catalog.entries.filter { it.category == "supplemental" }.take(5).forEachIndexed { index, item ->
            val id = "fixture-blueprint-$index"
            val asset = NativeBlueprintLibrary.importedSnapshot(catalog.content(item.id).json()).put("id", id)
            resources.put(JSONObject().put("id", id).put("displayName", "蓝图 $index")
                .put("importedAt", DomainTime.format(anchor)).put("blueprint", asset))
        }
        return CloudWorkspace.split(DomainDocument.fromJson(root)).also { assertEquals(5, it.assets.size) }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val device = UiDevice.getInstance(inst)
        device.waitForIdle(500)
        check(device.takeScreenshot(File(context.filesDir, "sync-$name.png")))
    }

    private fun photo(name: String, measured: Boolean) {
        compose.waitForIdle()
        val bar = compose.onNodeWithTag("cloud-sync-progress", useUnmergedTree = true)
        val range = bar.assertIsDisplayed().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        if (measured) {
            val expected = if (name == "blueprints") 0.1f else 0.5f
            assertEquals(expected, range.current / range.range.endInclusive, 0.001f)
        } else assertEquals(ProgressBarRangeInfo.Indeterminate, range)
        capture(name)
    }

    @Test fun realSheetCountsDownloadAndBlueprintsAndDoesNotAcknowledgeAnInterruptedStream() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mockSyncProgress") == "true")
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        gate("reset")
        val runtime = PreviewRuntime.get(context)
        val db = runtime.testDatabase(true, prepareAssets = false).get(30, TimeUnit.SECONDS)
        val directory = File(context.noBackupFilesDir, "cloud-test-" + UUID.randomUUID())
        var controller: NativeCloudController? = null
        var unsubscribe: (() -> Unit)? = null
        var preferences = false
        var isolated = false
        try {
            runtime.testClientPreferences(true).get(30, TimeUnit.SECONDS); preferences = true
            runtime.testCloud(true).get(30, TimeUnit.SECONDS); isolated = true
            val client = NativeCloudController.isolated(context, runtime, api, directory)
            controller = client
            val trace = File(context.filesDir, "sync-progress-result.jsonl")
            trace.writeText("")
            fun record(step: String) {
                val progress = client.syncProgress.value
                val receipt = client.snapshot().receipt
                trace.appendText(JSONObject().put("time", DomainTime.format(System.currentTimeMillis()))
                    .put("step", step).put("action", receipt?.action?.name).put("result", receipt?.result?.name)
                    .put("error", client.snapshot().error).put("stage", progress?.stage?.name)
                    .put("processed", progress?.completed).put("items", progress?.total)
                    .put("bytes", progress?.bytes).put("length", progress?.size).toString() + "\n")
            }
            val username = "sync_" + UUID.randomUUID().toString().take(8)
            val password = UUID.randomUUID().toString()
            client.start()
            compose.waitUntil(30000) { client.snapshot().ready }
            client.login(username, password, true)
            compose.waitUntil(60000) { !client.snapshot().busy && (client.snapshot().lastSync != null || client.snapshot().error != null) }
            assertNull(client.snapshot().error)
            val session = CloudSessionStorage(context, directory).read()!!
            fun local() = runtime.cloudCapture(session.account).get(30, TimeUnit.SECONDS)
            fun remote() = api.request("/v1/workspace", token = session.token)
            fun rows(head: JSONObject) = head.getJSONObject("entries").let { data ->
                data.keys().asSequence().associateWith { data.getString(it) }
            }
            fun push(head: JSONObject, values: Map<String, String>, token: String) {
                val changes = CloudWorkspace.changes(values, rows(head).mapValues { StrictJson.sha(it.value) })
                api.request("/v1/sync/commit", "POST", token, JSONObject()
                    .put("execution", head.getJSONObject("execution").getLong("generation"))
                    .put("epoch", head.getString("epoch")).put("requestId", UUID.randomUUID().toString())
                    .put("changes", JSONArray(changes)).toString())
            }
            fun consistent() {
                val head = remote()
                val values = rows(head)
                val stored = local()
                val baseline = checkNotNull(stored.baseline)
                assertEquals(head.getString("epoch"), baseline.epoch)
                assertEquals(head.getLong("revision"), baseline.revision)
                assertEquals(values.mapValues { StrictJson.sha(it.value) }, baseline.hashes)
                assertEquals(values.filterKeys { !it.startsWith("@") }, CloudWorkspace.split(stored.domain).entries)
                record("matched " + values.size + " entry hashes and all local records")
                assertNull(client.syncProgress.value)
                compose.onNodeWithTag("cloud-sync-progress").assertDoesNotExist()
            }
            val initial = local()
            val large = largeWorkspace()
            for ((key, wire) in large.assets) api.request("/v1/assets/$key", "PUT", session.token, wire)
            val before = remote()
            push(before, rows(before).filterKeys { it.startsWith("@") } + large.entries, session.token)
            assertEquals(430, rows(remote()).keys.count { it.startsWith("focusHistory/") })

            var view by mutableStateOf(client.snapshot())
            var open by mutableStateOf(true)
            var language by mutableStateOf("zh-CN")
            unsubscribe = client.subscribe { view = it }
            val resources = UiResources.load()
            compose.setContent {
                NativeTheme(ClientPreferences(language = language), resources, reduceMotion = true) {
                    NativeCloudPanels(client, view, open, false, { open = false }, {})
                }
            }
            fun held(stage: SyncStage) {
                compose.waitUntil(35000) {
                    client.syncProgress.value?.let { current ->
                        val bytes = current.bytes ?: 0L
                        current.stage == stage && if (current.size != null) bytes == current.size / 2 else bytes >= 90_000
                    } == true ||
                        !client.snapshot().busy
                }
                record("stream held")
                assertNull(client.snapshot().error)
                assertEquals(stage, client.syncProgress.value?.stage)
                assertEquals(CloudResult.WORKING, client.snapshot().receipt?.result)
                // Also check the displayed byte label, not only the worker's state.
                compose.waitUntil(5000) {
                    val bytes = client.syncProgress.value?.bytes ?: return@waitUntil false
                    val label = String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
                    compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                record("visible bytes caught up")
            }
            fun settled(result: CloudResult) {
                compose.waitUntil(90000) { !client.snapshot().busy }
                record("settled")
                assertEquals(client.snapshot().error, result, client.snapshot().receipt?.result)
                assertNull(client.syncProgress.value)
            }

            // Truncation must neither acknowledge a package nor expose partial local data.
            gate("length")
            compose.onNodeWithText("立即同步").performScrollTo().performClick()
            held(SyncStage.DOWNLOADING)
            assertTrue(client.syncProgress.value!!.size!! > 100_000)
            photo("download", true)
            gate("cancel")
            settled(CloudResult.FAILED)
            assertEquals(initial.domain.sha256, local().domain.sha256)
            assertEquals(initial.baseline, local().baseline)
            record("initial domain and baseline preserved")
            compose.onNodeWithTag("cloud-sync-progress").assertDoesNotExist()

            compose.onNodeWithText("同步暂不可用", substring = true).assertIsDisplayed()
            capture("failure")
            gate("asset")
            compose.onNodeWithText("立即同步").performClick()
            held(SyncStage.READING_ASSETS)
            assertEquals(5, client.syncProgress.value!!.total)
            compose.runOnIdle { open = false }
            compose.waitForIdle()
            compose.onNodeWithTag("cloud-sync-progress").assertDoesNotExist()
            compose.runOnIdle { open = true }
            photo("blueprints", true)
            gate("release")
            settled(CloudResult.COMPLETE)
            compose.onNodeWithText("同步完成").assertIsDisplayed()
            consistent()

            capture("recovered")
            // Exercise an outgoing local change through the same visible action.
            val request = "note-" + UUID.randomUUID()
            runtime.command(DomainEngine.command("AddQuickNote", "noteId" to "phone", "text" to "手机一条"), request)
            compose.waitUntil(30000) { runtime.latest.receipts.any { it.id == request && it.saved } }
            compose.onNodeWithText("立即同步").performClick()
            settled(CloudResult.COMPLETE)
            assertTrue(rows(remote()).containsKey("quickNotes/phone"))
            consistent()

            // A second synthetic device owns execution. The rejected local
            // replacement opens the real conflict controls without a fake view.
            val second = api.request("/v1/login", "POST", body = JSONObject().put("username", username)
                .put("password", password).put("deviceId", "fixture-tablet-10001").put("deviceName", "Tablet")
                .toString()).getString("token")
            api.request("/v1/execution/claim", "POST", second, JSONObject()
                .put("generation", remote().getJSONObject("execution").getLong("generation")).put("takeover", true).toString())
            val head = remote()
            val tabletNote = JSONObject().put("ordinal", 1).put("value", JSONObject().put("id", "tablet")
                .put("text", "另一端的记录").put("completed", false).put("createdAt", DomainTime.format(System.currentTimeMillis())))
            push(head, rows(head) + ("quickNotes/tablet" to StrictJson.render(tabletNote)), second)
            client.choose("local")
            settled(CloudResult.NEEDS_CHOICE)
            assertEquals("EXECUTION_CHANGED", client.snapshot().error)
            compose.runOnIdle { language = "en" }
            gate("chunked")
            compose.onNodeWithText("Use cloud workspace").performScrollTo().performClick()
            held(SyncStage.DOWNLOADING)
            assertNull(client.syncProgress.value!!.size)
            assertNull(client.syncProgress.value!!.fraction)
            compose.onNodeWithText("Received ", substring = true).performScrollTo().assertIsDisplayed()
            photo("chunked", false)
            gate("release")
            settled(CloudResult.COMPLETE)
            assertTrue(runtime.latest.notes.any { it.id == "tablet" })
            compose.onNodeWithText("Cloud workspace applied").performScrollTo().assertIsDisplayed()
            consistent()
            capture("applied")
            client.logout()
            compose.waitUntil(30000) { client.snapshot().account == null }
            assertNull(client.syncProgress.value)
            record("signed out")
        } finally {
            runCatching { gate("reset") }
            unsubscribe?.invoke()
            controller?.testClose()
            if (isolated) runtime.testCloud(false).get(30, TimeUnit.SECONDS)
            if (preferences) runtime.testClientPreferences(false).get(30, TimeUnit.SECONDS)
            runtime.testDatabase(false, prepareAssets = false).get(30, TimeUnit.SECONDS)
            context.deleteDatabase(db)
            File(context.filesDir, "presentation-$db").takeIf { it.isDirectory }?.deleteRecursively()
            if (directory.isDirectory && directory.parentFile == context.noBackupFilesDir) directory.deleteRecursively()
            if (android.os.Build.VERSION.SDK_INT >= 24) for (key in listOf("cloud-execution-isolated",
                "cloud-device-isolated", "cloud-resource-choice-isolated", "native-ui-$db")) context.deleteSharedPreferences(key)
        }
    }
}
