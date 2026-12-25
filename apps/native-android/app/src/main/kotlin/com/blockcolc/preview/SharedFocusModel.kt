package com.blockcolc.preview

import com.blockcolc.domain.DomainTime
import com.blockcolc.presentation.TimerPresentation
import com.blockcolc.presentation.TimerSurface
import com.blockcolc.storage.PlanMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

internal data class SharedFocusSnapshot(
    val epoch: String,
    val version: Long,
    val serverTime: Long,
    val phase: String,
    val planId: String?,
    val sessionId: String?,
    val origin: String?,
    val projectId: String?,
    val projectTitle: String?,
    val projectKind: String?,
    val subtaskId: String?,
    val taskTitle: String?,
    val mode: PlanMode?,
    val round: Int,
    val totalRounds: Int,
    val completedRounds: Int,
    val unsettledRounds: Int,
    val startedAt: Long?,
    val endsAt: Long?,
    val exactEndAt: Long?,
    val extensionStartedAt: Long?,
    val extensionRounds: Int,
    val automatic: Boolean,
    val focusMs: Long,
    val restMs: Long,
    val terminalRest: Boolean,
    val cancelled: Boolean,
    val extendAfterPlan: Boolean,
    val effectiveExcursions: Int,
) {
    val isActivePlan: Boolean get() = phase in setOf("focus", "extension", "rest", "ready", "report")
    val isExternal: Boolean get() = phase == "external"
    val isIdle: Boolean get() = phase == "idle"
    fun isOrigin(deviceId: String?): Boolean = deviceId != null && origin == deviceId

    fun toTimerPresentation(now: Long): TimerPresentation? {
        if (!isActivePlan || planId == null) return null
        val surface = when (phase) {
            "focus", "extension" -> TimerSurface.FOCUS
            "rest" -> TimerSurface.REST
            "ready" -> TimerSurface.WAITING
            "report" -> TimerSurface.REPORT
            else -> return null
        }
        val deadlineMs = when (surface) {
            TimerSurface.FOCUS, TimerSurface.REST -> endsAt
            TimerSurface.WAITING -> exactEndAt
            else -> null
        }
        val remaining = when (surface) {
            TimerSurface.FOCUS, TimerSurface.REST -> deadlineMs?.let { (it - now).coerceAtLeast(0L) } ?: 0L
            TimerSurface.WAITING -> {
                val left = (totalRounds - completedRounds).coerceAtLeast(1)
                exactEndAt?.let { (it - now).coerceAtLeast(0L) }
                    ?: (left * focusMs + (left - 1).coerceAtLeast(0) * restMs)
            }
            else -> 0L
        }
        return TimerPresentation(
            surface = surface,
            planId = planId,
            mode = mode ?: PlanMode.ROUNDS,
            completedRounds = completedRounds,
            totalRounds = totalRounds.coerceAtLeast(1),
            projectId = projectId,
            taskTitle = taskTitle ?: projectTitle,
            deadline = deadlineMs?.let(DomainTime::format),
            remainingMs = remaining,
            minimalReport = mode in setOf(PlanMode.MINIMAL, PlanMode.MARATHON),
            mayCancelUnstarted = false,
            mayCancelRunning = extensionStartedAt == null && totalRounds > 1 && surface in setOf(TimerSurface.FOCUS, TimerSurface.REST),
            subtaskId = subtaskId,
            integrityNotice = null,
            extensionStartedAt = extensionStartedAt?.takeIf { phase == "extension" }?.let(DomainTime::format),
        )
    }

    companion object {
        fun parse(json: JSONObject): SharedFocusSnapshot = SharedFocusSnapshot(
            epoch = json.getString("epoch"),
            version = json.getLong("version"),
            serverTime = json.getLong("serverTime"),
            phase = json.getString("phase"),
            planId = json.optString("planId").takeIf { !json.isNull("planId") && it.isNotEmpty() },
            sessionId = json.optString("sessionId").takeIf { !json.isNull("sessionId") && it.isNotEmpty() },
            origin = json.optString("origin").takeIf { !json.isNull("origin") && it.isNotEmpty() },
            projectId = json.optString("projectId").takeIf { !json.isNull("projectId") && it.isNotEmpty() },
            projectTitle = json.optString("projectTitle").takeIf { !json.isNull("projectTitle") && it.isNotEmpty() },
            projectKind = json.optString("projectKind").takeIf { !json.isNull("projectKind") && it.isNotEmpty() },
            subtaskId = json.optString("subtaskId").takeIf { !json.isNull("subtaskId") && it.isNotEmpty() },
            taskTitle = json.optString("taskTitle").takeIf { !json.isNull("taskTitle") && it.isNotEmpty() },
            mode = json.optString("mode").takeIf { !json.isNull("mode") && it.isNotEmpty() }?.let { runCatching { PlanMode.valueOf(it) }.getOrNull() },
            round = json.optInt("round", 0),
            totalRounds = json.optInt("totalRounds", 0),
            completedRounds = json.optInt("completedRounds", 0),
            unsettledRounds = json.optInt("unsettledRounds", 0),
            startedAt = json.optLong("startedAt").takeIf { !json.isNull("startedAt") && json.has("startedAt") },
            endsAt = json.optLong("endsAt").takeIf { !json.isNull("endsAt") && json.has("endsAt") },
            exactEndAt = json.optLong("exactEndAt").takeIf { !json.isNull("exactEndAt") && json.has("exactEndAt") },
            extensionStartedAt = json.optLong("extensionStartedAt").takeIf { !json.isNull("extensionStartedAt") && json.has("extensionStartedAt") },
            extensionRounds = json.optInt("extensionRounds", 0),
            automatic = json.optBoolean("automatic", false),
            focusMs = json.optLong("focusMs", 0L),
            restMs = json.optLong("restMs", 0L),
            terminalRest = json.optBoolean("terminalRest", false),
            cancelled = json.optBoolean("cancelled", false),
            extendAfterPlan = json.optBoolean("extendAfterPlan", false),
            effectiveExcursions = json.optInt("effectiveExcursions", 0),
        )
    }
}

