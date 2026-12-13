package com.blockcolc.preview

import android.os.SystemClock
import android.util.AtomicFile
import android.graphics.Rect
import android.view.MotionEvent
import android.view.InputDevice
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import com.blockcolc.domain.DomainDocument
import com.blockcolc.domain.DomainEngine
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.focus.PlanRequest
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.storage.NativeStateStore
import com.blockcolc.storage.PlanMode
import com.blockcolc.storage.android.AndroidStateDatabase
import com.blockcolc.world.filament.NativeWorldView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A fresh, fully initialized SQLite workspace in the dedicated test application's sandbox.
 * Call before the first Activity starts, while its normal IO actor has no open database. */
internal fun initializePageWorkspace(
    test: ImmersivePageInstrumentation,
    document: DomainDocument,
    preferences: ClientPreferences,
    prepare: (FocusCoordinator) -> Unit = {},
) {
    val context = test.targetContext
    check(context.packageName == "com.blockcolc.preview.pages")
    val name = "p2-flow-" + UUID.randomUUID() + ".db"
    AndroidStateDatabase(context, name).use { database ->
        val store = NativeStateStore(database)
        store.initialize(document)
        prepare(FocusCoordinator(store, name))
    }
    val file = AtomicFile(File(context.filesDir, "client-preferences.json"))
    val stream = file.startWrite()
    try {
        stream.write(preferences.canonical().toByteArray(Charsets.UTF_8))
        stream.fd.sync()
        file.finishWrite(stream)
    } catch (error: Throwable) {
        file.failWrite(stream)
        throw error
    }
    check(context.getSharedPreferences("p2-storage", 0).edit().putString("database", name).commit())
    check(context.getSharedPreferences("native-ui", 0).edit()
        .putBoolean("setupRequired", false).putBoolean("tutorialPending", false).commit())
}

internal fun prepareImmersiveWorkspace(test: ImmersivePageInstrumentation) {
    val suite = test.arguments.getString("suite")
    val habit = suite == "flow-habit"
    val minimal = suite == "flow-minimal"
    val clock = System.currentTimeMillis()
    var document = DomainEngine.initial("UTC")
    val cmds = listOf(
        DomainEngine.command("CreateHabitProject","projectId" to "habit","title" to "阅读习惯",
            "blueprintId" to "builtin-timber-house","targetRounds" to 10),
        DomainEngine.command("CreateProject","projectId" to "work","title" to "写作工程",
            "blueprintId" to "builtin-small-workshop","subtasks" to JSONArray().put(JSONObject().put("id","first").put("title","第一章"))),
    )
    for (command in cmds) {
        val result = DomainEngine.execute(document, command, if (suite in setOf("flow-risk-cycle","flow-risk-locked")) clock - 7_200_000L else clock)
        check(result.ok) { result.error.toString() }
        document = result.state
    }
    // Seed prior history via normal domain commands. The current round and
    // every editing operation below still go through the production controls.
    if (suite == "flow-risk-cycle" || suite == "flow-risk-locked") {
        val cycle = suite == "flow-risk-cycle"
        fun execute(at: Long, name: String, vararg args: Pair<String, Any>) {
            val result = DomainEngine.execute(document, DomainEngine.command(name, *args), at)
            check(result.ok) { result.error.toString() }
            document = result.state
        }
        if (cycle) execute(clock - 7100_000L, "SwitchActiveProject", "projectId" to "habit")
        repeat(if (cycle) 10 else 1) { i ->
            val start = clock - 7000_000L + i * 65_000L
            val id = "saved-session-$i"
            execute(start, "StartFocus", "sessionId" to id, "subtaskId" to if (cycle) JSONObject.NULL else "first",
                "plannedDurationMs" to 60_000)
            execute(start + 60_000, "CompleteFocus")
            if (!cycle) execute(start + 60_100, "ReportSubtaskProgress", "reportId" to "prior-report",
                "focusSessionIds" to JSONArray(listOf(id)), "subtaskId" to "first", "progressBasisPoints" to 2500)
        }
    }
    val style = if (suite in setOf("flow-draft","flow-control","flow-risk-building","flow-risk-map",
        "flow-risk-cycle", "flow-risk-locked")) "classic" else "immersive"
    val cinematic = suite == "flow-friends" || suite == "flow-regular"
    val preferences = ClientPreferences(interfaceStyle=style, reduceMotion=false, quickNotesEnabled=true,
        focusMinutes=if(minimal)2 else 25, breakMinutes=if(minimal)1 else 5,
        minimalMode=minimal, lightingQuality=if(cinematic)"cinematic"else"paper",
        autoContinueFocus=suite=="flow-risk-auto",
        autoExtendFocus=suite=="flow-risk-overtime" || suite=="flow-risk-overtime-long",
        fontStyle=if(cinematic)"mixed"else ClientPreferences().fontStyle, themeMode="light")
    initializePageWorkspace(test, document, preferences) { coordinator ->
        when (suite) {
            "flow-risk-completion" ->
                coordinator.confirm("plan-seed", PlanRequest("finish-test", "work", "first", PlanMode.ROUNDS, 1, 45_000L, 0L), clock)
            "flow-risk-auto", "flow-risk-rest" ->
                coordinator.confirm("plan-seed", PlanRequest("auto-test", "habit", null, PlanMode.ROUNDS, 2, 45_000L, 35_000L), clock)
            "flow-risk-overtime","flow-risk-overtime-long" ->
                coordinator.confirm("plan-seed", PlanRequest("extend-test", "habit", null, PlanMode.ROUNDS, 1, 45_000L, 0L, extendAfterPlan=true), clock)
            "flow-risk-cancel" ->
                coordinator.confirm("plan-seed", PlanRequest("cancel-test", "work", "first", PlanMode.MARATHON, 2, 45_000L, 30_000L,
                    exactEndAt=com.blockcolc.domain.DomainTime.format(clock+180_000)), clock)
        }
        if (suite !in setOf("flow-control","flow-draft","flow-input","flow-backup","flow-rotation","flow-friends") && suite?.startsWith("flow-risk-") != true) {
            val mode = when (suite) {
                "flow-marathon", "flow-phase-switch" -> PlanMode.MARATHON
                "flow-minimal" -> PlanMode.MINIMAL
                "flow-habit","flow-regular","flow-report-opening" -> PlanMode.ROUNDS
                else -> error("Unknown flow suite: "+suite)
            }
            val restMs = if (suite == "flow-phase-switch") 180_000L else 30_000L
            val exactPlanMs = if (suite == "flow-phase-switch") 330_000L else 180_000L
            coordinator.confirm("plan-seed",PlanRequest("field-test", if(habit)"habit" else "work",
                if(habit||minimal)null else "first", mode, 2, 45000, restMs,
                exactEndAt=if(mode!=PlanMode.ROUNDS)com.blockcolc.domain.DomainTime.format(clock+exactPlanMs) else null),clock)
        }
    }
}

