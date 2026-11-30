package com.blockcolc.preview

import android.app.KeyguardManager
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONObject
import java.io.File

internal fun checkWorldLifecycle(test: ImmersivePageInstrumentation) {
    val ctx = test.targetContext
    val power = ctx.getSystemService(PowerManager::class.java)
    val keyguard = ctx.getSystemService(KeyguardManager::class.java)
    check(!keyguard.isDeviceSecure) { "Use a dedicated test device with an unsecured lock screen" }
    fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        test.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
    fun await(label: String, timeout: Long = 20_000L, matches: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!matches()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $label" }
            SystemClock.sleep(120)
        }
    }
    fun frame() = checkNotNull(readWorldFrame(test)) { "Missing world view" }
    await("first displayed native world",180_000) { readWorldFrame(test)?.optLong("gpuReadyFrames", 0L)?.let { it > 0 } == true }
    val receipt = JSONObject()
    fun verifyPaused(name: String) {
        await("$name pause") { !frame().getBoolean("active") }
        val first = frame()
        SystemClock.sleep(1400)
        val last = frame()
        check(first.getLong("frames") == last.getLong("frames") && !last.getBoolean("frameRequested")) {
            "$name kept submitting frames: ${first.getLong("frames")} -> ${last.getLong("frames")}"
        }
        check(first.getLong("environmentUpdates") == last.getLong("environmentUpdates")) { "$name kept sampling atmosphere" }
        receipt.put(name, JSONObject().put("submittedBefore", first.getLong("frames"))
            .put("submittedAfter", last.getLong("frames")).put("sampleMs", 1400))
    }
    fun bringBack() {
        ctx.startActivity(checkNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("resumed world") { readWorldFrame(test)?.let { it.getBoolean("active") && it.getBoolean("swapReady") } == true }
    }
    fun rotate(label: String) {
        val before = frame()
        val metrics = ctx.resources.displayMetrics
        val wide = metrics.widthPixels > metrics.heightPixels
        val x = (metrics.widthPixels * .26).toInt()
        val y = (metrics.heightPixels * if(wide) .45 else .25).toInt()
        shell("input touchscreen swipe $x $y ${x + (metrics.widthPixels*.12).toInt()} $y 360")
        await("$label manual orbit") {
            val now = frame()
            now.getLong("frames") > before.getLong("frames") &&
                kotlin.math.abs(now.getJSONObject("camera").getDouble("azimuth") - before.getJSONObject("camera").getDouble("azimuth")) > .015
        }
        receipt.put(label, frame().getJSONObject("camera"))
    }
    fun verifyStill(label: String) {
        await("$label applied") { !frame().getBoolean("sceneMotionEnabled") }
        val before = frame().getDouble("sceneSeconds")
        SystemClock.sleep(1200)
        val after = frame().getDouble("sceneSeconds")
        check(before == after) { "$label still advanced the scene clock: $before -> $after" }
        receipt.put(label, JSONObject().put("secondsBefore",before).put("secondsAfter",after))
    }
    val runtime = PreviewRuntime.get(ctx)
    val prefs = runtime.latest.preferences
    val originalSaver = power.isPowerSaveMode
    var unpluggedByTest = false
    var sleepingByTest = false
    try {
        shell("input keyevent KEYCODE_HOME")
        verifyPaused("background")
        bringBack()
        rotate("afterBackground")
        sleepingByTest = true
        shell("input keyevent KEYCODE_SLEEP")
        await("display off") { !power.isInteractive }
        verifyPaused("screenOff")
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        sleepingByTest = false
        bringBack()
        rotate("afterWake")
        runtime.updatePreferences { it.copy(reduceMotion = true) }
        verifyStill("reduceMotion")
        runtime.updatePreferences { it.copy(reduceMotion = false) }
        await("saved motion preference") { !runtime.latest.preferences.reduceMotion && !runtime.latest.preferencesSaving }
        if (!originalSaver) {
            await("normal motion") { frame().getBoolean("sceneMotionEnabled") }
            val battery = shell("dumpsys battery")
            if (Regex("(?im)^\\s*(AC|USB|Wireless|Dock) powered: true").containsMatchIn(battery)) {
                check(!battery.contains("UPDATES STOPPED")) { "An existing simulated charging state is in use; use a fresh test device" }
                shell("cmd battery unplug")
                unpluggedByTest = true
            }
            shell("cmd power set-mode 1")
        }
        await("system battery saver") { power.isPowerSaveMode }
        verifyStill("systemSaver")
        rotate("manualInSaver")
    } finally {
        if (sleepingByTest) {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
        }
        if (!originalSaver) shell("cmd power set-mode 0")
        if (unpluggedByTest) shell("cmd battery reset")
        runtime.updatePreferences { prefs }
        val directory = File(ctx.filesDir, "page-instrumentation").apply { mkdirs() }
        File(directory, "lifecycle.json").writeText(receipt.toString(2))
    }
}
