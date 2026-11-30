package com.blockcolc.preview

import com.blockcolc.storage.NativeStateStore
import com.blockcolc.storage.StoredState
import com.blockcolc.storage.android.AndroidStateDatabase
import org.json.JSONArray
import org.json.JSONObject

internal fun readWorldWorkspace(test: ImmersivePageInstrumentation): StoredState {
    val name = checkNotNull(test.targetContext.getSharedPreferences("p2-storage", 0).getString("database", null))
    return AndroidStateDatabase(test.targetContext, name).use { db -> checkNotNull(NativeStateStore(db).load()) }
}

internal fun workspaceReceipt(state: StoredState): JSONObject {
    val doc = state.domain.focusControlJson()
    val plan = state.recovery.plan
    val projectIds = JSONArray()
    val savedProjects = JSONArray()
    val projects = doc.getJSONArray("projects")
    for (i in 0 until projects.length()) {
        val project = projects.getJSONObject(i)
        projectIds.put(project.getString("id"))
        savedProjects.put(JSONObject().put("id", project.getString("id")).put("title", project.opt("title"))
            .put("status", project.opt("status")).put("blueprintId", project.opt("blueprintId")))
    }
    return JSONObject().put("revision", state.token.revision).put("generation", state.token.replacementGeneration)
        .put("domainSha256", state.domain.sha256).put("projectIds", projectIds).put("projects", savedProjects)
        .put("activeProjectId", doc.opt("activeProjectId")).put("session", doc.opt("activeFocusSession"))
        .put("historyCount", doc.getJSONArray("focusHistory").length()).put("reportCount", doc.getJSONArray("progressReports").length())
        .put("plan", plan?.let { JSONObject().put("id", it.id).put("phase", it.phase.name).put("projectId", it.projectId)
            .put("subtaskId", it.subtaskId).put("mode", it.mode.name).put("durationMs", it.focusDurationMs)
            .put("sessionId", it.currentSessionId).put("endsAt", it.phaseEndsAt).put("totalRounds", it.totalRounds)
            .put("terminalRest", it.terminalRest).put("exactEndAt", it.exactEndAt ?: JSONObject.NULL) } ?: JSONObject.NULL)
}

internal fun worldTravelSettled(frame: JSONObject): Boolean {
    val navigation = frame.optJSONObject("navigation") ?: return false
    return !navigation.optBoolean("transitionActive", true) && !navigation.optBoolean("crossingRoom", true) &&
        !frame.optBoolean("fencePending") && frame.isNull("pendingPresentation")
}

internal fun shotReceipt(frame: JSONObject?): JSONObject? {
    frame ?: return null
    val result = JSONObject().put("frame", frame.optLong("frames")).put("gpuReady", frame.optLong("gpuReadyFrames"))
        .put("camera", frame.opt("camera")).put("presentation", frame.opt("presentationIdentity"))
    frame.optJSONObject("navigation")?.let { n ->
        result.put("transitionActive", n.opt("transitionActive")).put("crossingRoom", n.opt("crossingRoom"))
        result.put("pick", JSONObject().put("id", n.opt("lastPickId")).put("count", n.optLong("pickCount"))
            .put("pending", n.optBoolean("pickPending")).put("durationMs", n.optDouble("lastPickMs", 0.0)))
    }
    frame.optJSONObject("interior")?.let { room ->
        result.put("room", JSONObject().put("active", room.opt("active"))
            .put("sequence", room.opt("sequence")).put("presentedSequence", room.opt("presentedSequence")))
    }
    for (key in listOf("worldViewport", "surfaceWidth", "surfaceHeight", "interfaceShot", "interfaceBuilding", "interfaceNoon", "interfaceOutline", "interfaceLighting", "interfaceCameraRadius",
        "interfaceCameraPitch", "interfaceCameraAzimuth", "environmentVersion", "nightActive", "sceneMotionEnabled",
        "interfacePlacementMs", "interfaceShapingMs", "interfaceSurveyMs", "interfaceQueueMs", "interfaceUploadMs", "interfaceContourMs",
        "interfaceRevisitCache", "surfaceCreations", "surfaceSizeChanges", "surfaceDestructions", "surfaceRemounts",
        "firstSurfaceCreatedElapsedNs", "firstGpuFenceElapsedNs", "windowChanges", "windowResizes", "swapReady")) {
        if (frame.has(key)) result.put(key, frame.opt(key))
    }
    return result
}
