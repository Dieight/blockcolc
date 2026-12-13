package com.blockcolc.preview

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.SettingsCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Exercise the shipped controls in an isolated offline app. Read the receipt from
 * SQLite or the on-disk preference wire, never from a second test UI.
 */
internal class WorldRiskChecks(private val test: ImmersivePageInstrumentation) {
    private val runtime = PreviewRuntime.get(test.targetContext)
    private val suite = checkNotNull(test.arguments.getString("suite"))
    private val evidence = WorldVisualEvidence(test, suite)
    private val checks = JSONArray()
    private val out = File(test.targetContext.filesDir, "page-instrumentation/$suite-steps.json")
    private val latest get() = runtime.latest
    private val metrics get() = test.targetContext.resources.displayMetrics
    private fun disk() = ClientPreferences.parseText(File(test.targetContext.filesDir, "client-preferences.json").readText())
    private fun checkpoint(step: String, detail: String = "checked") {
        checks.put(JSONObject().put("step", step).put("detail", detail).put("time", SystemClock.elapsedRealtime()))
        out.writeText(checks.toString(2))
    }
    private fun await(label: String, ms: Long = 12_000, condition: () -> Boolean) {
        waitForFact(label, ms, condition)
    }
    private fun visible(label: String) = test.find(label)?.isVisibleToUser == true
    private fun show(label: String) = test.waitFor(22_000, label)
    private fun press(label: String) {
        show(label)
        test.click(label)
        SystemClock.sleep(210)
    }
    private fun back() {
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        SystemClock.sleep(370)
    }
    private fun proof(label: String) {
        test.screenshot("bcw-$suite-$label")
    }
    private fun physical(action: String) {
        await("world object $action", 100_000) {
            evidence.worldInputReady() && evidence.targetFor(action) != null &&
                readWorldFrame(test)?.let(::worldTravelSettled) == true
        }
        evidence.tap(action)
    }
    private fun noFrost() = readWorldFrame(test)?.optJSONObject("colorPipeline")?.optInt("glassRegions") == 0
    private fun openPopup(title: String, witness: String) {
        press(title)
        await("world pane $title with $witness") {
            visible(witness) && noFrost() && !visible("搜索设置")
        }
        checkpoint("浮框/$title", "content visible; glassRegions=0")
    }
    private fun closePopup(witness: String) {
        back()
        await("popup dismissal for $witness") { !visible(witness) }
    }
    private fun receipt(key: String, selected: String, valid: (ClientPreferences) -> Boolean) {
        await("saved $key / $selected", 20_000) {
            !latest.preferencesSaving && valid(latest.preferences) && runCatching { valid(disk()) }.getOrDefault(false)
        }
        checkpoint(key, selected)
    }
    private fun choose(key: String, label: String, valid: (ClientPreferences) -> Boolean) {
        press(label)
        receipt(key, label, valid)
    }
    private fun toggle(key: String, field: (ClientPreferences) -> Boolean) {
        val before = field(latest.preferences)
        for (expected in listOf(!before, before)) {
            press(key)
            receipt(key, expected.toString()) { field(it) == expected }
        }
    }
    private fun edit(label: String, text: String) {
        // Compose omits the contentDescription while a field has an editable
        // value. In that case locate the editor in the labelled row, not the
        // first editor on the page (habit has two independent fields).
        val row = Rect().also(show(label)::getBoundsInScreen)
        fun editor(): AccessibilityNodeInfo? {
            val fields = test.nodes().filter { it.isEditable && it.isVisibleToUser }
            return fields.firstOrNull { it.contentDescription?.toString() == label }
                ?: fields.singleOrNull { node ->
                    val field = Rect().also(node::getBoundsInScreen)
                    field.top < row.bottom && field.bottom > row.top
                }
        }
        await("editable $label") { editor() != null }
        val field = checkNotNull(editor())
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val data = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, data))
        SystemClock.sleep(180)
        if (!field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id))
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        val manager = checkNotNull(test.targetContext.getSystemService(InputMethodManager::class.java))
        test.worldUi { manager.hideSoftInputFromWindow(test.activity.window.decorView.windowToken, 0) }
        SystemClock.sleep(450)
    }
    private fun slider(label: String, fraction: Float) {
        await("slider $label visible") { visible(label) }
        val node = test.nodes().firstOrNull { n ->
            n.isVisibleToUser && n.contentDescription?.toString() == label && n.rangeInfo != null
        } ?: test.nodes().first { it.isVisibleToUser && it.rangeInfo != null }
        val r = Rect().also(node::getBoundsInScreen)
        check(!r.isEmpty)
        test.tap(r.left + fraction * r.width(), r.exactCenterY())
        SystemClock.sleep(800)
    }
    private fun settings() {
        physical("overview/open")
        physical("nav/settings")
        show("界面风格")
        await("settings opened", 25_000) { visible("界面风格说明") }
    }
    fun run() {
        check(test.targetContext.packageName == "com.blockcolc.preview.pages")
        out.parentFile?.mkdirs()
        await("isolated workspace ready", 90_000) { latest.ready }
        val database = test.targetContext.getSharedPreferences("p2-storage", 0).getString("database", null)
        await("synthetic and visible workspace have the same database", 15_000) {
            database?.startsWith("p2-flow-") == true && runtime.committedWorld?.identity?.database == database
        }
        checkpoint("数据库", "fixture and visible scene matched")
        when (suite) {
            "flow-risk-end" -> controls()
            "flow-risk-lens" -> lens()
            "flow-risk-panes" -> panes()
            "flow-risk-early" -> early()
            "flow-risk-auto","flow-risk-rest" -> automatic(suite=="flow-risk-auto")
            "flow-risk-overtime","flow-risk-overtime-long" -> overtime(suite.endsWith("-long"))
            "flow-risk-cancel" -> preparedCancel()
            "flow-risk-building" -> structure()
            "flow-risk-map" -> planning()
            "flow-risk-locked" -> locked()
            "flow-risk-completion" -> completion()
            "flow-risk-cycle" -> cycle()
            "flow-risk-construction" -> constructionMenu()
            else -> {
                settings()
                when (suite) {
                    "flow-risk-appearance" -> appearance()
                    "flow-risk-colour" -> colours()
                    "flow-risk-world" -> world()
                    "flow-risk-timing" -> timing()
                    "flow-risk-life" -> life()
                    "flow-risk-protection" -> protection()
                    "flow-risk-audio" -> audio()
                    "flow-risk-files" -> files()
                    "flow-risk-music" -> importedAudio()
                    "flow-risk-textures" -> resources()
                    "flow-risk-blueprints" -> blueprints()
                    "flow-risk-restore" -> restore()
                    "flow-risk-advanced" -> advanced()
                    "flow-risk-catalog" -> catalog()
                    else -> error("Unknown risk group $suite")
                }
            }
        }
        checkpoint("OK", suite)
        evidence.finish()
    }
    private fun appearance() {
        openPopup("界面风格说明", "界面风格")
        proof("info")
        test.tap(3f, (metrics.heightPixels * .4f))
        await("outside tap returns to settings") { visible("界面风格说明") }
        openPopup("液态玻璃", "液态玻璃")
        val original = latest.preferences.focusGlassTransparency
        slider("液态玻璃", .39f)
        receipt("液态玻璃", "slider") { it.focusGlassTransparency != original }
        proof("glass")
        back()
        await("settings back") { visible("界面风格说明") }
        toggle("减少透明度") { it.reduceTransparency }
        toggle("减少动态效果") { it.reduceMotion }
        for ((setting, label) in listOf("dark" to "深色", "system" to "跟随系统", "light" to "浅色"))
            choose("主题", label) { it.themeMode == setting }
        choose("界面语言", "English") { it.language == "en" }
        show("Reduce motion")
        proof("english")
        choose("界面语言", "简体中文") { it.language == "zh-CN" }
        for ((setting, label) in listOf("mixed" to "混合字体", "system" to "系统字体", "pixel" to "像素字体"))
            choose("字体", label) { it.fontStyle == setting }
        toggle("极简模式") { it.minimalMode }
        choose("界面风格", "经典界面") { it.interfaceStyle == "classic" }
        choose("界面风格", "沉浸式界面") { it.interfaceStyle == "immersive" }
        show("界面风格说明")
    }
    private fun colours() {
        for ((setting,label) in listOf("off" to "关闭", "all" to "全部", "current" to "当前"))
            choose("施工轮廓", label) { it.constructionOutlineVisibility == setting }
        openPopup("世界色彩", "饱和度")
        for ((key, select) in listOf<Pair<String, (ClientPreferences)->Int>>(
            "饱和度" to { it.worldColorAdjustment.saturation },
            "亮度" to { it.worldColorAdjustment.brightness },
            "对比度" to { it.worldColorAdjustment.contrast })) {
            slider(key, .30f)
            receipt("世界色彩", key) { select(it) != 100 }
        }
        proof("colours")
        press("恢复默认")
        receipt("世界色彩", "恢复默认") { with(it.worldColorAdjustment) { saturation == 100 && brightness == 100 && contrast == 100 } }
        closePopup("饱和度")
        show("同步现实天气")
        check(!latest.preferences.realWeatherEnabled)
        choose("同步现实天气","同步现实天气") { it.realWeatherEnabled }
        // Test only the no-consent branch. The isolated APK has no INTERNET
        // permission, and the emulator must not have location grants.
        val denied = android.content.pm.PackageManager.PERMISSION_DENIED
        check(test.targetContext.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == denied)
        show("允许向和风发送粗略位置")
        openPopup("天气与天文数据来源说明", "天气与天文数据来源")
        proof("weather-sources")
        back()
        choose("同步现实天气","同步现实天气") { !it.realWeatherEnabled }
        checkpoint("同步现实天气", "offline source disclosure; location still denied")
        press("蓝图库"); show("导入 .litematic")
        checkpoint("蓝图库", "catalog expanded")
        press("蓝图库"); press("方块材质包"); show("方块钟原创材质")
        checkpoint("方块材质包", "built-in selection")
    }
    private fun world() {
        fun settled() {
            await("settled world geometry", 110_000) {
                val frame = readWorldFrame(test)
                frame != null && !frame.optBoolean("failed") && worldTravelSettled(frame) &&
                    frame.optLong("gpuReadyFrames") > 0 && !visible("正在建造世界")
            }
            check(!visible("世界暂未准备好"))
        }
        for ((id,label) in listOf("natural-valley" to "山谷", "ocean-island" to "海岛", "mosaic-coast" to "海岸", "classic-island" to "空岛")) {
            press(label)
            await("confirmed $id environment", 85_000) {
                latest.workspace?.settings?.environment == id && !latest.busy &&
                    readWorldWorkspace(test).domain.json().getJSONObject("worldSettings").getString("environmentStyle") == id
            }
            settled(); checkpoint("聚落环境", id)
        }
        choose("世界叙事模式", "单体") { it.worldDisplayMode == "single" };settled()
        choose("单体画面背景", "天光") { it.singleBuildingBackdrop == "sky" };settled()
        choose("单体画面背景", "展台") { it.singleBuildingBackdrop == "maquette" };settled()
        choose("世界叙事模式", "大世界") { it.worldDisplayMode == "settlement" };settled()
        for ((id, label) in listOf("performance" to "流畅", "balanced" to "均衡", "cinematic" to "精致", "auto" to "自动", "paper" to "纸雕")) {
            choose("光影质量", label) { it.lightingQuality == id }
            settled()
        }
        proof("world")
        back()
        await("interactive overview restored", 65_000) { evidence.targetFor("overview/back") != null }
    }

    private fun timing() {
        val focus = "专注时长（分钟）"
        openPopup("普通任务", focus)
        edit(focus, "181")
        check(disk().focusMinutes == 25)
        checkpoint("普通任务", "181 rejected")
        edit(focus, "1")
        receipt("普通任务", "1") { it.focusMinutes == 1 }
        edit(focus, "180")
        receipt("普通任务", "180") { it.focusMinutes == 180 }
        proof("number")
        closePopup(focus)
        openPopup("习惯任务", "建筑轮次")
        edit(focus, "20")
        receipt("习惯任务", "20") { it.habitFocusMinutes == 20 }
        edit("建筑轮次", "30")
        receipt("建筑轮次", "30") { it.habitTargetRounds == 30 }
        closePopup(focus)
        edit("休息时长（分钟）", "0")
        receipt("休息时长", "0") { it.breakMinutes == 0 }
        edit("休息时长（分钟）", "60")
        receipt("休息时长", "60") { it.breakMinutes == 60 }
        toggle("自动连续专注") { it.autoContinueFocus }
        toggle("自动续专注时间") { it.autoExtendFocus }
    }
    private fun protection() {
        openPopup("计时闹钟", "本轮结束")
        val alarms = test.targetContext.getSharedPreferences("focus-phase-alarms", 0)
        for ((index, phase) in listOf("FOCUS", "REST").withIndex()) {
            for ((mode, label) in listOf("VIBRATION" to "振动", "SOUND" to "铃声", "BOTH" to "铃声和振动", "OFF" to "关闭")) {
                show("本轮结束"); show("休息结束")
                val nodes = test.nodes().filter { it.isVisibleToUser && it.text?.toString() == label }
                    .sortedBy { Rect().also(it::getBoundsInScreen).top }
                val rect = Rect().also(nodes[index]::getBoundsInScreen)
                test.tap(rect.exactCenterX(), rect.exactCenterY())
                await("alarm preference $mode") { alarms.getString(phase, "") == mode }
                checkpoint("计时闹钟/$phase", mode)
            }
        }
        closePopup("本轮结束")
        openPopup("专注完整性","启用专注完整性")
        fun integrity() = checkNotNull(latest.workspace).settings.integrity
        if (!integrity().enabled) press("启用专注完整性")
        await("integrity enabled") { integrity().enabled && !latest.busy }
        edit("有效离开次数","5")
        await("integrity excursions") { integrity().excursions == 5 && !latest.busy }
        edit("离开阈值（秒）","60")
        await("integrity threshold") { integrity().thresholdSeconds == 60 && !latest.busy }
        press("启用专注完整性")
        await("integrity disabled") { !integrity().enabled && !latest.busy }
        checkpoint("专注完整性", "5/60 and disabled")
        closePopup("启用专注完整性")
        val original = checkNotNull(latest.workspace).settings.restWeekdays
        repeat(2) { n ->
            press("周三")
            await("check day") { (latest.workspace?.settings?.restWeekdays == original) == (n == 1) && !latest.busy }
        }
        checkpoint("计划专注日", "switch and restore")
        toggle("返回专注提醒") { it.returnToFocusReminders }
        openPopup("通知与后台", "后台管理");closePopup("后台管理")
        checkpoint("通知与后台", "status; no system settings changed")
    }
    private fun life() {
        toggle("简易便签") { it.quickNotesEnabled }
        val date = test.targetContext.getSharedPreferences("date-countdown",0)
        openPopup("日期倒计时", "目标日期")
        if (date.contains("date")) press("移除倒计时")
        press("目标日期");show("年份");press("保存")
        await("countdown") { date.contains("date") }
        press("移除倒计时")
        await("countdown removed") { !date.contains("date") }
        checkpoint("日期倒计时", "date sheet save and remove")
        closePopup("目标日期")
        openPopup("生日祝福","启用生日祝福")
        press("启用生日祝福")
        await("birthday date or setup") { visible("月份") || visible("日期") }
        if (visible("月份")) press("保存")
        show("日期")
        val saved = latest.workspace?.settings?.birthday
        press("日期");show("月份");proof("nested-date")
        back()
        await("return to birthday popup") { visible("启用生日祝福") && noFrost() }
        check(latest.workspace?.settings?.birthday == saved)
        press("日期");show("月份");press("保存")
        await("birthday saved") { latest.workspace?.settings?.birthday?.enabled == true && visible("日期") }
        press("启用生日祝福")
        await("birthday disabled") { latest.workspace?.settings?.birthday?.enabled == false }
        checkpoint("生日祝福", "nested sheet cancellation, save, disable")
        closePopup("启用生日祝福")
    }
    private fun audio() {
        press("白噪音")
        choose("白噪音", "自然白噪音") { it.ambience.enabled }
        show("导入音频")
        choose("白噪音", "贴岸小浪") { it.ambience.primary == "shore-waves" }
        choose("白噪音", "清晨林中鸟鸣") { it.ambience.primary == "forest-birds" }
        toggle("随天气播放雨声") { it.ambience.rainEnabled }
        toggle("空间音效") { it.ambience.spatial }
        val volume = disk().ambience.volume
        openPopup("白噪音音量","白噪音音量")
        slider("白噪音音量", .70f)
        receipt("白噪音音量", "slider") { it.ambience.volume != volume }
        back()
        choose("白噪音", "自然白噪音") { !it.ambience.enabled }
    }
    /** Select only the just-created synthetic file. No general storage access
     * or service permission is needed, even for the invalid/cancel cases. */
    private fun document(button:String, extension:String, mime:String, bytes:ByteArray,
                         accept:Boolean=true, completion:(String)->Unit) {
        ImmersiveOwnedDocuments.withDownload(test.targetContext,extension,mime,bytes) { filename ->
            await("document publisher") { !latest.busy }
            press(button)
            fun picker()=test.uiAutomation.rootInActiveWindow?.packageName?.toString()?.endsWith(".documentsui")==true
            await("Android document picker for $button") { picker() }
            if (!accept) back() else {
                val short=filename.substringBeforeLast(".")
                fun match()=test.nodes().firstOrNull {
                    it.isVisibleToUser && it.isEnabled &&
                    (it.text?.toString() in listOf(filename,short) ||
                        it.contentDescription?.toString()?.startsWith(filename)==true)
                }
                SystemClock.sleep(600)
                if (match()==null) {
                    val nav=listOf("Show roots","Show locations","显示根目录","显示位置","显示导航抽屉")
                        .firstOrNull(::visible)
                    if(nav!=null) {
                        press(nav)
                        val downloads=listOf("Downloads","Download","下载","下载内容").firstOrNull(::visible)
                        if(downloads!=null) press(downloads) else back()
                    }
                }
                await("owned fixture in system picker",20_000) { picker() && match()!=null }
                val bounds=Rect().also(checkNotNull(match())::getBoundsInScreen)
                check(!bounds.isEmpty)
                test.tap(bounds.exactCenterX(),bounds.exactCenterY())
            }
            await("returned from picker",25_000) {
                test.uiAutomation.rootInActiveWindow?.packageName==test.targetContext.packageName
            }
            completion(filename)
            checkpoint("系统文档/$button", if (accept) "selected our $extension fixture" else "cancel left records intact")
        }
    }

    private fun resources() {
        val library=com.blockcolc.preview.resources.NativeResourceController.get(test.targetContext)
        press("方块材质包");show("方块钟原创材质")
        await("resource library ready") { library.snapshot().ready && !library.snapshot().busy }
        val before=checkNotNull(library.snapshot().metadata)
        check(before.items.isEmpty()) { "Use an empty disposable pack library" }
        val pack=ImmersiveOwnedDocuments.pack()
        document("导入材质包","zip","application/zip",pack,false) {
            check(library.snapshot().metadata?.revision==before.revision)
        }
        document("导入材质包","zip","application/zip",byteArrayOf(1,2,3)) {
            await("invalid zip refused") { library.snapshot().error!=null && !library.snapshot().busy }
            check(library.snapshot().metadata?.items?.isEmpty()==true)
        }
        document("导入材质包","zip","application/zip",pack) {
            await("archive indexed",45_000) { !library.snapshot().busy && library.snapshot().metadata?.items?.size==1 }
        }
        val item=checkNotNull(library.snapshot().metadata).items.single()
        check(item.textures==1 && library.snapshot().metadata?.activeId==item.id)
        press("设为基础")
        await("same layer eligible as base") { library.snapshot().metadata?.baseId==item.id }
        proof("zip")
        press("取消基础")
        await("released base only") { library.snapshot().metadata?.let { it.baseId==null && it.activeId==item.id }==true }
        press("方块钟原创材质")
        await("original restored") { library.snapshot().metadata?.activeId==null && !library.snapshot().busy }
        press("删除资源包");show("删除这个资源包？");back()
        check(library.snapshot().metadata?.items?.single()?.id==item.id)
        press("删除资源包");show("删除这个资源包？");press("删除资源包")
        await("pack removed") { library.snapshot().metadata?.items?.isEmpty()==true && !library.snapshot().busy }
        checkpoint("材质包","one original texture; select, base, release, original, cancel and remove")
    }

    private fun importedAudio() {
        val library=com.blockcolc.audio.NativeAudioController.get(test.targetContext)
        press("白噪音")
        choose("白噪音","自然白噪音") { it.ambience.enabled }
        check(library.snapshot().items.isEmpty()) { "Use an empty disposable audio library" }
        val old=disk().ambience.primary
        document("导入音频","wav","audio/wav",byteArrayOf(1,2,3)) {
            await("malformed audio refused") { !library.snapshot().busy && library.snapshot().error!=null }
            check(library.snapshot().items.isEmpty() && disk().ambience.primary==old)
        }
        document("导入音频","wav","audio/wav",ImmersiveOwnedDocuments.wav()) {
            await("audio copied and selected",35_000) {
                library.snapshot().items.singleOrNull()?.let { it.durationMs in 2990L..3010L && disk().ambience.primary==it.id }==true
            }
        }
        val selected=library.snapshot().items.single()
        proof("wav")
        press("删除音频："+selected.name);show("删除音频");back()
        check(library.snapshot().items.single()==selected)
        press("删除音频："+selected.name);show("删除音频");press("删除")
        await("selected track disabled before removing its file") {
            library.snapshot().items.isEmpty() && !disk().ambience.enabled && disk().ambience.primary=="forest-birds"
        }
        checkpoint("白噪音导入","3s WAV imported and selected, removal disabled playback and restored default id")
    }

    private fun blueprints() {
        val importer=com.blockcolc.preview.blueprints.NativeBlueprintImport.get(test.targetContext)
        val original=readWorldWorkspace(test).domain.sha256
        press("蓝图库");show("自添加图纸")
        val source=ImmersiveOwnedDocuments.blueprint()
        fun chooseDocument()=document("导入 .litematic","litematic","application/octet-stream",source) {
            show("保存到建筑蓝图库")
            check(test.worldUi { importer.snapshot().candidate?.preview?.nonAirBlocks }?.toLong()==8L)
        }
        document("导入 .litematic","litematic","application/octet-stream",byteArrayOf(1,2,3)) {
            await("malformed blueprint refused") { test.worldUi { importer.snapshot().error!=null } }
            check(readWorldWorkspace(test).domain.sha256==original)
        }
        chooseDocument()
        press("每日奖励装饰")
        show("加入每日奖励装饰池")
        back()
        await("blueprint cancelled") { test.worldUi { importer.snapshot().candidate==null } }
        check(readWorldWorkspace(test).domain.sha256==original)
        chooseDocument()
        proof("blueprint")
        press("保存到建筑蓝图库")
        await("one building blueprint",25_000) {
            latest.blueprints.items.count { it.category=="user" }==1 && readWorldWorkspace(test).domain.sha256!=original
        }
        press("自添加图纸")
        val item=latest.blueprints.items.single { it.category=="user" }
        show(item.displayName)
        press("重命名");show("保存蓝图名称")
        test.setText("蓝图名称","BCW Glass")
        press("保存蓝图名称")
        await("renamed saved building") { latest.blueprints.items.any { it.id==item.id && it.displayName=="BCW Glass" } }
        press("删除蓝图");show("从蓝图库删除？");back()
        check(latest.blueprints.items.any { it.id==item.id })
        press("删除蓝图");show("从蓝图库删除？");press("删除蓝图")
        await("blueprint deleted") { latest.blueprints.items.none { it.id==item.id } && !latest.busy }
        checkpoint("导入图纸","signed-axis 2×2×2 preview; cancel decoration, save building, rename, cancel and delete")
    }

    private fun restore() {
        val initial = readWorldWorkspace(test)
        val file=File.createTempFile("bcw-portable-", ".json", test.targetContext.cacheDir)
        val uri=android.net.Uri.fromFile(file)
        try {
            runtime.export(uri)
            await("export receipt") { file.length()>2 && latest.message=="备份已导出" && !latest.busy }
            val exported=com.blockcolc.storage.BackupCodec.read(file.readBytes())
            check(exported.domain.sha256==initial.domain.sha256)
            choose("主题","深色") { it.themeMode=="dark" }
            press("周三")
            await("distinct state before restore") {
                !latest.busy && readWorldWorkspace(test).domain.sha256!=initial.domain.sha256
            }
            val changed=readWorldWorkspace(test)
            runtime.import(uri);show("确认恢复")
            proof("restore-import")
            press("确认恢复")
            await("preferences and domain restored",50_000) {
                latest.importSummary==null && !latest.busy && disk().themeMode=="light" &&
                    readWorldWorkspace(test).domain.sha256==initial.domain.sha256
            }
            checkpoint("导入备份","domain and light theme restored from exported file")
            if (test.find("搜索设置")==null) {
                await("new workspace",60_000) {
                    evidence.targetFor("overview/open")!=null || evidence.targetFor("nav/settings")!=null ||
                        test.find("搜索设置")!=null
                }
                if (test.find("搜索设置")==null) {
                    if(evidence.targetFor("nav/settings")==null)physical("overview/open")
                    physical("nav/settings")
                }
            }
            press("本地备份");press("操作回滚")
            await("before import rollback",25_000) { latest.backupListingReady && latest.roots.any { it.reason=="before-import" } }
            val rollback=latest.roots.first { it.reason=="before-import" }
            press(rollback.date ?: rollback.id)
            show("确认恢复");back()
            check(readWorldWorkspace(test).domain.sha256==initial.domain.sha256)
            press(rollback.date ?: rollback.id)
            // The sheet title is also 确认恢复. Locate the visible action below
            // the disclaimer, rather than dispatching a click to that title.
            val warning=Rect().also(show("恢复将替换当前记录，并保留操作回滚点。旧计划不会自动续轮。")::getBoundsInScreen)
            var bottomButton: Rect? = null
            await("enabled confirm button") {
                bottomButton=test.nodes().filter { node ->
                    node.isVisibleToUser && node.isEnabled &&
                        (node.text?.toString()=="确认恢复" || node.contentDescription?.toString()=="确认恢复")
                }.map { node -> Rect().also(node::getBoundsInScreen) }
                    .firstOrNull { it.top > warning.bottom && !it.isEmpty }
                bottomButton!=null && !latest.busy
            }
            val button=checkNotNull(bottomButton)
            proof("rollback-action")
            test.tap(button.exactCenterX(),button.exactCenterY())
            await("rollback",50_000) {
                !latest.busy && disk().themeMode=="dark" && readWorldWorkspace(test).domain.sha256==changed.domain.sha256
            }
            checkpoint("操作回滚","cancel changed nothing; confirmed rollback restored revised day and dark theme")
        } finally {file.delete()}
    }

    private fun files() {
        press("登录或创建账户");show("登录并同步");show("云服务条款与隐私说明")
        press("云服务条款与隐私说明");proof("offline-policy");back()
        show("登录并同步");back()
        checkpoint("账户与云同步", "offline policy and login form, no account submitted")
        press("本地备份")
        openPopup("导入与导出","导出 JSON")
        show("导入备份");proof("files")
        closePopup("导出 JSON")
        for (key in listOf("操作回滚", "每日合并备份")) {
            press(key)
            await("backup list loaded", 25_000) { latest.backupListingReady }
            val entries = latest.roots.filter { (it.kind == "daily") == (key == "每日合并备份") }
            if (entries.isEmpty()) show("暂无可恢复备份")
            else show(entries.first().let { it.date ?: it.id })
            checkpoint(key, "visible list: " + entries.size)
            press(key)
        }
        openPopup("每日合并备份说明","每日合并备份")
        back()
    }
    private fun selected(label: String): Boolean {
        var n: AccessibilityNodeInfo? = test.find(label)
        while (n != null) {
            if (n.isSelected) return true
            n = n.parent
        }
        return false
    }
    private fun advanced() {
        press("画面调试");show("指定时间")
        val before = readWorldWorkspace(test).domain.sha256
        for (label in listOf("晴","多云","小雨","雷雨","雪","雾","正常天气","春","夏","秋","冬","随日期")) {
            press(label)
            await("transient environment / $label") { selected(label) }
            checkpoint("画面调试", label)
        }
        press("指定时间");show("指定时间");press("指定时间")
        press("腐败");slider("世界调试腐败程度",.75f)
        press("腐败")
        for (label in listOf("播放落成彩纸","播放目标彩纸","播放成就礼花")) {
            val version = runtime.celebrations.version
            press(label)
            await("preview / $label") { runtime.celebrations.version > version }
            checkpoint("预览", label)
        }
        press("画面调试")
        check(readWorldWorkspace(test).domain.sha256 == before)
        checkpoint("画面调试", "time, decay, slider")
        toggle("自动检查并下载更新") { it.autoCheckUpdates }
        for (label in listOf("Beta", "Iris Rendering", "正式版")) {
            press(label)
            await("update feed / $label") { selected(label) }
            checkpoint("更新渠道", label)
        }
        press("关于");press("项目许可 · Apache-2.0");show("返回关于")
        back();show("项目许可 · Apache-2.0");back()
        checkpoint("关于", "project licence and return")
        press("新手教程")
        show("首次使用");show("下一页")
        await("tutorial replaced settings") { !visible("搜索设置") && visible("新手教程") }
        proof("tutorial")
        checkpoint("新手教程", "opened")
    }
    private fun catalog() {
        val names = mapOf("账户与云同步" to "登录或创建账户", "休息时长" to "休息时长（分钟）")
        for (item in SettingsCatalog.entries) {
            if (item.id == "每日合并备份") press("本地备份")
            val label = names[item.id] ?: item.title
            check(show(label).isVisibleToUser)
            checkpoint("设置目录/" + item.group, item.id)
        }
    }

    private fun lens() {
        val samples=JSONArray()
        fun read() = checkNotNull(readWorldFrame(test))
        fun measure(action:String, expected:String) {
            await("ready lens input $action",90_000) {
                evidence.worldInputReady() && evidence.targetFor(action)!=null && worldTravelSettled(read())
            }
            val target=checkNotNull(evidence.targetFor(action))
            val initial=read()
            val mark=SystemClock.elapsedRealtimeNanos()
            test.tap(target.x,target.y)
            val lifted=SystemClock.elapsedRealtimeNanos()
            var started:Long?=null
            var moving=false
            var count=0
            var gap=0L
            var previous=lifted
            var last=initial
            while (SystemClock.elapsedRealtimeNanos()-mark<15_000_000_000L) {
                last=read()
                val now=SystemClock.elapsedRealtimeNanos()
                gap=maxOf(gap,now-previous);previous=now
                count++
                val changed=last.optLong("frames")>initial.optLong("frames")
                val transitioning=last.optJSONObject("navigation")?.optBoolean("transitionActive")==true
                if (changed && transitioning && started==null) started=now
                moving=moving||transitioning
                if (changed && last.optString("interfaceShot")==expected && worldTravelSettled(last) &&
                    (moving || latest.preferences.reduceMotion)) break
                SystemClock.sleep(16)
            }
            check(!last.optBoolean("failed") && last.optString("interfaceShot")==expected && worldTravelSettled(last))
            check(moving || latest.preferences.reduceMotion) { "No measured motion / $action" }
            val record=JSONObject().put("action",action).put("destination",expected).put("polls",count)
                .put("from",initial.optString("interfaceShot")).put("downToSettledMs",(previous-mark)/1e6)
                .put("upToSettledMs",(previous-lifted)/1e6).put("maxPollGapMs",gap/1e6)
                .put("firstMotionToSettledMs",started?.let { (previous-it)/1e6 })
                .put("frames",last.optLong("frames")-initial.optLong("frames"))
                .put("before",shotReceipt(initial)).put("after",shotReceipt(last))
            samples.put(record)
            evidence.observation("lens-"+samples.length(),record)
            checkpoint("镜头/"+expected,record.getDouble("downToSettledMs").toString())
            SystemClock.sleep(300)
        }
        repeat(3) {
            measure("overview/open","OVERVIEW")
            measure("overview/back","QUICK")
        }
        measure("time/arm","ARMED")
        measure("timer/start","FOCUS")
        check(latest.phase=="FOCUS" && readWorldWorkspace(test).domain.activeFocusSession()!=null)
        File(out.parentFile,"bcw-$suite-measures.json").writeText(samples.toString(2))
    }

    @Suppress("DEPRECATION")
    private fun panes() {
        val initialRotation = test.activity.windowManager.defaultDisplay.rotation
        val automatic = android.provider.Settings.System.getInt(test.targetContext.contentResolver,
            android.provider.Settings.System.ACCELEROMETER_ROTATION,0)==1
        val originalActivity = test.activity
        fun rotate(n:Int) {
            check(test.uiAutomation.setRotation(n))
            await("panel rotation $n") {
                val config=test.activity.resources.configuration
                (config.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE)==(n==1 || n==3)
            }
            check(test.activity===originalActivity)
            // WindowManager's rotation animation outlives the orientation callback.
            // Capture stable, unrotated pixels, not the interim compositor transform.
            SystemClock.sleep(1200)
        }
        fun inspect(label:String, proofName:String) {
            val r=Rect().also(show(label)::getBoundsInScreen)
            val close=Rect().also(show("返回")::getBoundsInScreen)
            check(!r.isEmpty && !close.isEmpty && r.left>=0 && r.top>=0 && close.top>=0 &&
                r.right<=metrics.widthPixels && r.bottom<=metrics.heightPixels && close.right<=metrics.widthPixels)
            await("world remains live") { noFrost() && readWorldFrame(test)?.optBoolean("active")==true }
            proof(proofName)
            checkpoint("横竖悬浮/"+label,proofName+" close:"+close.flattenToString()+" text:"+r.flattenToString())
        }
        try {
            rotate(0)
            physical("open/plan")
            press("按结束时间");check(!visible("计划轮数"))
            rotate(1);inspect("按结束时间","plan-landscape")
            check(!visible("计划轮数"))
            rotate(0);inspect("按结束时间","plan-portrait")
            check(!visible("计划轮数"))
            press("返回")
            await("closed-no-start") { !visible("按结束时间") && latest.planId==null }
            physical("time/arm");physical("timer/start")
            await("active focus") { latest.phase=="FOCUS" }
            val fingerprint=readWorldWorkspace(test)
            physical("open/end");press("中断本轮")
            rotate(1)
            val original=Rect().also(show("其他")::getBoundsInScreen)
            val scrollable=test.nodes().firstOrNull { it.isScrollable && it.isVisibleToUser &&
                Rect().also(it::getBoundsInScreen).contains(original.centerX(),original.centerY()) }
            scrollable?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            SystemClock.sleep(600)
            val last=Rect().also(show("其他")::getBoundsInScreen)
            check(last.height() >= (16 * metrics.density).toInt()) { "Last option clipped: $last" }
            inspect("其他","reasons-landscape")
            test.tap(last.exactCenterX(),last.exactCenterY())
            show("确认");back();show("离开原因")
            rotate(0);inspect("外部打扰","reasons-portrait")
            val restored=readWorldWorkspace(test)
            check(restored.recovery.plan==fingerprint.recovery.plan && restored.domain.sha256==fingerprint.domain.sha256)
            checkpoint("横竖悬浮","preserved draft mode, focus history, plan and deadline")
        } finally {
            check(test.uiAutomation.setRotation(if(automatic)android.app.UiAutomation.ROTATION_UNFREEZE else initialRotation))
        }
    }
    private fun early() {
        physical("time/arm");physical("timer/start")
        await("early start") { latest.phase=="FOCUS" }
        physical("open/end");press("提前完成本轮")
        show("将当前小任务标为完成，并结束本轮计划？")
        proof("consequence")
        press("确认")
        await("typed completion",40_000) { latest.planId==null && !latest.busy }
        val doc=readWorldWorkspace(test).domain.json()
        val rows=doc.getJSONArray("focusHistory")
        check(rows.length()==1 && rows.getJSONObject(0).getString("status")=="completed-early")
        val reports=doc.getJSONArray("progressReports")
        check(reports.length()==1 && reports.getJSONObject(0).getInt("progressBasisPoints")==10_000)
        checkpoint("提前完成", "one early-finish session, one 100% report")
    }

    private fun preparedCancel() {
        val original = readWorldWorkspace(test)
        check(original.recovery.plan?.id=="cancel-test")
        physical("cancel/prepared");show("确认")
        back()
        check(readWorldWorkspace(test).recovery.plan==original.recovery.plan)
        physical("cancel/prepared");press("确认")
        await("prepared plan cancelled") { latest.planId==null && !latest.busy }
        val after=readWorldWorkspace(test)
        check(after.recovery.plan==null && after.domain.sha256==original.domain.sha256)
        checkpoint("取消待启动计划", "cancel prompt, Back, confirm: no fabricated history")
    }

    private fun automatic(auto: Boolean) {
        evidence.tap(readyStart(evidence))
        await("live habit") { latest.phase=="FOCUS" }
        val first=readWorldWorkspace(test)
        val session=checkNotNull(first.domain.activeFocusSession()).getString("id")
        check((first.recovery.automatic!=null)==auto)
        // A confirmation from the first focus must not control its rest or
        // interrupt the second focus, even when automatic start is enabled.
        physical("open/end");press("中断本轮");press("疲劳");show("确认")
        deadlineTransition(test,evidence,"focus","rest") {
            latest.phase=="REST" && !visible("确认") && evidence.targetFor("open/end")!=null
        }
        val rest=readWorldWorkspace(test)
        check(rest.domain.activeFocusSession()==null && rest.recovery.plan?.completedSessionIds==listOf(session))
        checkpoint("焦点过期","prior interruption closed on transition to rest")
        physical("open/end");press("结束休息");show("确认")
        if (auto) {
            deadlineTransition(test,evidence,"rest","auto") {
                latest.phase=="FOCUS" && !visible("确认") && evidence.targetFor("open/end")!=null
            }
        } else {
            press("确认")
            await("waiting after ending break",35_000) {
                latest.timer?.surface==com.blockcolc.presentation.TimerSurface.WAITING
            }
            check(readWorldWorkspace(test).domain.activeFocusSession()==null)
            evidence.tap(readyStart(evidence))
        }
        await("second distinct session",18_000) {
            latest.phase=="FOCUS" && readWorldWorkspace(test).domain.activeFocusSession()?.let { it.getString("id")!=session } == true
        }
        checkpoint("连续专注",if(auto)"automatic after rest" else "manually ended rest; waited for user start")
        physical("open/end");press("取消整个计划");press("其他");show("确认")
        proof("retain")
        press("确认")
        await("cancel remaining habit plan") { latest.planId==null && !latest.busy }
        val after=readWorldWorkspace(test)
        val rows=after.domain.json().getJSONArray("focusHistory")
        check(after.recovery.automatic==null && rows.length()==2 &&
            rows.getJSONObject(0).getString("id")==session && rows.getJSONObject(0).getString("status")=="completed" &&
            rows.getJSONObject(1).getString("status")=="interrupted" && rows.getJSONObject(1).getString("interruptionCategory")=="other")
        checkpoint("取消整个计划","completed round retained; current interrupted once; continuation revoked")
    }

    private fun overtime(long: Boolean) {
        evidence.tap(readyStart(evidence))
        await("extension start") { latest.phase=="FOCUS" }
        val first = readWorldWorkspace(test).recovery.plan
        check(first?.extendAfterPlan==true)
        physical("open/end");press("提前完成本轮");show("确认")
        deadlineTransition(test,evidence,"scheduled","extension") {
            latest.timer?.extensionStartedAt!=null && !visible("确认") && evidence.targetFor("open/end")!=null
        }
        val facts=readWorldWorkspace(test).domain
        val current=checkNotNull(facts.activeFocusSession())
        val start=com.blockcolc.domain.DomainTime.millis(current.getString("startedAt"))
        val duration=current.getLong("plannedDurationMs")
        check(facts.json().getJSONArray("focusHistory").length()==1)
        physical("open/end");show("完成加时")
        check(!visible("中断本轮") && !visible("取消整个计划") && noFrost())
        proof("extension")
        press("完成加时");show("确认")
        if (long) {
            val until = start+(duration+1)/2+1800-System.currentTimeMillis()
            if (until>0) SystemClock.sleep(until)
        }
        check((System.currentTimeMillis()-start >= (duration+1)/2)==long)
        press("确认")
        await("finish extension",35_000) { latest.planId==null && !latest.busy }
        val saved=readWorldWorkspace(test)
        val rows=saved.domain.json().getJSONArray("focusHistory")
        check(rows.length()==2 && saved.domain.activeFocusSession()==null)
        check(rows.getJSONObject(0).getString("status")=="completed")
        val tail=rows.getJSONObject(1)
        check(tail.getString("id")==current.getString("id"))
        check(tail.getString("status")==if(long)"completed" else "interrupted")
        checkpoint("完成加时",tail.getString("status")+"; checked half-round threshold")
    }

    private fun controls() {
        physical("open/plan");show("确认计划")
        check(noFrost())
        proof("quick")
        press("按结束时间")
        await("end picker") { !visible("计划轮数") }
        press("固定轮次");show("计划轮数")
        back()
        check(latest.planId == null)
        physical("time/arm")
        physical("timer/start")
        await("running") { latest.phase == "FOCUS" && latest.planId != null }
        val deadline = latest.timer!!.deadline
        val session = readWorldWorkspace(test).domain.activeFocusSession()!!.getString("id")
        physical("open/end")
        show("提前完成本轮")
        await("native end, no page glass") { noFrost() }
        proof("focus-controls")
        press("中断本轮")
        show("离开原因");show("外部打扰");show("其他");check(!visible("下一处"))
        await("native reasons, no page glass") { noFrost() }
        proof("reasons")
        press("外部打扰")
        show("确认");show("取消")
        proof("confirm")
        press("取消")
        show("离开原因")
        check(latest.timer?.deadline == deadline && readWorldWorkspace(test).domain.activeFocusSession()?.getString("id") == session)
        checkpoint("专注操作", "quick plan; arm; interrupt, reason, cancel kept session and deadline")
        press("疲劳");show("确认");back();show("离开原因")
        check(latest.timer?.deadline == deadline && readWorldWorkspace(test).domain.activeFocusSession()?.getString("id") == session)
        press("任务受阻");press("确认")
        await("confirmed interruption after system back", 30_000) {
            !latest.busy && readWorldWorkspace(test).domain.activeFocusSession() == null
        }
        val rows = readWorldWorkspace(test).domain.json().getJSONArray("focusHistory")
        check(rows.length()==1)
        val history = rows.getJSONObject(0)
        check(history.getString("id")==session && history.getString("status")=="interrupted" &&
            history.getString("interruptionCategory")=="task-blocked")
        checkpoint("专注中断", "system Back and reselect, single DB entry with second reason")
    }
    private fun tasks() {
        if (latest.preferences.interfaceStyle == "classic") press("任务")
        else { physical("overview/open"); physical("nav/tasks") }
        show("聚落规划")
        if (latest.activeProject != "work") {
            press("下一个任务")
            await("active project changed") { latest.activeProject == "work" && !latest.busy }
        }
        show("写作工程")
    }
    private fun structure() {
        tasks()
        fun tasksNow() = latest.projects.single { it.id == "work" }.tasks.map { it.title }
        check(tasksNow() == listOf("第一章"))
        val original = latest.revision
        press("编辑施工清单")
        press("新增小任务")
        test.setText("名称","第二章")
        press("保存")
        await("task appended") { tasksNow() == listOf("第一章","第二章") && !latest.busy }
        checkpoint("建筑结构", "append subtask")
        press("下移")
        await("reordered") { tasksNow() == listOf("第二章","第一章") && !latest.busy }
        press("重命名")
        test.setText("名称","序章")
        press("保存")
        await("renamed") { tasksNow() == listOf("序章","第一章") && !latest.busy }
        proof("structure")
        checkpoint("建筑结构", "reorder and rename")
        press("删除小任务")
        await("restored") { tasksNow() == listOf("第一章") && !latest.busy }
        val saved = readWorldWorkspace(test)
        check(saved.token.revision > original)
        val before = saved.domain.sha256
        press("删除当前任务")
        show("确认删除")
        back()
        show("结束编辑施工清单")
        check(readWorldWorkspace(test).domain.sha256 == before)
        checkpoint("建筑结构", "remove added subtask, destructive project action cancelled")
        press("结束编辑施工清单")
        press("下一个任务")
        await("habit") { latest.activeProject == "habit" && !latest.busy }
        show("习惯周期")
        check(!visible("新增小任务"))
        checkpoint("建筑结构", "habit cycle; regular-only add hidden")
    }

    private fun locked() {
        tasks()
        await("recorded project locked") {
            latest.workspace?.projects?.single { it.id == "work" }?.structureLocked == true
        }
        val before = readWorldWorkspace(test).domain.json()
        val work = before.getJSONArray("projects").let { a -> List(a.length()) { a.getJSONObject(it) } }
            .single { it.getString("id") == "work" }
        check(work.getBoolean("subtaskStructureLocked"))
        press("编辑施工清单")
        show("重命名")
        check(!visible("新增小任务") && !visible("删除小任务"))
        proof("locked")
        press("重命名")
        test.setText("名称","第一章修订")
        press("保存")
        await("rename without changing progress") {
            latest.projects.single { it.id == "work" }.tasks.single().let {
                it.title == "第一章修订" && it.progress == 2500
            } && !latest.busy
        }
        check(readWorldWorkspace(test).domain.json().getJSONArray("progressReports").toString() ==
            before.getJSONArray("progressReports").toString())
        checkpoint("锁定建筑", "25%; no add/delete, rename preserved progress and reports")
    }
    private fun completion() {
        evidence.tap(readyStart(evidence))
        await("live focus") { latest.phase == "FOCUS" }
        val before = readWorldWorkspace(test)
        check(before.recovery.plan?.projectId == "work")
        deadlineTransition(test, evidence, "focus", "report") { visible("完成小任务") && latest.phase == "REPORT" }
        press("完成小任务")
        await("building completed", 40_000) {
            latest.planId == null && !latest.busy && latest.projects.any { it.id=="work" && it.status=="monument" }
        }
        val saved = readWorldWorkspace(test).domain
        val world = saved.json()
        val projects = world.getJSONArray("projects")
        val work = List(projects.length()) { projects.getJSONObject(it) }.single { it.getString("id")=="work" }
        check(work.getString("status")=="monument" && work.getBoolean("subtaskStructureLocked"))
        check(world.getJSONArray("focusHistory").length()==1 &&
            world.getJSONArray("progressReports").getJSONObject(0).getInt("progressBasisPoints")==10000)
        proof("monument")
        test.stopActivity()
        test.launch()
        await("resumed after completion",90_000) {
            latest.ready && evidence.worldInputReady() && readWorldFrame(test)?.let(::worldTravelSettled)==true
        }
        check(readWorldWorkspace(test).domain.sha256==saved.sha256)
        checkpoint("建筑竣工", "one live round reached 100%; monument persisted across reopen")
    }
    private fun cycle() {
        press("任务")
        show("选择下一栋建筑")
        val previous = readWorldWorkspace(test).domain.json()
        check(previous.getJSONArray("habitBuildings").length()==1)
        val report = previous.getJSONArray("habitBuildings").getJSONObject(0)
        check(report.getJSONArray("focusSessionIds").length()==10)
        press("选择下一栋建筑")
        show("选择建筑蓝图")
        val target = "builtin-small-workshop"
        val item = latest.blueprints.items.first { it.id==target }
        val label = latest.uiResources?.text("zh-CN", item.displayName) ?: item.displayName
        if (!visible(label)) press("村史第一卷")
        press(label)
        press("自动选址")
        show("在这里建造")
        press("旋转 90°")
        proof("cycle-placement")
        back()
        show("确认选择")
        check(readWorldWorkspace(test).domain.json().getJSONArray("habitBuildings").length()==1)
        press("确认选择")
        await("cycle 2", 40_000) {
            latest.workspace?.projects?.single { it.id == "habit" }?.let { it.habitCycle==2 && !it.awaitingBuilding } == true &&
                !latest.busy
        }
        val after = readWorldWorkspace(test).domain.json()
        val rows = after.getJSONArray("projects")
        val habit = List(rows.length()) { rows.getJSONObject(it) }.single { it.getString("id")=="habit" }
        check(habit.getString("blueprintId")==target)
        check(after.getJSONArray("habitBuildings").toString()==previous.getJSONArray("habitBuildings").toString())
        check(habit.getJSONObject("habit").getJSONArray("completedFocusSessionIds").length()==0)
        checkpoint("习惯建筑", "10 completed session fixture; site cancellation, second blueprint and sealed first cycle")
    }
    private fun constructionMenu() {
        physical("overview/open");physical("nav/tasks")
        press("施工清单");press("写作工程")
        press("施工清单")
        await("subtasks anchored") { visible("第一章") && visible("新增小任务") && noFrost() }
        proof("subtasks")
        press("第一章")
        await("task actions anchored") { visible("重命名小任务") && visible("删除小任务") && noFrost() }
        val before = readWorldWorkspace(test).domain.sha256
        press("删除小任务")
        show("确认")
        await("destructive confirmation on protected page") { !noFrost() }
        press("取消")
        await("task restored") { visible("重命名小任务") && noFrost() }
        check(readWorldWorkspace(test).domain.sha256==before)
        checkpoint("世界施工菜单", "compact actions anchored; guarded delete cancelled")
        back();show("第一章");show("新增小任务")
        press("第一章");press("删除小任务");show("确认");back()
        show("重命名小任务");back();show("第一章")
        check(readWorldWorkspace(test).domain.sha256==before)
        press("新增小任务")
        // The header and input have the same visible name. Only edit the
        // accessible text field actually focused by the production editor.
        await("new subtask editor") { test.nodes().any { it.isEditable && it.isVisibleToUser && it.isFocused } }
        val editor = test.nodes().single { it.isEditable && it.isVisibleToUser && it.isFocused }
        val value = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"第二章")
        }
        check(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value))
        await("new subtask draft") { test.nodes().any { it.isEditable && it.text?.toString()=="第二章" } }
        test.worldUi {
            test.targetContext.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(
                test.activity.window.decorView.windowToken, 0)
        }
        press("保存")
        await("second task committed") {
            latest.projects.single { it.id=="work" }.tasks.map { it.title }==listOf("第一章","第二章")
        }
        checkpoint("世界施工菜单", "added subtask through native editor")
    }
    private fun planning() {
        tasks()
        fun plan() = readWorldWorkspace(test).domain.json().getJSONObject("worldSettings").optJSONObject("villagePlan")
        fun planner() {
            press("聚落规划")
            show("旋转 90°")
            show("下一栋")
        }
        fun save(button: String, label: String, valid: (JSONObject?) -> Boolean) {
            val version = latest.revision
            press(button)
            await(button, 40_000) { latest.revision > version && !latest.busy && !visible(button) }
            val saved = plan()
            check(valid(saved)) { "Unexpected village after $button: $saved" }
            checkpoint("聚落规划/$label", saved?.toString() ?: "automatic")
        }
        fun mapTap(x: Float,y: Float) {
            val node = test.nodes().first { it.isVisibleToUser && it.contentDescription?.startsWith("选址地图") == true }
            val bounds = Rect().also(node::getBoundsInScreen)
            test.tap(bounds.left + bounds.width()*x, bounds.top + bounds.height()*y)
            SystemClock.sleep(650)
        }
        check(plan()==null)
        planner()
        press("下一栋");press("上一栋")
        press("放大地图");press("缩小地图")
        press("旋转 90°")
        proof("rotated")
        back()
        await("unsaved draft dismissed") { !visible("旋转 90°") }
        check(plan()==null)
        checkpoint("聚落规划/定位与旋转", "next, previous, zoom, unsaved draft discarded")
        planner()
        press("旋转 90°")
        save("移动到这里", "旋转") {
            it?.getJSONArray("sites")?.let { sites ->
                sites.length()==1 && sites.getJSONObject(0).getJSONObject("site").getInt("turns")==1
            } == true
        }
        planner()
        press("道路")
        mapTap(.5f,.5f)
        show("位置被占用，请留出道路")
        val fixed = checkNotNull(plan()).toString()
        press("调整道路")
        check(checkNotNull(plan()).toString()==fixed && visible("位置被占用，请留出道路"))
        checkpoint("聚落规划/拒绝重叠", "junction inside a building refused")
        mapTap(.88f,.16f)
        save("调整道路","汇合点") { it?.optJSONObject("plaza") != null }
        planner()
        press("预留地")
        for (option in listOf("普通任务","不限","习惯任务","49×49","33×33","21×21","13×13")) {
            press(option)
            await("lot option $option") { selected(option) }
        }
        proof("reservation")
        save("预留这块地","习惯预留地") {
            it?.optJSONArray("lots")?.optJSONObject(0)?.let { lot -> lot.getString("kind")=="habit" && lot.getInt("size")==13 } == true
        }
        planner()
        press("道路")
        save("自动连接","自动连接") { it?.isNull("plaza")==true && it.getJSONArray("lots").length()==1 }
        planner()
        save("自动选址","自动选址") { it?.getJSONArray("sites")?.length()==0 && it.getJSONArray("lots").length()==1 }
        planner()
        press("预留地");press("预留地 1 · 13×13")
        save("解除预留","移除最后的预留地") { it == null || it.getJSONArray("lots").length()==0 }
    }
}