/** Export two importable application backups from one real SQLite snapshot. */
internal fun prepareImmersivePerformance(test:ImmersivePageInstrumentation){
    val saved=immersiveVisualFixture()
    val preferences=ClientPreferences(themeMode="light",lightingQuality="cinematic",quickNotesEnabled=true)
    initializePageWorkspace(test,saved,preferences)
    val directory=File(test.targetContext.filesDir,"page-instrumentation").apply{check(isDirectory||mkdirs())}
    val dbName=checkNotNull(test.targetContext.getSharedPreferences("p2-storage",0).getString("database",null))
    val at=com.blockcolc.domain.DomainTime.format(System.currentTimeMillis())
    AndroidStateDatabase(test.targetContext,dbName).use{db->
        val store=NativeStateStore(db)
        for(style in listOf("classic","immersive")){
            val selected=preferences.copy(interfaceStyle=style)
            store.bindBackupPreferences{selected.canonical()}
            val file=File(directory,"performance-"+style+".json")
            file.writeText(store.exportBackup(at),Charsets.UTF_8)
            val receipt=com.blockcolc.storage.BackupCodec.read(file.readBytes())
            check(receipt.domain.sha256==saved.sha256&&ClientPreferences.parseText(checkNotNull(receipt.preferences))==selected)
        }
    }
}

internal fun waitForFact(label:String, timeout:Long=45000, accept:()->Boolean) {
    val until=SystemClock.elapsedRealtime()+timeout
    while(SystemClock.elapsedRealtime()<until){
        if(accept())return
        SystemClock.sleep(100)
    }
    error("Timed out waiting for "+label)
}

private fun tapTwice(test:ImmersivePageInstrumentation,node:AccessibilityNodeInfo) {
    val bounds=Rect().also(node::getBoundsInScreen)
    check(!bounds.isEmpty)
    repeat(2){
        val down=SystemClock.uptimeMillis()
        for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
            val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,bounds.exactCenterX(),bounds.exactCenterY(),0)
            event.source=InputDevice.SOURCE_TOUCHSCREEN
            try{check(test.uiAutomation.injectInputEvent(event,true))}finally{event.recycle()}
            SystemClock.sleep(26)
        }
    }
}

private fun focusWindowReceipt(test: ImmersivePageInstrumentation): JSONObject {
    val root = runCatching { test.uiAutomation.rootInActiveWindow }.getOrNull()
    val result = JSONObject().put("foregroundPackage", root?.packageName?.toString() ?: JSONObject.NULL)
        .put("foregroundWindowId", root?.windowId ?: JSONObject.NULL)
        .put("foregroundRootClass", root?.className?.toString() ?: JSONObject.NULL)
    fun componentIn(command: String, marker: String): String? = runCatching {
        val descriptor = test.uiAutomation.executeShellCommand(command)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().useLines { lines ->
            lines.filter { it.contains(marker) }.mapNotNull { line ->
                Regex("""[\w.-]+/[\w.$-]+""").find(line)?.value
            }.firstOrNull()
        }
    }.getOrNull()
    result.put("systemTopResumedActivity", componentIn("dumpsys activity activities", "topResumedActivity") ?: JSONObject.NULL)
        .put("systemFocusedWindow", componentIn("dumpsys window displays", "mCurrentFocus") ?: JSONObject.NULL)
    fun viewReceipt(view: View): JSONObject {
        val visible = Rect()
        val hasVisibleRect = view.getGlobalVisibleRect(visible)
        return JSONObject().put("width", view.width).put("height", view.height)
            .put("attached", view.isAttachedToWindow).put("isShown", view.isShown)
            .put("visibility", view.visibility).put("windowVisibility", view.windowVisibility)
            .put("windowFocused", view.hasWindowFocus()).put("visibleRect", if (hasVisibleRect) visible.flattenToString() else JSONObject.NULL)
    }
    val activity = runCatching { test.activity }.getOrNull()
    if (activity == null) return result.put("activity", JSONObject.NULL).put("worldView", JSONObject().put("exists", false))
    test.worldUi {
        val decor = activity.window.decorView
        val world = nativeWorld(decor)
        val surface = world?.let { container ->
            (0 until container.childCount).map { container.getChildAt(it) }.filterIsInstance<android.view.SurfaceView>().firstOrNull()
        }
        result.put("activity", activity.componentName.flattenToShortString()).put("taskId", activity.taskId)
            .put("activityWindowTitle", activity.window.attributes.title?.toString() ?: JSONObject.NULL)
            .put("hasWindowFocus", activity.hasWindowFocus()).put("finishing", activity.isFinishing)
            .put("destroyed", activity.isDestroyed).put("decor", viewReceipt(decor))
            .put("worldView", if (world == null) JSONObject().put("exists", false) else viewReceipt(world)
                .put("exists", true).put("surfaceView", surface?.let(::viewReceipt) ?: JSONObject.NULL)
                .put("surfaceValid", surface?.holder?.surface?.isValid == true))
    }
    val task = runCatching {
        test.targetContext.getSystemService(android.app.ActivityManager::class.java).appTasks
            .map { it.taskInfo }.firstOrNull { it.taskId == activity.taskId }
    }.getOrNull()
    result.put("ownTaskTopActivity", task?.topActivity?.flattenToShortString() ?: JSONObject.NULL)
    return result
}

