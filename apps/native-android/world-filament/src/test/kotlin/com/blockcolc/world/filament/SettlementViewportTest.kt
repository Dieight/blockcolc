package com.blockcolc.world.filament

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ceil

class SettlementViewportTest {
    @Test fun topDownPixelsAndFilteredTextureCoordinatesStayAligned() {
        for ((top, visible) in listOf(0 to 2400, 0 to 1160, 120 to 1040, 1000 to 1300)) {
            val scale = visible / 2400.0
            val shift = (2400 - visible - 2.0 * top) / 4800.0
            for (bottom in listOf(700, 1200, 1961, 2300)) {
                val clip = checkNotNull(SettlementViewport.scene(bottom, 2400, 823, 1829))
                for (ndc in listOf(1.0, .8, .0, -.3, -.99)) {
                    val original = (1 - scale * ndc - 2 * shift) * 1829 / 2
                    val cropped = (1 - clip.scale(scale) * ndc - 2 * clip.shift(shift)) * clip.height / 2
                    assertEquals(original, cropped, 1e-9)
                }
                for (row in listOf(0, 1, bottom / 2, bottom - 1)) {
                    val uv = 1 - (row + .5) / 2400
                    val sample = minOf(uv - clip.offset, clip.lastCenter.toDouble())
                    assertEquals(maxOf(.5, (1 - uv) * 1829), clip.height - 1829 * sample, .0002)
                }
            }
        }
    }

    @Test fun geometryAlwaysCoversBothPostPassesAndResetsForImmersiveAndGlass() {
        assertNull(SettlementViewport.scene(null, 2400, 823, 1829))
        assertNull(SettlementViewport.scene(2400, 2400, 823, 1829))
        for (height in listOf(1371, 1829, 2400, 4096)) {
            val half = (height + 1) / 2
            for (panel in listOf(1, 587, 1079, 1150, 1230, 1373, 1654, 2345, 2399)) {
                val region = SettlementViewport.scene(panel, 2400, 823, height) ?: continue
                assertEquals(height, region.bottom + region.height)
                val required = SettlementViewport.rows(panel, 2400, half)
                assertTrue(region.height >= ceil(required.toDouble() * height / half).toInt() + 2)
            }
        }
    }

    @Test fun opaquePanelExcludesOnlyHiddenRowsAndRetainsTheBlurGuard() {
        for (surface in listOf(1371, 1829, 2400, 4096)) {
            for (height in listOf(1, 587, 1079, 1230, 1373, 2345, 2399, 2400)) {
                for (pass in listOf(1, 540, 914, 915, surface)) {
                    val expected = ceil(height.toDouble() * pass / surface).toInt() + 8
                    assertEquals(minOf(pass, expected), SettlementViewport.rows(height, surface, pass))
                }
            }
        }
    }

    @Test fun immersiveGlassUnmeasuredOrRotatingSurfacesUseTheWholeTarget() {
        for (visible in listOf(null, 0, -1, 2400, 3300, Int.MAX_VALUE)) {
            assertEquals(915, SettlementViewport.rows(visible, 2400, 915))
        }
        assertTrue(SettlementViewport.rows(1150, 2400, 915) < 460)
        assertThrows(IllegalArgumentException::class.java) { SettlementViewport.rows(10, 0, 915) }
    }
}
