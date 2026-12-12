package com.blockcolc.preview.world

import com.blockcolc.world.WorldInterfaceScene
import com.blockcolc.world.WorldInterfaceShot
import com.blockcolc.world.WorldInterfaceSite

/**
 * Mesh picks and the two halves of the gallery track are not extra ink objects.
 * Validate them against the resident scene at the host, then against the current
 * workspace at dispatch. A late hit on an old building must not select a new one.
 */
internal fun WorldInterfaceScene.acceptsSpatialHit(action: String, owns: (String) -> Boolean): Boolean {
    if (action == "gallery/next" || action == "gallery/previous") {
        return shot == WorldInterfaceShot.GALLERY && objects.any { it.action == "gallery/track" }
    }
    if (!action.startsWith("building/tap/")) return false
    val id = action.removePrefix("building/tap/")
    if (id.isBlank()) return false
    val visible = when (shot) {
        WorldInterfaceShot.OVERVIEW -> true
        WorldInterfaceShot.GALLERY -> id == buildingId && objects.any { it.action == "gallery/details" }
        WorldInterfaceShot.STANDARD -> site == WorldInterfaceSite.STATISTICS
        else -> false
    }
    return visible && owns(id)
}