private fun facts(test:ImmersivePageInstrumentation):DomainDocument{
    return readWorldWorkspace(test).domain
}

private fun WorldVisualEvidence.awaitTarget(action:String,timeout:Long=60_000):PhysicalObject{
    var target:PhysicalObject?=null
    waitForFact("visible physical object "+action,timeout){
        target=targets().firstOrNull{it.action==action}
        target!=null
    }
    return checkNotNull(target)
}

internal fun WorldVisualEvidence.visitPage(test: ImmersivePageInstrumentation, page: String) {
    val requested = "nav/$page"
    repeat(8) {
        waitForFact("current physical scene", 120_000) { targets().isNotEmpty() }
        val shown = targets()
        val controls = shown.map { it.action }.filter(String::isNotBlank).toSet()
        if (page == "timer" && shown.any { it.id.startsWith("clock/") }) return
        if (requested in controls) {
            tap(requested)
            val arrived = when (page) {
                "timer" -> "clock/"
                "tasks" -> "open/projects"
                "statistics" -> "day/range"
                "settings" -> "settings/appearance"
                "friends" -> "account/open"
                "study" -> "open/achievements"
                else -> error("Unknown page $page")
            }
            waitForFact("actual destination $page") { targets().any { it.id.startsWith(arrived) || it.action == arrived } }
            return
        }
        // Primary pages return to the settlement overview. Nested forms own their local back action.
        val visible = listOf("input/cancel", "cloud/back", "back", "overview/open").firstOrNull { it in controls }
        if (visible != null) tap(visible)
        else {
            check(shown.none { it.id.startsWith("clock/") || it.id == "overview/summary" }) {
                "The world has no ray-visible affordance from its primary view to $page; visible $controls"
            }
            test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        }
        waitForFact("return or overview route while visiting $page", 20_000) {
            val next = targets().map { it.action }.filter(String::isNotBlank).toSet()
            next.isNotEmpty() && next != controls
        }
    }
    error("Could not reach $page using the actual returns and overview inputs")
}

internal fun WorldVisualEvidence.tapObject(action:String){
    awaitTarget(action)
    tap(action)
}

private fun hideKeyboard(test:ImmersivePageInstrumentation){
    val manager=test.targetContext.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
    test.worldUi{manager.hideSoftInputFromWindow(test.activity.window.decorView.windowToken,0)}
}

internal fun pressWorkspaceLabel(test:ImmersivePageInstrumentation,vararg labels:String){
    val bounds=Rect().also(test.waitFor(*labels)::getBoundsInScreen)
    check(!bounds.isEmpty)
    test.tap(bounds.exactCenterX(),bounds.exactCenterY())
}

/** Use the same InputConnection as the system IME on the focused native editor. */
private fun enterWorldText(test:ImmersivePageInstrumentation,value:String){
    waitForFact("focused native editor"){test.worldUi{test.activity.currentFocus is android.widget.EditText}}
    test.worldUi{
        val field=test.activity.currentFocus as android.widget.EditText
        val input=checkNotNull(field.onCreateInputConnection(android.view.inputmethod.EditorInfo()))
        check(input.setSelection(0,field.length()))
        check(input.commitText(value,1))
    }
}

internal fun readyStart(evidence: WorldVisualEvidence): String {
    var target: PhysicalObject? = null
    waitForFact("visible action for the prepared round", 120_000) {
        if (!evidence.worldInputReady()) return@waitForFact false
        target = evidence.targets().firstOrNull { it.action in setOf("start", "timer/start") }
        target != null
    }
    return checkNotNull(target).action
}

internal fun deadlineTransition(test: ImmersivePageInstrumentation, evidence: WorldVisualEvidence, from: String, to: String,
                               dueFromReceipt: String? = null,
                               reached: () -> Boolean) {
    val due = dueFromReceipt ?: checkNotNull(readWorldWorkspace(test).recovery.plan?.phaseEndsAt) { "Saved $from phase lacks a deadline" }
    val remaining = com.blockcolc.domain.DomainTime.millis(due) - System.currentTimeMillis()
    if (remaining > 900L) SystemClock.sleep(remaining - 900L)
    evidence.transition(from, to, "timer/deadline", {}, reached)
}

