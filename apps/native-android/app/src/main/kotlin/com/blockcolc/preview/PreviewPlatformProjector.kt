package com.blockcolc.preview

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.AtomicFile
import com.blockcolc.domain.DomainTime
import com.blockcolc.focus.DeadlineTicket
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.presentation.PreferencesController
import com.blockcolc.presentation.WorkspaceProjection
import com.blockcolc.storage.StoredState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Actor-confined projection of committed focus state to notifications, alarms,
 * in-process deadline callbacks, and diagnostic live dumps. */
internal class PreviewPlatformProjector(
    private val context: Context,
    private val actor: ScheduledExecutorService,
    private val platform: FocusPlatform,
    private val focusNow: () -> Long,
    private val isRecordingTest: () -> Boolean,
    private val isCloudTesting: () -> Boolean,
    private val currentCloudGate: () -> CloudExecutionGate,
    private val currentPreferences: () -> PreferencesController,
    private val currentLatest: () -> PreviewSnapshot,
    private val publish: (PreviewSnapshot) -> Unit,
    private val onDeadlineTick: (String) -> Unit,
) {
    private var future: ScheduledFuture<*>? = null

    fun cancelDeadline() {
        future?.cancel(false)
        future = null
    }

    fun rescheduleEarly(expected: DeadlineTicket, now: Long) {
        val remaining = (DomainTime.millis(expected.end) - now).coerceAtLeast(100L)
        platform.scheduleAlarm(expected, now)
        cancelDeadline()
        future = actor.schedule({ onDeadlineTick(expected.json().toString()) }, remaining + 120L, TimeUnit.MILLISECONDS)
    }

    /** A system-only wake still reconciles and schedules the absolute
     * deadline. There is no screen to prepare until the first Activity load. */
    fun adoptPlatformOnly(c: FocusCoordinator, state: StoredState, events: List<String>) {
        val active = state.domain.activeFocusSession()
        val controlProjects by lazy { state.domain.focusControlJson().getJSONArray("projects") }
        val (phase, round, count, heading, detail) = buildFocusSurface(
            state,
            active,
            { task ->
                val owner = (0 until controlProjects.length()).asSequence().map(controlProjects::getJSONObject)
                    .firstOrNull { it.getString("id") == active?.getString("projectId") }
                owner?.getJSONArray("subtasks")?.let { items ->
                    (0 until items.length()).asSequence().map(items::getJSONObject).firstOrNull { it.getString("id") == task }?.getString("title")
                }
            },
            { projectId ->
                (0 until controlProjects.length()).asSequence().map(controlProjects::getJSONObject)
                    .firstOrNull { it.getString("id") == projectId && it.optString("kind") == "habit" }
                    ?.optString("title")?.takeIf { it.isNotBlank() }
            },
        )
        val plan = state.recovery.plan
        val preferences = currentPreferences().load()
        val cur = currentLatest()
        val goalReached = runCatching { WorkspaceProjection.prepare(state.domain.projectionJson(), focusNow()).summary.todayGoal.isComplete }
            .getOrDefault(cur.todayGoalReached)
        val display = cur.copy(
            phase = phase,
            round = round,
            rounds = count,
            heading = heading,
            detail = detail,
            ticket = c.deadline(state),
            revision = state.token.revision,
            generation = state.token.replacementGeneration,
            planMode = plan?.mode,
            planId = plan?.id,
            plannedFocusMs = plan?.focusDurationMs,
            plannedRestMs = plan?.restDurationMs,
            extendAfterPlan = plan?.extendAfterPlan == true,
            todayGoalReached = goalReached,
            preferences = preferences.value,
            preferencesReadFailed = preferences.readFailed,
            automaticAuthorized = state.recovery.keepDeadlineService(),
            extensionStartedAt = plan?.extensionStartedAt?.takeIf { phase == "FOCUS" },
            returnReminderKey = state.recovery.returnReminder?.takeIf { it.database == c.databaseIdentity }?.key,
        )
        publish(display)
        projectFocus(c, display, events) { ack -> adoptPlatformOnly(c, ack, emptyList()) }
        NativeStartupTrace.point("receiver-platform-only")
    }

    fun projectFocus(
        c: FocusCoordinator,
        display: PreviewSnapshot,
        events: List<String>,
        adoptReminder: (StoredState) -> Unit,
    ): Boolean {
        cancelDeadline()
        if ((!isRecordingTest() || isCloudTesting()) && !currentCloudGate().canExecute()) {
            platform.update(null, PreviewSnapshot())
            return false
        }
        try {
            val delivered = P2OperationCost.section("platform-projection") { platform.update(display.ticket, display, events) }
            if (delivered != null) {
                adoptReminder(c.acknowledgeReturnReminder("notice:$delivered", delivered).state)
                return true
            }
        } catch (error: Exception) {
            android.util.Log.w("BlockcolcP2", "Facts saved; platform projection unavailable", error)
            publish(display.copy(message = "记录已保存，系统提醒暂不可用"))
        }
        display.ticket?.let { ticket ->
            val delay = maxOf(0, DomainTime.millis(ticket.end) - focusNow())
            future = actor.schedule({ onDeadlineTick(ticket.json().toString()) }, delay, TimeUnit.MILLISECONDS)
        }
        return false
    }

    fun writeLiveDiagnostic(c: FocusCoordinator, state: StoredState, phase: String, round: Int, count: Int) {
        P2OperationCost.section("test-live-diagnostic") {
            val now = focusNow()
            val notices = context.getSystemService(NotificationManager::class.java).activeNotifications.map { item ->
                val n = item.notification
                val ticking = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
                JSONObject()
                    .put("id", item.id)
                    .put("when", n.`when`)
                    .put("chronometer", ticking)
                    .put("timeoutAfter", if (Build.VERSION.SDK_INT >= 26) n.timeoutAfter else 0)
                    .put("overdueCountdown", ticking && n.`when` < now - 1000)
                    .put("foreground", n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0)
            }
            val value = JSONObject()
                .put("database", c.databaseIdentity)
                .put("at", now)
                .put("pid", Process.myPid())
                .put("revision", state.token.revision)
                .put("generation", state.token.replacementGeneration)
                .put("phase", phase)
                .put("round", round)
                .put("rounds", count)
                .put("localRecovery", JSONObject(state.recovery.canonical()))
                .put("notices", JSONArray(notices))
                .put("canScheduleExact", platform.exactAllowed())
                .put("canNotify", platform.notificationAllowed())
            val payload = value.toString().dropLast(1) + ",\"domain\":" + state.domain.canonical + "}"
            val file = AtomicFile(File(context.filesDir, "p2-live.json"))
            val stream = file.startWrite()
            try {
                stream.write(payload.toByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }
    }
}
