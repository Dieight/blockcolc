package com.blockcolc.preview

import android.os.Process
import com.blockcolc.presentation.AchievementAttention
import com.blockcolc.presentation.DailyRewardRegistration
import com.blockcolc.presentation.WorkspaceDetails
import com.blockcolc.presentation.WorkspacePreparation
import com.blockcolc.presentation.WorkspaceProjection
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONObject
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal data class WorkspaceKey(val room: String, val sha: String, val date: String)

/** Actor-confined workspace projection cache and background history/reward worker. */
internal class PreviewWorkspaceProjector(
    private val actor: Executor,
    private val isRecordingTest: () -> Boolean,
    private val currentLatest: () -> PreviewSnapshot,
    private val currentWorld: () -> CommittedWorldInput?,
    private val currentCatalog: () -> BuiltinBlueprintCatalog?,
    private val currentAttention: () -> AchievementAttention,
    private val publish: (PreviewSnapshot) -> Unit,
) {
    private class WorkspaceJob(var key: WorkspaceKey, val preparation: WorkspacePreparation, var observe: Boolean) {
        var future: Future<*>? = null
    }

    private var workspaceCache: Pair<WorkspaceKey, WorkspaceProjection>? = null
    private var pendingWorkspace: WorkspaceJob? = null
    private var historyMayStart = false
    private var dailyRewardBlueprints: Future<Map<String, JSONObject>>? = null
    private val worker by lazy {
        Executors.newSingleThreadExecutor { work ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "blockcolc-history")
        }
    }

    fun preparedDailyBlueprints(): Map<String, JSONObject> =
        dailyRewardBlueprints?.takeIf { it.isDone }?.let { runCatching { it.get() }.getOrNull() }.orEmpty()

    fun clearDailyBlueprints() {
        dailyRewardBlueprints?.cancel(false)
        dailyRewardBlueprints = null
    }

    fun cancelPending() {
        pendingWorkspace?.future?.cancel(false)
        pendingWorkspace = null
    }

    fun project(s: JSONObject, now: Long, key: WorkspaceKey, focusBase: WorkspaceKey?, observe: Boolean): WorkspaceProjection {
        fun reusable(candidate: WorkspaceKey) = candidate == key || candidate == focusBase
        workspaceCache?.takeIf { reusable(it.first) }?.second?.let { workspace ->
            workspaceCache = key to workspace
            return workspace
        }
        pendingWorkspace?.takeIf { reusable(it.key) }?.let { job ->
            job.key = key
            job.observe = job.observe || observe
            return job.preparation.summary
        }
        cancelPending()
        if (!currentLatest().ready && !isRecordingTest() && s.getJSONArray("focusHistory").length() > 0) {
            val preparation = NativeStartupTrace.measure("workspace-summary-projection", benchmark = true) {
                WorkspaceProjection.prepare(s, now)
            }
            pendingWorkspace = WorkspaceJob(key, preparation, observe)
            return preparation.summary
        }
        return NativeStartupTrace.measure("workspace-history-projection", benchmark = true) {
            WorkspaceProjection.from(s, now)
        }.also { workspaceCache = key to it }
    }

    fun attention(room: String, workspace: WorkspaceProjection, observe: Boolean): Result<Set<String>> =
        if (observe && workspace.details == WorkspaceDetails.READY) {
            runCatching {
                currentAttention().observe(room, workspace.achievements.filter { it.unlocked }.map { it.definition.id }.toSet())
            }
        } else Result.success(emptySet())

    fun allocations(workspace: WorkspaceProjection): List<AllocationRow> =
        if (BuildConfig.NATIVE_DIAGNOSTICS) {
            workspace.days.flatMap { it.targets }.groupBy { it.projectTitle }.map { (title, items) ->
                AllocationRow(title, items.sumOf { it.durationMs })
            }
        } else emptyList()

    fun onFirstWorkspaceFrame() {
        actor.execute {
            if (!historyMayStart) {
                historyMayStart = true
                startDetails()
                val catalog = currentCatalog() ?: return@execute
                val saved = currentWorld()?.document?.registeredDailyRewardIds().orEmpty()
                val missing = catalog.entries.filter { it.category == "daily" && it.id !in saved }
                if (missing.isNotEmpty()) {
                    dailyRewardBlueprints = worker.submit<Map<String, JSONObject>> {
                        missing.associate { it.id to DailyRewardRegistration.prepareBlueprint(it.id, catalog.content(it.id).json()) }
                    }
                }
            }
        }
    }

    fun startDetails() {
        if (!historyMayStart) return
        val job = pendingWorkspace ?: return
        if (job.future != null) return
        job.future = worker.submit {
            val result = runCatching {
                NativeStartupTrace.measure("workspace-history-projection", benchmark = true) { job.preparation.complete() }
            }
            actor.execute { finishDetails(job, result) }
        }
    }

    private fun finishDetails(job: WorkspaceJob, result: Result<WorkspaceProjection>) {
        if (pendingWorkspace !== job) return
        pendingWorkspace = null
        val world = currentWorld() ?: return
        val current = currentLatest()
        if (!current.ready || current.error != null || current.refreshRequired || current.roomContext != job.key.room ||
            current.workspace !== job.preparation.summary || world.document.sha256 != job.key.sha ||
            world.identity.revision != current.revision || world.identity.replacementGeneration != current.generation
        ) return
        val workspace = result.getOrElse { error ->
            android.util.Log.w("BlockcolcP3", "History projection unavailable", error)
            publish(current.copy(workspace = job.preparation.summary.copy(details = WorkspaceDetails.FAILED)))
            return
        }
        workspaceCache = job.key to workspace
        val att = attention(job.key.room, workspace, job.observe)
        publish(
            current.copy(
                workspace = workspace,
                allocations = allocations(workspace),
                achievementAttention = att.getOrDefault(emptySet()),
                achievementAttentionFailed = att.isFailure,
            ),
        )
        NativeStartupTrace.point("workspace-details-published")
    }
}
