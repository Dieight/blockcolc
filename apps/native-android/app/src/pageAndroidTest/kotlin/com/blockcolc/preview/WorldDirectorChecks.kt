package com.blockcolc.preview

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.ViewConfiguration
import android.view.WindowInsets
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

internal fun isDirectorProfile(profile: String) =
    profile in setOf("world-director-focus","world-director-overview","world-director-appearance")

private val directorTime = Regex("""(?<!\d)(\d{1,3}):([0-5]\d)(?!\d)""")

/** Check the actual text pixels, not semantic visibility alone. A light parent theme
 * used to leave these nodes clickable but effectively invisible on the dark editor. */
private fun verifyPlanInk(test: ImmersivePageInstrumentation, image: Bitmap, rounds: Boolean) {
    val labels = test.labelsOnScreen()
    check(labels.none { it.contains("world-quick-plan") }) { "A testing identifier is visible on the confirm action" }
    val node = if (rounds) test.find("计划轮数", "Rounds")
        else labels.firstOrNull { directorTime.matches(it) }?.let { test.find(it) }
    val bounds = Rect().also(checkNotNull(node) { "Plan label missing: $labels" }::getBoundsInScreen)
    check(bounds.intersect(0, 0, image.width, image.height) && !bounds.isEmpty)
    val pixels = IntArray(bounds.width() * bounds.height())
    val sample = checkNotNull(image.copy(Bitmap.Config.ARGB_8888, false))
    try {
        sample.getPixels(pixels, 0, bounds.width(), bounds.left, bounds.top, bounds.width(), bounds.height())
    } finally { sample.recycle() }
    // A label can be much narrower than its accessible row; compare the brightest
    // core of its strokes with the median local background instead of the entire panel.
    val values = FloatArray(pixels.size) { Color.luminance(pixels[it]) }
    values.sort()
    val background = values[values.size / 2]
    val strokes = values[values.lastIndex * 995 / 1000]
    val contrast = (strokes + .05f) / (background + .05f)
    check(contrast >= 4.5f) { "Unreadable plan label at $bounds (rounds=$rounds): $contrast" }
}

private fun directorSeconds(evidence: WorldVisualEvidence, id: String): Int? {
    val text = evidence.targets().firstOrNull { it.id == id }?.text ?: return null
    val time = directorTime.find(text) ?: return null
    return time.groupValues[1].toInt() * 60 + time.groupValues[2].toInt()
}

private fun directorReady(test: ImmersivePageInstrumentation, shot: String): Boolean {
    val state = readWorldFrame(test) ?: return false
    return state.optBoolean("active") && state.optLong("gpuReadyFrames") > 0 &&
        state.optString("interfaceShot") == shot && worldTravelSettled(state)
}

private fun directorAct(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, scene: String) {
    evidence.still(scene)
    val frame = checkNotNull(readWorldFrame(test, includeResources = true))
    val objects = evidence.targets()
    val uniforms = frame.optJSONObject("resources")?.optJSONObject("nativeUniforms")
    val lighting = JSONObject().put("adopted", frame.opt("interfaceLighting"))
    for (key in listOf("exposure", "nightFactor", "clearSky")) {
        if (uniforms?.has(key) == true) lighting.put(key, uniforms.get(key))
    }
    evidence.observation(scene, JSONObject().put("renderer", shotReceipt(frame)).put("lighting", lighting)
        .put("controls", JSONArray(objects.filter { it.action.isNotBlank() }.map { it.id }))
        .put("visibleText", JSONArray(objects.map { it.text })))
}

private fun checkCancelledClockDrag(
    test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, shot: String, seconds: Int
) {
    val clock = evidence.targets().single { it.id == "clock/idle" }
    val touch = DurationTouch(test, clock)
    val preview: Int
    try {
        touch.begin()
        waitForVisual("$shot digits preview a longer duration", 12_000) {
            (directorSeconds(evidence, clock.id) ?: 0) > seconds
        }
        preview = checkNotNull(directorSeconds(evidence, clock.id))
    } finally {
        touch.end(true)
    }
    waitForVisual("$shot digits restore after ACTION_CANCEL", 12_000) {
        directorReady(test, shot) && directorSeconds(evidence, clock.id) == seconds
    }
    check(evidence.database("cancel-$shot").isNull("session"))
    evidence.observation("cancel-$shot", JSONObject().put("previewSeconds", preview).put("restoredSeconds", seconds))
}

