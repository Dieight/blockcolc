package com.blockcolc.preview.world

/** Order is also the screen-reader traversal order. Render the whole row, never a carousel. */
internal data class WorldDestination(val action: String, val chinese: String, val english: String)

internal val worldDestinations = listOf(
    WorldDestination("nav/tasks", "任务", "Tasks"),
    WorldDestination("nav/statistics", "统计", "Stats"),
    WorldDestination("nav/study", "书房", "Study"),
    WorldDestination("nav/friends", "好友", "Friends"),
    WorldDestination("nav/settings", "设置", "Settings")
)