internal data class SharedStartSpec(
    val projectId: String,
    val subtaskId: String?,
    val mode: PlanMode,
    val rounds: Int,
    val focusMs: Long,
    val restMs: Long,
    val automatic: Boolean,
    val extendAfterPlan: Boolean,
    val exactEndAt: Long?,
    val offlineStartedAt: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("projectId", projectId)
        .put("subtaskId", subtaskId ?: JSONObject.NULL)
        .put("mode", mode.name)
        .put("rounds", rounds)
        .put("focusMs", focusMs)
        .put("restMs", restMs)
        .put("automatic", automatic)
        .put("extendAfterPlan", extendAfterPlan)
        .apply {
            if (exactEndAt != null) put("exactEndAt", exactEndAt)
            if (offlineStartedAt != null) put("offlineStartedAt", offlineStartedAt)
        }
}

internal data class PendingFocusReceipt(
    val requestId: String,
    val action: String,
    val epoch: String,
    val planId: String?,
    val sessionId: String?,
    val createdAt: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("requestId", requestId)
        .put("action", action)
        .put("epoch", epoch)
        .put("planId", planId ?: JSONObject.NULL)
        .put("sessionId", sessionId ?: JSONObject.NULL)
        .put("createdAt", createdAt)

    companion object {
        fun parse(json: JSONObject) = PendingFocusReceipt(
            requestId = json.getString("requestId"),
            action = json.getString("action"),
            epoch = json.getString("epoch"),
            planId = json.optString("planId").takeIf { !json.isNull("planId") && it.isNotEmpty() },
            sessionId = json.optString("sessionId").takeIf { !json.isNull("sessionId") && it.isNotEmpty() },
            createdAt = json.getLong("createdAt"),
        )
    }
}