private fun checkOffAxisClockDrags(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, seconds: Int) {
    val ruler = evidence.targets().single { it.id == "clock/scale" }
    val travel = ViewConfiguration.get(test.targetContext).scaledTouchSlop * 4f
    for (dx in listOf(0f, travel)) {
        dragWorld(test, listOf(PointF(ruler.x, ruler.y)), listOf(PointF(ruler.x + dx, ruler.y + travel)))
        // Do not accept the pre-input QUICK frame as proof of a rejected swipe.
        val frame = checkNotNull(readWorldFrame(test)).getLong("frames")
        waitForVisual("a fresh QUICK frame after off-axis motion", 12_000) {
            (readWorldFrame(test)?.optLong("frames") ?: 0) > frame &&
                directorReady(test, "QUICK") && directorSeconds(evidence, "clock/idle") == seconds
        }
    }
    check(evidence.database("off-axis").isNull("session"))
}

internal fun checkWorldDirector(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, profile: String) {
    val preferences = PreviewRuntime.get(test.targetContext).latest.preferences
    check(preferences.fontStyle == "mixed" && preferences.lightingQuality == "cinematic" &&
        !preferences.reduceMotion && preferences.interfaceStyle == "immersive")
    val initial = readWorldWorkspace(test)
    val saved = evidence.database("director-fixture")
    val settings = initial.domain.json().getJSONObject("worldSettings")
    val ids = saved.getJSONArray("projectIds")
    check(settings.getString("worldSeed") == "world-village-memorial" &&
        settings.getString("environmentStyle") == "mosaic-coast" &&
        saved.getString("activeProjectId") == "archive-house" && saved.isNull("session"))
    val projects = saved.getJSONArray("projects")
    check((0 until projects.length()).any {
        val project = projects.getJSONObject(it)
        project.getString("id") == "archive-house" && project.getString("blueprintId") == "builtin-timber-house"
    })
    evidence.observation("director-fixture", JSONObject().put("seed", settings.getString("worldSeed"))
        .put("terrainVersion", settings.getInt("terrainGenerationVersion")).put("environment", settings.getString("environmentStyle"))
        .put("startMinutes", test.arguments.getString("visualStartMinutes", "1020").toInt())
        .put("font", preferences.fontStyle).put("quality", preferences.lightingQuality).put("projects", ids))
    waitForVisual("director QUICK on the saved timber house", 90_000) {
        directorReady(test, "QUICK") && evidence.targets().map { it.id }.containsAll(listOf("clock/idle", "clock/info", "clock/scale")) &&
            readWorldFrame(test)?.optString("interfaceBuilding") == "archive-house"
    }
    directorAct(test, evidence, "quick")
    if (profile != "world-director-focus") {
        checkDirectorOverview(test, evidence, saved, profile == "world-director-appearance")
        return
    }
    val original = checkNotNull(directorSeconds(evidence, "clock/idle"))
    checkOffAxisClockDrags(test, evidence, original)
    checkCancelledClockDrag(test, evidence, "QUICK", original)
    val touch = DurationTouch(test, evidence.targets().single { it.id == "clock/scale" })
    val selected: Int
    try {
        evidence.transition("quick", "adjusting", "time/preview", { touch.begin() }, {
            directorSeconds(evidence, "clock/idle")?.let { it != original && it % 60 == 0 } == true
        }, physicalId = "clock/scale")
        selected = checkNotNull(directorSeconds(evidence, "clock/idle"))
        evidence.transition("adjusting", "armed", "time/commit", { touch.end(false) }, {
            directorReady(test, "ARMED") && evidence.targets().any { it.id == "timer/start" }
        }, physicalId = "clock/scale")
    } finally {
        touch.end(true)
    }
    checkCancelledClockDrag(test, evidence, "ARMED", selected)
    evidence.transition("armed", "quick-revisited", "gesture/back", {
        check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
    }, {
        directorReady(test, "QUICK") && directorSeconds(evidence, "clock/idle") == selected &&
            evidence.targets().any { it.id == "clock/scale" }
    })
    val digits = evidence.targets().single { it.id == "clock/idle" }
    fun planVisible() = test.find("计时调整", "Focus plan") != null && test.find("按结束时间", "End time") != null
    fun returnToClock() {
        check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        waitForVisual("same QUICK clock after dismissing the plan") {
            !planVisible() && directorReady(test, "QUICK") && directorSeconds(evidence,"clock/idle") == selected
        }
    }
    evidence.transition("quick-revisited", "plan-tap", "open/plan", { test.tap(digits.x, digits.y) }, ::planVisible,
        physicalId = digits.id)
    evidence.still("plan-tap") { verifyPlanInk(test, it, rounds = true) }
    val endMode = Rect().also(test.waitFor("按结束时间","End time")::getBoundsInScreen)
    test.tap(endMode.exactCenterX(), endMode.exactCenterY())
    waitForVisual("end-time picker replaces round stepper") {
        planVisible() && test.find("计划轮数", "Rounds") == null
    }
    evidence.still("plan-end-time") { verifyPlanInk(test, it, rounds = false) }
    returnToClock()
    val ruler = evidence.targets().single { it.id == "clock/scale" }
    evidence.transition("quick", "plan-swipe", "open/plan", {
        dragWorld(test,listOf(PointF(ruler.x,ruler.y)),listOf(PointF(ruler.x,ruler.y - (digits.bottom-digits.top)*.72f)))
    }, ::planVisible, physicalId = "clock/scale")
    check(test.find("计划轮数","Rounds") != null)
    evidence.still("plan-swipe")
    returnToClock()
    check(evidence.database("plan-dismissed").isNull("session"))
    evidence.transition("quick-revisited", "armed", "time/arm", { test.tap(ruler.x, ruler.y) }, {
        directorReady(test, "ARMED") && directorSeconds(evidence, "clock/idle") == selected &&
            evidence.targets().any { it.id == "timer/start" }
    }, physicalId = ruler.id)
    val armed = evidence.targets()
    check(armed.none { it.id == "clock/scale" } && armed.any { it.id == "clock/info" } &&
        armed.any { it.id == "timer/start" && it.action == "timer/start" })
    check(directorSeconds(evidence, "clock/idle") == selected)
    check(evidence.database("armed").isNull("session"))
    directorAct(test, evidence, "armed")
    val start = armed.single { it.id == "timer/start" }
    evidence.transition("armed", "focus", "timer/start", { test.tap(start.x, start.y) }, {
        directorReady(test, "FOCUS") && directorSeconds(evidence, "clock/focus") != null
    }, physicalId = "timer/start")
    val before = checkNotNull(directorSeconds(evidence, "clock/focus"))
    check(before in 1..selected)
    val settledAt = SystemClock.elapsedRealtime()
    SystemClock.sleep(2_000)
    waitForVisual("a subsequent visible FOCUS readout", 12_000) {
        directorReady(test, "FOCUS") && directorSeconds(evidence, "clock/focus")?.let { it in 0 until before } == true
    }
    val after = checkNotNull(directorSeconds(evidence, "clock/focus"))
    check(evidence.targets().filter { it.action.isNotBlank() }.map { it.id }.toSet() == setOf("clock/focus"))
    val committed = evidence.database("focus")
    val session = committed.getJSONObject("session")
    val plan = committed.getJSONObject("plan")
    check(session.getString("projectId") == "archive-house" && plan.getString("projectId") == "archive-house" &&
        session.getLong("plannedDurationMs") == selected * 1_000L && plan.getLong("durationMs") == selected * 1_000L &&
        plan.getString("sessionId") == session.getString("id") && plan.getString("phase") == "FOCUS")
    evidence.observation("focus-readouts", JSONObject().put("selectedSeconds", selected)
        .put("firstObservedSeconds", before).put("afterHoldSeconds", after)
        .put("holdMs", SystemClock.elapsedRealtime() - settledAt))
    directorAct(test, evidence, "focus")
}

