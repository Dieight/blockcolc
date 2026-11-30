package com.blockcolc.preview

import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONObject
import java.io.File

internal fun checkWorldLifecycle(test: ImmersivePageInstrumentation) {
    val ctx = test.targetContext
    val power = ctx.getSystemService(PowerManager::class.java)
    val keyguard = ctx.getSystemService(KeyguardManager::class.java)
    val receipt = JSONObject()
    val baseline = workspaceReceipt(readWorldWorkspace(test))
    val projectId = baseline.getString("activeProjectId")
    receipt.put("baseline", baseline)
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
    fun focusedSurface(): Rect? = test.worldUi {
        val activity = test.activity
        val native = nativeWorld(activity.window.decorView)
        val rect = Rect()
        if (activity.hasWindowFocus() && native != null && native.isEnabled && native.isShown && native.isAttachedToWindow &&
            native.getLocalVisibleRect(rect) && !rect.isEmpty) {
            val origin = IntArray(2)
            native.getLocationOnScreen(origin)
            rect.offset(origin[0], origin[1])
            rect
        } else null
    }
    fun readyAtProject(): Boolean {
        if (test.uiAutomation.rootInActiveWindow?.packageName?.toString() != ctx.packageName || focusedSurface() == null) return false
        val f = readWorldFrame(test) ?: return false
        if (!f.optBoolean("active") || !f.optBoolean("swapReady") || f.optLong("gpuReadyFrames") == 0L ||
            f.optString("interfaceShot") != "QUICK" || f.optString("interfaceBuilding") != projectId ||
            f.optJSONObject("ownerIdentities")?.has("building:$projectId") != true || !worldTravelSettled(f)) return false
        return projectedWorldObjects(test).map { it.id }.containsAll(listOf("clock/idle", "clock/info", "clock/scale"))
    }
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
        await("foreground world and saved project after resume", 120_000, ::readyAtProject)
    }
    fun rotate(label: String) {
        await("$label ready for physical input", 120_000, ::readyAtProject)
        val before = frame()
        val surface = checkNotNull(focusedSurface())
        val objects = projectedWorldObjects(test)
        val route = sequence {
            for (row in listOf(.32, .43, .74, .87, .15, .54)) for (col in listOf(.23, .52, .08, .67)) {
                val y = surface.top + (surface.height() * row).toInt()
                val x = surface.left + (surface.width() * col).toInt()
                val endX = x + (surface.width() * .16).toInt()
                if (objects.none { y >= it.top - 12 && y <= it.bottom + 12 && endX >= it.left - 12 && x <= it.right + 12 })
                    yield(Triple(x, endX, y))
            }
        }.firstOrNull() ?: error("No open scenery within the focused Surface to orbit from")
        val (x, endX, y) = route
        val observation = JSONObject().put("owner", projectId).put("surface", surface.flattenToString())
            .put("downX", x).put("upX", endX).put("y", y).put("before", shotReceipt(before))
            .put("beforeNavigation", before.opt("navigation")).put("targetIds", org.json.JSONArray(objects.map { it.id }))
        receipt.put(label, observation)
        test.screenshot("lifecycle-" + label + "-before")
        shell("input touchscreen swipe $x $y $endX $y 360")
        val yaw = before.getDouble("interfaceCameraAzimuth")
        await("$label manual orbit", 25_000) {
            val next = frame()
            val delta = next.optDouble("interfaceCameraAzimuth") - yaw
            val moved = kotlin.math.abs(kotlin.math.atan2(kotlin.math.sin(delta), kotlin.math.cos(delta))) > .015
            observation.put("after", shotReceipt(next)).put("afterNavigation", next.opt("navigation"))
            moved && next.optString("interfaceBuilding") == projectId && next.optLong("frames") > before.optLong("frames")
        }
        test.screenshot("lifecycle-" + label + "-after")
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
        await("first focused world and saved project", 180_000, ::readyAtProject)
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
    } catch (failure: Throwable) {
        receipt.put("error", failure.toString()).put("foregroundPackage", test.uiAutomation.rootInActiveWindow?.packageName?.toString())
            .put("lastFrame", runCatching { readWorldFrame(test) }.getOrNull())
            .put("lastSQLite", runCatching { workspaceReceipt(readWorldWorkspace(test)) }.getOrNull())
        runCatching { test.screenshot("lifecycle-failed-world-action") }
        throw failure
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
