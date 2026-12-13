package com.blockcolc.world

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class NativeFrameLightingTest {
    private val date = Instant.parse("2026-12-13T16:45:00Z").toEpochMilli()
    private val clear = NativeEnvironmentContext("GMT", NativeLightingQuality.HIGH,
        25.0, 160.0, 150.0, ocean = true, weather = NativeWeatherOverride(NativeWeatherKind.CLEAR))

    @Test fun sharedValuesMatchFullSurfacePackingFromDayThroughNight() {
        val first = clear.sample(date).uniforms()
        val original = NativeFrameLighting.vectors(first)
        var changing = 0
        for (minute in listOf(0, 315, 365, 540, 720, 1005, 1006, 1065, 1110, 1155, 1320, 1439)) {
            val next = clear.copy(timeMinutes = minute).sample(date).uniforms()
            assertTrue(NativeFrameLighting.canShare(first, next))
            val state = requireNotNull(next.surfaceState)
            val arrays = NativeFrameLighting.vectors(next)
            assertEquals(4, arrays.size)
            assertTrue(arrays.all { it.size == 4 })
            if (!arrays[0].contentEquals(original[0])) changing++
            val full = NativeMaterialUniforms.pack(null, next.sky, next.lighting.exposure,
                next.directColor, true, season = state.season, nightFactor = state.nightFactor)
            for (surface in listOf(NativeSurfaceBinding(.03f), NativeSurfaceBinding(.1f, gain = .8f, fluid = true))) {
                val coverage = surface.resolve(state)
                val night = coverage.optics.night
                assertEquals(coverage.effects.direction, arrays[0].take(3))
                assertEquals(coverage.effects.lightTint, arrays[1].take(3))
                assertEquals(full[7], arrays[1][3], 0f)
                assertEquals(next.lighting.fog!!.color, arrays[2].take(3))
                assertEquals(full[2], arrays[2][3], 0f)
                assertEquals(listOf(night.stars, night.galaxy, night.aurora), arrays[3].take(3))
                assertEquals(surface.gain, night.gain, 0f)
            }
        }
        assertTrue(changing >= 10)
    }

    @Test fun changingSeasonWeatherFogOrMaterialRequiresFullRebind() {
        val sample = clear.sample(date)
        val first = sample.uniforms()
        val otherSeason = clear.copy(season = NativeSeason.SUMMER).sample(date)
        val rain = clear.copy(weather = NativeWeatherOverride(NativeWeatherKind.RAIN, true, 1.0, 1.0)).sample(date)
        val surface = sample.surface
        val lighting = sample.lighting
        val fog = requireNotNull(lighting.fog)
        for (other in listOf(
            otherSeason.uniforms(), rain.uniforms(),
            sample.copy(surface = surface.copy(nearDetail = .3f)).uniforms(),
            sample.copy(surface = surface.copy(effects = surface.effects.copy(strength = .1f))).uniforms(),
            sample.copy(surface = surface.copy(night = surface.night.copy(density = .5f))).uniforms(),
            sample.copy(lighting = lighting.copy(fog = fog.copy(far = fog.far + 10f))).uniforms(),
            NativeSceneEnvironment(lighting.copy(fog = null), surface, directColor = first.directColor),
            NativeSceneEnvironment(lighting, surface, directColor = !first.directColor),
            NativeSceneEnvironment(lighting),
        )) {
            assertFalse(NativeFrameLighting.canShare(first, other))
            assertFalse(NativeFrameLighting.canShare(other, first))
        }
    }

    @Test fun sharedShadowColumnsSurviveRuntimeChangesWithoutOverwritingFog() {
        val runtime = WorldRuntimeUniforms()
        fun read(projection: FloatArray?): FloatArray {
            val buffer = runtime.bytes(projection)
            assertEquals(0, buffer.position())
            assertEquals(WorldRuntimeUniforms.texels(projection != null) * 16, buffer.remaining())
            val result = FloatArray(buffer.remaining() / 4)
            buffer.asFloatBuffer().get(result)
            return result
        }
        val columns = FloatArray(16) { it * .1234f - 1f }.also { it[15] = 1f }
        runtime.fog(NativeFogRange(20.0, 75.0))
        for (tick in 0..2) {
            runtime.time(tick.toFloat(), true, 1f, 2f, 3f)
            val packed = read(columns)
            assertArrayEquals(read(null), packed.copyOfRange(0, 8), 0f)
            assertArrayEquals(columns, packed.copyOfRange(8, 24), 0f)
            assertEquals(20f, packed[5], 0f)
            assertEquals(75f, packed[6], 0f)
            assertEquals(0f, read(FloatArray(16))[23], 0f)
        }
        assertEquals(32, runtime.bytes().remaining())
        assertThrows(IllegalArgumentException::class.java) { runtime.bytes(FloatArray(15)) }
    }
}
