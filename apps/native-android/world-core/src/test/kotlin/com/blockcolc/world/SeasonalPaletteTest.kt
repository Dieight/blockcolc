package com.blockcolc.world

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SeasonalPaletteTest {
    @Test fun dateAndHemisphereDoNotDependOnWeatherOrTimeOfDay() {
        fun at(day: String, latitude: Double? = null) =
            SeasonalPalette.at(LocalDate.parse(day), latitude, NativeSeason.AUTO, valley = true)
        assertEquals(1f, at("2026-01-28").winter, 0f)
        assertEquals(1f, at("2026-01-28", -45.0).summer, 0f)
        assertEquals(1f, at("2026-04-18").spring, 0f)
        assertEquals(1f, at("2026-10-31").autumn, 0f)
        for (day in 0..730) {
            val d = LocalDate.of(2023, 1, 1).plusDays(day.toLong())
            val a = at(d.toString())
            val b = at(d.plusDays(1).toString())
            assertEquals(1f, a.spring + a.summer + a.autumn + a.winter, .00001f)
            assertTrue(kotlin.math.abs(a.spring - b.spring) < .1f)
            assertTrue(kotlin.math.abs(a.winter - b.winter) < .1f)
        }
    }

    @Test fun previewOverridesOnlySeasonAndCanBeClearedOnTheSameScene() {
        val base = NativeEnvironmentContext("UTC", NativeLightingQuality.PAPER, 15.0, 90.0, 28.0,
            skyOptions = NativeSkyOptions(valley = true))
        val input = NativeWorldDebug(true, season = NativeSeason.AUTUMN).project(base.atmosphere)
        val facts = input.sample(1000)
        val debug = base.adopting(facts).project(facts)
        val real = base.sample(1000)
        assertEquals(real.weather,debug.weather)
        assertEquals(real.sun,debug.sun)
        assertNotEquals(real.lighting.lights[1].color,debug.lighting.lights[1].color)
        assertTrue(debug.surface.season.freshwater)
        assertEquals(1f, debug.surface.season.autumn,0f)
        assertEquals(1f, real.surface.season.winter,0f)
        assertEquals(base,base.adopting(facts).adopting(base.atmosphere.sample(1000)))
    }
}
