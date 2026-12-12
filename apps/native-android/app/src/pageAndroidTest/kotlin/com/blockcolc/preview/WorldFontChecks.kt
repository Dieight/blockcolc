package com.blockcolc.preview

import org.json.JSONObject

/** Compare all adopted faces in one building and verify a running session survives a preference change. */
internal fun checkWorldFonts(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence) {
    val runtime = PreviewRuntime.get(test.targetContext)
    val initial = evidence.database("font-initial")
    val clockLabel = evidence.targets().single { it.id == "clock/idle" }.text
    fun has(marker: String) = evidence.targets().any { it.id == marker || it.action == marker }
    fun tapUntil(action: String, marker: String) {
        waitForVisual("font path $action") { evidence.targetFor(action) != null }
        evidence.tap(action)
        waitForVisual("font destination $marker") { has(marker) }
    }
    fun stable(shot: String, markers: List<String>) {
        waitForVisual("stable $shot glyphs") {
            val frame = readWorldFrame(test)
            frame?.optString("interfaceShot") == shot && frame.optJSONObject("navigation")?.optBoolean("opening") == false &&
                !frame.optBoolean("fencePending") && markers.all(::has)
        }
    }
    val nav = listOf("nav/tasks", "nav/statistics", "nav/settings", "nav/friends", "nav/study")
    for ((index, font) in listOf("mixed", "pixel", "system").withIndex()) {
        if (index != 0) {
            evidence.tap("nav/settings")
            test.waitFor("界面风格","Interface style")
            if (font == "pixel") pressWorkspaceLabel(test, "像素字体","Pixel font")
            else pressWorkspaceLabel(test, "系统字体","System font")
            waitForVisual("adopted $font face") { runtime.latest.preferences.fontStyle == font && !runtime.latest.preferencesSaving }
            check(test.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
            waitForVisual("same overview after setting font") { has("overview/back") }
            tapUntil("overview/back", "clock/scale")
        }
        stable("QUICK", listOf("clock/idle", "clock/info", "clock/scale"))
        check(runtime.latest.preferences.fontStyle == font && evidence.targets().single { it.id == "clock/idle" }.text == clockLabel)
        evidence.still("quick-$font")
        check(evidence.database("quick-$font").getString("domainSha256") == initial.getString("domainSha256"))
        tapUntil("overview/open", "overview/summary")
        stable("OVERVIEW", nav)
        evidence.still("overview-$font")
        if (font == "system") tapUntil("overview/back", "clock/scale")
    }
    checkQuickCommit(test, evidence)
    val prior = evidence.database("active-before-font").getJSONObject("plan")
    // FOCUS has no settings link. Use the same persisted preferences writer used by the settings action.
    runtime.updatePreferences { it.copy(fontStyle = "mixed") }
    waitForVisual("font adoption in active session") { runtime.latest.preferences.fontStyle == "mixed" && !runtime.latest.preferencesSaving }
    stable("FOCUS", listOf("open/end"))
    val kept = evidence.database("active-after-font").getJSONObject("plan")
    for (key in listOf("id", "projectId", "sessionId", "phase", "endsAt", "durationMs")) check(prior.get(key) == kept.get(key))
    evidence.still("focus-font-change")
    evidence.observation("font-continuity", JSONObject().put("sessionId", kept.getString("sessionId"))
        .put("endsAt", kept.get("endsAt")).put("activeChangeVia", "persisted-settings-writer"))
}
