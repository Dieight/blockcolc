package com.blockcolc.preview

import android.app.UiAutomation
import android.content.res.Configuration
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.blockcolc.audio.NativeAudioController
import com.blockcolc.focus.PlanRequest
import com.blockcolc.preview.environment.NativeEnvironmentSession
import com.blockcolc.storage.PlanMode
import com.blockcolc.world.NativeDebugWeather
import com.blockcolc.world.NativeWorldDebug
import org.json.JSONArray
import org.json.JSONObject

private data class FitSky(val name: String, val weather: NativeDebugWeather, val minutes: Int)
private val fitSkies = listOf(
    FitSky("noon", NativeDebugWeather.CLEAR, 720), FitSky("snow", NativeDebugWeather.SNOW, 720),
    FitSky("storm", NativeDebugWeather.STORM, 970), FitSky("night", NativeDebugWeather.CLEAR, 60),
)

internal fun fitPlan(test: ImmersivePageInstrumentation, owner: String): PlanRequest {
    val seconds = test.arguments.getString("fitFocusSeconds", "90").toInt()
    require(seconds in 60..300)
    val subtask = if (owner == "archive-house") "archive-shelf" else "glass-chapter"
    return PlanRequest("fit-two-rounds", owner, subtask, PlanMode.ROUNDS, 2, seconds * 1000L, 900_000L)
}

