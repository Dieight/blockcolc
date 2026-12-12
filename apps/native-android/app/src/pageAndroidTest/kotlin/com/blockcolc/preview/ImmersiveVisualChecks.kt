package com.blockcolc.preview

import android.app.UiAutomation
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import com.blockcolc.audio.NativeAudioController
import com.blockcolc.domain.DomainEngine
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.preview.environment.NativeEnvironmentSession
import com.blockcolc.world.NativeDebugWeather
import com.blockcolc.world.NativeWorldDebug
import com.blockcolc.world.filament.NativeWorldView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

private data class VisualWeather(val label: String, val kind: NativeDebugWeather, val minutes: Int)
private val visualWeather = listOf(
    VisualWeather("noon", NativeDebugWeather.CLEAR, 720),
    VisualWeather("snow", NativeDebugWeather.SNOW, 720),
    VisualWeather("night", NativeDebugWeather.CLEAR, 60),
    VisualWeather("sunset", NativeDebugWeather.CLEAR, 1060),
    VisualWeather("storm", NativeDebugWeather.STORM, 960),
)

private data class AdaptationCase(val settlement: String, val quality: String, val theme: String,
    val language: String, val font: String, val clarity: Int, val sky: VisualWeather)
private val adaptationCases = listOf(
    AdaptationCase("natural-valley", "performance", "system", "en", "system", 35, visualWeather[0]),
    AdaptationCase("classic-island", "balanced", "system", "zh-CN", "pixel", 0, visualWeather[2]),
    AdaptationCase("ocean-island", "balanced", "light", "en", "mixed", 55, visualWeather[3]),
    AdaptationCase("mosaic-coast", "performance", "dark", "zh-CN", "pixel", 70, visualWeather[1]),
)

internal fun prepareImmersiveVisuals(test: ImmersivePageInstrumentation) {
    check(test.targetContext.packageName == "com.blockcolc.preview.pages")
    val style = test.arguments.getString("style", "immersive")
    require(style in setOf("classic", "immersive"))
    val director = isDirectorProfile(test.arguments.getString("visualProfile", ""))
    val quality = test.arguments.getString("visualQuality", if (director) "cinematic" else "paper").let { if (it == "both") "paper" else it }
    require(quality in setOf("paper", "cinematic"))
    val landscape = test.arguments.getString("orientation", "portrait") == "landscape"
    if (test.arguments.getString("suite", "visuals") == "visuals") {
        check(test.uiAutomation.setRotation(if (landscape) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0))
    }
    initializePageWorkspace(test, immersiveVisualFixture(test.arguments.getString("visualProject", if (director) "archive-house" else "glass-work")), ClientPreferences(
        interfaceStyle = style, themeMode = test.arguments.getString("visualTheme", "light"),
        reduceMotion = test.arguments.getString("visualMotion", "normal") == "reduced", fontStyle = "mixed", lightingQuality = quality,
        focusGlassTransparency = 100, quickNotesEnabled = true,
    )) { coordinator ->
        if (test.arguments.getString("visualProfile") == "world-fit-business") {
            val project = test.arguments.getString("visualProject", "glass-work")
            coordinator.confirm("fit-plan", fitPlan(test, project), System.currentTimeMillis())
        }
    }
    // Install the requested sun before launching the activity. Delaying until
    // after launch allowed the first facade survey to use the device clock.
    val minute = test.arguments.getString("visualStartMinutes")?.toInt() ?: if (director) 1020 else null
    if (minute != null) {
        require(minute in 0..1439)
        val weather = NativeDebugWeather.entries.single { it.wire == test.arguments.getString("visualWeather","clear") }
        test.worldUi {
            val context = test.targetContext
            NativeEnvironmentSession.get(context,PreviewRuntime.get(context),NativeAudioController.get(context))
                .debug(NativeWorldDebug(true,weather,minute))
        }
    }
}

