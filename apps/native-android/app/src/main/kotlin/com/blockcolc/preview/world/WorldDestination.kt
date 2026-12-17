package com.blockcolc.preview.world

import com.blockcolc.presentation.TimerSurface
import com.blockcolc.preview.WorkspaceUiState

/** A user turns through destinations at one fixed place in the settlement. */
internal data class WorldDestination(val action: String, val chinese: String, val english: String)

internal fun worldDestinations(section: String, state: WorkspaceUiState, draft: WorldWorkspaceDraft): List<WorldDestination> = buildList {
    if (section == "stats-directory") {
        add(WorldDestination("open/totals", "投入记录", "Contributions"))
        add(WorldDestination("open/achievements", "成就", "Achievements"))
        add(WorldDestination("week/prev", "前五周", "Previous five weeks"))
        if (draft.calendarWeek > 0) add(WorldDestination("week/next", "后五周", "Next five weeks"))
        add(WorldDestination("day/range", "日期范围", "Date range"))
        add(WorldDestination("overview/open", "聚落", "Settlement"))
        return@buildList
    }
    add(WorldDestination("nav/tasks", "任务", "Tasks"))
    add(WorldDestination("nav/statistics", "统计", "Statistics"))
    add(WorldDestination("nav/study", "书房", "Study"))
    add(WorldDestination("nav/friends", "好友", "Friends"))
    add(WorldDestination("nav/settings", "设置", "Settings"))
    if (state.planId == null || state.timer?.surface == TimerSurface.PREPARED) {
        add(WorldDestination("open/plan", "计时计划", "Focus plan"))
    }
    add(WorldDestination("open/goal", "今日目标", "Daily goal"))
    add(WorldDestination("nav/timer", "当前建筑", "Current building"))
}
