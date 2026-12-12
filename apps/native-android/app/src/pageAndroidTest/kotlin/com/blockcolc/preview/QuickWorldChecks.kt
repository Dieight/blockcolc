package com.blockcolc.preview

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.blockcolc.domain.DomainTime
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

private fun worldShot(test: ImmersivePageInstrumentation, name: String): Boolean =
    readWorldFrame(test)?.optString("interfaceShot") == name

private val durationClock = Regex("""(?<!\d)(\d{1,3}):00(?!\d)""")
private val durationText = Regex("""(?<!\d)(\d{1,3})\s*(?:分钟|min(?:ute)?s?)""", RegexOption.IGNORE_CASE)

private fun visibleMinutes(evidence: WorldVisualEvidence): Int? {
    val clocks = evidence.targets().filter { it.id.startsWith("clock/") || it.id.startsWith("time/") || it.id.startsWith("timer/") }
    clocks.firstOrNull { it.id == "clock/idle" }?.let { obj ->
        durationClock.find(obj.text)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
    }
    clocks.firstOrNull { it.id == "clock/scale" }?.let { obj ->
        Regex("""(?:^|\s)(\d{1,3})$""").find(obj.text)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
    }
    return clocks.firstNotNullOfOrNull { obj ->
        (durationClock.find(obj.text) ?: durationText.find(obj.text))?.groupValues?.get(1)?.toIntOrNull()
    }
}

/** A real down/move sequence held over the Filament duration scale until an explicit up/cancel. */
internal class DurationTouch(val test: ImmersivePageInstrumentation, val scale: PhysicalObject) {
    private val down = SystemClock.uptimeMillis()
    private var x = scale.x
    private val y = scale.y
    private var active = false

    private fun send(action: Int) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(test.uiAutomation.injectInputEvent(event, true)) { "Scale did not receive touch $action" }
        } finally { event.recycle() }
    }
    fun begin() {
        send(MotionEvent.ACTION_DOWN)
        active = true
        val goal = (scale.right - max(2f, (scale.right - scale.left) * .08f)).coerceAtLeast(scale.x)
        for (i in 1..8) {
            x = scale.x + (goal - scale.x) * i / 8f
            SystemClock.sleep(35)
            send(MotionEvent.ACTION_MOVE)
        }
    }
    fun end(cancel: Boolean) {
        if (!active) return
        try { send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP) } finally { active = false }
    }
}

private fun checkIdle(receipt: JSONObject, baseline: JSONObject) {
    check(receipt.isNull("session") && receipt.getInt("historyCount") == baseline.getInt("historyCount")) {
        "Changing view or previewing duration started or completed a focus session"
    }
}

internal fun checkQuickOverview(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence) {
    fun lighting(scene: String): JSONObject {
        val frame = checkNotNull(readWorldFrame(test, includeResources = true))
        val uniforms = frame.optJSONObject("resources")?.optJSONObject("nativeUniforms")
        val lastAdopted = frame.optJSONObject("interfaceLighting")
        check(uniforms != null || lastAdopted != null) { "No adopted renderer lighting uniforms for $scene" }
        val result = JSONObject()
        for (key in listOf("exposure", "nightFactor", "clearColor", "clearSky")) {
            uniforms?.opt(key)?.let { result.put(key, it) }
        }
        uniforms?.optJSONObject("sky")?.opt("sunDirection")?.let { result.put("sunDirection", it) }
        if (lastAdopted != null) result.put("adopted", lastAdopted)
        evidence.observation(scene + "-lighting", result)
        return result
    }
    val before = evidence.database("quick")
    checkIdle(before, before)
    val quick = checkNotNull(readWorldFrame(test))
    val actualId = before.getString("activeProjectId")
    check(quick.optString("interfaceBuilding") == actualId) { "Quick camera did not reference the saved active project $actualId" }
    check(quick.getJSONObject("ownerIdentities").has("building:$actualId"))
    val startLighting = lighting("quick")
    evidence.transition("quick", "overview", "overview/open", { evidence.tap("overview/open") }, {
        val frame = readWorldFrame(test)
        frame?.optString("interfaceShot") == "OVERVIEW" && frame.optBoolean("interfaceNoon") &&
            evidence.targets().any { it.action == "overview/back" }
    })
    evidence.still("overview")
    val overview = checkNotNull(readWorldFrame(test))
    val noonLighting = lighting("overview")
    val saved = before.getJSONArray("projectIds")
    val projects = before.getJSONArray("projects")
    check((0 until projects.length()).any { projects.getJSONObject(it).getString("status") == "monument" }) {
        "Overview fixture lacks a genuine completed user monument"
    }
    for (i in 0 until saved.length()) check(overview.getJSONObject("ownerIdentities").has("building:" + saved.getString(i))) {
        "Overview excluded saved building " + saved.getString(i)
    }
    check(overview.getDouble("interfaceCameraRadius") > quick.getDouble("interfaceCameraRadius"))
    checkIdle(evidence.database("overview"), before)
    evidence.transition("overview", "quick", "overview/back", { evidence.tap("overview/back") }, {
        val frame = readWorldFrame(test)
        frame?.optString("interfaceShot") == "QUICK" && !frame.optBoolean("interfaceNoon") &&
            evidence.targets().any { it.id == "clock/scale" }
    })
    evidence.still("quick-return")
    checkIdle(evidence.database("quick-return"), before)
    val returnedLighting = lighting("quick-return")
    val minute = test.arguments.getString("visualStartMinutes")?.toIntOrNull()
    if (test.arguments.getString("visualWeather", "clear") in setOf("storm", "snow", "rain")) {
        check(startLighting.getDouble("clearSky") < .5 && noonLighting.getDouble("clearSky") > .5) { "Weather was not cleared on entering noon overview" }
        check(abs(returnedLighting.getDouble("clearSky") - startLighting.getDouble("clearSky")) < .1) { "Returning did not restore weather uniforms" }
    }
    if (minute != null && (minute < 240 || minute > 1320)) {
        check(startLighting.getDouble("nightFactor") > noonLighting.getDouble("nightFactor") + .2)
        check(abs(returnedLighting.getDouble("nightFactor") - startLighting.getDouble("nightFactor")) < .1)
    }
}

