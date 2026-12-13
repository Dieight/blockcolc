package com.blockcolc.preview.world

import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldInterfaceSite

/**
 * Mesh picks and direct seeks on the gallery rail are not extra screen objects.
 * Validate them against the resident scene at the host, then against the current
 * workspace at dispatch. A late hit on an old building must not select a new one.
 */
internal fun WorldInterfaceScene.acceptsSpatialHit(action: String, owns: (String) -> Boolean): Boolean {
    if (action.startsWith("gallery/seek/") && shot == WorldInterfaceShot.GALLERY) {
        val slot = action.removePrefix("gallery/seek/").toIntOrNull() ?: return false
        return objects.any { it.id == "gallery/track" && slot in 0 until it.count }
    }
    if (action == "gallery/next" || action == "gallery/previous") {
        return shot == WorldInterfaceShot.GALLERY && objects.any { it.action == "gallery/track" }
    }
    if (!action.startsWith("building/tap/")) return false
    val id = action.removePrefix("building/tap/")
    if (id.isBlank()) return false
    val visible = when (shot) {
        WorldInterfaceShot.OVERVIEW -> true
        WorldInterfaceShot.GALLERY -> objects.any { it.action == "gallery/details" }
        WorldInterfaceShot.STANDARD -> site == WorldInterfaceSite.STATISTICS
        else -> false
    }
    return visible && owns(id)
}
