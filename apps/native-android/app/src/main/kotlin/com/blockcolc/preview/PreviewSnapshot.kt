package com.blockcolc.preview

import com.blockcolc.domain.DomainDocument
import com.blockcolc.focus.DeadlineTicket
import com.blockcolc.presentation.*
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.world.WorldRequestIdentity
import com.blockcolc.storage.BackupRoot
import com.blockcolc.storage.PlanMode
import com.blockcolc.storage.PlanPhase
import com.blockcolc.storage.RecoveryContext
import com.blockcolc.storage.StoredState
import org.json.JSONObject
import java.util.concurrent.FutureTask

/** API-23-compatible completion receipt. Only the local preference writer can
 * acknowledge success; audio waits on the Future interface from its IO lane. */
internal class PreferenceSaveReceipt : FutureTask<Unit>({ Unit }) {
    fun saved() { set(Unit) }
    fun failed(cause: Throwable) { setException(cause) }
}

data class AllocationRow(val title: String, val duration: Long)

/** Composition-root-only immutable facts. Feature pages never receive the
 * domain document, database handle or a second writable timer state. */
data class CommittedWorldInput(
    val identity: WorldRequestIdentity,
    val document: DomainDocument,
    val environmentStyle: String,
    val sceneIdentity: WorldRequestIdentity = identity,
    val duration: DurationConstruction? = null,
)

data class PreviewSnapshot(
    val ready: Boolean = false,
    val error: String? = null,
    val projects: List<ProjectRow> = emptyList(),
    val activeProject: String? = null,
    val notes: List<NoteRow> = emptyList(),
    val phase: String = "IDLE",
    val round: Int = 0,
    val rounds: Int = 0,
    val heading: String = "方块钟",
    val detail: String = "",
    val ticket: DeadlineTicket? = null,
    val millis: Long = 0,
    val completed: Int = 0,
    val allocations: List<AllocationRow> = emptyList(),
    val roots: List<BackupRoot> = emptyList(),
    val revision: Long = 0,
    val message: String? = null,
    val busy: Boolean = false,
    val progress: Int? = null,
    val planMode: PlanMode? = null,
    val importSummary: String? = null,
    val backupOperation: BackupOperation? = null,
    val preferences: ClientPreferences = ClientPreferences(),
    val preferencesReadFailed: Boolean = false,
    val preferencesSaving: Boolean = false,
    val choices: List<ProjectChoice> = emptyList(),
    val reportPool: ReportPool? = null,
    val planId: String? = null,
    val plannedFocusMs: Long? = null,
    val timer: TimerPresentation? = null,
    val uiResources: UiResources? = null,
    val workspace: WorkspaceProjection? = null,
    val blueprintNames: Map<String, String> = emptyMap(),
    val receipts: List<UiReceipt> = emptyList(),
    val setupRequired: Boolean = false,
    val tutorialPending: Boolean = false,
    val generation: Long = 0,
    val refreshRequired: Boolean = false,
    val dailyBackupFailed: Boolean = false,
    val automaticAuthorized: Boolean = false,
    val blueprints: NativeBlueprintLibrary = NativeBlueprintLibrary(),
    val lastSelectedBlueprintId: String? = null,
    val returnReminderKey: String? = null,
    val achievementAttention: Set<String> = emptySet(),
    val achievementAttentionFailed: Boolean = false,
    val roomContext: String? = null,
    val backupListingReady: Boolean = false,
    val backupImportIssue: BackupImportIssue? = null,
    val extensionStartedAt: String? = null,
    val plannedRestMs: Long? = null,
    val extendAfterPlan: Boolean = false,
    val todayGoalReached: Boolean = false,
)

internal data class FocusSurface(
    val phase: String,
    val round: Int,
    val count: Int,
    val heading: String,
    val detail: String,
)

internal fun buildFocusSurface(
    state: StoredState,
    active: JSONObject?,
    subtaskTitle: (String) -> String?,
    projectTitle: (String) -> String?,
): FocusSurface {
    val plan = state.recovery.plan
    val phase = plan?.phase?.name ?: if (active != null) "FOCUS" else "IDLE"
    val round = plan?.completedSessionIds?.size ?: 0
    val count = plan?.totalRounds ?: 0
    val heading = when (phase) {
        "FOCUS" -> when {
            plan?.extensionStartedAt != null -> "加时专注"
            count > 1 -> "专注中 · 第 ${round + 1}/$count 轮"
            else -> "专注中"
        }
        "REST" -> "休息中"
        "REPORT" -> "汇报本次推进"
        "READY" -> "准备下一轮"
        else -> "把专注慢慢建成世界"
    }
    val subtask = active?.takeUnless { it.isNull("subtaskId") }?.getString("subtaskId")?.let(subtaskTitle)
    val habitProject = if (subtask == null && plan != null && plan.mode == PlanMode.ROUNDS && phase in setOf("FOCUS", "REST")) {
        projectTitle(plan.projectId)
    } else null
    val detail = subtask ?: habitProject ?: if (phase == "READY") "剩余专注总时间" else ""
    return FocusSurface(phase, round, count, heading, detail)
}

internal fun RecoveryContext.keepDeadlineService(): Boolean =
    automatic != null || plan?.let { it.extendAfterPlan && it.phase in setOf(PlanPhase.FOCUS, PlanPhase.REST) } == true
