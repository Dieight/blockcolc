package com.blockcolc.world.filament

import android.content.Context
import android.view.SurfaceView
import com.blockcolc.world.CameraFrame
import com.blockcolc.world.NativeInteriorScene
import com.blockcolc.world.NativeOrbitTarget
import com.blockcolc.world.NativeWorldNavigation
import com.blockcolc.world.NativeWorldPickIndex
import com.blockcolc.world.PacketOwners
import com.blockcolc.world.SourceLighting
import com.blockcolc.world.WorldRuntimeClock
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun buildWorldGeneratedDiagnostics(
    generatedMode: Boolean,
    generatedGeneration: Long,
    generatedRevision: Long,
    generatedSubmittedFrames: Long,
    fences: FramePresentationFences,
    generatedPresentation: Long,
    constructionFrames: Long,
    generatedSubmittedNs: Long,
    generatedAdoptionStartedNs: Long,
    generatedAdoptionEndedNs: Long,
    failed: Boolean,
    closed: Boolean,
    active: Boolean,
    swapReady: Boolean,
    frameRequested: Boolean,
    pendingPresentation: Long?,
    generatedEnvironmentVersion: Long,
    generatedEnvironmentUpdates: Long,
    generatedEnvironmentFailures: Long,
    clock: WorldRuntimeClock,
    packets: PacketRenderer?,
    colorPipeline: NativeColorPipeline?,
    worldViewport: Viewport?,
    generatedOwners: Map<String, String>,
    currentInterior: NativeInteriorScene?,
    nativeWindowChanges: Int,
    nativeWindowDetaches: Int,
    nativeWindowResizes: Int,
    nativeWindowRetirements: Int,
    nativeWindowRetirementFailures: Int,
    longestWindowRetirementNs: Long,
    surfaceTicket: Long?,
    target: DoubleArray,
    radius: Double,
    fitted: Double,
    pitch: Double,
    azimuth: Double,
    fov: Double,
    viewportWidth: Int,
    viewportHeight: Int,
    presentationHeight: Int,
    presentationTop: Int,
    includeResources: Boolean,
    navigation: NativeWorldNavigation?,
    lastPickMs: Double,
    pickCount: Long,
    lastPickId: String?,
    pickIndex: NativeWorldPickIndex,
    pickPending: Boolean,
    lastPickThread: String?,
    orbitTargets: List<NativeOrbitTarget>,
): JSONObject = JSONObject()
    .put("sourceKind", if (!BuildConfig.NATIVE_DIAGNOSTICS || generatedMode) "native-generated" else "fixture")
    .put("generation", generatedGeneration)
    .put("revision", generatedRevision)
    .put("frames", generatedSubmittedFrames)
    .put("gpuReadyFrames", fences.generatedReadyFrames)
    .put("presentationIdentity", generatedPresentation)
    .put("constructionFrames", constructionFrames)
    .put("diagnosticSubmittedNs", if (BuildConfig.NATIVE_DIAGNOSTICS) generatedSubmittedNs.toString() else JSONObject.NULL)
    .put("diagnosticGpuCompleteNs", if (BuildConfig.NATIVE_DIAGNOSTICS) fences.generatedGpuCompleteNs.toString() else JSONObject.NULL)
    .put("diagnosticAdoptionStartedNs", if (BuildConfig.NATIVE_DIAGNOSTICS) generatedAdoptionStartedNs.toString() else JSONObject.NULL)
    .put("diagnosticAdoptionEndedNs", if (BuildConfig.NATIVE_DIAGNOSTICS) generatedAdoptionEndedNs.toString() else JSONObject.NULL)
    .put("failed", failed)
    .put("closed", closed)
    .put("active", active)
    .put("swapReady", swapReady)
    .put("frameRequested", frameRequested)
    .put("pendingPresentation", pendingPresentation)
    .put("fencePending", fences.isPresentationFencePending)
    .put("uiFrame", fences.generatedUiFrame)
    .put("notifiedFrames", fences.generatedNotifiedFrames)
    .put("environmentVersion", generatedEnvironmentVersion)
    .put("environmentUpdates", generatedEnvironmentUpdates)
    .put("environmentFailures", generatedEnvironmentFailures)
    .put("nightClockSeconds", clock.seconds.toDouble())
    .put("nightActive", packets?.hasNightAnimation == true)
    .put("colorPipeline", colorPipeline?.diagnostics())
    .put("worldViewport", worldViewport?.let { JSONObject().put("left", it.left).put("bottom", it.bottom).put("width", it.width).put("height", it.height) })
    .put("cloudOwnerIdentity", generatedOwners[PacketOwners.CLOUDS])
    .put("ownerIdentities", JSONObject(generatedOwners))
    .put("interior", JSONObject()
        .put("active", currentInterior != null)
        .put("sequence", fences.interiorSequence)
        .put("presentedSequence", fences.interiorReadySequence)
        .put("ownerIdentity", currentInterior?.source?.ownerIdentity)
        .put("items", JSONArray(currentInterior?.items?.map { it.id }.orEmpty())))
    .put("precipitationOwnerIdentity", generatedOwners[PacketOwners.PRECIPITATION])
    .put("windowChanges", nativeWindowChanges)
    .put("windowDetaches", nativeWindowDetaches)
    .put("windowResizes", nativeWindowResizes)
    .put("windowRetirements", nativeWindowRetirements)
    .put("windowRetirementFailures", nativeWindowRetirementFailures)
    .put("longestWindowRetirementMs", longestWindowRetirementNs / 1e6)
    .put("surfaceTicket", surfaceTicket)
    .put("camera", JSONObject()
        .put("target", JSONArray(target.toList()))
        .put("distance", radius)
        .put("fittedDistance", fitted)
        .put("pitch", pitch)
        .put("azimuth", azimuth)
        .put("fov", fov)
        .put("width", viewportWidth)
        .put("height", viewportHeight)
        .put("aspect", viewportWidth.toDouble() / viewportHeight))
    .put("owners", generatedOwners.size)
    .put("resources", if (includeResources) packets?.diagnostics() else JSONObject.NULL)
    .put("navigation", navigation?.frame?.let { n ->
        val screenH = if (presentationHeight > 0) presentationHeight else viewportHeight
        JSONObject()
            .put("selected", n.selected ?: JSONObject.NULL)
            .put("minimum", n.minimum)
            .put("maximum", n.maximum)
            .put("opening", navigation.openingActive)
            .put("transitionActive", navigation.transitionActive)
            .put("crossingRoom", navigation.crossingRoom)
            .put("eye", JSONArray(listOf(n.eye.x, n.eye.y, n.eye.z)))
            .put("indoors", navigation.indoors)
            .put("lastPickMs", lastPickMs)
            .put("pickCount", pickCount)
            .put("lastPickId", lastPickId ?: JSONObject.NULL)
            .put("pickBytes", pickIndex.estimatedBytes)
            .put("pickPending", pickPending)
            .put("pickThread", lastPickThread ?: JSONObject.NULL)
            .put("animalTargets", JSONArray(packets?.animalPickPoints().orEmpty().map { (id, point) ->
                val p = navigation.screen(point, viewportWidth, screenH)?.let { it.first to it.second + presentationTop }
                JSONObject().put("id", id).put("x", p?.first).put("y", p?.second)
            }))
            .put("targets", JSONArray(orbitTargets.map { t ->
                val p = navigation.screen(t.position, viewportWidth, screenH)?.let { it.first to it.second + presentationTop }
                JSONObject().put("id", t.id).put("x", p?.first).put("y", p?.second)
            }))
    })