internal fun checkQuickCommit(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence) {
    val before = evidence.database("quick-before-drag")
    val original = checkNotNull(visibleMinutes(evidence)) { "Quick view had no visible duration in whole minutes" }
    fun touch() = DurationTouch(test, evidence.targets().first { it.id == "clock/scale" })
    val canceled = touch()
    try {
        evidence.transition("quick", "duration-preview", "time/preview", { canceled.begin() }, {
            visibleMinutes(evidence)?.let { it != original } == true && worldShot(test, "QUICK")
        }, physicalId = "clock/scale")
        checkIdle(evidence.database("duration-preview"), before)
        evidence.still("duration-preview")
        evidence.transition("duration-preview", "quick", "time/cancel", { canceled.end(true) }, {
            visibleMinutes(evidence) == original && worldShot(test, "QUICK")
        })
    } finally { canceled.end(true) }
    checkIdle(evidence.database("duration-cancel"), before)
    val quick = checkNotNull(readWorldFrame(test))
    val committed = touch()
    val chosen: Int
    try {
        evidence.transition("quick", "duration-preview", "time/preview", { committed.begin() }, {
            visibleMinutes(evidence)?.let { it != original } == true && worldShot(test, "QUICK")
        }, physicalId = "clock/scale")
        chosen = checkNotNull(visibleMinutes(evidence))
        evidence.transition("duration-preview", "armed", "time/commit", { committed.end(false) }, {
            worldShot(test, "ARMED") && evidence.targets().any { it.action == "timer/start" }
        })
    } finally { committed.end(true) }
    evidence.still("armed")
    val armed = checkNotNull(readWorldFrame(test))
    check(visibleMinutes(evidence) == chosen)
    val expected = before.getString("activeProjectId")
    check(armed.getString("interfaceBuilding") == expected && armed.getDouble("interfaceCameraRadius") < quick.getDouble("interfaceCameraRadius"))
    val headingDelta = armed.getDouble("interfaceCameraAzimuth") - quick.getDouble("interfaceCameraAzimuth")
    check(abs(kotlin.math.atan2(kotlin.math.sin(headingDelta), kotlin.math.cos(headingDelta))) < .15) { "Release changed camera heading" }
    checkIdle(evidence.database("armed"), before)
    val clockFormat = Regex("""(?<!\d)(\d{1,3}):([0-5]\d)(?!\d)""")
    fun displayed(): Pair<String, Int>? {
        val text = evidence.targets().firstOrNull { it.id == "clock/focus" }?.text ?: return null
        val match = clockFormat.find(text) ?: return null
        return text to match.groupValues[1].toInt() * 60 + match.groupValues[2].toInt()
    }
    var first: Pair<String, Int>? = null
    evidence.transition("armed", "focus", "timer/start", { evidence.tap("timer/start") }, {
        val phaseReached = worldShot(test, "FOCUS") && PreviewRuntime.get(test.targetContext).latest.phase == "FOCUS"
        if (phaseReached && first == null) first = displayed()
        phaseReached && first != null
    })
    evidence.still("focus")
    val initialDisplay = checkNotNull(first)
    evidence.observation("focus-tick-1", JSONObject().put("visibleText", initialDisplay.first)
        .put("seconds", initialDisplay.second).put("renderer", shotReceipt(readWorldFrame(test))))
    check(initialDisplay.second <= chosen * 60) { "First FOCUS clock ${initialDisplay.first} exceeds the selected and saved $chosen minutes" }
    val after = evidence.database("focus")
    val session = after.getJSONObject("session")
    val plan = after.getJSONObject("plan")
    check(session.getString("projectId") == expected && plan.getString("projectId") == expected)
    check(plan.getString("sessionId") == session.getString("id") && plan.getString("phase") == "FOCUS")
    val ms = chosen * 60_000L
    check(session.getLong("plannedDurationMs") == ms && plan.getLong("durationMs") == ms)
    check(DomainTime.millis(session.getString("endsAt")) - DomainTime.millis(session.getString("startedAt")) == ms)
    check(after.getInt("historyCount") == before.getInt("historyCount"))
    evidence.observation("focus", JSONObject().put("selectedMinutesFromScreen", chosen).put("priorMinutes", original)
        .put("activeBuildingFromSQLite", expected).put("sessionId", session.getString("id")))
    var previous = initialDisplay.second
    repeat(2) { index ->
        var display = ""
        waitForVisual("visible decreasing FOCUS time ${index + 2}", 10_000) {
            val (label, seconds) = displayed() ?: return@waitForVisual false
            display = label
            check(seconds <= chosen * 60) { "FOCUS clock $display exceeds the selected and saved $chosen minutes" }
            if (seconds >= previous) return@waitForVisual false
            previous = seconds
            true
        }
        evidence.observation("focus-tick-${index + 2}", JSONObject().put("visibleText", display)
            .put("seconds", previous).put("renderer", shotReceipt(readWorldFrame(test))))
        if (index == 1) evidence.still("focus-counting")
    }
}
