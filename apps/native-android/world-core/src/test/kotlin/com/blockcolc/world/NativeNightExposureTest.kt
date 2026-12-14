package com.blockcolc.world

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.TimeZone
import kotlin.math.abs

class NativeNightExposureTest {
    private val midnight = Instant.parse("2026-12-09T00:00:00Z").toEpochMilli()
    private val zone = TimeZone.getTimeZone("UTC")

    // Linear irradiance on a vertical wall, including both hemispheres but
    // excluding directional moonlight and the building's emissive materials.
    private fun wall(sample: NativeEnvironmentSample): Double {
        val hemi = sample.lighting.lights.single { it.type == "HemisphereLight" }
        val luminance = listOf(.2126, .7152, .0722)
        return (0..2).sumOf { (hemi.color[it] + hemi.groundColor[it]) * .5 * luminance[it] } *
            hemi.intensity * sample.lighting.exposure
    }

    @Test fun nightKeepsWallDetailWithoutDaylightStrengthFill() {
        for (quality in NativeLightingQuality.entries) for (kind in NativeWeatherKind.entries) {
            for (location in listOf(null, NativeCoordinates(51.5, 0.0))) {
                fun at(hour: Int) = NativeEnvironment.sample(midnight + hour * 3600000L, zone, quality,
                    20.0, 80.0, 35.0, coordinates = location, override = NativeWeatherOverride(kind))
                val day = at(12)
                val night = at(0)
                assertEquals(0f, day.surface.nightFactor, 0f)
                assertEquals(1f, night.surface.nightFactor, 0f)
                assertEquals(1.22f, day.lighting.exposure, 1e-6f)
                assertTrue(night.lighting.exposure in 1.12f..1.14f)
                val ratio = wall(night) / wall(day)
                assertTrue("$quality $kind $location wall ratio $ratio", ratio in 0.52..0.73)
                assertEquals(1.55f, NativeMaterialBinding(nightEmissionMaximum = 1.55f).emission(night.surface, 0f), 0f)
                assertEquals(0f, NativeMaterialBinding(nightEmissionMaximum = 1.55f).emission(day.surface, 0f), 0f)
            }
        }
    }

    @Test fun bothClockSourcesCrossTwilightWithoutExposureCuts() {
        for (location in listOf(null, NativeCoordinates(51.5, 0.0))) {
            var previous = 0.0
            var transitions = 0
            for (minute in 0..1440) {
                val time = midnight + minute * 60000L
                val sun = if (location == null) NativeEnvironment.localSun(time, zone)
                    else NativeEnvironment.astronomySun(time, location)
                if (minute > 0) assertTrue("Exposure step at $minute", abs(sun.exposure - previous) < .012)
                if (sun.nightFactor in 0.05..0.95) transitions++
                previous = sun.exposure
            }
            assertTrue(transitions > 20)
        }
    }
}