/** Each visit uses the real projected input. Four saved source skies are evaluated at the same station. */
internal fun checkWorldFit(test: ImmersivePageInstrumentation, group: String, business: Boolean) {
    val evidence = WorldVisualEvidence(test, group)
    val ctx = test.targetContext
    val runtime = PreviewRuntime.get(ctx)
    val environment = test.worldUi { NativeEnvironmentSession.get(ctx, runtime, NativeAudioController.get(ctx)) }
    val quality = test.arguments.getString("visualQuality", "paper")
    val reduced = test.arguments.getString("visualMotion", "normal") == "reduced"
    val dark = test.arguments.getString("visualTheme", "light") == "dark"
    val landscape = test.arguments.getString("orientation", "portrait") == "landscape"
    val expectedMotion = !reduced && Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f &&
        !ctx.getSystemService(PowerManager::class.java).isPowerSaveMode
    val bits = (if (landscape) 1 else 0) + (if (dark) 2 else 0) + (if (quality == "cinematic") 4 else 0) + (if (reduced) 8 else 0)
    val selectedProject = test.arguments.getString("visualProject", "glass-work")
    val visits = linkedMapOf("tasks" to "open/projects", "statistics" to "day/range", "study" to "open/achievements",
        "settings" to "settings/appearance", "friends" to "account/open")
    val draft = "山窗边的下一页 16:40"

    fun has(marker: String) = when (marker) {
        "open/projects" -> test.find("施工清单","Construction list") != null
        "day/range" -> test.find("专注热力图","Focus heatmap") != null
        "account/open" -> test.find("登录账户","Sign in") != null
        "settings/appearance" -> test.find("界面风格","Interface style") != null
        "open/notes" -> test.find("便签","Notes") != null
        "text/note-add" -> test.find("写一条便签","Write a note") != null
        "input", "input/cancel" -> test.find("取消","Cancel") != null
        "report/face" -> test.find("这次工作推进到哪里？") != null
        "report/save" -> runtime.latest.reportPool != null
        else -> evidence.targets().any { it.id == marker || it.action == marker }
    }
    fun imeTop(): Int? = test.worldUi {
        val activity = test.activity
        val insets = activity.window.decorView.rootWindowInsets ?: return@worldUi null
        if (!insets.isVisible(WindowInsets.Type.ime())) null
        else activity.windowManager.currentWindowMetrics.bounds.bottom - insets.getInsets(WindowInsets.Type.ime()).bottom
    }
    fun arrive(scene: String, marker: String): Boolean {
        val frame = readWorldFrame(test) ?: return false
        if (!worldTravelSettled(frame) || frame.optBoolean("failed") || frame.optLong("gpuReadyFrames") <= 0 || !has(marker)) return false
        if (scene != "study") return true
        val room = frame.optJSONObject("interior") ?: return false
        return room.optBoolean("active") && room.optLong("sequence") > 0 && room.optLong("sequence") == room.optLong("presentedSequence") &&
            !room.isNull("ownerIdentity") && (room.optJSONArray("items")?.length() ?: 0) > 0
    }
    fun go(from: String, to: String, action: String, marker: String) {
        val returning = action == "back" || to == "overview" && from in visits.keys
        if (!returning) waitForVisual("visible $action") { has(action) }
        evidence.transition(from, to, if (returning) "system/back" else action, {
            when {
                returning -> check(test.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                action == "open/notes" -> pressWorkspaceLabel(test,"便签","Notes")
                action == "text/note-add" -> pressWorkspaceLabel(test,"写一条便签","Write a note")
                action == "input/cancel" -> pressWorkspaceLabel(test,"取消","Cancel")
                action == "report/save" -> {
                    val owner = checkNotNull(runtime.latest.reportPool).targets.single()
                    pressWorkspaceLabel(test,"保持 ${owner.progress/100}%")
                }
                else -> evidence.tap(action)
            }
        }, { arrive(to, marker) })
    }

    fun capture(scene: String, marker: String, keyboard: Boolean = false) {
        var canonical: String? = null
        for ((i, sky) in fitSkies.withIndex()) {
            val condition = "w" + (bits + 16 * i).toString().padStart(2, '0')
            val name = "$condition-$scene"
            val effective = if (scene == "overview") fitSkies.first() else sky
            val before = checkNotNull(readWorldFrame(test))
            val unchanged = test.worldUi { environment.latest?.inputs?.let { it.timeMinutes == sky.minutes && it.weather == sky.weather.override } == true }
            test.worldUi { environment.debug(NativeWorldDebug(true, sky.weather, sky.minutes)) }
            var gpu: JSONObject? = null
            waitForVisual("$name geometry and applied illumination", 90_000) {
                val source = test.worldUi { environment.latest } ?: return@waitForVisual false
                if (source.inputs.timeMinutes != sky.minutes || source.inputs.weather != sky.weather.override) return@waitForVisual false
                val f = readWorldFrame(test, true) ?: return@waitForVisual false
                val uniforms = f.optJSONObject("resources")?.optJSONObject("nativeUniforms") ?: return@waitForVisual false
                val config = f.optJSONObject("colorPipeline")?.optJSONObject("config") ?: return@waitForVisual false
                val windowFits = (config.optInt("outputWidth") > config.optInt("outputHeight")) == landscape
                val lightingFits = (uniforms.optDouble("nightFactor") > .7) == (effective.name == "night") &&
                    (uniforms.optDouble("clearSky") < .5) == (effective.name in setOf("snow","storm"))
                val changed = unchanged || scene == "overview" || f.optLong("environmentUpdates") > before.optLong("environmentUpdates") ||
                    f.optLong("presentationIdentity") != before.optLong("presentationIdentity")
                gpu = f
                windowFits && lightingFits && changed && config.optBoolean("direct") == (quality == "paper") &&
                    config.optBoolean("bloom") == (quality == "cinematic") && f.optBoolean("sceneMotionEnabled") == expectedMotion &&
                    f.optBoolean("interfaceNoon") == (scene == "overview") && worldTravelSettled(f) && has(marker) &&
                    (!keyboard || (imeTop() ?: 0) > 0)
            }
            val f = checkNotNull(gpu)
            check(arrive(scene, marker))
            if (scene in setOf("quick","focus","rest","report")) check(f.getString("interfaceBuilding") == selectedProject &&
                f.getString("interfaceShot") == scene.uppercase())
            if (scene == "overview") check(f.getString("interfaceShot") == "OVERVIEW")
            val source = checkNotNull(test.worldUi { environment.latest })
            val weather = source.weather
            val photo = canonical ?: name
            val ime = imeTop()
            val ids = evidence.targets()
            if (keyboard) check(ime != null && test.find(draft)?.isVisibleToUser == true)
            if (scene == "overview") {
                val nav = ids.filter { it.id == it.action }.map { it.action }.toSet()
                check(visits.keys.map { "nav/$it" }.all { it in nav } && "overview/back" in nav)
                val saved = workspaceReceipt(readWorldWorkspace(test)).getJSONArray("projectIds")
                val owners = f.getJSONObject("ownerIdentities")
                check((0 until saved.length()).all { owners.has("building:" + saved.getString(it)) })
            }
            val observation = JSONObject().put("id", condition).put("scene", scene).put("photoScene", photo)
                .put("sharedPhoto", canonical != null).put("sourceSky", sky.name).put("sourceMinutes", source.inputs.timeMinutes)
                .put("sourceKind", weather.kind.wire).put("thunderstorm", weather.thunderstorm)
                .put("cloudIntensity", weather.cloudIntensity).put("precipitationIntensity", weather.precipitationIntensity)
                .put("visualPrecipitationIntensity", weather.visualPrecipitationIntensity)
                .put("effectiveSky", effective.name).put("nativeUniforms", f.getJSONObject("resources").getJSONObject("nativeUniforms"))
                .put("colorConfig", f.getJSONObject("colorPipeline").getJSONObject("config"))
                .put("quality", quality).put("theme", if (dark) "dark" else "light").put("reduceMotion", reduced)
                .put("expectedMotion", expectedMotion).put("orientation", if (landscape) "landscape" else "portrait")
                .put("worldShot", shotReceipt(f)).put("imeTop", ime ?: JSONObject.NULL)
                .put("imeEnabled", keyboard).put("projectedIds", JSONArray(ids.map { it.id }))
            if (canonical == null) evidence.still(name)
            evidence.observation(name, observation)
            if (scene == "overview" && canonical == null) canonical = name
        }
    }

    try {
        waitForVisual("fit workspace",180_000) { runtime.latest.ready && !runtime.latest.setupRequired }
        val prefs = runtime.latest.preferences
        check(prefs.lightingQuality == quality && prefs.reduceMotion == reduced && prefs.themeMode == (if (dark) "dark" else "light"))
        check((test.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) == landscape)
        if (business) {
            val firstStart = readyStart(evidence)
            go("prepared", "focus", firstStart, "clock/focus")
            val active = evidence.database("focus")
            check(active.getJSONObject("plan").getString("phase") == "FOCUS" && !active.isNull("session"))
            capture("focus","clock/focus")
            deadlineTransition(test, evidence, "focus", "report") { runtime.latest.phase == "REPORT" && arrive("report","report/face") }
            val report = evidence.database("report")
            check(report.getJSONObject("plan").getString("id") == active.getJSONObject("plan").getString("id") &&
                report.getJSONObject("plan").getString("phase") == "REPORT" && report.getInt("historyCount") == active.getInt("historyCount") + 1)
            capture("report","report/face")
            go("report","rest","report/save","clock/rest")
            val rest = evidence.database("rest")
            check(rest.getJSONObject("plan").getString("phase") == "REST" &&
                rest.getJSONObject("plan").getString("id") == active.getJSONObject("plan").getString("id") &&
                rest.getInt("reportCount") == active.getInt("reportCount") + 1)
            capture("rest","clock/rest")
        } else {
            waitForVisual("QUICK arrived", 180_000) { arrive("quick","clock/scale") }
            evidence.database("quick")
            capture("quick","clock/scale")
            go("quick","overview","overview/open","overview/summary")
            capture("overview","overview/summary")
            for ((site, marker) in visits) {
                go("overview",site,"nav/$site",marker)
                capture(site,marker)
                if (site == "tasks") {
                    go(site,"notes","open/notes","text/note-add")
                    go("notes","input","text/note-add","input/cancel")
                    waitForVisual("focused native InputConnection") { test.worldUi { test.activity.currentFocus is EditText } }
                    test.worldUi {
                        val field = test.activity.currentFocus as EditText
                        val connection = checkNotNull(field.onCreateInputConnection(EditorInfo()))
                        check(connection.setSelection(0,field.length()) && connection.commitText(draft,1))
                    }
                    capture("input","input",keyboard=true)
                    test.worldUi {
                        val manager = ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                        manager.hideSoftInputFromWindow(test.activity.window.decorView.windowToken, 0)
                    }
                    waitForVisual("system IME dismissed") { imeTop() == null }
                    go("input","notes","input/cancel","text/note-add")
                    go("notes",site,"back",marker)
                }
                go(site,"overview","overview/open","overview/summary")
            }
            go("overview","quick","overview/back","clock/scale")
            evidence.database("quick-return")
        }
        evidence.finish()
    } catch (failure: Throwable) {
        runCatching { evidence.observation("failure", JSONObject().put("error", failure.toString()).put("lastKnownShot", shotReceipt(readWorldFrame(test)))) }
        throw failure
    } finally {
        test.worldUi { environment.debug(NativeWorldDebug()) }
        test.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }
}
