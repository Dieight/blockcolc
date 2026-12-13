package com.blockcolc.preview.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/** Fully specified semantic palette: leaving Material roles at their defaults
 * leaks unrelated purple tracks/containers into otherwise green controls. */
internal object NativePalette {
    val onGoalGold=Color(0xff262015)
    fun goalGold(dark:Boolean)=if(dark)Color(0xffcbb88c)else Color(0xffdccba0)
    fun goalGoldDeep(dark:Boolean)=if(dark)Color(0xffa49269)else Color(0xffa99259)
    fun goalGoldBright(dark:Boolean)=if(dark)Color(0xfff7f1de)else Color(0xfffaf6e8)
    fun goalText(dark:Boolean)=if(dark)Color(0xffdfd0aa)else Color(0xff7d693d)
    fun goalClock(dark:Boolean)=if(dark)Color(0xffe3d5b1)else Color(0xff806b3d)
    fun goalTint(dark:Boolean)=if(dark)Color(0x1edfd0aa)else Color(0x18b59f6c)
    fun goalBorder(dark:Boolean)=if(dark)Color(0x5edfd0aa)else Color(0x669c8656)
    fun goalGlassInk(lightInk:Boolean)=if(lightInk)Color(0xffeadec0)else Color(0xff665530)
    fun goalGlassBorder(lightInk:Boolean)=if(lightInk)Color(0x8ae6d8b3)else Color(0x82998456)
    fun goalGlassTint(lightInk:Boolean)=if(lightInk)Color(0x20e6d8b3)else Color(0x18b8a26e)
    fun goalHeatmapJewel(dark:Boolean)=if(dark)Color(0xffe8d9ac)else Color(0xffc9b374)

    // Porcelain slate-indigo tokens for Achievement unlock celebrations (distinct
    // from Pine Green building completion and Matte Champagne Gold daily goals).
    fun achievementInk(dark:Boolean)=if(dark)Color(0xff84bee0)else Color(0xff2b5978)
    fun achievementDeep(dark:Boolean)=if(dark)Color(0xff5b99bf)else Color(0xff20455e)
    fun achievementBright(dark:Boolean)=if(dark)Color(0xffedf6fc)else Color(0xffd9ecf7)
    fun achievementTint(dark:Boolean)=if(dark)Color(0x2484bee0)else Color(0x162b5978)
    fun achievementBorder(dark:Boolean)=if(dark)Color(0x6b84bee0)else Color(0x662b5978)
    fun achievementGlassInk(lightInk:Boolean)=if(lightInk)Color(0xffaad6f0)else Color(0xff214863)
    fun achievementGlassBorder(lightInk:Boolean)=if(lightInk)Color(0x90a3d1ec)else Color(0x7c2b5978)
    fun achievementGlassTint(lightInk:Boolean)=if(lightInk)Color(0x2484bee0)else Color(0x182b5978)

    val dark=darkColorScheme(
        primary=Color(0xff6fce96),onPrimary=Color(0xff0b0d0c),primaryContainer=Color(0xff181d1a),onPrimaryContainer=Color(0xffefeee9),inversePrimary=Color(0xff256244),
        secondary=Color(0xff6fce96),onSecondary=Color(0xff0b0d0c),secondaryContainer=Color(0xff181d1a),onSecondaryContainer=Color(0xffefeee9),
        tertiary=Color(0xff6fce96),onTertiary=Color(0xff0b0d0c),tertiaryContainer=Color(0xff181d1a),onTertiaryContainer=Color(0xffefeee9),
        background=Color(0xff0b0d0c),onBackground=Color(0xffefeee9),surface=Color(0xff0b0d0c),onSurface=Color(0xffefeee9),
        surfaceVariant=Color(0xff181d1a),onSurfaceVariant=Color(0xffa7b3ab),surfaceTint=Color(0xff6fce96),
        inverseSurface=Color(0xfff6f5f1),inverseOnSurface=Color(0xff151715),outline=Color(0xff3a423d),outlineVariant=Color(0xff222824),scrim=Color.Black,
        error=Color(0xffff8a8a),onError=Color(0xff350b0b),errorContainer=Color(0xff4b1e1e),onErrorContainer=Color(0xffffdad6),
        surfaceBright=Color(0xff222925),surfaceDim=Color(0xff080a09),surfaceContainer=Color(0xff121614),
        surfaceContainerLowest=Color(0xff080a09),surfaceContainerLow=Color(0xff0f1311),surfaceContainerHigh=Color(0xff181d1a),surfaceContainerHighest=Color(0xff1e2420)
    )
    val light=lightColorScheme(
        primary=Color(0xff256244),onPrimary=Color.White,primaryContainer=Color(0xffeae8e1),onPrimaryContainer=Color(0xff151715),inversePrimary=Color(0xff6fce96),
        secondary=Color(0xff256244),onSecondary=Color.White,secondaryContainer=Color(0xffeae8e1),onSecondaryContainer=Color(0xff151715),
        tertiary=Color(0xff256244),onTertiary=Color.White,tertiaryContainer=Color(0xffeae8e1),onTertiaryContainer=Color(0xff151715),
        background=Color(0xfff6f5f1),onBackground=Color(0xff151715),surface=Color(0xfff6f5f1),onSurface=Color(0xff151715),
        surfaceVariant=Color(0xffeae8e1),onSurfaceVariant=Color(0xff535854),surfaceTint=Color(0xff256244),
        inverseSurface=Color(0xff151715),inverseOnSurface=Color(0xfff6f5f1),outline=Color(0xffb5b3ab),outlineVariant=Color(0xffe0ded6),scrim=Color.Black,
        error=Color(0xffb4232c),onError=Color.White,errorContainer=Color(0xfffde8e8),onErrorContainer=Color(0xff7f1d1d),
        surfaceBright=Color(0xfffaf9f6),surfaceDim=Color(0xffe3e1d9),surfaceContainer=Color(0xffefede7),
        surfaceContainerLowest=Color.White,surfaceContainerLow=Color(0xfff6f5f1),surfaceContainerHigh=Color(0xffeae8e1),surfaceContainerHighest=Color(0xffe2e0d8)
    )
}

/** Glass can switch to white ink without changing a light app theme. An
 * opaque inset needs both halves of the same palette, not just that ink. */
internal fun ColorScheme.readingSurface(lightInk: Boolean?): ColorScheme = when (lightInk) {
    true -> NativePalette.dark
    false -> NativePalette.light
    null -> this
}
