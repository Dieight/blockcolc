package com.blockcolc.preview.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class NativePaletteTest {
    @Test fun bothThemesKeepReadableSemanticPairsAndGlassInk(){
        for(colors in listOf(NativePalette.light,NativePalette.dark)){
            val pairs=listOf(colors.onBackground to colors.background,colors.onSurface to colors.surface,
                colors.onSurfaceVariant to colors.surfaceVariant,colors.onPrimary to colors.primary,colors.onPrimaryContainer to colors.primaryContainer,
                colors.onSecondary to colors.secondary,colors.onSecondaryContainer to colors.secondaryContainer,
                colors.onTertiary to colors.tertiary,colors.onTertiaryContainer to colors.tertiaryContainer,
                colors.onError to colors.error,colors.onErrorContainer to colors.errorContainer,colors.error to colors.surface,
                colors.inverseOnSurface to colors.inverseSurface)
            for((ink,paper)in pairs)assertTrue("Insufficient semantic contrast: $ink on $paper",contrast(ink,paper)>=4.5f)
            for(ink in listOf(Color.Black,Color.White)){
                val glass=colors.withGlassInk(ink)
                assertEquals(ink,glass.onSurface)
                assertEquals(ink,glass.onSurfaceVariant)
                assertEquals(ink,glass.onBackground)
                assertEquals(colors.primary,glass.primary)
            }
        }
    }
    @Test fun reportFieldAndFriendHouseUseMatchingSurfaceAndInkEvenOnLightThemeAtNight() {
        for (theme in listOf(NativePalette.light, NativePalette.dark)) {
            assertSame(theme, theme.readingSurface(null))
            for (lightInk in listOf(true, false)) {
                val glass = theme.withGlassInk(if (lightInk) Color.White else Color.Black)
                val inset = glass.readingSurface(lightInk)
                assertTrue(contrast(inset.onSurface, inset.surface) >= 4.5f)
                assertTrue(contrast(inset.onSurfaceVariant, inset.surface) >= 4.5f)
                assertTrue(contrast(inset.primary, inset.surface) >= 4.5f)
                assertTrue(contrast(inset.primary, inset.surfaceVariant) >= 4.5f)
                assertTrue(contrast(inset.onSurface, inset.surfaceContainerHigh) >= 4.5f)
                assertEquals(lightInk, inset.onSurface.luminance() > inset.surface.luminance())
            }
        }
    }
    @Test fun snappedClockUsesTheGlassInkWithoutChangingTheWorkbench() {
        // A light-theme night scene measured behind both the clock and caption.
        val night = Color(0xff192c47)
        for (theme in listOf(NativePalette.light, NativePalette.dark)) {
            assertEquals(theme.primary, theme.clockDetentInk(null))
            val glass = theme.withGlassInk(Color.White)
            assertEquals(NativePalette.dark.primary, glass.clockDetentInk(true))
            assertTrue(contrast(glass.clockDetentInk(true), night) >= 4.5f)
            assertEquals(NativePalette.light.primary, theme.withGlassInk(Color.Black).clockDetentInk(false))
        }
    }
    @Test fun nativeControlsDoNotInheritUnspecifiedMaterialAccentOrContainerRoles(){
        for(colors in listOf(NativePalette.light,NativePalette.dark)){
            assertEquals(colors.primary,colors.secondary);assertEquals(colors.primary,colors.tertiary)
            assertEquals(colors.surfaceVariant,colors.primaryContainer);assertEquals(colors.surfaceVariant,colors.secondaryContainer)
            for(surface in listOf(colors.surfaceBright,colors.surfaceDim,colors.surfaceContainer,colors.surfaceContainerLowest,colors.surfaceContainerLow,colors.surfaceContainerHigh,colors.surfaceContainerHighest))
                assertTrue("Container ink must remain readable",contrast(colors.onSurface,surface)>=4.5f)
        }
    }
    @Test fun heatmapBandsStandOutFromTheCardInOrder(){
        for((colors,dark) in listOf(NativePalette.light to false,NativePalette.dark to true)){
            val steps=focusHeatmapColors(dark,colors.outlineVariant).drop(1).map{contrast(it,colors.surface)}
            for(step in steps)assertTrue("A focus band blends into the card: $steps",step>=2f)
            assertEquals("Bands must darken (or brighten) in order",steps.sorted(),steps)
        }
    }
    @Test fun gildedGoalTokensKeepReadableContrastInBothThemesAndGlass(){
        for((colors,dark) in listOf(NativePalette.light to false,NativePalette.dark to true)){
            assertTrue("Goal button ink must remain crisp",contrast(NativePalette.onGoalGold,NativePalette.goalGold(dark))>=4.5f)
            assertTrue("Goal text must remain readable on background",contrast(NativePalette.goalText(dark),colors.background)>=4.5f)
            assertTrue("Goal clock must remain readable on background",contrast(NativePalette.goalClock(dark),colors.background)>=4.5f)
        }
        assertTrue("Light-ink glass gold must pop over dark glass",contrast(NativePalette.goalGlassInk(true),Color(0xff141816))>=10f)
        assertTrue("Dark-ink glass gold must stay sharp over bright glass",contrast(NativePalette.goalGlassInk(false),Color(0xfff6f5f1))>=6.5f)
    }
    private fun contrast(a:Color,b:Color):Float {val x=a.luminance();val y=b.luminance();return (maxOf(x,y)+.05f)/(minOf(x,y)+.05f)}
}