internal fun appendViewHierarchyDiagnostics(
    value: JSONObject,
    host: android.view.View,
    surface: SurfaceView,
    helper: UiHelper,
    presentationHeight: Int,
    presentationTop: Int,
): JSONObject = value
    .put("attached", host.isAttachedToWindow)
    .put("width", host.width)
    .put("height", host.height)
    .put("presentationHeight", presentationHeight)
    .put("presentationTop", presentationTop)
    .put("visibility", host.visibility)
    .put("surfaceWidth", surface.width)
    .put("surfaceHeight", surface.height)
    .put("surfaceValid", surface.holder.surface.isValid)
    .put("surfaceShown", surface.isShown)
    .put("windowVisibility", surface.windowVisibility)
    .put("uiHelperReady", helper.isReadyToRender)
    .put("ancestors", JSONArray(generateSequence(surface as android.view.View?) { it.parent as? android.view.View }.take(12)
        .map { JSONObject().put("type", it.javaClass.simpleName).put("visible", it.visibility).put("width", it.width).put("height", it.height) }.toList()))

internal fun writeWorldRuntimeSample(
    context: Context,
    fixture: String,
    sampleId: Int,
    runtimeEnabled: Boolean,
    clock: WorldRuntimeClock,
    weatherOnly: Boolean,
    animalOnly: Boolean,
    animalProbe: String?,
    target: DoubleArray,
    radius: Double,
    pitch: Double,
    azimuth: Double,
    fov: Double,
    frame: CameraFrame,
    packets: PacketRenderer?,
) {
    val snapshot = JSONObject()
        .put("fixture", fixture)
        .put("package", context.packageName)
        .put("sampleId", sampleId)
        .put("monotonicNs", System.nanoTime().toString())
        .put("runtimeEnabled", runtimeEnabled)
        .put("seconds", clock.seconds)
        .put("cloudSeconds", clock.cloudSeconds)
        .put("weatherSeconds", clock.weatherSeconds)
        .put("gpuSkySeconds", if (weatherOnly || animalOnly) 0f else clock.seconds)
        .put("gpuCloudSeconds", if (weatherOnly || animalOnly) 0f else clock.cloudSeconds)
        .put("gpuWeatherSeconds", if (animalOnly) 0f else clock.weatherSeconds)
        .put("weatherOnly", weatherOnly)
        .put("animalOnly", animalOnly)
        .put("animalProbe", animalProbe)
        .put("camera", JSONObject()
            .put("target", JSONArray(target.toList()))
            .put("radius", radius)
            .put("pitch", pitch)
            .put("azimuth", azimuth)
            .put("fov", fov)
            .put("near", frame.near)
            .put("far", frame.far))
        .put("resources", packets?.diagnostics())
        .put("p1GatePassed", false)
    File(context.filesDir, "p1-runtime-$fixture.json").writeText(snapshot.toString())
}

