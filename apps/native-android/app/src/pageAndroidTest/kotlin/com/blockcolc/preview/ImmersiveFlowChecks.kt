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
        val result = DomainEngine.execute(document, command, clock)
        check(result.ok) { result.error.toString() }
        document = result.state
    }
    val style = if (suite in setOf("flow-draft","flow-control")) "classic" else "immersive"
    val preferences = ClientPreferences(interfaceStyle=style, reduceMotion=true, quickNotesEnabled=true,
        focusMinutes=if(minimal)2 else 25, breakMinutes=if(minimal)1 else 5,
        minimalMode=minimal, lightingQuality="paper", themeMode="light")
    initializePageWorkspace(test, document, preferences) { coordinator ->
        if (suite !in setOf("flow-control","flow-draft","flow-minimal","flow-input","flow-backup","flow-rotation")) {
            val mode = when (suite) {
                "flow-marathon" -> PlanMode.MARATHON
                "flow-habit","flow-regular" -> PlanMode.ROUNDS
                else -> error("Unknown flow suite: "+suite)
            }
            coordinator.confirm("plan-seed",PlanRequest("field-test", if(habit)"habit" else "work",
                if(habit)null else "first", mode, 2, 15000, 15000,
                exactEndAt=if(mode==PlanMode.MARATHON)com.blockcolc.domain.DomainTime.format(clock+180000) else null),clock)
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

private fun waitForFact(label:String, timeout:Long=45000, accept:()->Boolean) {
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

private fun facts(test:ImmersivePageInstrumentation):DomainDocument{
    val name=checkNotNull(test.targetContext.getSharedPreferences("p2-storage",0).getString("database",null))
    return AndroidStateDatabase(test.targetContext,name).use{db->checkNotNull(NativeStateStore(db).load()).domain}
}

internal fun checkImmersiveFlows(test:ImmersivePageInstrumentation){
    val suite=checkNotNull(test.arguments.getString("suite"))
    val runtime=PreviewRuntime.get(test.targetContext)
    waitForFact("interactive workspace",90000){runtime.latest.ready}
    if(suite=="flow-input"){
        checkOverlayInput(test)
        return
    }
    if(suite=="flow-backup"){
        checkPortableBackup(test,runtime)
        return
    }
    if(suite=="flow-rotation"){
        checkRotation(test,runtime)
        return
    }
    if(suite=="flow-draft"){
        test.click("任务")
        val draft="明天继续在这里写"
        test.setText("写一条便签",draft)
        val imm=test.targetContext.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        test.runOnMainSync{imm.hideSoftInputFromWindow(test.activity.window.decorView.windowToken,0)}
        val identity=facts(test).sha256
        for((style,label) in listOf("immersive" to "沉浸式界面","classic" to "经典界面")){
            test.click("设置");test.click(label)
            waitForFact(style){runtime.latest.preferences.interfaceStyle==style&&!runtime.latest.preferencesSaving}
            check(runtime.latest.preferences.lightingQuality=="paper")
            test.click("任务")
            test.waitFor(draft)
            check(facts(test).sha256==identity)
        }
        test.click("添加便签")
        waitForFact("one saved note"){runtime.latest.notes.singleOrNull()?.text==draft}
        test.screenshot("draft-saved")
        return
    }
    if(suite=="flow-control"){
        test.click("开始 1 轮")
        waitForFact("focus started"){runtime.latest.phase=="FOCUS"}
        val deadline=runtime.latest.timer!!.deadline
        val id=checkNotNull(runtime.latest.planId)
        val sessionId=facts(test).activeFocusSession()!!.getString("id")
        val clock=checkNotNull(findClock(test))
        tapTwice(test,clock)
        test.click("结束本次专注")
        for((style,label) in listOf("immersive" to "沉浸式界面","classic" to "经典界面")){
            test.click("界面风格");test.click(label)
            waitForFact(style){runtime.latest.preferences.interfaceStyle==style&&!runtime.latest.preferencesSaving}
            check(runtime.latest.phase=="FOCUS"&&runtime.latest.planId==id&&runtime.latest.timer!!.deadline==deadline)
            check(facts(test).activeFocusSession()!!.getString("id")==sessionId)
        }
        test.screenshot("same-focus-deadline")
        return
    }
    val habit=suite=="flow-habit"
    val pooled=suite in setOf("flow-marathon","flow-minimal")
    if(suite=="flow-minimal"){
        val picker=test.waitFor("结束时间，上下滑动或按方向键调整")
        val progress=android.os.Bundle().apply{putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,1f)}
        check(picker.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,progress))
        tapTwice(test,test.waitFor("结束时间，上下滑动或按方向键调整"))
    }else if(suite=="flow-marathon"){
        val deadline=com.blockcolc.domain.DomainTime.millis(checkNotNull(runtime.latest.timer?.deadline))
        val time=java.time.Instant.ofEpochMilli(deadline).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        test.click("开始专注至 "+time)
    }else test.click("开始 2 轮")
    waitForFact("first round"){runtime.latest.phase=="FOCUS"}
    check(runtime.latest.timer!!.totalRounds==2)
    test.screenshot(suite+"-round-one")
    if(!habit&&!pooled){test.waitFor(45000,"保持 0%");test.click("保持 0%")}
    waitForFact("rest",150000){runtime.latest.phase=="REST"}
    test.waitFor("休息中")
    test.screenshot(suite+"-rest")
    waitForFact("next round ready",90000){runtime.latest.timer?.surface==com.blockcolc.presentation.TimerSurface.WAITING}
    check(runtime.latest.timer!!.completedRounds==1)
    test.waitFor("剩余专注总时间")
    tapTwice(test,checkNotNull(findClock(test)))
    waitForFact("second round"){runtime.latest.phase=="FOCUS"&&runtime.latest.timer?.completedRounds==1}
    if(!habit){
        waitForFact("final report",150000){runtime.latest.phase=="REPORT"}
        test.screenshot(suite+"-report")
        if(pooled){
            check(runtime.latest.reportPool!!.totalRounds==2)
            test.click("阅读习惯");test.click("增加轮数");test.click("增加轮数")
            test.click("一次提交本次推进")
        }else test.click("保持 0%")
    }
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
    test.screenshot(suite+"-settled")
}

private fun findClock(test:ImmersivePageInstrumentation):AccessibilityNodeInfo?{
    fun visit(node:AccessibilityNodeInfo):AccessibilityNodeInfo?{
        if(node.text?.toString()?.matches(Regex("[0-9]{2}:[0-9]{2}"))==true)return node
        for(index in 0 until node.childCount)node.getChild(index)?.let{visit(it)}?.let{return it}
        return null
    }
    return test.uiAutomation.rootInActiveWindow?.let(::visit)
}

private fun checkPortableBackup(test:ImmersivePageInstrumentation,runtime:PreviewRuntime){
    test.click("任务")
    test.setText("写一条便签","备份前的草稿")
    test.click("添加便签")
    waitForFact("initial note"){runtime.latest.notes.singleOrNull()?.text=="备份前的草稿"}
    tapTwice(test,test.waitFor("编辑便签"))
    test.setText("修改便签","给明天的便签")
    test.click("保存便签")
    waitForFact("edited note"){runtime.latest.notes.singleOrNull()?.text=="给明天的便签"}
    val exported=facts(test).sha256
    val file=File(test.targetContext.filesDir,"flow-export-"+UUID.randomUUID()+".json")
    val uri=android.net.Uri.fromFile(file)
    runtime.export(uri)
    waitForFact("export receipt"){file.isFile&&file.length()>0&&runtime.latest.message=="备份已导出"&&!runtime.latest.busy}
    val backup=com.blockcolc.storage.BackupCodec.read(file.readBytes())
    check(backup.domain.sha256==exported)
    check(ClientPreferences.parseText(checkNotNull(backup.preferences)).interfaceStyle=="immersive")
    test.click("删除便签")
    waitForFact("saved deletion"){runtime.latest.notes.isEmpty()}
    test.click("设置");test.click("经典界面")
    waitForFact("classic receipt"){runtime.latest.preferences.interfaceStyle=="classic"&&!runtime.latest.preferencesSaving}
    val deleted=facts(test).sha256
    runtime.import(uri)
    test.waitFor("确认恢复")
    test.screenshot("flow-backup-import-preview")
    test.click("确认恢复")
    waitForFact("portable settings and note"){!runtime.latest.busy&&runtime.latest.preferences.interfaceStyle=="immersive"&&
        runtime.latest.notes.singleOrNull()?.text=="给明天的便签"}
    check(facts(test).sha256==exported)
    test.click("设置");test.click("本地备份");test.click("操作回滚")
    waitForFact("rollback listing"){runtime.latest.backupListingReady&&runtime.latest.roots.any{it.reason=="before-import"}}
    val rollback=runtime.latest.roots.first{it.reason=="before-import"}
    test.click(rollback.date?:rollback.id)
    test.click("确认恢复")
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

private fun checkRotation(test:ImmersivePageInstrumentation,runtime:PreviewRuntime){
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
        test.click("任务")
        val draft="转屏继续输入"
        test.setText("写一条便签",draft)
        test.waitFor(draft)
        val before=Rect().also(test.waitFor("写一条便签")::getBoundsInScreen)
        rotate(1)
        test.waitFor(draft)
        test.screenshot("flow-rotation-landscape-draft")
        rotate(0)
        test.waitFor(draft)
        val returned=Rect().also(test.waitFor("写一条便签")::getBoundsInScreen)
        check(kotlin.math.abs(returned.top-before.top)<48*test.activity.resources.displayMetrics.density){
            "The note scroll location moved from "+before+" to "+returned
        }
        test.click("计时")
        test.click("开始 1 轮")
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

private fun checkOverlayInput(test:ImmersivePageInstrumentation){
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
    for(page in listOf("任务","统计","设置")){
        test.click(page)
        test.waitFor(when(page){"任务"->"写一条便签";"统计"->"专注日历";else->"界面风格"})
        check(residentWorld(test)===world)
        val full=frame(world)
        check(kotlin.math.abs(full.getInt("presentationHeight")-full.getInt("surfaceHeight"))<=2)
        if(page!="统计")continue
        val chart=Rect().also(test.waitFor("专注日历")::getBoundsInScreen)
        val before=frame(world)
        val azimuth=before.getJSONObject("camera").getDouble("azimuth")
        drag(chart.left+chart.width()*.15f,chart.top+chart.height()*.23f,
            chart.left+chart.width()*.7f,chart.top+chart.height()*.64f)
        val after=frame(world)
        check(before.getJSONObject("navigation").getLong("pickCount")==after.getJSONObject("navigation").getLong("pickCount"))
        check(kotlin.math.abs(azimuth-after.getJSONObject("camera").getDouble("azimuth"))<.001)
        if(android.os.Build.VERSION.SDK_INT>=30)check(test.waitFor("专注日历").stateDescription.toString().contains("—"))
        val location=IntArray(2)
        test.runOnMainSync{world.getLocationOnScreen(location)}
        val width=full.getInt("surfaceWidth")
        val height=full.getInt("surfaceHeight")
        drag(location[0]+width*.10f,location[1]+height*.18f,location[0]+width*.30f,location[1]+height*.18f)
        waitForFact("manual world rotation"){kotlin.math.abs(frame(world).getJSONObject("camera").getDouble("azimuth")-azimuth)>.01}
        test.screenshot("flow-input-calendar")
    }
}