internal fun checkImmersiveFlows(test:ImmersivePageInstrumentation){
    val suite=checkNotNull(test.arguments.getString("suite"))
    if(suite.startsWith("flow-risk-")) {
        WorldRiskChecks(test).run()
        return
    }
    val runtime=PreviewRuntime.get(test.targetContext)
    waitForFact("interactive workspace",90000){runtime.latest.ready}
    val evidence=WorldVisualEvidence(test,suite)
    if(suite=="flow-phase-switch"){
        checkPhaseStyleSwitch(test,runtime,evidence)
        evidence.finish()
        return
    }
    if(suite=="flow-input"){
        checkWorldInput(test,evidence)
        evidence.finish()
        return
    }
    if(suite=="flow-backup"){
        checkPortableBackup(test,runtime,evidence)
        evidence.finish()
        return
    }
    if(suite=="flow-rotation"){
        checkRotation(test,runtime,evidence)
        evidence.finish()
        return
    }
    if(suite=="flow-draft"){
        test.click("任务")
        val draft="明天继续在这里写"
        test.setText("写一条便签",draft)
        hideKeyboard(test)
        val identity=facts(test).sha256
        test.click("设置");test.click("沉浸式界面")
        waitForFact("immersive"){runtime.latest.preferences.interfaceStyle=="immersive"&&!runtime.latest.preferencesSaving}
        evidence.visitPage(test,"tasks");evidence.tapObject("open/notes");evidence.tapObject("text/note-add")
        waitForFact("shared draft"){evidence.targets().any{it.id=="input"&&it.text.contains(draft)}}
        hideKeyboard(test)
        evidence.still("unfinished-note")
        evidence.tapObject("input/cancel");evidence.visitPage(test,"settings");evidence.tapObject("style/classic")
        waitForFact("classic"){runtime.latest.preferences.interfaceStyle=="classic"&&!runtime.latest.preferencesSaving}
        check(runtime.latest.preferences.lightingQuality=="paper"&&facts(test).sha256==identity)
        test.click("任务");test.waitFor(draft)
        test.click("添加便签")
        waitForFact("one saved note"){runtime.latest.notes.singleOrNull()?.text==draft}
        test.screenshot("draft-saved")
        evidence.finish()
        return
    }
    if(suite=="flow-control"){
        test.click("开始 1 轮")
        waitForFact("focus started"){runtime.latest.phase=="FOCUS"}
        val deadline=runtime.latest.timer!!.deadline
        val id=checkNotNull(runtime.latest.planId)
        val sessionId=facts(test).activeFocusSession()!!.getString("id")
        evidence.database("classic-focus-before-switch")
        evidence.observation("classic-focus-before-switch", JSONObject().put("planId", id).put("sessionId", sessionId)
            .put("wallMillis", System.currentTimeMillis()).put("runtimeMillis", runtime.focusNow()).put("deadline", deadline))
        val clock=checkNotNull(findClock(test))
        tapTwice(test,clock)
        test.click("结束本次专注")
        test.click("沉浸式界面")
        waitForFact("immersive focusing"){runtime.latest.preferences.interfaceStyle=="immersive"&&!runtime.latest.preferencesSaving}
        val switched = SystemClock.elapsedRealtime()
        var haveSurface = false
        var haveGpu = false
        var firstOwnerAt: Long? = null
        var haveProjectedControl = false
        var sixtySecondReceipt = false
        var latestFrame: JSONObject? = null
        var latestError: String? = null
        var physicalClock = false
        fun probe(label: String) {
            val now = SystemClock.elapsedRealtime()
            val ids = runCatching { evidence.targets().map { it.id } }.getOrDefault(emptyList())
            val screenshot = "flow-control-" + label
            val screenshotError = runCatching { test.screenshot(screenshot) }.exceptionOrNull()?.toString()
            evidence.observation(label, JSONObject().put("sinceSwitchMillis", now - switched)
                .put("wallMillis", System.currentTimeMillis()).put("runtimeMillis", runtime.focusNow())
                .put("phase", runtime.latest.phase).put("planId", runtime.latest.planId ?: JSONObject.NULL)
                .put("deadline", runtime.latest.timer?.deadline ?: JSONObject.NULL)
                .put("window", focusWindowReceipt(test)).put("renderError", latestError ?: JSONObject.NULL)
                .put("frame", latestFrame ?: JSONObject.NULL).put("physicalIds", JSONArray(ids))
                .put("windowFile", if (screenshotError == null) screenshot + ".png" else JSONObject.NULL)
                .put("windowError", screenshotError ?: JSONObject.NULL))
            evidence.database(label)
        }
        probe("style-committed")
        while (SystemClock.elapsedRealtime() < minOf(switched + 150_000L, (firstOwnerAt ?: switched + 150_000L) + 27_000L)) {
            val raw = runCatching { readWorldFrame(test) }
            latestError = raw.exceptionOrNull()?.toString()
            latestFrame = raw.getOrNull()
            val f = latestFrame
            if (!haveSurface && f != null && f.optInt("surfaceCreations") > 0) {
                haveSurface = true
                probe("first-holder")
            }
            if (!haveGpu && f != null && f.optLong("gpuReadyFrames") > 0) {
                haveGpu = true
                probe("first-gpu")
            }
            if (firstOwnerAt == null && f != null && f.optLong("gpuReadyFrames") > 0 &&
                f.optJSONObject("ownerIdentities")?.keys()?.asSequence()?.any { it.startsWith("building:") } == true) {
                firstOwnerAt = SystemClock.elapsedRealtime()
                probe("first-building")
                evidence.still("first-presented")
            }
            val objects = runCatching { evidence.targets() }.getOrDefault(emptyList())
            if (objects.isNotEmpty() && !haveProjectedControl) {
                haveProjectedControl = true
                probe("first-projection")
            }
            if (haveSurface && firstOwnerAt != null && f?.optString("interfaceShot") == "FOCUS" &&
                f.optBoolean("surfaceValid") && f.optBoolean("swapReady") &&
                objects.any { it.id == "clock/focus" && it.action == "open/end" }) {
                physicalClock = true
                break
            }
            if (!sixtySecondReceipt && SystemClock.elapsedRealtime() - switched >= 60_000) {
                sixtySecondReceipt = true
                probe("sixty-seconds")
            }
            if (runtime.latest.phase != "FOCUS" || runtime.latest.planId != id || f?.optBoolean("failed") == true) break
            SystemClock.sleep(140)
        }
        if (!physicalClock) {
            probe("clock-missing")
            error("Immersive focus clock missing after switch; firstGpu=$haveGpu, firstBuilding=$firstOwnerAt, projected=$haveProjectedControl, runtimePhase=" + runtime.latest.phase)
        }
        evidence.still("focus")
        evidence.database("immersive-focus")
        check(runtime.latest.phase=="FOCUS"&&runtime.latest.planId==id&&runtime.latest.timer!!.deadline==deadline)
        check(facts(test).activeFocusSession()!!.getString("id")==sessionId)
        evidence.tapObject("open/end");test.click("经典界面")
        waitForFact("classic focusing"){runtime.latest.preferences.interfaceStyle=="classic"&&!runtime.latest.preferencesSaving}
        var nativeClock: AccessibilityNodeInfo? = null
        waitForFact("classic timer face and native focus controls", 60_000) {
            nativeClock = findClock(test)
            nativeClock?.isVisibleToUser == true && test.find("专注操作区")?.isVisibleToUser == true &&
                test.find("第一章")?.isVisibleToUser == true &&
                evidence.targets().none { it.id == "clock/focus" || it.id == "style/classic" }
        }
        val firstReading = checkNotNull(nativeClock?.text).toString()
        waitForFact("visible native countdown advanced", 15_000) {
            nativeClock = findClock(test)
            nativeClock?.text?.toString()?.let { it < firstReading } == true &&
                test.find("专注操作区")?.isVisibleToUser == true
        }
        check(runtime.latest.planId==id&&runtime.latest.timer!!.deadline==deadline&&facts(test).activeFocusSession()!!.getString("id")==sessionId)
        val bounds=Rect().also(checkNotNull(nativeClock)::getBoundsInScreen)
        check(!bounds.isEmpty)
        evidence.observation("classic-focus-returned",JSONObject().put("control","专注操作区").put("clockBounds",bounds.flattenToString())
            .put("previousClock",firstReading).put("clock",nativeClock?.text?.toString()).put("sessionId",sessionId)
            .put("image",test.screenshot("same-focus-deadline").name))
        evidence.database("classic-focus-returned")
        val startedClassicWorld = SystemClock.elapsedRealtime()
        val savedProject = checkNotNull(readWorldWorkspace(test).recovery.plan).projectId
        var classicFrame: JSONObject? = null
        try {
            waitForFact("classic settlement presented under the running native timer", 150_000) {
                classicFrame = runCatching { readWorldFrame(test) }.getOrNull()
                val f = classicFrame
                val loading = test.find("准备世界…","正在建造世界…","世界暂未准备好","世界载入失败")?.isVisibleToUser == true
                f != null && !loading && f.optBoolean("active") && !f.optBoolean("failed") &&
                    f.optBoolean("surfaceValid") && f.optBoolean("swapReady") && f.optLong("gpuReadyFrames") > 0 &&
                    f.optLong("firstGpuFenceElapsedNs") > 0 && f.optInt("surfaceWidth") > 0 && f.optInt("surfaceHeight") > 0 &&
                    f.optJSONObject("ownerIdentities")?.has("building:$savedProject") == true &&
                    f.isNull("interfaceShot") && f.isNull("pendingPresentation") && !f.optBoolean("fencePending") &&
                    findClock(test)?.isVisibleToUser == true && test.find("专注操作区")?.isVisibleToUser == true
            }
        } catch (problem: Throwable) {
            evidence.observation("classic-settlement-missing", JSONObject().put("frame", shotReceipt(classicFrame))
                .put("window", focusWindowReceipt(test)).put("labels", JSONArray(test.labelsOnScreen()))
                .put("image", test.screenshot("classic-settlement-missing").name))
            evidence.database("classic-settlement-missing")
            throw problem
        }
        check(runtime.latest.planId==id && runtime.latest.timer?.deadline==deadline &&
            facts(test).activeFocusSession()?.getString("id")==sessionId)
        evidence.observation("classic-settlement-returned", JSONObject().put("frame", shotReceipt(classicFrame))
            .put("owner",savedProject).put("nativeClock",findClock(test)?.text?.toString()).put("sessionId",sessionId)
            .put("deadline",deadline).put("afterNativeClockMs",SystemClock.elapsedRealtime()-startedClassicWorld)
            .put("image", test.screenshot("classic-settlement-returned").name))
        evidence.database("classic-settlement-returned")
        evidence.finish()
        return
    }
    val habit=suite=="flow-habit"
    val pooled=suite in setOf("flow-marathon","flow-minimal")
    fun reportReady()=runtime.latest.phase=="REPORT"&&(if(pooled)test.find("轮次如何记录")else
        test.find("这次工作推进到哪里？"))?.isVisibleToUser==true
    val buildingGrowth = suite == "flow-regular"
    fun progress(): Int {
        val projects = facts(test).projectionJson().getJSONArray("projects")
        val building = (0 until projects.length()).map(projects::getJSONObject).single { it.getString("id")=="work" }
        return DomainEngine.progress(building)
    }
    fun owner() = readWorldFrame(test)?.optJSONObject("ownerIdentities")?.optString("building:work").orEmpty()
    fun saveGrowth(label: String,expected: Int) {
        val actual = progress()
        check(actual == expected) { "$label progress $actual, expected $expected" }
        val state = checkNotNull(readWorldFrame(test))
        evidence.observation(label,JSONObject().put("id","work").put("basisPoints",actual)
            .put("mesh",owner()).put("revision",state.getLong("revision"))
            .put("camera",state.opt("camera")).put("frame",shotReceipt(state)))
        evidence.database(label)
        evidence.still(label)
    }
    fun submitReport() {
        val pool=checkNotNull(runtime.latest.reportPool)
        val label=when {
            pooled -> "一次提交本次推进"
            buildingGrowth -> when (val progress = pool.targets.single().progress) {
                0 -> "推进至 25%"
                2500 -> "推进至 75%"
                else -> error("Unexpected saved work before reporting: $progress")
            }
            else -> "保持 ${pool.targets.single().progress/100}%"
        }
        pressWorkspaceLabel(test,label)
    }
    val firstStart=readyStart(evidence)
    val beforeOwner = if (buildingGrowth) {
        saveGrowth("building-before",0)
        owner()
    } else ""
    evidence.transition("prepared","focus",firstStart,{evidence.tap(firstStart)},{runtime.latest.phase=="FOCUS"&&evidence.targets().any{it.id=="clock/focus"}})
    waitForFact("first round"){runtime.latest.phase=="FOCUS"}
    check(runtime.latest.timer!!.totalRounds==2)
    evidence.still("focus")
    val firstFocus = evidence.database("focus")
    if(!habit&&!pooled){
        deadlineTransition(test,evidence,"focus","report",reached=::reportReady)
        evidence.still("report")
        if(suite=="flow-report-opening"){
            evidence.database("opening-from-report")
            val stamp=checkNotNull(runtime.openingStamp.value)
            val cache=com.blockcolc.preview.world.WorldOpeningCache.get(test.targetContext)
            waitForFact("committed report contour cached",45_000){
                val art=cache.read()
                art!=null&&art.view.shot==com.blockcolc.world.WorldInterfaceShot.REPORT&&art.belongsTo(stamp)
            }
            evidence.finish()
            return
        }
        evidence.transition("report","rest","report/save",::submitReport,{runtime.latest.phase=="REST"&&evidence.targets().any{it.id=="clock/rest"}})
    } else deadlineTransition(test,evidence,"focus","rest"){runtime.latest.phase=="REST"&&evidence.targets().any{it.id=="clock/rest"}}
    waitForFact("rest",150000){runtime.latest.phase=="REST"}
    evidence.awaitTarget("open/end")
    val restDeadline=evidence.database("rest").getJSONObject("plan").getString("endsAt")
    evidence.still("rest")
    if (buildingGrowth) {
        waitForFact("first increment committed",8_000) { progress()==2500 }
        saveGrowth("building-quarter",2500)
    }
    deadlineTransition(test,evidence,"rest","waiting",restDeadline){runtime.latest.timer?.surface==com.blockcolc.presentation.TimerSurface.WAITING}
    waitForFact("next round ready",90000){runtime.latest.timer?.surface==com.blockcolc.presentation.TimerSurface.WAITING}
    check(runtime.latest.timer!!.completedRounds==1)
    val nextStart=readyStart(evidence)
    if (suite == "flow-marathon") {
        evidence.still("waiting-next-round")
        evidence.database("waiting-next-round")
    }
    evidence.transition("waiting","focus",nextStart,{
        if (suite == "flow-marathon") evidence.holdLabel(nextStart) else evidence.tap(nextStart)
    },{runtime.latest.phase=="FOCUS"&&evidence.targets().any{it.id=="clock/focus"}})
    waitForFact("second round"){runtime.latest.phase=="FOCUS"&&runtime.latest.timer?.completedRounds==1}
    if (suite == "flow-marathon") {
        val firstPlan = firstFocus.getJSONObject("plan")
        val secondPlan = evidence.database("second-focus").getJSONObject("plan")
        check(secondPlan.getString("id") == firstPlan.getString("id") && secondPlan.getString("phase") == "FOCUS")
        check(!secondPlan.isNull("sessionId") && !firstPlan.isNull("sessionId") &&
            secondPlan.getString("sessionId") != firstPlan.getString("sessionId"))
    }
    if(!habit){
        if (pooled) {
            var firstEnded: JSONObject? = null
            deadlineTransition(test, evidence, "focus", "final-focus-deadline") {
                if (firstEnded == null && runtime.latest.phase in setOf("REST", "REPORT")) {
                    val stored = evidence.database("final-focus-deadline")
                    if (stored.optJSONObject("plan")?.optString("phase") in setOf("REST", "REPORT")) firstEnded = stored
                }
                firstEnded != null
            }
            val afterFocus = checkNotNull(firstEnded).getJSONObject("plan")
            check(afterFocus.getString("id") == firstFocus.getJSONObject("plan").getString("id") &&
                afterFocus.getInt("totalRounds") == 2)
            if (afterFocus.getString("phase") == "REST") {
                val absoluteEnd = afterFocus.getString("exactEndAt")
                check(afterFocus.getBoolean("terminalRest") && afterFocus.getString("endsAt") == absoluteEnd)
                deadlineTransition(test, evidence, "terminal-rest", "report", absoluteEnd) {
                    reportReady()
                }
                evidence.database("terminal-rest-completed")
            }
        } else {
            deadlineTransition(test,evidence,"focus","report",reached=::reportReady)
        }
        waitForFact("final report",150000){runtime.latest.phase=="REPORT"}
        waitForFact("report controls",30_000,::reportReady)
        evidence.still("report")
        if(pooled){
            check(runtime.latest.reportPool!!.totalRounds==2)
            pressWorkspaceLabel(test,"阅读习惯")
            pressWorkspaceLabel(test,"增加轮数")
            waitForFact("one assigned round"){test.find("已分配 1 / 2 轮")!=null}
            pressWorkspaceLabel(test,"增加轮数")
            waitForFact("both assigned rounds"){test.find("已分配 2 / 2 轮")!=null}
        }
        evidence.database("report")
        evidence.transition("report","quick","report/save",::submitReport,{runtime.latest.planId==null&&evidence.targets().any{it.id=="clock/scale"}})
    } else deadlineTransition(test,evidence,"focus","quick"){runtime.latest.planId==null&&evidence.targets().any{it.id=="clock/scale"}}
    waitForFact("committed settlement"){runtime.latest.planId==null&&!runtime.latest.busy}
    val doc=facts(test).json()
    val history=doc.getJSONArray("focusHistory")
    check(history.length()==2)
    repeat(2){check(history.getJSONObject(it).getString("status")=="completed")}
    check(doc.isNull("activeFocusSession"))
    val projects=doc.getJSONArray("projects")
    val habitRounds=(0 until projects.length()).map(projects::getJSONObject).single{it.getString("id")=="habit"}
        .getJSONObject("habit").getJSONArray("completedFocusSessionIds").length()
    val reports=doc.getJSONArray("progressReports")
    val reported=(0 until reports.length()).sumOf{reports.getJSONObject(it).getJSONArray("focusSessionIds").length()}
    check(habitRounds+reported==2)
    check(habitRounds==if(habit||pooled)2 else 0)
    if (buildingGrowth) {
        waitForFact("committed mesh in the original settlement",90_000) {
            val frame = readWorldFrame(test)
            frame != null && frame.optString("interfaceShot")=="QUICK" &&
                frame.optString("interfaceBuilding")=="work" && worldTravelSettled(frame) &&
                frame.optJSONObject("ownerIdentities")?.optString("building:work")?.let { it.isNotBlank() && it!=beforeOwner } == true
        }
        saveGrowth("building-after",7500)
        val saved = facts(test).sha256
        test.stopActivity()
        test.launch()
        waitForFact("same house after reopening the activity",90_000) {
            val frame = readWorldFrame(test)
            frame != null && frame.optString("interfaceBuilding")=="work" && worldTravelSettled(frame) &&
                evidence.targets().any { it.id=="clock/scale" }
        }
        check(facts(test).sha256 == saved)
        saveGrowth("building-reopened",7500)
    }
    test.screenshot(suite+"-settled")
    evidence.database("settled")
    evidence.finish()
}

