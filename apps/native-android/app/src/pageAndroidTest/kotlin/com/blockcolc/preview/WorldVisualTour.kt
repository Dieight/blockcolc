package com.blockcolc.preview

import android.app.UiAutomation
import android.os.SystemClock

private val stations = linkedMapOf(
    "timer" to "open/plan", "tasks" to "open/projects", "statistics" to "day/range",
    "study" to "open/achievements", "settings" to "settings/appearance", "friends" to "account/open",
)

private fun arrived(objects: List<PhysicalObject>, site: String): Boolean {
    val ids = objects.map { it.id }
    if (site == "study") return "open/achievements" in ids && "day/range" !in ids && ids.none { it.startsWith("day/") }
    return stations.getValue(site) in ids
}

/** Euler traversal covers every directed pair in one visit per edge, from and back to the clock. */
private fun allRoutes(sites: List<String>): List<String> {
    val destinations = sites.associateWith { origin -> sites.filter { it != origin }.toMutableList() }
    val stack = mutableListOf("timer")
    val circuit = mutableListOf<String>()
    while (stack.isNotEmpty()) {
        val next = destinations.getValue(stack.last())
        if (next.isEmpty()) circuit += stack.removeAt(stack.lastIndex) else stack += next.removeAt(0)
    }
    return circuit.reversed()
}

internal fun checkWorldTour(test: ImmersivePageInstrumentation, group: String, extended: Boolean) {
    val evidence = WorldVisualEvidence(test, group)
    fun live(): List<PhysicalObject> = runCatching { evidence.targets() }.getOrDefault(emptyList())
    fun has(id: String) = live().any { it.id == id }
    fun hasPrefix(prefix: String) = live().any { it.id.startsWith(prefix) }
    val deadline = SystemClock.elapsedRealtime() + 210_000
    try {
        while (!arrived(live(), "timer") && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(180)
        check(arrived(live(), "timer")) { "Clock station never became visible and tappable; visible objects: " + live() }
        fun settlementPresented(): Boolean {
            val frame = readWorldFrame(test) ?: return false
            val owners = frame.optJSONObject("ownerIdentities") ?: return false
            return owners.keys().asSequence().any { it.startsWith("building:") } && !frame.optBoolean("fencePending") &&
                frame.isNull("pendingPresentation") && frame.optLong("gpuReadyFrames") > 0
        }
        if (!settlementPresented()) evidence.still("opening-foundation")
        while (!settlementPresented() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(300)
        check(settlementPresented()) { "Populated settlement and construction geometry never replaced the startup foundation" }
        while (!arrived(live(), "timer") && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(120)
        check(arrived(live(), "timer")) { "Clock was missing from the populated settlement" }
        val sites = stations.keys.toList()
        evidence.still("timer")
        val seen = mutableSetOf("timer")
        val route = if (extended) allRoutes(sites) else sites + "timer"
        for ((from, to) in route.zipWithNext()) {
            val action = "nav/$to"
            evidence.transition(from, to, action, { evidence.tap(action) }, { arrived(live(), to) })
            if (seen.add(to)) evidence.still(to)
        }
        fun go(from: String, to: String) {
            val action = "nav/$to"
            evidence.transition(from, to, action, { evidence.tap(action) }, { arrived(live(), to) })
        }
        fun inspect(from: String, to: String, action: String, verify: () -> Boolean) {
            evidence.transition(from, to, action, { evidence.tap(action) }, verify)
            evidence.still(to)
            evidence.transition(to, from, "back", { evidence.tap("back") }, { arrived(live(), from) })
        }
        inspect("timer", "plan", "open/plan") { has("plan/mode") }
        if (extended) {
            inspect("timer", "owner", "open/owner") { hasPrefix("owner/") }
            go("timer", "tasks")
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
            go("settings", "timer")
            checkWorldGestures(test, evidence)
        }
        evidence.finish()
    } finally { test.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE) }
}