internal fun executeWorldOwnerCheck(
    context: Context,
    fixture: String,
    packets: PacketRenderer,
    shadowsEnabled: Boolean,
    colorPipeline: NativeColorPipeline?,
    colorProbe: Boolean,
    runtimeEnabled: Boolean,
    clock: WorldRuntimeClock,
    firstFrameResources: JSONObject?,
    sourceLighting: SourceLighting?,
    onSuccess: (JSONObject) -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    val result = JSONObject()
        .put("fixture", fixture)
        .put("package", context.packageName)
        .put("p1GatePassed", false)
        .put("shadowsEnabled", shadowsEnabled)
        .put("colorPipeline", if (colorPipeline?.attachmentFormat == "RGBA16F") "linear-hdr-to-three-aces-srgb" else "linear-rgba8-to-three-aces-srgb")
        .put("colorProbe", colorProbe)
        .put("attachmentFormat", colorPipeline?.attachmentFormat)
        .put("sourceBloom", colorPipeline?.bloomEnabled ?: false)
        .put("runtimeEnabled", runtimeEnabled)
        .put("runtimeSeconds", clock.seconds)
        .put("weatherSeconds", clock.weatherSeconds)
        .put("firstFrameResources", firstFrameResources)
        .put("environment", packets.metadata.getJSONObject("environment"))
        .put("lightingPending", JSONArray(sourceLighting?.pending.orEmpty()))
    val owner = "building:complex-0"
    try {
        val token = packets.ownerToken(owner) ?: error("Missing owner")
        val before = packets.diagnostics()
        result.put("before", before)
        var injected = false
        try {
            packets.replaceOwner(fixture, owner, token, 2)
        } catch (error: IllegalStateException) {
            check(error.message == "Injected staged-upload failure")
            injected = true
        }
        check(injected)
        val failedStage = packets.diagnostics()
        result.put("afterFailedStage", failedStage)
        for (key in listOf("owners", "geometries", "textures")) {
            check(before.getJSONObject(key).toString() == failedStage.getJSONObject(key).toString()) { "Failed stage changed $key" }
        }
        check(packets.ownerToken(owner) == token)
        before.optJSONObject("nativeAnimals")?.let { animals ->
            check(animals.toString() == failedStage.getJSONObject("nativeAnimals").toString()) { "Failed stage changed animal collision / behavior" }
        }
        val started = System.nanoTime()
        val update = packets.replaceOwner(fixture, owner, token)
        result.put("validationAndUploadSubmitMs", (System.nanoTime() - started) / 1e6)
        check(update.accepted && update.retirementErrors == 0)
        val after = packets.diagnostics()
        result.put("after", after)
        before.optJSONObject("nativeAnimals")?.let { animals ->
            val current = after.getJSONObject("nativeAnimals")
            check(current.getInt("count") == animals.getInt("count"))
            check(current.getInt("ownerReplacements") == animals.getInt("ownerReplacements") + 1)
            check(current.getJSONObject("collision").getLong("revision") == animals.getJSONObject("collision").getLong("revision") + 1)
            result.put("localAnimalCollisionSwapPassed", true)
        }
        val originalOwners = before.getJSONObject("owners")
        var unchanged = 0
        for (key in originalOwners.keys()) if (key != owner) {
            val old = originalOwners.getJSONArray(key)
            val next = after.getJSONObject("owners").getJSONArray(key)
            check(old.toString() == next.toString()) { "Unrelated owner changed: $key" }
            unchanged++
            for (i in 0 until old.length()) for (pair in listOf("geometry" to "geometries", "texture" to "textures")) {
                val resource = old.getJSONObject(i).getString(pair.first)
                check(before.getJSONObject(pair.second).getJSONObject(resource).getInt("identity") == after.getJSONObject(pair.second).getJSONObject(resource).getInt("identity"))
            }
        }
        check(originalOwners.getJSONArray(owner).toString() != after.getJSONObject("owners").getJSONArray(owner).toString())
        val stale = packets.replaceOwner(fixture, owner, token)
        check(!stale.accepted)
        check(after.toString() == packets.diagnostics().toString()) { "Stale update allocated resources" }
        result.put("unchangedOtherOwners", unchanged)
            .put("failureRolledBack", true)
            .put("staleRejectedWithoutAllocation", true)
            .put("localGpuSwapPassed", true)
            .put("scope", "GPU resource/attachment checks; frame submission is not measured screen presentation")
        onSuccess(result)
    } catch (error: Throwable) {
        result.put("failure", error.javaClass.simpleName + ": " + error.message).put("localGpuSwapPassed", false)
        File(context.filesDir, "p1-owner-$fixture.json").writeText(result.toString())
        onFailure(error)
    }
}
