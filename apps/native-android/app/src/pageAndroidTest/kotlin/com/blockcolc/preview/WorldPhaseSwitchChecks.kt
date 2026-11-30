package com.blockcolc.preview

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.blockcolc.storage.PlanPhase
import com.blockcolc.storage.StoredState
import org.json.JSONArray
import org.json.JSONObject

/** Two real rounds leave a rest with a live deadline and a pooled report with
 * an editable allocation. All later changes go through visible product controls. */
internal fun checkPhaseStyleSwitch(test: ImmersivePageInstrumentation, runtime: PreviewRuntime, evidence: WorldVisualEvidence) {
    fun state() = readWorldWorkspace(test)
    fun physicallyShown(id: String) = evidence.targets().any { it.id == id }
    fun textOf(id: String) = evidence.targets().firstOrNull { it.id == id }?.text.orEmpty()
    fun expectWorld(label: String, condition: () -> Boolean) {
        try {
            waitForFact(label, 150_000, condition)
        } catch (problem: Throwable) {
            val shot = test.screenshot("phase-switch-failed-" + label).name
            evidence.observation(label, JSONObject().put("image", shot).put("controls", JSONArray(test.labelsOnScreen()))
                .put("targets", JSONArray(evidence.targets().map { it.id + " " + it.text }))
                .put("world", shotReceipt(readWorldFrame(test))))
            evidence.database(label)
            throw problem
        }
    }
    fun expectStyle(style: String) = waitForFact("saved style $style") {
        runtime.latest.preferences.interfaceStyle == style && !runtime.latest.preferencesSaving
    }
    fun assertSamePhase(reference: StoredState, label: String) {
        val actual = state()
        val expected = checkNotNull(reference.recovery.plan)
        // Compare the entire durable plan, including phase, completed sessions,
        // live timer boundary, selected subtask, absolute ending and rest start.
        check(actual.recovery.plan == expected && actual.domain.sha256 == reference.domain.sha256) {
            "$label changed saved plan or domain: ${workspaceReceipt(reference)} -> ${workspaceReceipt(actual)}"
        }
        check(runtime.latest.planId == expected.id && runtime.latest.phase == expected.phase.name)
        check(runtime.latest.timer?.deadline == expected.phaseEndsAt)
        evidence.database(label)
    }
    fun classicToWorld() {
        if (test.find("沉浸式界面")?.isVisibleToUser != true) {
            // The classic countdown can be interactive before the variable-size
            // settlement Surface is attached. Wait for a drawn scene before a scene tap.
            val until = SystemClock.elapsedRealtime() + 20_000
            var viewport: Rect? = null
            do {
                val candidate = test.worldUi {
                    val surface = nativeWorld(test.activity.window.decorView)
                    Rect().takeIf { surface != null && surface.isShown && surface.getGlobalVisibleRect(it) && !it.isEmpty }
                }
                if (candidate != null && test.find("准备世界…")?.isVisibleToUser != true) {
                    val f = readWorldFrame(test)
                    if (f?.optBoolean("surfaceValid") == true && f.optBoolean("swapReady") && f.optLong("gpuReadyFrames") > 0) {
                        viewport = candidate
                    }
                }
                if (viewport == null) SystemClock.sleep(130)
            } while (viewport == null && SystemClock.elapsedRealtime() < until)
            viewport?.let {
                val x = it.left + it.width() * .22f
                val y = it.top + it.height() * .16f
                test.tap(x, y)
                evidence.observation("classic-world-touch", JSONObject().put("phase", runtime.latest.phase)
                    .put("viewport", it.flattenToString()).put("x", x.toDouble()).put("y", y.toDouble()))
            }
            val revealEnds = SystemClock.elapsedRealtime() + 1500
            while (viewport != null && test.find("沉浸式界面")?.isVisibleToUser != true && SystemClock.elapsedRealtime() < revealEnds) {
                SystemClock.sleep(90)
            }
            if (test.find("沉浸式界面")?.isVisibleToUser != true) {
                val officialEntry = test.waitFor("显示世界操作")
                check(officialEntry.isVisibleToUser && officialEntry.isClickable)
                test.click("显示世界操作")
                evidence.observation("classic-accessible-world-controls", JSONObject().put("phase", runtime.latest.phase)
                    .put("hadDrawnSettlement", viewport != null).put("entry", "显示世界操作"))
            }
        }
        val styleButton = test.waitFor("沉浸式界面")
        val bounds = Rect().also(styleButton::getBoundsInScreen)
        check(styleButton.isVisibleToUser && !bounds.isEmpty)
        test.tap(bounds.exactCenterX(), bounds.exactCenterY())
        expectStyle("immersive")
    }
    fun nativeScene(label: String, node: AccessibilityNodeInfo) {
        val rect = Rect().also(node::getBoundsInScreen)
        check(node.isVisibleToUser && !rect.isEmpty)
        evidence.observation(label, JSONObject().put("image", test.screenshot(label).name)
            .put("visibleLabels", JSONArray(test.labelsOnScreen())).put("anchorBounds", rect.flattenToString()))
    }
    fun allocated(current: Int) = textOf("report/face").contains("$current/2")
    fun chapter(progress: Int) = textOf("report/target").let { it.contains("第一章") && it.contains("$progress%") }
    fun selected(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isSelected) return true
            current = current.parent
        }
        return false
    }

    evidence.tap(readyStart(evidence))
    waitForFact("first session started") { runtime.latest.phase == "FOCUS" }
    deadlineTransition(test, evidence, "first-focus", "first-rest") {
        runtime.latest.phase == "REST" && physicallyShown("clock/rest")
    }
    val rest = state()
    val restPlan = checkNotNull(rest.recovery.plan)
    check(restPlan.phase == PlanPhase.REST && !restPlan.terminalRest && restPlan.phaseEndsAt != null &&
        restPlan.projectId == "work" && restPlan.subtaskId == "first" && restPlan.completedSessionIds.size == 1)
    evidence.still("rest-world-before")
    evidence.database("rest-world-before")
    evidence.tapObject("open/end")
    evidence.tapObject("style/classic")
    expectStyle("classic")
    val restTitle = test.waitFor("休息中")
    nativeScene("rest-classic", restTitle)
    assertSamePhase(rest, "rest-classic")
    classicToWorld()
    expectWorld("rest-world-return") { physicallyShown("clock/rest") && physicallyShown("open/end") }
    evidence.still("rest-world-return")
    assertSamePhase(rest, "rest-world-return")

    deadlineTransition(test, evidence, "rest", "waiting", restPlan.phaseEndsAt) {
        runtime.latest.timer?.surface == com.blockcolc.presentation.TimerSurface.WAITING
    }
    evidence.tap(readyStart(evidence))
    waitForFact("second session started") { runtime.latest.phase == "FOCUS" }
    deadlineTransition(test, evidence, "second-focus", "second-deadline") { runtime.latest.phase in setOf("REST", "REPORT") }
    val ending = checkNotNull(state().recovery.plan)
    if (ending.phase == PlanPhase.REST) {
        check(ending.terminalRest && ending.phaseEndsAt != null && ending.phaseEndsAt == ending.exactEndAt)
        deadlineTransition(test, evidence, "terminal-rest", "report", ending.phaseEndsAt) { runtime.latest.phase == "REPORT" }
    }
    expectWorld("report-before") { physicallyShown("report/face") && physicallyShown("report/target") }
    val pending = state()
    val reportPlan = checkNotNull(pending.recovery.plan)
    check(reportPlan.phase == PlanPhase.REPORT && reportPlan.id == restPlan.id && reportPlan.completedSessionIds.size == 2)
    val pool = checkNotNull(runtime.latest.reportPool)
    check(pool.sessions.map { it.id }.toSet() == reportPlan.completedSessionIds.toSet())
    repeat(pool.targets.size) {
        if (!textOf("report/target").contains("第一章")) {
            val previous = textOf("report/target")
            evidence.tapObject("report/target")
            expectWorld("report-target") { textOf("report/target").isNotBlank() && textOf("report/target") != previous }
        }
    }
    check(chapter(0) && allocated(0))
    evidence.tapObject("report/plus")
    expectWorld("world-draft-one-round") { allocated(1) }
    for (progress in 5..25 step 5) {
        evidence.tapObject("report/up")
        expectWorld("world-progress-$progress") { chapter(progress) }
    }
    evidence.still("world-draft-25-one-round")
    assertSamePhase(pending, "world-draft-25-one-round")
    evidence.visitPage(test, "settings")
    evidence.tapObject("style/classic")
    expectStyle("classic")
    test.click("写作工程")
    val chip = test.waitFor("推进至 25%")
    check(selected(chip)) { "Classic report failed to show the selected 25% draft for 第一章" }
    nativeScene("classic-draft-25-one-round", chip)
    test.waitFor("已分配 1 / 2 轮")
    assertSamePhase(pending, "classic-draft-25-one-round")
    test.click("增加轮数")
    nativeScene("classic-draft-25-two-rounds", test.waitFor("已分配 2 / 2 轮"))
    assertSamePhase(pending, "classic-draft-25-two-rounds")
    classicToWorld()
    expectWorld("world-draft-return") { chapter(25) && allocated(2) && physicallyShown("report/save") }
    evidence.still("world-draft-return")
    assertSamePhase(pending, "world-draft-return")
    evidence.tapObject("report/save")
    expectWorld("submitted") { runtime.latest.planId == null && physicallyShown("clock/scale") }
    val saved = state().domain.focusControlJson()
    val reports = saved.getJSONArray("progressReports")
    check(reports.length() == 1 && saved.getJSONArray("focusHistory").length() == 2 && saved.isNull("activeFocusSession"))
    val row = reports.getJSONObject(0)
    val sessions = row.getJSONArray("focusSessionIds")
    check(row.getString("projectId") == "work" && row.getString("subtaskId") == "first" &&
        row.getInt("progressBasisPoints") == 2500 && sessions.length() == 2 &&
        List(sessions.length()) { sessions.getString(it) }.toSet() == reportPlan.completedSessionIds.toSet())
    evidence.observation("submitted-once", JSONObject().put("report", row))
    evidence.database("submitted-once")
    evidence.still("submitted-once")
}
