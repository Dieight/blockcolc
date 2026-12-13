package com.blockcolc.world

/**
 * Dynamic, scene-wide inputs for instanced generated surfaces. The four vectors
 * map 1:1 to Filament's View material globals; per-material edge, reflection
 * gain, weather, atlas and emission keep their original bindings.
 */
object NativeFrameLighting {
    const val SURFACE_FLAG = 32

    fun vectors(environment: NativeSceneEnvironment): Array<FloatArray> {
        val state = requireNotNull(environment.surfaceState)
        val effects = state.effects
        val night = state.night
        val lighting = environment.lighting
        val fog = lighting.fog?.color
        fun column(rgb: List<Float>, w: Float) = floatArrayOf(rgb[0], rgb[1], rgb[2], w)
        return arrayOf(
            column(effects.direction, 0f),
            column(effects.lightTint, lighting.exposure),
            column(fog ?: listOf(0f, 0f, 0f), NativeMaterialUniforms.nightPhase(state.nightFactor)),
            floatArrayOf(night.stars, night.galaxy, night.aurora, 0f),
        )
    }

    /** Whitelist only fields supplied by vectors(). Changes to any other
     * surface field (including future additions) force a full refresh. */
    fun canShare(before: NativeSceneEnvironment, after: NativeSceneEnvironment): Boolean {
        val previous = before.surfaceState ?: return false
        val next = after.surfaceState ?: return false
        val oldFog = before.lighting.fog
        val newFog = after.lighting.fog
        if (oldFog?.near != newFog?.near || oldFog?.far != newFog?.far ||
            before.directColor != after.directColor) return false
        return previous.copy(
            effects = previous.effects.copy(direction = next.effects.direction, lightTint = next.effects.lightTint),
            night = previous.night.copy(stars = next.night.stars, galaxy = next.night.galaxy, aurora = next.night.aurora),
            nightFactor = next.nightFactor,
        ) == next
    }
}