internal fun waitForVisual(label: String, timeout: Long = 60_000, predicate: () -> Boolean) {
    val until = SystemClock.elapsedRealtime() + timeout
    do {
        if (predicate()) return
        SystemClock.sleep(150)
    } while (SystemClock.elapsedRealtime() < until)
    error("Timed out waiting for $label")
}

internal fun nativeWorld(view: View): NativeWorldView? {
    if (view is NativeWorldView) return view
    if (view is ViewGroup) for (index in 0 until view.childCount) {
        nativeWorld(view.getChildAt(index))?.let { return it }
    }
    return null
}

internal fun readWorldFrame(test: ImmersivePageInstrumentation, includeResources: Boolean = false): JSONObject? {
    val view = test.worldUi { nativeWorld(test.activity.window.decorView) } ?: return null
    val ready = CountDownLatch(1)
    var frame: JSONObject? = null
    view.generatedDiagnostics(includeResources) { frame = it; ready.countDown() }
    check(ready.await(10, TimeUnit.SECONDS)) { "Render thread missed diagnostic receipt" }
    return frame
}

internal fun checkImmersiveVisuals(test: ImmersivePageInstrumentation) {
    val ctx = test.targetContext
    val runtime = PreviewRuntime.get(ctx)
    val orientation = test.arguments.getString("orientation", "portrait")
    val profile = test.arguments.getString("visualProfile", "matrix")
    val group = test.arguments.getString("visualGroup", "visuals")
    val readability = profile == "world-readability"
    require(group.matches(Regex("[a-z0-9-]{1,56}")) && (isDirectorProfile(profile) || profile in setOf("smoke", "matrix", "adapt", "world-smoke", "world-focus", "world-overview", "world-pages", "world-tour", "world-readability", "world-fonts", "world-gallery", "world-gallery-entry", "world-fit-pages", "world-fit-business")))
    if (profile in setOf("world-fit-pages", "world-fit-business")) {
        checkWorldFit(test, group, business = profile == "world-fit-business")
        return
    }
    if (profile.startsWith("world-") && !readability) {
        checkWorldTour(test, group, profile)
        return
    }
    val onlyQuality = test.arguments.getString("visualQuality", "both")
    require(onlyQuality in setOf("paper", "cinematic", "both"))
    val directory = File(ctx.filesDir, "page-instrumentation").apply { mkdirs() }
    val manifestFile = File(directory, "$group-manifest.json")
    val rows = JSONArray()
    val missingControls = JSONArray()
    val animationScale = android.provider.Settings.Global.getFloat(ctx.contentResolver,
        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    val powerSaving = ctx.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode
    val manifest = JSONObject().put("schema", 1).put("group", group).put("orientation", orientation)
        .put("profile", profile).put("environment", "mosaic-coast").put("samples", rows).put("complete", false)
        .put("animatorDurationScale", animationScale).put("powerSaveMode", powerSaving)
        .put("missingControls", missingControls)
    fun record() { manifestFile.writeText(manifest.toString(2)) }
    record()
    lateinit var environment: NativeEnvironmentSession
    test.worldUi { environment = NativeEnvironmentSession.get(ctx, runtime, NativeAudioController.get(ctx)) }

    fun submitted(): JSONObject {
        var receipt: JSONObject? = null
        waitForVisual("world frame submission", 180_000) {
            receipt = readWorldFrame(test)
            receipt?.let { it.optBoolean("active") && !it.optBoolean("failed") && it.optBoolean("swapReady")
                && it.optLong("gpuReadyFrames") > 0 && it.isNull("pendingPresentation") && !it.optBoolean("fencePending")
                && it.optJSONObject("navigation")?.optBoolean("opening") == false && worldTravelSettled(it) } == true
        }
        return checkNotNull(receipt)
    }
    fun capture(page: String, weather: VisualWeather, prefs: ClientPreferences, variant: String = "", actualDirection: String = orientation, gpuFrame: JSONObject? = null) {
        val frame = gpuFrame ?: submitted()
        val mode = if (prefs.reduceMotion) "reduced" else "motion"
        val label = "$group-${prefs.lightingQuality}-${prefs.themeMode}-$mode-${weather.label}-$page$variant"
        test.screenshot(label)
        val objects = projectedWorldObjects(test)
        val ids = objects.map { it.id }.toSet()
        val required = when(page) {
            "statistics" -> setOf("display", "day/range", "gallery/open", "nav/timer")
            "timer", "quick" -> if(frame.optString("interfaceShot") == "QUICK") setOf("clock/idle","clock/scale","clock/info") else emptySet()
            else -> emptySet()
        }
        if (!ids.containsAll(required)) missingControls.put(JSONObject().put("file","$label.png")
            .put("missing",JSONArray((required-ids).toList())))
        val image = File(directory, "$label.png")
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.path, size)
        check(size.outWidth > 0 && size.outHeight > 0 && (size.outWidth > size.outHeight) == (actualDirection == "landscape"))
        rows.put(JSONObject().put("file", image.name).put("page", page)
            .put("orientation", actualDirection).put("shot", frame.optString("interfaceShot"))
            .put("targets", JSONArray(objects.map { obj -> JSONObject().put("id",obj.id).put("action",obj.action).put("text",obj.text)
                .put("bounds", JSONArray(listOf(obj.left,obj.top,obj.right,obj.bottom))) }))
            .put("datedCells",ids.count { it.matches(Regex("day/[0-9]{4}-[0-9]{2}-[0-9]{2}")) })
            .put("travelSettled",worldTravelSettled(frame)).put("missingControls",JSONArray((required-ids).toList()))
            .put("owner", frame.optString("interfaceBuilding")).put("sceneMotionEnabled", frame.optBoolean("sceneMotionEnabled"))
            .put("colorConfig", frame.optJSONObject("colorPipeline")?.optJSONObject("config"))
            .put("nativeUniforms", frame.optJSONObject("resources")?.optJSONObject("nativeUniforms"))
            .put("quality", prefs.lightingQuality).put("theme", prefs.themeMode).put("reduceMotion", prefs.reduceMotion)
            .put("settlement", runtime.committedWorld?.environmentStyle).put("language",prefs.language).put("font", prefs.fontStyle)
            .put("windowWidthDp", test.activity.resources.configuration.screenWidthDp)
            .put("systemNight", (test.activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES)
            .put("reduceTransparency", prefs.reduceTransparency).put("clarity", prefs.focusGlassTransparency)
            .put("weather", weather.kind.wire).put("scene", weather.label).put("timeMinutes", weather.minutes)
            .put("width", size.outWidth).put("height", size.outHeight).put("worldFrames", frame.getLong("frames"))
            .put("worldGpuReadyFrames", frame.getLong("gpuReadyFrames")).put("worldViewport", frame.opt("worldViewport"))
            .put("rendererEnvironmentVersion", frame.optLong("environmentVersion")).put("rendererEnvironmentUpdates", frame.optLong("environmentUpdates"))
            .put("worldPresentation", frame.opt("presentationIdentity")).put("camera", frame.opt("camera"))
            .put("interior", frame.optJSONObject("interior")?.optBoolean("active")))
        record()
    }
    fun setWeather(weather: VisualWeather) {
        val before = submitted()
        var unchanged = false
        test.worldUi {
            unchanged = environment.latest?.let { it.inputs.timeMinutes == weather.minutes &&
                it.inputs.weather == weather.kind.override } == true
        }
        test.worldUi { environment.debug(NativeWorldDebug(true, weather.kind, weather.minutes)) }
        waitForVisual("weather adoption") {
            var adopted = false
            test.worldUi {
                val facts = environment.latest
                adopted = facts?.inputs?.timeMinutes == weather.minutes && facts.weather.kind == weather.kind.override!!.kind
            }
            adopted
        }
        if (!unchanged) waitForVisual("renderer weather adoption") {
            readWorldFrame(test)?.let { frame -> frame.optLong("environmentVersion") >= 0 &&
                (frame.optLong("environmentUpdates") > before.optLong("environmentUpdates") ||
                    frame.optLong("presentationIdentity") != before.optLong("presentationIdentity")) } == true
        }
    }
    fun settings(base: ClientPreferences) {
        runtime.updatePreferences { base }
        waitForVisual("persisted interface preferences") { !runtime.latest.preferencesSaving && runtime.latest.preferences == base }
    }
    fun objectPoint(id: String): Pair<Float, Float>? {
        return projectedWorldObjects(test).firstOrNull { it.id == id || it.action == id }?.let { it.x to it.y }
    }
    fun objectReady(marker: String) = waitForVisual("world object $marker", 120_000) { objectPoint(marker) != null }
    fun travel(action: String, marker: String) {
        if (action.startsWith("nav/") && objectPoint(action) == null && objectPoint("overview/open") != null) {
            val information = checkNotNull(objectPoint("overview/open"))
            test.tap(information.first, information.second)
            objectReady("overview/summary")
        }
        objectReady(action)
        val point = checkNotNull(objectPoint(action))
        test.tap(point.first, point.second)
        if(marker == "statistics") {
            waitForVisual("saved calendar and settled statistics", 120_000) {
                val objects = projectedWorldObjects(test)
                objects.any { it.id.matches(Regex("day/[0-9]{4}-[0-9]{2}-[0-9]{2}")) } &&
                    readWorldFrame(test)?.let { it.optString("interfaceShot")=="STANDARD" && worldTravelSettled(it) } == true
            }
        } else objectReady(marker)
    }
    fun requireCollectedControls() {
        check(missingControls.length()==0) { "Physical controls were missing from the captured scenes: $missingControls" }
    }
    try {
        waitForVisual("live workspace", 180_000) { runtime.latest.ready && !runtime.latest.setupRequired }
        submitted()
        objectReady("clock/scale")
        if (readability) {
            val def = workspaceReceipt(readWorldWorkspace(test)).getString("activeProjectId")
            val qualities = listOf("paper", "cinematic").filter { onlyQuality == "both" || it == onlyQuality }
            val directions = listOf("portrait", "landscape").filter { orientation == "both" || it == orientation }
            for (quality in qualities) for (direction in directions) {
                val landscape = direction == "landscape"
                check(test.uiAutomation.setRotation(if (landscape) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0))
                for (theme in listOf("light", "dark")) for (reduced in listOf(false, true)) {
                    val prefs = runtime.latest.preferences.copy(lightingQuality = quality, themeMode = theme, reduceMotion = reduced)
                    settings(prefs)
                    for (weather in visualWeather.take(3)) {
                        setWeather(weather)
                        objectReady("clock/scale")
                        var gpu: JSONObject? = null
                        waitForVisual("QUICK $direction $quality $theme $reduced ${weather.label}", 180_000) {
                            val frame = readWorldFrame(test, true) ?: return@waitForVisual false
                            val config = frame.optJSONObject("colorPipeline")?.optJSONObject("config") ?: return@waitForVisual false
                            val uniforms = frame.optJSONObject("resources")?.optJSONObject("nativeUniforms") ?: return@waitForVisual false
                            val night = uniforms.optDouble("nightFactor")
                            val clear = uniforms.optDouble("clearSky")
                            val matchingSky = when(weather.label) {
                                "night" -> night > .7 && clear > .5
                                "snow" -> night < .3 && clear < .5
                                else -> night < .3 && clear > .5
                            }
                            val expectedMotion = !reduced && animationScale > 0f && !powerSaving
                            gpu = frame
                            matchingSky && config.optBoolean("bloom") == (quality == "cinematic") &&
                                config.optBoolean("direct") == (quality == "paper") &&
                                (config.optInt("outputWidth") > config.optInt("outputHeight")) == landscape &&
                                frame.optBoolean("sceneMotionEnabled") == expectedMotion &&
                                frame.optString("interfaceShot") == "QUICK" && frame.optString("interfaceBuilding") == def &&
                                frame.optBoolean("interfaceOutline") && frame.optLong("gpuReadyFrames") > 0 &&
                                frame.isNull("pendingPresentation") && !frame.optBoolean("fencePending")
                        }
                        capture("quick", weather, prefs, "-$direction", direction, checkNotNull(gpu))
                    }
                }
            }
            requireCollectedControls()
            manifest.put("complete", true)
            return
        }
        if (profile == "adapt") {
            for (case in adaptationCases) {
                val prefs = runtime.latest.preferences.copy(lightingQuality=case.quality, themeMode=case.theme,
                    language=case.language, fontStyle=case.font, focusGlassTransparency=case.clarity, reduceMotion=true)
                settings(prefs)
                val previous = submitted().optLong("presentationIdentity")
                runtime.command(DomainEngine.command("ConfigureWorldEnvironment","environmentStyle" to case.settlement))
                waitForVisual("settlement ${case.settlement}", 240_000) {
                    runtime.committedWorld?.environmentStyle == case.settlement && !runtime.latest.busy &&
                        readWorldFrame(test)?.let { it.optLong("presentationIdentity") != previous &&
                            it.optLong("gpuReadyFrames") > 0 && it.isNull("pendingPresentation") &&
                            !it.optBoolean("fencePending") } == true
                }
                setWeather(case.sky)
                objectReady("clock/scale")
                capture("timer", case.sky, prefs, "-" + case.settlement)
                travel("nav/statistics", "statistics")
                capture("statistics", case.sky, prefs, "-" + case.settlement)
                travel("nav/timer", "clock/scale")
            }
            requireCollectedControls()
            manifest.put("complete", true)
            return
        }
        for (quality in listOf("paper", "cinematic").filter { onlyQuality == "both" || it == onlyQuality }) {
            for (theme in listOf("light", "dark")) for (reduced in listOf(false, true)) {
                if (profile == "smoke" && ((theme == "dark") != reduced)) continue
                val prefs = runtime.latest.preferences.copy(lightingQuality = quality, themeMode = theme, reduceMotion = reduced)
                settings(prefs)
                val scenes = if (profile == "smoke") listOf(visualWeather[if (theme == "dark") 2 else 1]) else visualWeather
                for (weather in scenes) {
                    setWeather(weather)
                    submitted()
                    objectReady("clock/scale")
                    SystemClock.sleep(if (reduced) 180 else 900)
                    capture("timer", weather, prefs)
                    travel("nav/statistics", "statistics")
                    SystemClock.sleep(if (reduced) 180 else 1800)
                    capture("statistics", weather, prefs)
                    travel("nav/timer", "clock/scale")
                }
            }
        }
        val sample = visualWeather.last()
        val fallback = runtime.latest.preferences.copy(reduceMotion = true, reduceTransparency = true)
        settings(fallback)
        setWeather(sample)
        travel("nav/tasks", "open/projects")
        SystemClock.sleep(500)
        capture("tasks", sample, fallback)
        travel("nav/settings", "settings/appearance")
        capture("settings", sample, fallback)
        travel("nav/study", "open/achievements")
        waitForVisual("study presentation", 60_000) {
            readWorldFrame(test)?.optJSONObject("interior")?.let { it.optBoolean("active") &&
                it.optLong("presentedSequence") > 0 && it.optLong("sequence") == it.optLong("presentedSequence") } == true
        }
        capture("study", sample, fallback)
        travel("nav/timer", "clock/scale")
        val touch = DurationTouch(test, projectedWorldObjects(test).first { it.id == "clock/scale" })
        try { touch.begin(); touch.end(false) } finally { touch.end(true) }
        objectReady("timer/start")
        capture("armed", sample, fallback)
        requireCollectedControls()
        manifest.put("complete", true)
    } finally {
        test.worldUi { environment.debug(NativeWorldDebug()) }
        record()
        test.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }
}
