package com.blockcolc.preview

import android.app.UiAutomation
import android.os.SystemClock
import android.view.ViewConfiguration
import com.blockcolc.audio.NativeAudioController
import com.blockcolc.preview.environment.NativeEnvironmentSession
import com.blockcolc.world.NativeDebugWeather
import com.blockcolc.world.NativeWorldDebug
import org.json.JSONObject

private val stations = linkedMapOf(
    "tasks" to "open/projects", "statistics" to "day/range",
    "study" to "open/achievements", "settings" to "settings/appearance", "friends" to "account/open",
)

private fun arrived(objects: List<PhysicalObject>, site: String): Boolean {
    val ids = objects.map { it.id }
    if (site == "quick") return "clock/scale" in ids && objects.any { it.action == "overview/open" }
    if (site == "overview") return "overview/summary" in ids && objects.any { it.action == "overview/back" }
    if (site == "study") return "open/achievements" in ids && "day/range" !in ids && ids.none { it.startsWith("day/") }
    return stations.getValue(site) in ids
}

internal fun checkWorldTour(test: ImmersivePageInstrumentation, group: String, profile: String) {
    val evidence = WorldVisualEvidence(test, group)
    fun live(): List<PhysicalObject> = runCatching { evidence.targets() }.getOrDefault(emptyList())
    fun has(id: String) = live().any { it.id == id }
    fun hasPrefix(prefix: String) = live().any { it.id.startsWith(prefix) }
    val startMinutes = test.arguments.getString("visualStartMinutes")?.toInt()
    val sky = NativeDebugWeather.entries.single { it.wire == test.arguments.getString("visualWeather", "clear") }
    val environment = if (startMinutes != null) test.worldUi {
        require(startMinutes in 0..1439)
        NativeEnvironmentSession.get(test.targetContext, PreviewRuntime.get(test.targetContext), NativeAudioController.get(test.targetContext))
    } else null
    try {
        if (environment != null && startMinutes != null) {
            test.worldUi { environment.debug(NativeWorldDebug(true, sky, startMinutes)) }
            evidence.observation("initial-atmosphere", JSONObject().put("minuteOfDay", startMinutes).put("weather", sky.wire))
        }
        waitForVisual("first saved building GPU frame", 150_000) {
            val first = readWorldFrame(test)
            first != null && first.optLong("gpuReadyFrames") > 0 &&
                first.optJSONObject("ownerIdentities")?.keys()?.asSequence()?.any { it.startsWith("building:") } == true
        }
        val localDeadline = SystemClock.elapsedRealtime() + 27_000
        evidence.still("first-presented")
        evidence.database("first-presented")
        var settled = false
        val requiredIds = setOf("clock/idle", "clock/scale", "clock/info")
        do {
            val view = readWorldFrame(test)
            val objects = live()
            settled = view != null && view.optBoolean("interfaceOutline") && !view.optBoolean("fencePending") &&
                view.isNull("pendingPresentation") && view.optString("interfaceShot") == "QUICK" &&
                objects.map { it.id }.containsAll(requiredIds) && arrived(objects, "quick")
            if (!settled) SystemClock.sleep(130)
        } while (!settled && SystemClock.elapsedRealtime() < localDeadline)
        check(settled) {
            val rendered = readWorldFrame(test)
            "QUICK not ready 27 seconds after the first real building frame. Missing ${requiredIds - live().map { it.id }.toSet()}, " +
                "outline=${rendered?.optBoolean("interfaceOutline")}, shot=${rendered?.optString("interfaceShot")}, visible=${live()}"
        }
        val runtime = PreviewRuntime.get(test.targetContext)
        val prefs = runtime.latest.preferences
        val frame = checkNotNull(readWorldFrame(test))
        val selectedProject = test.arguments.getString("visualProject", "glass-work")
        val savedProject = workspaceReceipt(readWorldWorkspace(test)).getString("activeProjectId")
        check(selectedProject == savedProject && frame.optString("interfaceBuilding") == savedProject) {
            "Requested $selectedProject, saved $savedProject, visible ${frame.optString("interfaceBuilding")}"
        }
        evidence.observation("conditions", JSONObject().put("quality", prefs.lightingQuality).put("theme", prefs.themeMode)
            .put("project", savedProject)
            .put("reduceMotion", prefs.reduceMotion).put("orientation", test.activity.resources.configuration.orientation)
            .put("surfaceWidth", frame.optInt("surfaceWidth")).put("surfaceHeight", frame.optInt("surfaceHeight"))
            .put("sceneMotionEnabled", frame.optBoolean("sceneMotionEnabled")).put("camera", frame.opt("camera"))
            .put("weather", sky.wire).put("minutes", startMinutes))
        if (environment != null && startMinutes != null) {
            val adopted = test.worldUi { environment.latest }
            check(adopted != null && adopted.inputs.timeMinutes == startMinutes && adopted.inputs.weather == sky.override)
        }
        val sites = stations.keys.toList()
        evidence.still("quick")
        if (profile in setOf("world-gallery", "world-gallery-entry")) {
            checkWorldGallery(test, evidence, selectedRange = profile == "world-gallery")
            evidence.finish()
            return
        }
        if (profile == "world-fonts") {
            checkWorldFonts(test, evidence)
            evidence.finish()
            return
        }
        if (profile == "world-focus" || profile == "world-smoke") {
            checkQuickCommit(test, evidence)
            evidence.finish()
            return
        }
        if (profile == "world-overview") {
            checkQuickOverview(test, evidence)
            evidence.finish()
            return
        }
        fun visibleAction(from: String, action: String) {
            val until = SystemClock.elapsedRealtime() + 5_000
            while (live().none { it.action == action } && SystemClock.elapsedRealtime() < until) SystemClock.sleep(120)
            if (live().none { it.action == action }) {
                evidence.still("$from-missing-exit")
                val controls = live().map { it.action }.filter { it.isNotBlank() }.distinct()
                error("No ray-visible exit $action from $from; remaining physical targets: $controls")
            }
        }
        fun roomArrived(frame: JSONObject): Boolean {
            val room = frame.optJSONObject("interior") ?: return false
            val sequence = room.optLong("sequence")
            return room.optBoolean("active") && sequence > 0 && room.optLong("presentedSequence") == sequence &&
                !room.isNull("ownerIdentity") && (room.optJSONArray("items")?.length() ?: 0) > 0 && worldTravelSettled(frame)
        }
        fun go(from: String, to: String, hold: Boolean = false) {
            val action = when (to) { "overview" -> "overview/open"; "quick" -> "nav/timer"; else -> "nav/$to" }
            if (from in sites && to in sites && from != to) {
                go(from, "overview")
                go("overview", to)
                return
            }
            visibleAction(from, action)
            var firstStudyProjection = false
            evidence.transition(from, to, action, {
                if (hold) {
                    val target = live().single { it.id == action && it.action == action }
                    val timeout = ViewConfiguration.getLongPressTimeout().toLong()
                    val pressed = test.tap(target.x, target.y, timeout + 150)
                    check(pressed >= timeout)
                    evidence.observation("navigation-held", JSONObject().put("id", target.id)
                        .put("contactMillis", pressed).put("longPressTimeoutMillis", timeout))
                } else evidence.tap(action)
            }, {
                if (!arrived(live(), to)) false else if (to != "study") true else {
                    val frame = readWorldFrame(test)
                    if (!firstStudyProjection) {
                        firstStudyProjection = true
                        evidence.observation("study-first-projection", JSONObject().put("worldShot", shotReceipt(frame)))
                    }
                    frame != null && roomArrived(frame)
                }
            })
        }
        go("quick", "overview")
        for (action in sites.map { "nav/$it" } + listOf("overview/back", "open/plan")) {
            visibleAction("overview", action)
            check(live().any { it.id == action && it.action == action }) { "Named overview menu entry $action not ray-visible" }
        }
        evidence.still("overview")
        var position = "overview"
        for (to in sites) {
            go(position, to)
            val first = evidence.still(to)
            if (to == "study") {
                val firstFrame = checkNotNull(readWorldFrame(test))
                val room = firstFrame.getJSONObject("interior")
                val due = first + 5_000_000_000L
                val delay = due - SystemClock.elapsedRealtimeNanos()
                if (delay > 0) SystemClock.sleep((delay + 999_999) / 1_000_000)
                val held = evidence.still("study-held-5s")
                val heldFrame = checkNotNull(readWorldFrame(test))
                val heldRoom = heldFrame.getJSONObject("interior")
                evidence.observation("study-held-5s", JSONObject().put("firstScreenNs", first).put("heldScreenNs", held)
                    .put("dwellMillis", (held - first) / 1_000_000).put("initialRoom", room).put("heldRoom", heldRoom)
                    .put("worldShot", shotReceipt(heldFrame)))
                check(held >= due && roomArrived(heldFrame) && heldRoom.getLong("sequence") == room.getLong("sequence") &&
                    heldRoom.getString("ownerIdentity") == room.getString("ownerIdentity")) { "Room or camera changed during the five-second hold" }
            }
            position = to
        }
        go(position, "quick", hold = position == "friends")
        fun inspect(from: String, to: String, action: String, verify: () -> Boolean) {
            evidence.transition(from, to, action, { evidence.tap(action) }, verify)
            evidence.still(to)
            evidence.transition(to, from, "back", { evidence.tap("back") }, { arrived(live(), from) })
        }
        if (profile == "world-tour") {
            go("quick", "overview")
            go("overview", "tasks")
            inspect("tasks", "projects", "open/projects") { hasPrefix("select-project/") || hasPrefix("project/") }
            inspect("tasks", "goal", "open/goal") { has("goal/up") }
            inspect("tasks", "notes", "open/notes") { has("text/note-add") }
            go("tasks", "statistics")
            inspect("statistics", "achievements", "open/achievements") { hasPrefix("achievement/") && has("back") }
            go("statistics", "friends")
            evidence.transition("friends", "account", "account/open", { evidence.tap("account/open") }, { has("cloud/back") })
            evidence.still("account")
            evidence.transition("account", "account-input", "cloud/name", { evidence.tap("cloud/name") }, { has("input/cancel") })
            evidence.still("account-input")
            evidence.transition("account-input", "account", "input/cancel", { evidence.tap("input/cancel") }, { has("cloud/back") })
            evidence.transition("account", "friends", "cloud/back", { evidence.tap("cloud/back") }, { arrived(live(), "friends") })
            go("friends", "settings")
            inspect("settings", "appearance", "settings/appearance") { has("setting/theme") }
            inspect("settings", "backups", "open/backups") { has("file/import") }
            go("settings", "quick")
            for (site in sites) {
                go("quick", "overview")
                go("overview", site)
                go(site, "overview")
                evidence.transition("overview", "quick", "overview/back", { evidence.tap("overview/back") }, { arrived(live(), "quick") })
                go("quick", "overview")
                go("overview", site)
                go(site, "quick")
            }
            checkWorldGestures(test, evidence)
        }
        evidence.finish()
    } catch (failure: Throwable) {
        val state = JSONObject().put("error", failure.toString())
        runCatching { state.put("cameraAndLastPick", shotReceipt(readWorldFrame(test))) }
        runCatching { state.put("visibleIds", org.json.JSONArray(live().map { it.id })) }
        runCatching { evidence.observation("failed-world-action", state) }
        runCatching { evidence.database("failed-world-action") }
        runCatching { evidence.still("failed-world-action") }
        throw failure
    } finally {
        if (environment != null) test.worldUi { environment.debug(NativeWorldDebug()) }
        test.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }
}
