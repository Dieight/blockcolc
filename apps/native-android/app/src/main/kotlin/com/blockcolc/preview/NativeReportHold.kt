package com.blockcolc.preview

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.blockcolc.presentation.ReportPool
import com.blockcolc.presentation.TimerSurface
import com.blockcolc.preview.ui.NativeRequest
import com.blockcolc.preview.ui.rememberNativeRequest
import kotlinx.coroutines.delay

internal fun shouldHoldConstructionUpdates(
    extendingFocus: Boolean,
    reportVisible: Boolean,
    reportSubmitting: Boolean,
    pendingReportReveal: Boolean,
    minimal: Boolean,
    displayedImmersive: Boolean,
    modeMotion: Boolean,
    page: String,
    pageMoving: Boolean,
    foreground: Boolean,
    timerSurface: TimerSurface?,
    milestoneInFocus: Boolean = false,
): Boolean {
    if (extendingFocus || reportVisible || reportSubmitting) return true
    if (!pendingReportReveal) return false
    if (!foreground) return true
    if (minimal || milestoneInFocus) return modeMotion || page != "timer" || pageMoving
    if (timerSurface in setOf(TimerSurface.REST, TimerSurface.WAITING, TimerSurface.FOCUS)) return modeMotion
    return displayedImmersive || modeMotion || page != "timer" || pageMoving
}

@Stable internal class ReportHoldState(
    val submit: NativeRequest,
    val partialHabitSubmit: NativeRequest,
) {
    var heldReport by mutableStateOf<ReportPool?>(null)
    var delivered by mutableStateOf(false)
    var pendingReportReveal by mutableStateOf(false)
    var delayedReportHold by mutableStateOf(false)
    var celebrateInFocus by mutableStateOf(false)
    var pendingPartialHabitId by mutableStateOf<String?>(null)
    var partialHabitReport by mutableStateOf<String?>(null)
}

@Composable internal fun rememberReportHoldState(
    s: WorkspaceUiState,
    runtime: PreviewRuntime,
    lifecycle: Lifecycle?,
    onOpenNextHabit: (String) -> Unit,
): ReportHoldState {
    val openNextHabit by rememberUpdatedState(onOpenNextHabit)
    val stateRef = remember { arrayOfNulls<ReportHoldState>(1) }
    val partialHabitSubmit = rememberNativeRequest(s) {
        val holder = stateRef[0] ?: return@rememberNativeRequest
        val habitId = holder.pendingPartialHabitId
        holder.pendingPartialHabitId = null
        if (habitId != null) {
            holder.partialHabitReport = s.reportPool?.planId
            openNextHabit(habitId)
        }
    }
    val submit = rememberNativeRequest(s) {
        val holder = stateRef[0] ?: return@rememberNativeRequest
        holder.delivered = true
        holder.pendingReportReveal = true
        holder.celebrateInFocus = runtime.celebrations.hasMilestone()
    }
    val state = remember(s.generation, s.roomContext, submit, partialHabitSubmit) {
        ReportHoldState(submit, partialHabitSubmit)
    }
    stateRef[0] = state

    LaunchedEffect(partialHabitSubmit.error, partialHabitSubmit.busy) {
        if (partialHabitSubmit.error != null && !partialHabitSubmit.busy) state.pendingPartialHabitId = null
    }
    LaunchedEffect(s.reportPool?.planId) {
        if (state.partialHabitReport != s.reportPool?.planId) state.partialHabitReport = null
    }
    LaunchedEffect(submit.error, submit.busy, state.delivered) {
        if (submit.error != null && !submit.busy && !state.delivered) {
            state.pendingReportReveal = false
            state.heldReport = null
            state.delayedReportHold = false
        }
    }
    LaunchedEffect(state.delivered) {
        if (state.delivered) {
            delay(2000)
            state.heldReport = null
            state.delivered = false
        }
    }
    DisposableEffect(lifecycle, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                state.heldReport = null
                state.delivered = false
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            state.heldReport = null
            state.delivered = false
        }
    }
    return state
}
