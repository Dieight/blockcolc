package com.blockcolc.preview

import android.content.Context
import com.blockcolc.domain.DomainDocument
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.PreferencesController
import com.blockcolc.storage.CloudBaseline
import com.blockcolc.storage.NativeStateStore
import com.blockcolc.storage.PlanPhase
import com.blockcolc.storage.RecoveryContext
import com.blockcolc.storage.StoredState
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** Actor-confined bridge between PreviewRuntime SQLite state and NativeCloudController. */
internal class PreviewCloudBridge(
    private val context: Context,
    private val runtime: PreviewRuntime,
    private val actor: ExecutorService,
    private val nextId: () -> String,
    private val isRecordingTest: () -> Boolean,
    private val isCloudTesting: () -> Boolean,
    private val currentCloudGate: () -> CloudExecutionGate,
    private val databaseName: () -> String,
    private val openCoordinator: () -> FocusCoordinator,
    private val currentStore: () -> NativeStateStore?,
    private val currentPreferences: () -> PreferencesController,
    private val applyRestoredPreferences: (NativeStateStore) -> Unit,
    private val currentLatest: () -> PreviewSnapshot,
    private val finishSetup: () -> Unit,
    private val publish: (PreviewSnapshot) -> Unit,
    private val adoptQuiet: (StoredState) -> Unit,
) {
    private data class CloudFocusMoment(
        val database: String,
        val databaseGeneration: Long,
        val activeId: String?,
        val phase: PlanPhase?,
        val deadline: String?,
    )

    private var lastCloudFocus: CloudFocusMoment? = null

    fun observeFocus(state: StoredState) {
        if ((isRecordingTest() && !isCloudTesting()) || !currentCloudGate().ownsAccountExecution()) return
        val active = state.domain.activeFocusSession()
        val plan = state.recovery.plan
        val moment = CloudFocusMoment(
            databaseName(),
            state.token.replacementGeneration,
            active?.getString("id"),
            plan?.phase,
            active?.getString("endsAt") ?: plan?.phaseEndsAt,
        )
        if (moment == lastCloudFocus) return
        lastCloudFocus = moment
        if (!isRecordingTest()) NativeCloudController.get(context, runtime).focusChanged()
    }

    fun capture(account: String): Future<CloudLocal> = actor.submit<CloudLocal> {
        check(!isRecordingTest() || isCloudTesting()) { "TEST_WORKSPACE" }
        val c = openCoordinator()
        val state = c.load()
        val storage = checkNotNull(currentStore())
        applyRestoredPreferences(storage)
        CloudLocal(
            c.databaseIdentity,
            state.token,
            state.domain,
            state.recovery,
            currentPreferences().load().value,
            storage.cloudBaseline(account),
        )
    }

    fun acknowledge(expected: CloudLocal, baseline: CloudBaseline): Future<Unit> = actor.submit<Unit> {
        check((!isRecordingTest() || isCloudTesting()) && databaseName() == expected.database) { "WORKSPACE_CHANGED" }
        check(openCoordinator().load().token.replacementGeneration == expected.token.replacementGeneration) { "WORKSPACE_CHANGED" }
        checkNotNull(currentStore()).acknowledgeCloud(baseline)
        Unit
    }

    fun apply(
        expected: CloudLocal,
        domain: DomainDocument,
        recovery: RecoveryContext,
        preferences: ClientPreferences,
        baseline: CloudBaseline,
        replacement: Boolean = false,
        preserveRollback: Boolean = replacement,
    ): Future<Unit> = actor.submit<Unit> {
        check((!isRecordingTest() || isCloudTesting()) && databaseName() == expected.database) { "WORKSPACE_CHANGED" }
        val c = openCoordinator()
        val current = c.load()
        check(current.token == expected.token && currentPreferences().load().value == expected.preferences) { "LOCAL_CHANGED" }
        val acceptedRecovery = recovery.copy(
            automatic = recovery.automatic.takeIf { preferences.autoContinueFocus },
            returnReminder = recovery.returnReminder.takeIf { preferences.returnToFocusReminders },
        )
        val targetGeneration = if (replacement) Math.addExact(current.token.replacementGeneration, 1) else current.token.replacementGeneration
        acceptedRecovery.validate(domain, targetGeneration)
        val storage = checkNotNull(currentStore())
        val settings = preferences.takeIf { it != expected.preferences }?.canonical()
        if (!replacement && !preserveRollback && domain == current.domain && acceptedRecovery == current.recovery) {
            storage.acknowledgeCloud(baseline, settings)
            try {
                if (settings != null) {
                    applyRestoredPreferences(storage)
                    publish(currentLatest().copy(preferences = preferences))
                }
            } catch (error: Throwable) {
                publish(currentLatest().copy(refreshRequired = true, message = null))
                throw error
            }
        } else {
            storage.adoptCloud(current.token, "cloud:${nextId()}", domain, acceptedRecovery, baseline, replacement, preserveRollback, settings)
            try {
                if (settings != null) applyRestoredPreferences(storage)
                val state = c.load()
                adoptQuiet(state)
                if (currentLatest().setupRequired) {
                    val root = domain.projectionJson()
                    if (root.getJSONArray("projects").length() + root.getJSONArray("habitBuildings").length() > 0) finishSetup()
                }
            } catch (error: Throwable) {
                publish(currentLatest().copy(refreshRequired = true, message = null))
                throw error
            }
        }
        Unit
    }

    fun permission(
        owned: Boolean,
        bound: Boolean = true,
        sharedFocus: Boolean = if (!bound) false else currentCloudGate().isSharedFocus(),
        sharedOrigin: Boolean = if (!bound || !sharedFocus) false else currentCloudGate().isSharedOrigin(),
        offlineTemporary: Boolean = if (!bound || !sharedFocus) false else currentCloudGate().isOfflineTemporary(),
    ): Future<Unit> = actor.submit<Unit> {
        val changed = currentCloudGate().update(bound, owned, sharedFocus, sharedOrigin, offlineTemporary)
        if (changed && currentLatest().ready) {
            val c = openCoordinator()
            adoptQuiet(c.load())
        }
        Unit
    }
}
