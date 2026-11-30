package com.blockcolc.world

/** A UI intent in settlement coordinates. There are no renderer handles,
 * screen pixels or domain writes in a shot. A null cue returns to classic. */
enum class ImmersiveShot(internal val pitchDegrees: Double, internal val bearingDegrees: Double,
                         internal val townDistance: Double, internal val buildingDistance: Double) {
    TIMER(34.0, 43.0, .48, 1.10),
    TASKS(47.0, 57.0, .64, 1.22),
    BUILDING(33.0, 51.0, .49, .94),
    PANORAMA(58.0, 66.0, .88, 1.33),
    FOCUS(29.0, 39.0, .43, 1.02),
    REPORT(37.0, 46.0, .55, 1.13),
    STUDY(31.0, 41.0, .48, 1.06);
}

data class ImmersiveCameraCue(
    val shot: ImmersiveShot,
    val buildingId: String? = null,
    val detailOpen: Boolean = false,
    /** Identity of a newly displayed milestone. A recomposition cannot replay it. */
    val celebrationKey: String? = null,
    /** The floating work area occupies the trailing side of a wide display. */
    val sidePanel: Boolean = false,
)