internal data class QueuedFocusCommand(
    val requestId: String,
    val epoch: String,
    val expectedVersion: Long,
    val planId: String?,
    val sessionId: String?,
    val action: String,
    val extrasJson: String,
    val createdAt: Long,
) {
    fun toCommandJson(version: Long): JSONObject {
        val obj = JSONObject(extrasJson)
        obj.put("requestId", requestId)
        obj.put("epoch", epoch)
        obj.put("version", version)
        obj.put("planId", planId ?: JSONObject.NULL)
        obj.put("sessionId", sessionId ?: JSONObject.NULL)
        obj.put("action", action)
        return obj
    }

    fun toJson(): JSONObject = JSONObject()
        .put("requestId", requestId)
        .put("epoch", epoch)
        .put("expectedVersion", expectedVersion)
        .put("planId", planId ?: JSONObject.NULL)
        .put("sessionId", sessionId ?: JSONObject.NULL)
        .put("action", action)
        .put("extrasJson", extrasJson)
        .put("createdAt", createdAt)

    companion object {
        fun parse(json: JSONObject) = QueuedFocusCommand(
            requestId = json.getString("requestId"),
            epoch = json.getString("epoch"),
            expectedVersion = json.getLong("expectedVersion"),
            planId = json.optString("planId").takeIf { !json.isNull("planId") && it.isNotEmpty() },
            sessionId = json.optString("sessionId").takeIf { !json.isNull("sessionId") && it.isNotEmpty() },
            action = json.getString("action"),
            extrasJson = json.optString("extrasJson", "{}"),
            createdAt = json.getLong("createdAt"),
        )
    }
}