private fun findClock(test:ImmersivePageInstrumentation):AccessibilityNodeInfo?{
    fun visit(node:AccessibilityNodeInfo):AccessibilityNodeInfo?{
        if(node.isVisibleToUser && node.text?.toString()?.matches(Regex("[0-9]{2}:[0-9]{2}"))==true)return node
        for(index in 0 until node.childCount)node.getChild(index)?.let{visit(it)}?.let{return it}
        return null
    }
    return test.uiAutomation.rootInActiveWindow?.let(::visit)
}

private fun checkPortableBackup(test:ImmersivePageInstrumentation,runtime:PreviewRuntime,evidence:WorldVisualEvidence){
    evidence.visitPage(test,"tasks");evidence.tapObject("open/notes");evidence.tapObject("text/note-add")
    enterWorldText(test,"备份前的草稿");hideKeyboard(test);evidence.tapObject("input/save")
    waitForFact("initial note"){runtime.latest.notes.singleOrNull()?.text=="备份前的草稿"}
    evidence.tapObject("select-note/"+runtime.latest.notes.single().id);evidence.tapObject("text/note-edit")
    enterWorldText(test,"给明天的便签");hideKeyboard(test);evidence.tapObject("input/save")
    waitForFact("edited note"){runtime.latest.notes.singleOrNull()?.text=="给明天的便签"}
    val exported=facts(test).sha256
    val file=File(test.targetContext.filesDir,"flow-export-"+UUID.randomUUID()+".json")
    val uri=android.net.Uri.fromFile(file)
    runtime.export(uri)
    waitForFact("export receipt"){file.isFile&&file.length()>0&&runtime.latest.message=="备份已导出"&&!runtime.latest.busy}
    val backup=com.blockcolc.storage.BackupCodec.read(file.readBytes())
    check(backup.domain.sha256==exported)
    check(ClientPreferences.parseText(checkNotNull(backup.preferences)).interfaceStyle=="immersive")
    evidence.tapObject("note/delete");evidence.tapObject("confirm/yes")
    waitForFact("saved deletion"){runtime.latest.notes.isEmpty()}
    evidence.visitPage(test,"settings");evidence.tapObject("style/classic")
    waitForFact("classic receipt"){runtime.latest.preferences.interfaceStyle=="classic"&&!runtime.latest.preferencesSaving}
    val deleted=facts(test).sha256
    runtime.import(uri)
    test.waitFor("确认恢复")
    test.screenshot("flow-backup-import-preview")
    test.click("确认恢复")
    waitForFact("portable settings and note"){!runtime.latest.busy&&runtime.latest.preferences.interfaceStyle=="immersive"&&
        runtime.latest.notes.singleOrNull()?.text=="给明天的便签"}
    check(facts(test).sha256==exported)
    evidence.visitPage(test,"settings");evidence.tapObject("open/backups")
    waitForFact("rollback listing"){runtime.latest.backupListingReady&&runtime.latest.roots.any{it.reason=="before-import"}}
    val rollback=runtime.latest.roots.first{it.reason=="before-import"}
    evidence.tapObject("restore/"+rollback.id)
    evidence.tapObject("confirm/yes")
    waitForFact("rollback restored"){runtime.latest.preferences.interfaceStyle=="classic"&&runtime.latest.notes.isEmpty()&&!runtime.latest.busy}
    check(facts(test).sha256==deleted)
    test.screenshot("flow-backup-restored")
}