private fun checkDirectorOverview(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, saved: JSONObject, appearance: Boolean) {
    fun overviewReady(): Boolean {
        if (!directorReady(test, "OVERVIEW")) return false
        val actions = evidence.targets().filter { it.action.isNotBlank() }.associate { it.id to it.action }
        val links = listOf("nav/tasks", "nav/statistics", "nav/study", "nav/friends", "nav/settings")
        val row = evidence.targets().filter { it.id in links }.sortedBy { it.x }
        return actions == links.associateWith { it } + mapOf("overview/summary" to "nav/statistics","overview/back" to "overview/back") &&
            row.map { it.id } == links && row.map { it.y }.distinct().size == 1 &&
            readWorldFrame(test)?.optBoolean("interfaceNoon") == true
    }
    val parallaxIssue = if(appearance)null else checkDirectorParallax(test, evidence)
    val entry = evidence.targets().single { it.id == "clock/info" }
    check(entry.action == "overview/open")
    evidence.transition("quick", "overview", "overview/open", { test.tap(entry.x, entry.y) }, ::overviewReady, "clock/info")
    directorAct(test, evidence, "overview")
    if(appearance){
        checkFrostedSettings(test,evidence,::overviewReady)
        return
    }
    val frame = checkNotNull(readWorldFrame(test, includeResources = true))
    val uniforms = frame.optJSONObject("resources")?.optJSONObject("nativeUniforms")
    if (uniforms?.has("clearSky") == true) check(uniforms.getDouble("clearSky") > .5)
    check(!frame.optBoolean("nightActive") && frame.getBoolean("interfaceNoon"))
    val worlds = frame.getJSONObject("ownerIdentities")
    val projects = saved.getJSONArray("projectIds")
    for (i in 0 until projects.length()) check(worlds.has("building:" + projects.getString(i)))
    check(evidence.database("overview").getString("domainSha256") == saved.getString("domainSha256"))
    evidence.transition("overview", "tasks", "nav/tasks", { evidence.tap("nav/tasks") }, {
        test.find("施工清单", "Construction list") != null
    }, physicalId = "nav/tasks")
    evidence.still("tasks")
    evidence.transition("tasks", "overview", "system/back", {
        check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
    }, ::overviewReady)
    val summary = evidence.targets().single { it.id == "overview/summary" }
    evidence.transition("overview", "statistics", "nav/statistics", { test.tap(summary.x, summary.y) }, {
        test.find("专注热力图", "Focus heatmap") != null &&
            evidence.targets().none { it.id.startsWith("day/") }
    }, physicalId = "overview/summary")
    check(evidence.database("statistics").getString("domainSha256") == saved.getString("domainSha256"))
    check(parallaxIssue == null) { checkNotNull(parallaxIssue) }
    checkFrostedWorkspace(test, evidence, ::overviewReady)
}