internal data class OfflineFocusRecord(
    val localId: String,
    val accountId: String,
    val deviceName: String,
    val projectId: String,
    val subtaskId: String?,
    val projectTitle: String?,
    val taskTitle: String?,
    val mode: PlanMode,
    val startedAt: Long,
    val endedAt: Long?,
    val plannedDurationMs: Long,
    val restMs: Long,
    val rounds: Int,
    val automatic: Boolean,
    val extendAfterPlan: Boolean,
    val exactEndAt: Long?,
    val status: String, // "running" | "completed" | "completed-early" | "interrupted"
    val interruptionCategory: String? = null,
    val interruptionNote: String? = null,
    val nextStep: String? = null,
    val reportJson: String? = null,
) {
    val isRunning: Boolean get() = status == "running"

    fun toReconcileJson(): JSONObject = JSONObject()
        .put("localId", localId)
        .put("deviceName", deviceName)
        .put("projectId", projectId)
        .put("subtaskId", subtaskId ?: JSONObject.NULL)
        .put("mode", mode.name)
        .put("startedAt", startedAt)
        .put("endedAt", endedAt ?: (startedAt + plannedDurationMs))
        .put("plannedDurationMs", plannedDurationMs)
        .put("status", if (status == "running") "completed" else status)
        .put("interruptionCategory", interruptionCategory ?: JSONObject.NULL)
        .put("interruptionNote", interruptionNote ?: JSONObject.NULL)
        .put("nextStep", nextStep ?: JSONObject.NULL)
        .apply {
            if (reportJson != null) put("report", JSONObject(reportJson))
        }

    fun toStartSpec(): SharedStartSpec = SharedStartSpec(
        projectId = projectId,
        subtaskId = subtaskId,
        mode = mode,
        rounds = rounds.coerceIn(1, 24),
        focusMs = plannedDurationMs.coerceIn(60_000L, 10_800_000L),
        restMs = restMs.coerceIn(0L, 3_600_000L),
        automatic = automatic,
        extendAfterPlan = extendAfterPlan,
        exactEndAt = exactEndAt,
        offlineStartedAt = startedAt,
    )

    fun toJson(): JSONObject = JSONObject()
        .put("localId", localId)
        .put("accountId", accountId)
        .put("deviceName", deviceName)
        .put("projectId", projectId)
        .put("subtaskId", subtaskId ?: JSONObject.NULL)
        .put("projectTitle", projectTitle ?: JSONObject.NULL)
        .put("taskTitle", taskTitle ?: JSONObject.NULL)
        .put("mode", mode.name)
        .put("startedAt", startedAt)
        .put("endedAt", endedAt ?: JSONObject.NULL)
        .put("plannedDurationMs", plannedDurationMs)
        .put("restMs", restMs)
        .put("rounds", rounds)
        .put("automatic", automatic)
        .put("extendAfterPlan", extendAfterPlan)
        .put("exactEndAt", exactEndAt ?: JSONObject.NULL)
        .put("status", status)
        .put("interruptionCategory", interruptionCategory ?: JSONObject.NULL)
        .put("interruptionNote", interruptionNote ?: JSONObject.NULL)
        .put("nextStep", nextStep ?: JSONObject.NULL)
        .put("reportJson", reportJson ?: JSONObject.NULL)

    companion object {
        fun parse(json: JSONObject) = OfflineFocusRecord(
            localId = json.getString("localId"),
            accountId = json.getString("accountId"),
            deviceName = json.optString("deviceName", "Android"),
            projectId = json.getString("projectId"),
            subtaskId = json.optString("subtaskId").takeIf { !json.isNull("subtaskId") && it.isNotEmpty() },
            projectTitle = json.optString("projectTitle").takeIf { !json.isNull("projectTitle") && it.isNotEmpty() },
            taskTitle = json.optString("taskTitle").takeIf { !json.isNull("taskTitle") && it.isNotEmpty() },
            mode = runCatching { PlanMode.valueOf(json.optString("mode", "ROUNDS")) }.getOrDefault(PlanMode.ROUNDS),
            startedAt = json.getLong("startedAt"),
            endedAt = json.optLong("endedAt").takeIf { !json.isNull("endedAt") && json.has("endedAt") },
            plannedDurationMs = json.getLong("plannedDurationMs"),
            restMs = json.optLong("restMs", 0L),
            rounds = json.optInt("rounds", 1),
            automatic = json.optBoolean("automatic", false),
            extendAfterPlan = json.optBoolean("extendAfterPlan", false),
            exactEndAt = json.optLong("exactEndAt").takeIf { !json.isNull("exactEndAt") && json.has("exactEndAt") },
            status = json.getString("status"),
            interruptionCategory = json.optString("interruptionCategory").takeIf { !json.isNull("interruptionCategory") && it.isNotEmpty() },
            interruptionNote = json.optString("interruptionNote").takeIf { !json.isNull("interruptionNote") && it.isNotEmpty() },
            nextStep = json.optString("nextStep").takeIf { !json.isNull("nextStep") && it.isNotEmpty() },
            reportJson = json.optString("reportJson").takeIf { !json.isNull("reportJson") && it.isNotEmpty() },
        )
    }
}

internal data class ConflictSessionSummary(
    val id: String,
    val deviceName: String?,
    val projectTitle: String?,
    val taskTitle: String?,
    val startedAt: Long,
    val endedAt: Long,
    val actualDurationMs: Long,
    val status: String,
) {
    companion object {
        fun parse(json: JSONObject, local: Boolean) = ConflictSessionSummary(
            id = if (local) json.getString("localId") else json.getString("sessionId"),
            deviceName = json.optString("deviceName").takeIf { !json.isNull("deviceName") && it.isNotEmpty() },
            projectTitle = json.optString("projectTitle").takeIf { !json.isNull("projectTitle") && it.isNotEmpty() },
            taskTitle = json.optString("taskTitle").takeIf { !json.isNull("taskTitle") && it.isNotEmpty() },
            startedAt = json.getLong("startedAt"),
            endedAt = json.getLong("endedAt"),
            actualDurationMs = json.getLong("actualDurationMs"),
            status = json.optString("status", "completed"),
        )
    }
}