private fun residentWorld(test:ImmersivePageInstrumentation):NativeWorldView?{
    fun findView(view:View):NativeWorldView?{
        if(view is NativeWorldView)return view
        if(view is ViewGroup)for(i in 0 until view.childCount)findView(view.getChildAt(i))?.let{return it}
        return null
    }
    val result=AtomicReference<NativeWorldView?>()
    test.runOnMainSync{result.set(findView(test.activity.window.decorView))}
    return result.get()
}

private fun checkRotation(test:ImmersivePageInstrumentation,runtime:PreviewRuntime,evidence:WorldVisualEvidence){
    waitForFact("world attached",120000){residentWorld(test)!=null}
    val world=checkNotNull(residentWorld(test))
    val originalActivity=test.activity
    val wm=test.targetContext.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
    @Suppress("DEPRECATION") val original=wm.defaultDisplay.rotation
    val automatic=android.provider.Settings.System.getInt(test.targetContext.contentResolver,
        android.provider.Settings.System.ACCELEROMETER_ROTATION,0)==1
    fun rotate(value:Int){
        check(test.uiAutomation.setRotation(value))
        val horizontal=value==1||value==3
        waitForFact("window orientation"){test.activity.resources.configuration.orientation==
            if(horizontal)android.content.res.Configuration.ORIENTATION_LANDSCAPE else android.content.res.Configuration.ORIENTATION_PORTRAIT}
        check(test.activity===originalActivity)
        check(residentWorld(test)===world)
    }
    try{
        rotate(0)
        waitForFact("startup world input",120000){evidence.worldInputReady()}
        evidence.tapObject("overview/open")
        waitForFact("overview has finished the camera move",30_000){
            readWorldFrame(test)?.let{it.optString("interfaceShot")=="OVERVIEW"&&worldTravelSettled(it)}==true&&
                evidence.targetFor("nav/tasks")!=null
        }
        evidence.tapObject("nav/tasks")
        pressWorkspaceLabel(test,"便签","Notes")
        val noteLabel="写一条便签"
        pressWorkspaceLabel(test,noteLabel)
        val draft="转屏继续输入"
        test.setText(noteLabel,draft)
        hideKeyboard(test)
        waitForFact("visible draft"){test.find(draft)?.isEditable==true}
        val identity=facts(test).sha256
        fun checkGlassCoverage(landscape:Boolean){
            waitForFact("full world glass after rotation"){
                val frame=readWorldFrame(test)?:return@waitForFact false
                val color=frame.optJSONObject("colorPipeline")?:return@waitForFact false
                val config=color.optJSONObject("config")?:return@waitForFact false
                (config.optInt("outputWidth")>config.optInt("outputHeight"))==landscape&&color.optBoolean("glassFullscreen")
            }
        }
        rotate(1)
        waitForFact("landscape draft"){test.find(draft)?.isEditable==true}
        checkGlassCoverage(landscape=true)
        evidence.still("note-landscape")
        rotate(0)
        waitForFact("portrait draft restored"){test.find(draft)?.isEditable==true}
        checkGlassCoverage(landscape=false)
        check(facts(test).sha256==identity)
        pressWorkspaceLabel(test,"取消","Cancel")
        waitForFact("return to notes"){test.find("便签","Notes")?.isVisibleToUser==true&&test.find(draft)==null}
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        test.waitFor("施工清单","Construction list")
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        evidence.awaitTarget("nav/tasks")
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitForFact("quick timer returned after leaving the editor",30_000){
            readWorldFrame(test)?.let{it.optString("interfaceShot")=="QUICK"&&worldTravelSettled(it)}==true&&
                evidence.targets().any{it.id=="clock/idle"}&&evidence.targets().any{it.id=="clock/scale"}
        }
        checkQuickCommit(test,evidence)
        waitForFact("active timer"){runtime.latest.phase=="FOCUS"}
        val id=runtime.latest.planId
        val deadline=runtime.latest.timer!!.deadline
        for(rotation in listOf(1,0)){
            rotate(rotation)
            check(runtime.latest.phase=="FOCUS"&&runtime.latest.planId==id&&runtime.latest.timer!!.deadline==deadline)
            test.screenshot("flow-rotation-focus-"+rotation)
        }
    }finally{check(test.uiAutomation.setRotation(if(automatic)android.app.UiAutomation.ROTATION_UNFREEZE else original))}
}