private fun checkFrostedWorkspace(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, overviewReady: () -> Boolean) {
    fun glassRegions() = readWorldFrame(test)?.optJSONObject("colorPipeline")?.optInt("glassRegions") ?: -1
    fun press(vararg labels: String) {
        val node = test.waitFor(*labels)
        val bounds = Rect().also(node::getBoundsInScreen)
        check(!bounds.isEmpty)
        test.tap(bounds.exactCenterX(), bounds.exactCenterY())
    }
    fun back() = check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
    waitForVisual("one native full-screen glass region") { glassRegions() == 1 }
    fun selectedDate()=test.find("专注日历","Focus calendar")?.takeIf{it.refresh()}?.stateDescription?.toString()
    val initialDate=statisticsSelection(test)
    val today=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
    check(initialDate.contains(today.minusDays(6).toString()) && initialDate.contains(today.toString()))
    evidence.observation("overview-range",JSONObject().put("selected",initialDate))
    evidence.still("statistics-week")
    press("前一天","Previous day")
    waitForVisual("calendar changes the selected date", 8_000) { selectedDate()?.let{it!=initialDate}==true }
    val day=checkNotNull(selectedDate())
    val galleryBounds=stableStatisticsBounds(test,"全部建筑","All buildings")
    evidence.still("statistics-index")
    evidence.transition("statistics", "gallery", "gallery/open", { press("全部建筑", "All buildings") }, {
        directorReady(test, "GALLERY") && evidence.targets().any { it.id == "gallery/track" } && glassRegions() == 0
    })
    evidence.still("gallery")
    evidence.transition("gallery", "statistics-return", "system/back", ::back, {
        val gallery=test.find("全部建筑","All buildings")
        glassRegions()==1 && gallery?.refresh()==true && gallery.isVisibleToUser &&
            Rect().also(gallery::getBoundsInScreen)==galleryBounds
    })
    evidence.still("statistics-return")
    check(statisticsSelection(test)==day)
    back()
    waitForVisual("return to noon overview", 30_000, overviewReady)
}