internal data class OfflineFocusConflict(
    val localId: String,
    val local: ConflictSessionSummary,
    val remote: List<ConflictSessionSummary>,
    val safeToReplace: Boolean,
    val affectsReport: Boolean,
    val affectsGoalOrReward: Boolean,
    val affectsMonument: Boolean,
    val unsafeReason: String? = null,
) {
    companion object {
        fun parse(json: JSONObject): OfflineFocusConflict {
            val remoteArr = json.getJSONArray("remote")
            val impact = json.optJSONObject("impact") ?: JSONObject()
            return OfflineFocusConflict(
                localId = json.getString("localId"),
                local = ConflictSessionSummary.parse(json.getJSONObject("local"), local = true),
                remote = List(remoteArr.length()) { ConflictSessionSummary.parse(remoteArr.getJSONObject(it), local = false) },
                safeToReplace = impact.optBoolean("safeToReplace", false),
                affectsReport = impact.optBoolean("affectsReport", false),
                affectsGoalOrReward = impact.optBoolean("affectsGoalOrReward", false),
                affectsMonument = impact.optBoolean("affectsMonument", false),
                unsafeReason = json.optString("reason").takeIf { !json.isNull("reason") && it.isNotEmpty() },
            )
        }
    }
}

internal data class SharedFocusOfflineState(
    val receipts: List<PendingFocusReceipt> = emptyList(),
    val commands: List<QueuedFocusCommand> = emptyList(),
    val records: List<OfflineFocusRecord> = emptyList(),
    val localStoppedPlanId: String? = null,
)

/** Durable atomic store for pending receipts, offline queued commands, and
 * offline temporary focus records; survives app kills and device reboots. */
internal class SharedFocusOfflineStore(private val targetFile: File) {
    private val backupFile = File(targetFile.path + ".bak")
    private val stagingFile = File(targetFile.path + ".tmp")

    @Synchronized fun read(): SharedFocusOfflineState {
        val source = when {
            targetFile.isFile -> targetFile
            backupFile.isFile -> backupFile
            else -> return SharedFocusOfflineState()
        }
        return runCatching {
            val root = JSONObject(source.readText(Charsets.UTF_8))
            val receiptsArr = root.optJSONArray("receipts") ?: JSONArray()
            val commandsArr = root.optJSONArray("commands") ?: JSONArray()
            val recordsArr = root.optJSONArray("records") ?: JSONArray()
            SharedFocusOfflineState(
                receipts = List(receiptsArr.length()) { PendingFocusReceipt.parse(receiptsArr.getJSONObject(it)) },
                commands = List(commandsArr.length()) { QueuedFocusCommand.parse(commandsArr.getJSONObject(it)) },
                records = List(recordsArr.length()) { OfflineFocusRecord.parse(recordsArr.getJSONObject(it)) },
                localStoppedPlanId = root.optString("localStoppedPlanId").takeIf { !root.isNull("localStoppedPlanId") && it.isNotEmpty() },
            )
        }.getOrElse { SharedFocusOfflineState() }
    }

    @Synchronized fun update(transform: (SharedFocusOfflineState) -> SharedFocusOfflineState): SharedFocusOfflineState {
        val next = transform(read())
        val root = JSONObject()
            .put("receipts", JSONArray(next.receipts.map { it.toJson() }))
            .put("commands", JSONArray(next.commands.map { it.toJson() }))
            .put("records", JSONArray(next.records.map { it.toJson() }))
            .put("localStoppedPlanId", next.localStoppedPlanId ?: JSONObject.NULL)
        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        targetFile.parentFile?.mkdirs()
        FileOutputStream(stagingFile).use { stream ->
            stream.write(bytes)
            stream.fd.sync()
        }
        if (targetFile.isFile) {
            runCatching { targetFile.copyTo(backupFile, overwrite = true) }
        }
        val replaced = stagingFile.renameTo(targetFile) || run {
            targetFile.delete()
            stagingFile.renameTo(targetFile)
        }
        if (!replaced) {
            stagingFile.copyTo(targetFile, overwrite = true)
            stagingFile.delete()
        }
        backupFile.delete()
        return next
    }

    @Synchronized fun clear() {
        targetFile.delete()
        backupFile.delete()
        stagingFile.delete()
    }
}