private fun checkWorldInput(test:ImmersivePageInstrumentation,evidence:WorldVisualEvidence){
    fun frame(world:NativeWorldView):JSONObject{
        val done=CountDownLatch(1)
        val result=AtomicReference<JSONObject>()
        world.generatedDiagnostics(false){result.set(it);done.countDown()}
        check(done.await(5,TimeUnit.SECONDS))
        return result.get()
    }
    fun drag(x1:Float,y1:Float,x2:Float,y2:Float){
        val down=SystemClock.uptimeMillis()
        for(index in 0..10){
            val fraction=index/10f
            val action=when(index){0->MotionEvent.ACTION_DOWN;10->MotionEvent.ACTION_UP;else->MotionEvent.ACTION_MOVE}
            val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x1+(x2-x1)*fraction,y1+(y2-y1)*fraction,0)
            event.source=InputDevice.SOURCE_TOUCHSCREEN
            try{check(test.uiAutomation.injectInputEvent(event,true))}finally{event.recycle()}
            SystemClock.sleep(24)
        }
    }
    waitForFact("first world frame",120000){residentWorld(test)?.let{frame(it).optLong("gpuReadyFrames")>0}==true}
    val world=checkNotNull(residentWorld(test))
    for(page in listOf("tasks","statistics","settings")){
        evidence.visitPage(test,page)
        evidence.awaitTarget(when(page){"tasks"->"open/projects";"statistics"->"day/range";else->"style/classic"})
        check(residentWorld(test)===world)
        val full=frame(world)
        check(kotlin.math.abs(full.getInt("presentationHeight")-full.getInt("surfaceHeight"))<=2)
        if(page!="statistics")continue
        val cells=evidence.targets().filter{it.id.startsWith("day/")&&it.id!="day/range"}
        check(cells.size>=2)
        evidence.tap(cells.first().action)
        evidence.tapObject("day/range")
        evidence.tap(cells.last().action)
        evidence.still("selected-calendar-range")
        val azimuth=frame(world).getJSONObject("camera").getDouble("azimuth")
        val location=IntArray(2)
        test.runOnMainSync{world.getLocationOnScreen(location)}
        val width=full.getInt("surfaceWidth")
        val height=full.getInt("surfaceHeight")
        drag(location[0]+width*.10f,location[1]+height*.18f,location[0]+width*.30f,location[1]+height*.18f)
        waitForFact("manual world rotation"){kotlin.math.abs(frame(world).getJSONObject("camera").getDouble("azimuth")-azimuth)>.01}
        evidence.still("calendar-orbit")
        // The free orbit can hide the travel post. Request the native reset gesture on the empty sky.
        test.tap(location[0]+width*.10f,location[1]+height*.10f)
        test.tap(location[0]+width*.10f,location[1]+height*.10f)
    }
}
