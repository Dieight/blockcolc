package com.blockcolc.preview

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.StrictJson
import com.blockcolc.focus.ReachedDeadline
import com.blockcolc.focus.TimedPhase
import com.blockcolc.presentation.FocusDecision
import com.blockcolc.presentation.ReportDraft
import com.blockcolc.storage.PlanMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal sealed class SharedCommandOutcome {
    data class Applied(val snapshot: SharedFocusSnapshot, val outcome: String) : SharedCommandOutcome()
    data class OfflineQueued(val planId: String?) : SharedCommandOutcome()
    object OfflineStartAllowed : SharedCommandOutcome()
    data class Failed(val code: String) : SharedCommandOutcome()
}

/** Coordinates /v1/focus/ fast-path reads, foreground SSE pushes, command
 * routing, and durable offline temporary focus + conflict reconciliation. */
internal class SharedFocusCoordinator(
    private val context: Context,
    private val runtime: PreviewRuntime,
    private val transport: CloudTransport,
    private val worker: ScheduledExecutorService,
    private val serverClock: CloudServerClock,
    private val api: (path: String, method: String, body: JSONObject?, timeoutMillis: Long?) -> JSONObject,
    private val currentSession: () -> CloudSession?,
    private val currentView: () -> CloudView,
    private val publish: ((CloudView) -> CloudView) -> Unit,
    private val triggerWorkspaceSync: () -> Unit,
    private val ioAllowed: () -> Boolean,
    directory: File,
    private val deviceId: () -> String,
    private val isolated: Boolean,
) {
    private val offlineStore = SharedFocusOfflineStore(File(directory, if (isolated) "shared-focus-offline-isolated.json" else "shared-focus-offline.json"))
    private val streamGate = Any()
    private var closeStreamHandle: (() -> Unit)? = null
    private var reconnectFuture: ScheduledFuture<*>? = null
    private var reconnectBackoffMs = 2_000L
    private var foreground = false
    private val reconciling = AtomicBoolean(false)
    @Volatile private var lastSnapshot: SharedFocusSnapshot? = null

    fun snapshot(): SharedFocusSnapshot? = lastSnapshot

    fun loadOfflineState() {
        val state = offlineStore.read()
        val account = currentSession()?.account
        val mine = if (account == null) emptyList() else state.records.filter { it.accountId == account }
        val running = mine.firstOrNull { it.isRunning }
        val finishedCount = mine.count { !it.isRunning } + state.commands.size
        publish { view ->
            view.copy(
                offlineRunning = running,
                offlinePendingCount = finishedCount,
                sharedFocusOfflineStoppedPlanId = state.localStoppedPlanId,
            )
        }
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (!active) {
            closeStream()
            return
        }
        if (currentView().sharedFocusEnabled && currentSession() != null) {
            worker.execute {
                fetchCurrentSilent()
                openStreamIfNeeded()
                reconcileIfNeeded()
            }
        }
    }

    fun onSharedFocusStatus(enabled: Boolean) {
        if (!enabled) {
            closeStream()
            lastSnapshot = null
            publish { it.copy(sharedFocusEnabled = false, sharedFocus = null, sharedFocusError = null, focusConflicts = emptyList()) }
            return
        }
        publish { it.copy(sharedFocusEnabled = true) }
        if (foreground) openStreamIfNeeded()
    }

    fun fetchCurrent(): SharedFocusSnapshot {
        val sent = SystemClock.elapsedRealtime()
        val json = api("focus/current", "GET", null, 8000)
        val snap = SharedFocusSnapshot.parse(json)
        serverClock.record(snap.serverTime, (sent + SystemClock.elapsedRealtime()) / 2)
        applySnapshot(snap, fromEvent = false)
        return snap
    }

    fun fetchCurrentSilent(): SharedFocusSnapshot? {
        if (!ioAllowed() || currentSession() == null) return null
        return try {
            fetchCurrent()
        } catch (error: Exception) {
            val code = classifyError(error)
            if (code == "SHARED_FOCUS_DISABLED") {
                onSharedFocusStatus(false)
            } else {
                publish { it.copy(sharedFocusError = code) }
            }
            null
        }
    }

    fun applySnapshot(snap: SharedFocusSnapshot, fromEvent: Boolean) {
        val prev = lastSnapshot
        val session = currentSession()
        if (prev != null && prev.epoch == snap.epoch && snap.version < prev.version) return
        lastSnapshot = snap
        serverClock.record(snap.serverTime, SystemClock.elapsedRealtime())

        val state = offlineStore.read()
        val myOfflineRunning = session?.let { s -> state.records.firstOrNull { it.accountId == s.account && it.isRunning } }
        val stoppedPlanId = state.localStoppedPlanId?.takeIf { snap.planId == it && snap.isActivePlan }
        if (stoppedPlanId != state.localStoppedPlanId) {
            offlineStore.update { it.copy(localStoppedPlanId = stoppedPlanId) }
        }
        val isOrigin = snap.isOrigin(deviceId()) && stoppedPlanId == null
        runCatching {
            runtime.cloudPermission(
                owned = false,
                bound = session != null,
                sharedFocus = true,
                sharedOrigin = isOrigin,
                offlineTemporary = myOfflineRunning != null,
            ).get()
        }
        publish { view ->
            view.copy(
                sharedFocusEnabled = true,
                sharedFocus = snap,
                sharedFocusError = null,
                sharedFocusOfflineStoppedPlanId = stoppedPlanId,
                offlineRunning = myOfflineRunning,
                offlinePendingCount = session?.let { s -> state.records.count { it.accountId == s.account && !it.isRunning } }.orEmptyInt() + state.commands.size,
            )
        }
        if (fromEvent && (prev == null || prev.version != snap.version || prev.epoch != snap.epoch)) {
            // Pull authoritative focus delta in background so local SQLite + world + report pool match.
            triggerWorkspaceSync()
        }
    }

    private fun Int?.orEmptyInt() = this ?: 0

    fun openStreamIfNeeded() {
        val login = currentSession() ?: return
        if (!foreground || !ioAllowed() || !currentView().sharedFocusEnabled) return
        synchronized(streamGate) {
            if (closeStreamHandle != null) return
            reconnectFuture?.cancel(false)
            reconnectFuture = null
            closeStreamHandle = transport.openEventStream(
                path = "/v1/focus/events",
                token = login.token,
                onEvent = { payload ->
                    reconnectBackoffMs = 2_000L
                    worker.execute {
                        runCatching { SharedFocusSnapshot.parse(payload) }.getOrNull()?.let { snap ->
                            applySnapshot(snap, fromEvent = true)
                            reconcileIfNeeded()
                        }
                    }
                },
                onClosed = { cause ->
                    synchronized(streamGate) { closeStreamHandle = null }
                    val failure = (cause as? CloudFailure)?.code
                    if (failure == "SHARED_FOCUS_DISABLED") {
                        worker.execute { onSharedFocusStatus(false) }
                        return@openEventStream
                    }
                    if (failure == "UNAUTHORIZED") return@openEventStream
                    if (foreground && currentSession()?.token == login.token && currentView().sharedFocusEnabled && !worker.isShutdown) {
                        val delayMs = reconnectBackoffMs
                        reconnectBackoffMs = (reconnectBackoffMs * 2).coerceAtMost(20_000L)
                        synchronized(streamGate) {
                            reconnectFuture?.cancel(false)
                            reconnectFuture = worker.schedule({
                                if (foreground && currentSession()?.token == login.token && currentView().sharedFocusEnabled) {
                                    fetchCurrentSilent()
                                    openStreamIfNeeded()
                                }
                            }, delayMs, TimeUnit.MILLISECONDS)
                        }
                    }
                },
            )
        }
    }

    fun closeStream() {
        synchronized(streamGate) {
            reconnectFuture?.cancel(false)
            reconnectFuture = null
            val handle = closeStreamHandle
            closeStreamHandle = null
            handle?.invoke()
        }
    }

    fun reset() {
        closeStream()
        lastSnapshot = null
        reconnectBackoffMs = 2_000L
    }

    fun sendStart(requestId: String, spec: SharedStartSpec): SharedCommandOutcome {
        val current = lastSnapshot ?: fetchCurrentSilent()
        if (current == null) {
            // Truly offline when idle -> allow local offline temporary focus.
            return SharedCommandOutcome.OfflineStartAllowed
        }
        val body = JSONObject().put("spec", spec.toJson())
        return sendCommand(
            action = "start",
            requestId = requestId,
            base = current,
            extras = body,
            allowOfflineStart = true,
            allowOfflineQueue = false,
        )
    }

    fun sendResume(requestId: String, automatic: Boolean): SharedCommandOutcome {
        val current = lastSnapshot ?: fetchCurrentSilent() ?: return SharedCommandOutcome.Failed("NETWORK_UNAVAILABLE")
        return sendCommand(
            action = "resume",
            requestId = requestId,
            base = current,
            extras = JSONObject().put("automatic", automatic),
            allowOfflineStart = false,
            allowOfflineQueue = false,
        )
    }

    fun sendDecision(requestId: String, decision: FocusDecision): SharedCommandOutcome {
        val current = lastSnapshot ?: fetchCurrentSilent()
        if (current == null) return SharedCommandOutcome.Failed("NETWORK_UNAVAILABLE")
        val (action, extras) = when (decision) {
            FocusDecision.CompleteEarly -> "early" to JSONObject()
            FocusDecision.EndRest -> "skipRest" to JSONObject()
            FocusDecision.FinishExtension -> "finishExtension" to JSONObject()
            is FocusDecision.Interrupt -> "interrupt" to JSONObject()
                .put("category", decision.reason?.key ?: JSONObject.NULL)
                .put("note", decision.note?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            is FocusDecision.Cancel -> "cancel" to JSONObject()
                .put("category", decision.reason?.key ?: JSONObject.NULL)
                .put("note", decision.note?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
        }
        return sendCommand(
            action = action,
            requestId = requestId,
            base = current,
            extras = extras,
            allowOfflineStart = false,
            allowOfflineQueue = true,
        )
    }

    fun sendReport(requestId: String, draft: ReportDraft): SharedCommandOutcome {
        val current = lastSnapshot ?: fetchCurrentSilent() ?: return SharedCommandOutcome.Failed("NETWORK_UNAVAILABLE")
        val extras = JSONObject()
        if (current.mode == PlanMode.ROUNDS) {
            val single = draft.tasks.firstOrNull()
            val step = single?.let { draft.nextSteps["task:${it.taskId}"] }
                ?.trim { it.isWhitespace() || it == '\uFEFF' }
                ?.takeIf { it.isNotEmpty() }
            extras.put("progressBasisPoints", single?.progress ?: 0)
            extras.put("nextStep", step ?: JSONObject.NULL)
        } else {
            val habits = JSONArray()
            for (h in draft.habits) {
                habits.put(JSONObject().put("projectId", h.projectId).put("rounds", h.rounds))
            }
            val entries = JSONArray()
            for (e in draft.tasks) {
                if (e.rounds <= 0) continue
                val step = draft.nextSteps["task:${e.taskId}"]
                    ?.trim { it.isWhitespace() || it == '\uFEFF' }
                    ?.takeIf { it.isNotEmpty() }
                entries.put(
                    JSONObject()
                        .put("projectId", e.projectId)
                        .put("subtaskId", e.taskId)
                        .put("progressBasisPoints", e.progress)
                        .put("rounds", e.rounds)
                        .put("nextStep", step ?: JSONObject.NULL),
                )
            }
            extras.put("entries", entries)
            extras.put("habitAllocations", habits)
            val order = draft.resolvedOrder()
            if (order.isNotEmpty()) extras.put("allocationOrder", JSONArray(order))
        }
        return sendCommand(
            action = "report",
            requestId = requestId,
            base = current,
            extras = extras,
            allowOfflineStart = false,
            allowOfflineQueue = false,
        )
    }

    fun sendPartialHabitReport(requestId: String, habitProjectId: String, rounds: Int): SharedCommandOutcome {
        val current = lastSnapshot ?: fetchCurrentSilent() ?: return SharedCommandOutcome.Failed("NETWORK_UNAVAILABLE")
        val extras = JSONObject()
            .put("partialHabit", true)
            .put("entries", JSONArray())
            .put("habitAllocations", JSONArray().put(JSONObject().put("projectId", habitProjectId).put("rounds", rounds)))
        return sendCommand(
            action = "report",
            requestId = requestId,
            base = current,
            extras = extras,
            allowOfflineStart = false,
            allowOfflineQueue = false,
        )
    }

    fun sendLifecycle(foreground: Boolean, reason: String) {
        if (!ioAllowed() || currentSession() == null) return
        val current = lastSnapshot ?: return
        if (!current.isOrigin(deviceId()) || current.phase !in setOf("focus", "extension")) return
        val action = if (foreground) "foreground" else "background"
        val extras = if (foreground) JSONObject() else JSONObject().put("reason", reason)
        runCatching {
            sendCommand(
                action = action,
                requestId = "life:" + UUID.randomUUID().toString(),
                base = current,
                extras = extras,
                allowOfflineStart = false,
                allowOfflineQueue = false,
                trackReceipt = false,
            )
        }
    }

    private fun sendCommand(
        action: String,
        requestId: String,
        base: SharedFocusSnapshot,
        extras: JSONObject,
        allowOfflineStart: Boolean,
        allowOfflineQueue: Boolean,
        trackReceipt: Boolean = true,
    ): SharedCommandOutcome {
        val safeId = sanitizeRequestId(requestId)
        val payload = JSONObject(extras.toString())
            .put("requestId", safeId)
            .put("epoch", base.epoch)
            .put("version", base.version)
            .put("planId", base.planId ?: JSONObject.NULL)
            .put("sessionId", base.sessionId ?: JSONObject.NULL)
            .put("action", action)
        if (trackReceipt) {
            offlineStore.update { state ->
                val filtered = state.receipts.filterNot { it.requestId == safeId }.takeLast(31)
                state.copy(
                    receipts = filtered + PendingFocusReceipt(
                        requestId = safeId,
                        action = action,
                        epoch = base.epoch,
                        planId = base.planId,
                        sessionId = base.sessionId,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
        return try {
            val reply = api("focus/command", "POST", payload, 10_000)
            val outcome = reply.getString("outcome")
            val updated = SharedFocusSnapshot.parse(reply.getJSONObject("current"))
            if (trackReceipt) {
                offlineStore.update { state ->
                    state.copy(receipts = state.receipts.filterNot { it.requestId == safeId })
                }
            }
            applySnapshot(updated, fromEvent = true)
            SharedCommandOutcome.Applied(updated, outcome)
        } catch (error: Exception) {
            val code = classifyError(error)
            val transient = code in setOf("NETWORK_UNAVAILABLE", "REQUEST_TIMEOUT", "TLS_UNAVAILABLE")
            if (!transient && trackReceipt) {
                offlineStore.update { state ->
                    state.copy(receipts = state.receipts.filterNot { it.requestId == safeId })
                }
            }
            if (transient && allowOfflineStart && base.isIdle) {
                return SharedCommandOutcome.OfflineStartAllowed
            }
            if (transient && allowOfflineQueue && base.isActivePlan) {
                // Stop local alarms/notifications immediately; do NOT claim all devices stopped until confirmed.
                val queued = QueuedFocusCommand(
                    requestId = safeId,
                    epoch = base.epoch,
                    expectedVersion = base.version,
                    planId = base.planId,
                    sessionId = base.sessionId,
                    action = action,
                    extrasJson = extras.toString(),
                    createdAt = System.currentTimeMillis(),
                )
                offlineStore.update { state ->
                    state.copy(
                        commands = (state.commands.filterNot { it.requestId == safeId } + queued).takeLast(16),
                        localStoppedPlanId = base.planId,
                    )
                }
                runCatching {
                    runtime.cloudPermission(
                        owned = false,
                        bound = true,
                        sharedFocus = true,
                        sharedOrigin = false,
                        offlineTemporary = false,
                    ).get()
                }
                loadOfflineState()
                return SharedCommandOutcome.OfflineQueued(base.planId)
            }
            SharedCommandOutcome.Failed(code)
        }
    }

    fun startOfflineTemporaryRecord(spec: SharedStartSpec, projectTitle: String?, taskTitle: String?, startedAt: Long): OfflineFocusRecord {
        val account = currentSession()?.account.orEmpty()
        val record = OfflineFocusRecord(
            localId = "offline:" + UUID.randomUUID().toString(),
            accountId = account,
            deviceName = Build.MODEL.take(64).ifBlank { "Android" },
            projectId = spec.projectId,
            subtaskId = spec.subtaskId,
            projectTitle = projectTitle,
            taskTitle = taskTitle,
            mode = spec.mode,
            startedAt = startedAt,
            endedAt = null,
            plannedDurationMs = spec.focusMs,
            restMs = spec.restMs,
            rounds = spec.rounds,
            automatic = spec.automatic,
            extendAfterPlan = spec.extendAfterPlan,
            exactEndAt = spec.exactEndAt,
            status = "running",
        )
        offlineStore.update { state ->
            state.copy(records = (state.records.filterNot { it.accountId == account && it.isRunning } + record).takeLast(64))
        }
        runCatching {
            runtime.cloudPermission(
                owned = false,
                bound = true,
                sharedFocus = true,
                sharedOrigin = false,
                offlineTemporary = true,
            ).get()
        }
        loadOfflineState()
        return record
    }

    fun finishOfflineTemporaryRecord(
        status: String,
        endedAt: Long,
        interruptionCategory: String? = null,
        interruptionNote: String? = null,
        nextStep: String? = null,
        reportJson: String? = null,
    ) {
        val account = currentSession()?.account ?: return
        offlineStore.update { state ->
            val updated = state.records.map { row ->
                if (row.accountId == account && row.isRunning) {
                    row.copy(
                        endedAt = endedAt.coerceAtLeast(row.startedAt + 1000L),
                        status = status,
                        interruptionCategory = interruptionCategory,
                        interruptionNote = interruptionNote,
                        nextStep = nextStep,
                        reportJson = reportJson,
                    )
                } else row
            }
            state.copy(records = updated)
        }
        runCatching {
            runtime.cloudPermission(
                owned = false,
                bound = true,
                sharedFocus = true,
                sharedOrigin = false,
                offlineTemporary = false,
            ).get()
        }
        loadOfflineState()
    }

    fun attachOfflineReport(reportJson: String, nextStep: String?) {
        val account = currentSession()?.account ?: return
        offlineStore.update { state ->
            val idx = state.records.indexOfLast { it.accountId == account && !it.isRunning && it.reportJson == null }
            if (idx < 0) return@update state
            val list = state.records.toMutableList()
            list[idx] = list[idx].copy(reportJson = reportJson, nextStep = nextStep ?: list[idx].nextStep)
            state.copy(records = list)
        }
        loadOfflineState()
    }

    fun reconcileIfNeeded(resolutions: Map<String, String> = emptyMap()) {
        val login = currentSession() ?: return
        if (!ioAllowed() || !currentView().sharedFocusEnabled) return
        val currentOffline = offlineStore.read()
        val myRecords = currentOffline.records.filter { it.accountId == login.account }
        if (currentOffline.receipts.isEmpty() && currentOffline.commands.isEmpty() && myRecords.isEmpty() && resolutions.isEmpty()) return
        if (!reconciling.compareAndSet(false, true)) return
        try {
            // 1. Verify pending receipts first so an already-accepted start/cancel is never duplicated.
            val receiptIds = currentOffline.receipts.map { it.requestId }.distinct().take(32)
            var current = lastSnapshot ?: fetchCurrent()
            if (receiptIds.isNotEmpty()) {
                val reply = api("focus/receipts", "POST", JSONObject().put("requestIds", JSONArray(receiptIds)), 8000)
                current = SharedFocusSnapshot.parse(reply.getJSONObject("current"))
                applySnapshot(current, fromEvent = false)
                val accepted = reply.getJSONObject("receipts")
                val acceptedSet = accepted.keys().asSequence().toSet()
                offlineStore.update { state ->
                    // Drop any confirmed receipt AND any receipts older than 24h or from an older epoch.
                    val now = System.currentTimeMillis()
                    state.copy(
                        receipts = state.receipts.filter { r ->
                            r.requestId !in acceptedSet && r.epoch == current.epoch && now - r.createdAt < 86_400_000L
                        },
                        commands = state.commands.filterNot { it.requestId in acceptedSet },
                    )
                }
            }

            // 2. Flush queued offline commands ONLY if the server is still on the exact same plan & round.
            val afterReceipts = offlineStore.read()
            for (cmd in afterReceipts.commands) {
                val stillMatches = current.epoch == cmd.epoch &&
                    current.planId == cmd.planId &&
                    current.sessionId == cmd.sessionId &&
                    current.isActivePlan
                if (!stillMatches) {
                    // Stale cancel/stop: never touch a newer round or new plan!
                    offlineStore.update { st -> st.copy(commands = st.commands.filterNot { it.requestId == cmd.requestId }) }
                    continue
                }
                val reply = api("focus/command", "POST", cmd.toCommandJson(current.version), 10_000)
                current = SharedFocusSnapshot.parse(reply.getJSONObject("current"))
                applySnapshot(current, fromEvent = true)
                offlineStore.update { st ->
                    st.copy(
                        commands = st.commands.filterNot { it.requestId == cmd.requestId },
                        localStoppedPlanId = null,
                    )
                }
            }

            // 3. Adopt a still-running offline temporary focus onto idle cloud preserving its original startedAt.
            val afterCommands = offlineStore.read()
            val running = afterCommands.records.firstOrNull { it.accountId == login.account && it.isRunning }
            if (running != null) {
                val now = serverClock.now(true) ?: System.currentTimeMillis()
                if (running.startedAt + running.plannedDurationMs <= now) {
                    // Already elapsed while offline: convert into a completed offline record for interval reconciliation.
                    finishOfflineTemporaryRecord("completed", running.startedAt + running.plannedDurationMs)
                } else if (current.isIdle) {
                    val adoptReq = "adopt:" + running.localId.removePrefix("offline:")
                    val adoptSpec = running.toStartSpec()
                    val outcome = sendCommand(
                        action = "start",
                        requestId = adoptReq,
                        base = current,
                        extras = JSONObject().put("spec", adoptSpec.toJson()),
                        allowOfflineStart = false,
                        allowOfflineQueue = false,
                    )
                    if (outcome is SharedCommandOutcome.Applied && outcome.outcome in setOf("applied", "replayed")) {
                        current = outcome.snapshot
                        offlineStore.update { st -> st.copy(records = st.records.filterNot { it.localId == running.localId }) }
                        runCatching {
                            runtime.cloudPermission(
                                owned = false,
                                bound = true,
                                sharedFocus = true,
                                sharedOrigin = current.isOrigin(deviceId()),
                                offlineTemporary = false,
                            ).get()
                        }
                    }
                }
            }

            // 4. Reconcile finished offline records via /v1/focus/reconcile.
            val readyRecords = offlineStore.read().records.filter { it.accountId == login.account && !it.isRunning }
            if (readyRecords.isNotEmpty()) {
                val body = JSONObject()
                    .put("requestId", "reconcile:" + UUID.randomUUID().toString())
                    .put("epoch", current.epoch)
                    .put("records", JSONArray(readyRecords.map { it.toReconcileJson() }))
                if (resolutions.isNotEmpty()) {
                    val resArr = JSONArray()
                    for ((id, choice) in resolutions) {
                        resArr.put(JSONObject().put("localId", id).put("choice", choice))
                    }
                    body.put("resolutions", resArr)
                }
                val reply = api("focus/reconcile", "POST", body, 15_000)
                val merged = reply.optJSONArray("mergedIds").toStringSet()
                val resolved = reply.optJSONArray("resolvedIds").toStringSet()
                val doneIds = merged + resolved
                if (doneIds.isNotEmpty()) {
                    offlineStore.update { st -> st.copy(records = st.records.filterNot { it.localId in doneIds }) }
                }
                val conflictsList = buildList {
                    val cArr = reply.optJSONArray("conflicts")
                    if (cArr != null) for (i in 0 until cArr.length()) add(OfflineFocusConflict.parse(cArr.getJSONObject(i)))
                    val uArr = reply.optJSONArray("unsafeConflicts")
                    if (uArr != null) for (i in 0 until uArr.length()) add(OfflineFocusConflict.parse(uArr.getJSONObject(i)))
                }
                val updated = SharedFocusSnapshot.parse(reply.getJSONObject("current"))
                applySnapshot(updated, fromEvent = doneIds.isNotEmpty())
                publish { it.copy(focusConflicts = conflictsList) }
            } else {
                publish { it.copy(focusConflicts = emptyList()) }
            }
            loadOfflineState()
        } catch (error: Exception) {
            android.util.Log.w("BlockcolcCloud", "Offline focus reconciliation deferred: ${classifyError(error)}")
        } finally {
            reconciling.set(false)
        }
    }

    fun onDeadlineReached(done: () -> Unit) {
        worker.execute {
            try {
                val before = lastSnapshot
                val after = fetchCurrentSilent()
                if (after != null) {
                    val endedPhase = when {
                        before?.phase in setOf("focus", "extension") && after.phase != before?.phase -> TimedPhase.FOCUS
                        before?.phase == "rest" && after.phase != "rest" -> TimedPhase.REST
                        else -> null
                    }
                    if (endedPhase != null && (before?.isOrigin(deviceId()) == true || after.isOrigin(deviceId()))) {
                        runCatching { runtime.platform.phaseEnded(ReachedDeadline(endedPhase, after.serverTime)) }
                    }
                    triggerWorkspaceSync()
                }
            } finally {
                done()
            }
        }
    }

    private fun sanitizeRequestId(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_:-]"), "_")
        return when {
            cleaned.length in 8..128 -> cleaned
            cleaned.length < 8 -> ("req:" + cleaned + ":" + UUID.randomUUID().toString()).take(64)
            else -> StrictJson.sha(raw).take(64)
        }
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        return buildSet { for (i in 0 until length()) add(getString(i)) }
    }

    private fun classifyError(error: Throwable): String {
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        return causes.filterIsInstance<CloudFailure>().firstOrNull()?.code ?: when {
            causes.any { it is OutOfMemoryError } -> "CLOUD_DEVICE_MEMORY_LIMIT"
            causes.any { it is javax.net.ssl.SSLException } -> "TLS_UNAVAILABLE"
            causes.any { it is SocketTimeoutException } -> "REQUEST_TIMEOUT"
            else -> "NETWORK_UNAVAILABLE"
        }
    }
}
