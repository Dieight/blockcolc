package com.blockcolc.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

class ImmersiveReadingMaterialTest {
    private val backgrounds = listOf(
        0x000000, 0xffffff, 0xff0000, 0x00ff00, 0x0000ff, 0xffff00, 0xff00ff, 0x00ffff,
        0xf4eec9, 0xf4fbff, 0x26203c, 0x82dba7, 0xeb986a, 0x263541, 0xf5ce97,
    )

    private fun composite(tint: Int, backdrop: Int, opacity: Float): Int =
        listOf(16, 8, 0).fold(0) { result, shift ->
            val foreground = (tint shr shift) and 255
            val background = (backdrop shr shift) and 255
            result or ((foreground * opacity + background * (1 - opacity)).roundToInt() shl shift)
        }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val s = ((color shr shift) and 255) / 255.0
            return if (s <= .04045) s / 12.92 else ((s + .055) / 1.055).pow(2.4)
        }
        return .2126 * channel(16) + .7152 * channel(8) + .0722 * channel(0)
    }

    private fun contrast(a: Int, b: Int): Double {
        val left = luminance(a)
        val right = luminance(b)
        return (max(left, right) + .05) / (min(left, right) + .05)
    }

    @Test fun allMaterialsProtectNormalTextAndHeatmapMarksAtEveryClarity() {
        for (scene in ReadingAtmosphere.entries) for (dark in listOf(false, true)) for (clarity in 0..100) {
            val material = ImmersiveReadingMaterial.resolve(dark, scene, clarity, false)
            val ink = material.ink
            for (world in backgrounds) for (tint in listOf(material.top, material.bottom)) {
                val surface = composite(tint, world, material.opacity)
                for (color in listOf(ink.body, ink.secondary, ink.accent, ink.error)) {
                    val ratio = contrast(color, surface)
                    assertTrue("scene=$scene dark=$dark clarity=$clarity world=$world text=$color ratio=$ratio", ratio >= 4.5)
                }
                for (color in ink.heatmap) {
                    assertTrue("scene=$scene dark=$dark clarity=$clarity world=$world mark=$color", contrast(color, surface) >= 3)
                }
            }
        }
    }

    @Test fun bandsStayOrderedAndReducedTransparencyRetainsTonalDepth() {
        for (dark in listOf(false, true)) for (scene in ReadingAtmosphere.entries) {
            val solid = ImmersiveReadingMaterial.resolve(dark, scene, 100, true)
            assertEquals(1f, solid.opacity, 0f)
            assertTrue(solid.top != solid.bottom)
            assertTrue(solid.ink.heatmap.zipWithNext().all { (a, b) ->
                if (dark) luminance(b) > luminance(a) else luminance(b) < luminance(a)
            })
            val mid = ImmersiveReadingMaterial.resolve(dark, scene, 50, false)
            val clear = ImmersiveReadingMaterial.resolve(dark, scene, 100, false)
            assertTrue(clear.opacity < mid.opacity && mid.opacity < solid.opacity)
            val night = ImmersiveReadingMaterial.resolve(dark, ReadingAtmosphere.NIGHT, 50, false)
            val noon = ImmersiveReadingMaterial.resolve(dark, ReadingAtmosphere.DAYLIGHT, 50, false)
            assertTrue(luminance(night.top) < luminance(noon.top))
        }
    }
}