private fun checkFrostedSettings(test: ImmersivePageInstrumentation,evidence: WorldVisualEvidence,overviewReady:()->Boolean){
    fun glassRegions()=readWorldFrame(test)?.optJSONObject("colorPipeline")?.optInt("glassRegions")?:-1
    fun press(vararg labels:String){
        val bounds=Rect().also(test.waitFor(*labels)::getBoundsInScreen)
        check(!bounds.isEmpty)
        test.tap(bounds.exactCenterX(),bounds.exactCenterY())
    }
    fun back()=check(test.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
    evidence.tap("nav/settings")
    waitForVisual("native settings within one world glass region") { test.find("界面风格", "Interface style") != null && glassRegions() == 1 }
    evidence.still("settings-index")
    press("界面风格说明", "About Interface style")
    waitForVisual("settings explanation floats over the unblurred world") {
        test.labelsOnScreen().any { it.startsWith("点时间调整计划") || it.startsWith("Tap") } &&
            test.find("界面风格说明", "About Interface style")?.isVisibleToUser != true && glassRegions() == 0
    }
    evidence.still("settings-detail")
    back()
    waitForVisual("back from the explanatory page") {
        test.find("界面风格说明", "About Interface style") != null && glassRegions() == 1
    }
    checkBackupSheets(test,evidence,::back,::glassRegions)
    val runtime=PreviewRuntime.get(test.targetContext)
    press("减少透明度","Reduce transparency")
    waitForVisual("reading accessibility disables GPU frosting"){
        runtime.latest.preferences.reduceTransparency&&glassRegions()==0
    }
    press("减少动态效果","Reduce motion")
    waitForVisual("reduced motion stops animated scenes"){
        runtime.latest.preferences.reduceMotion&&readWorldFrame(test)?.optBoolean("sceneMotionEnabled")==false
    }
    press("English")
    waitForVisual("English settings keep the accessible surface"){
        runtime.latest.preferences.language=="en"&&test.find("Reduce motion")?.isVisibleToUser==true&&glassRegions()==0
    }
    evidence.still("settings-accessible-en")
    press("简体中文")
    waitForVisual("Chinese labels restored"){runtime.latest.preferences.language=="zh-CN"&&test.find("减少动态效果")!=null}
    press("减少动态效果")
    press("减少透明度")
    waitForVisual("restore animated world and glass"){
        !runtime.latest.preferences.reduceMotion&&!runtime.latest.preferences.reduceTransparency&&glassRegions()==1
    }
    checkWorldAppearanceChanges(test, evidence, ::press, ::back, overviewReady)
}

private fun checkBackupSheets(test:ImmersivePageInstrumentation,evidence:WorldVisualEvidence,back:()->Unit,glassRegions:()->Int){
    val runtime=PreviewRuntime.get(test.targetContext)
    val document=File.createTempFile("immersive-backup-",".json",test.targetContext.cacheDir)
    val uri=android.net.Uri.fromFile(document)
    val starting=readWorldWorkspace(test)
    try {
        document.writeText("{}")
        runtime.import(uri)
        test.waitFor("导入未完成","Import not completed")
        check(glassRegions()==1)
        check(readWorldWorkspace(test).token==starting.token)
        evidence.still("settings-import-error")
        back()
        waitForVisual("return after rejected backup"){runtime.latest.backupImportIssue==null&&runtime.latest.importSummary==null}
        runtime.export(uri)
        waitForVisual("isolated fixture backup exported"){!runtime.latest.busy&&runtime.latest.message=="备份已导出"&&document.length()>2}
        // Export lazily installs packaged daily blueprints in populated
        // workspaces. Prove it made no other changes before fixing the
        // no-write boundary for the import-preview and cancel actions.
        val exported=readWorldWorkspace(test)
        val old=starting.domain.json()
        val current=exported.domain.json()
        val key="decorationBlueprintResources"
        val before=old.getJSONArray(key)
        val after=current.getJSONArray(key)
        check(after.length()>=before.length())
        for(i in 0 until before.length()) check(before.getJSONObject(i).toString()==after.getJSONObject(i).toString())
        old.remove(key);current.remove(key)
        check(com.blockcolc.domain.StrictJson.render(old)==com.blockcolc.domain.StrictJson.render(current))
        check(exported.recovery.plan==starting.recovery.plan)
        check(com.blockcolc.storage.BackupCodec.read(document.readBytes()).domain.sha256==exported.domain.sha256)
        evidence.observation("settings-before-preview",JSONObject()
            .put("retainedDecorations",before.length()).put("preparedDecorations",after.length()-before.length()))
        runtime.import(uri)
        test.waitFor("确认恢复","Restore")
        waitForVisual("restore confirmation retains a guarded sheet") { glassRegions()==1 }
        check(readWorldWorkspace(test).token==exported.token)
        evidence.still("settings-import-confirmation")
        back()
        waitForVisual("return after cancelling backup"){runtime.latest.importSummary==null}
        check(readWorldWorkspace(test).token==exported.token)
        check(readWorldWorkspace(test).domain.sha256==exported.domain.sha256)
    } finally {
        document.delete()
    }
}

private fun checkWorldAppearanceChanges(
    test: ImmersivePageInstrumentation,
    evidence: WorldVisualEvidence,
    press: (Array<out String>) -> Unit,
    back: () -> Unit,
    overviewReady: () -> Boolean,
) {
    fun frame() = checkNotNull(readWorldFrame(test))
    fun targets(value: JSONObject) = value.optJSONObject("navigation")?.optJSONArray("targets")?.length() ?: 0
    fun direct(value: JSONObject) = value.optJSONObject("colorPipeline")?.optJSONObject("config")?.optBoolean("direct")
    fun reveal(labels:Array<String>, forward:Boolean) {
        val size=frame()
        val x=size.getInt("surfaceWidth")/2
        val height=size.getInt("surfaceHeight")
        val first=height*(if(forward)74 else 44)/100
        val last=height*(if(forward)44 else 74)/100
        repeat(6){
            if(test.find(*labels)?.isVisibleToUser==true)return
            val result=test.uiAutomation.executeShellCommand("input touchscreen swipe $x $first $x $last 340")
            ParcelFileDescriptor.AutoCloseInputStream(result).use{it.readBytes()}
            SystemClock.sleep(350)
        }
        test.waitFor(*labels)
    }
    fun change(from: String, to: String, labels: Array<String>, verify: (JSONObject) -> Boolean) {
        val before = frame()
        evidence.transition(from, to, labels.first(), { press(labels) }, {
            val after = readWorldFrame(test)
            after != null && after.optLong("presentationIdentity") != before.getLong("presentationIdentity") &&
                after.optLong("gpuReadyFrames") > before.getLong("gpuReadyFrames") &&
                after.optInt("surfaceCreations") == before.optInt("surfaceCreations") &&
                after.optJSONObject("colorPipeline")?.optInt("glassRegions") == 1 && verify(after)
        },timeoutMs=55_000)
        evidence.still(to)
    }
    fun environment() = readWorldWorkspace(test).domain.json().getJSONObject("worldSettings").getString("environmentStyle")
    reveal(arrayOf("海岛","Ocean island"),forward=true)
    change("settings-coast", "settings-island", arrayOf("海岛", "Ocean island")) { targets(it) > 1 && environment() == "ocean-island" }
    change("settings-island", "settings-coast-return", arrayOf("海岸", "Coast")) { targets(it) > 1 && environment() == "mosaic-coast" }
    reveal(arrayOf("单体","Single"),forward=false)
    change("settings-coast-return", "settings-maquette", arrayOf("单体", "Single")) { targets(it) == 1 && direct(it) == true }
    change("settings-maquette", "settings-sky", arrayOf("天光", "Sky")) { targets(it) == 1 && direct(it) == false }
    evidence.transition("settings-sky", "overview-from-single", "system/back", back, {
        overviewReady() && targets(frame()) > 1
    })
    evidence.transition("overview-from-single", "timer-single", "system/back", back, {
        directorReady(test, "QUICK") && targets(frame()) == 1 && directorSeconds(evidence, "clock/idle") == 2700
    })
    evidence.still("timer-single")
}

private fun checkDirectorParallax(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence): String? {
    val startFrame = checkNotNull(readWorldFrame(test))
    val width = startFrame.getInt("surfaceWidth")
    val height = startFrame.getInt("surfaceHeight")
    val origin = test.worldUi {
        val view = checkNotNull(nativeWorld(test.activity.window.decorView))
        IntArray(2).also(view::getLocationOnScreen)
    }
    val safe = test.worldUi {
        val decor = test.activity.window.decorView
        val position = IntArray(2).also(decor::getLocationOnScreen)
        val insets = checkNotNull(decor.rootWindowInsets).getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.systemGestures())
        Rect(position[0] + insets.left, position[1] + insets.top,
            position[0] + decor.width - insets.right, position[1] + decor.height - insets.bottom).also {
            check(it.intersect(origin[0], origin[1], origin[0] + width, origin[1] + height))
        }
    }
    val distance = max(width * .036f, ViewConfiguration.get(test.targetContext).scaledTouchSlop * 2f + 2f).toInt()
    val objects = evidence.targets()
    val points = listOf(.38f to .26f, .38f to .12f, .5f to .31f, .46f to .1f)
    val (x, y) = points.map { (u, v) -> (origin[0] + width * u).toInt() to (origin[1] + height * v).toInt() }
        .first { (sx, sy) -> objects.none { it.action.isNotBlank() && sy >= it.top && sy <= it.bottom &&
            sx <= it.right && sx + distance >= it.left } }
    fun heading() = checkNotNull(readWorldFrame(test)).getJSONObject("camera").getDouble("azimuth")
    fun angle(a: Double, b: Double) = abs(atan2(sin(a - b), cos(a - b)))
    fun swipe(from: Int, to: Int) {
        val message = test.uiAutomation.executeShellCommand("input touchscreen swipe $from $y $to $y 360")
        ParcelFileDescriptor.AutoCloseInputStream(message).use { it.readBytes() }
    }
    val initial = heading()
    evidence.transition("quick", "parallax", "gesture/rotate", { swipe(x, x + distance) }, {
        directorReady(test, "QUICK") && angle(heading(), initial) > .005
    })
    val displaced = heading()
    val yawDegrees = Math.toDegrees(angle(displaced, initial))
    val movedTargets = evidence.targets().associateBy { it.id }
    val required = listOf("clock/idle", "clock/scale", "clock/info")
    val unsafe = required.filter { id ->
        val target = movedTargets[id]
        target == null || target.action.isBlank() || target.left <= safe.left || target.top <= safe.top ||
            target.right >= safe.right || target.bottom >= safe.bottom
    }
    val owner = checkNotNull(readWorldFrame(test)).optString("interfaceBuilding")
    val time = movedTargets["clock/idle"]
    val ruler = movedTargets["clock/scale"]
    val error = if (time == null || ruler == null) width.toFloat() else abs(time.x-ruler.x)
    val shift = objects.filter { it.id in required }.maxOf { before ->
        movedTargets[before.id]?.let { after ->
            max(max(abs(before.left - after.left),abs(before.right - after.right)),
                max(abs(before.top - after.top),abs(before.bottom - after.bottom)))
        } ?: Float.MAX_VALUE
    }
    val valid = shift == 0f && yawDegrees > .5 && yawDegrees <= 7.0 && unsafe.isEmpty() && owner == "archive-house" &&
        error <= width*.012
    evidence.observation("parallax", JSONObject().put("initialAzimuth", initial).put("displacedAzimuth", displaced)
        .put("yawDegrees", yawDegrees).put("expectedYawDegrees", ">0.5 and <=7")
        .put("timeToRulerPx",error.toDouble()).put("maxControlShiftPx",shift.toDouble())
        .put("safeWindowPx", JSONArray(listOf(safe.left, safe.top, safe.right, safe.bottom)))
        .put("missingOrUnsafeTargets", JSONArray(unsafe)).put("interfaceBuilding", owner).put("admitted", valid)
        .put("touch", JSONArray(listOf(x, y, x + distance, y))).put("projectedMovement", JSONArray(objects.mapNotNull { previous ->
            movedTargets[previous.id]?.let { current -> JSONObject().put("id", current.id)
                .put("beforeXY", JSONArray(listOf(previous.x, previous.y))).put("afterXY", JSONArray(listOf(current.x, current.y)))
                .put("afterBounds", JSONArray(listOf(current.left, current.top, current.right, current.bottom))) }
        })))
    directorAct(test, evidence, "parallax")
    evidence.transition("parallax", "quick-restored", "gesture/rotate-back", { swipe(x + distance, x) }, {
        directorReady(test, "QUICK") && angle(heading(), initial) < angle(displaced, initial) &&
            evidence.targets().any { it.id == "clock/info" }
    })
    evidence.still("quick-restored")
    return if (valid) null else "QUICK parallax yaw=$yawDegrees°, missing or unsafe=$unsafe, owner=$owner"
}
