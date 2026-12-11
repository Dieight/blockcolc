package com.blockcolc.preview.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class NativeWindowClass {
    /** Portrait phone or narrow window (< 600dp wide). */
    COMPACT,
    /** Landscape phone: wide (>= 600dp) but vertically short (< 500dp). */
    PHONE_LANDSCAPE,
    /** Portrait tablet or medium split-screen (600..839dp wide, >= 500dp tall). */
    TABLET_PORTRAIT,
    /** Landscape tablet or desktop (>= 840dp wide, >= 500dp tall). */
    TABLET_LANDSCAPE,
}

@Immutable
internal data class NativeWindowLayout(
    val windowWidth: Dp,
    val windowHeight: Dp,
    val contentWidth: Dp,
    val contentHeight: Dp,
    val windowClass: NativeWindowClass,
) {
    /** Use left Navigation Rail instead of bottom bar to reclaim vertical height in landscape and match tablet ergonomics. */
    val useNavRail: Boolean
        get() = windowClass != NativeWindowClass.COMPACT

    val navRailWidth: Dp
        get() = when (windowClass) {
            NativeWindowClass.COMPACT -> 0.dp
            NativeWindowClass.PHONE_LANDSCAPE -> 72.dp
            NativeWindowClass.TABLET_PORTRAIT, NativeWindowClass.TABLET_LANDSCAPE -> 80.dp
        }

    /** Side-by-side world + workbench only when landscape or truly wide (>= 840dp content), avoiding skinny portrait strips on 768x1024 tablets. */
    val useWideTimer: Boolean
        get() = contentWidth > contentHeight || contentWidth >= 840.dp

    /** Two-column content dashboards for Tasks, Statistics, and Project Editor. */
    val useTwoPaneContent: Boolean
        get() = contentWidth >= 700.dp

    /** Master-detail category rail + detail pane for Settings (needs enough width so 5-option segment bars stay readable). */
    val useMasterDetailSettings: Boolean
        get() = contentWidth >= 740.dp

    /** Generous centered content cap when rendering single-column content on medium/wide panes. */
    val maxSingleColumnWidth: Dp
        get() = when (windowClass) {
            NativeWindowClass.COMPACT -> Dp.Unspecified
            NativeWindowClass.PHONE_LANDSCAPE -> 720.dp
            NativeWindowClass.TABLET_PORTRAIT -> 640.dp
            NativeWindowClass.TABLET_LANDSCAPE -> 760.dp
        }

    /** Maximum total width for two-column editorial pages on ultra-wide tablets/desktops. */
    val maxTwoPaneWidth: Dp
        get() = 1120.dp

    /** Constrain modal sheets on tablets & phone landscape instead of stretching edge-to-edge across 1000dp+. */
    val sheetMaxWidth: Dp
        get() = if (windowClass == NativeWindowClass.COMPACT) Dp.Unspecified else 560.dp

    /** Compact horizontal padding for phone landscape, spacious gallery margins for tablets. */
    val pageHorizontalPadding: Dp
        get() = when (windowClass) {
            NativeWindowClass.COMPACT -> 24.dp
            NativeWindowClass.PHONE_LANDSCAPE -> 20.dp
            NativeWindowClass.TABLET_PORTRAIT -> 28.dp
            NativeWindowClass.TABLET_LANDSCAPE -> 32.dp
        }

    /** Right-docked glass panel width for minimal habit blueprint selection in wide/landscape layouts. */
    fun minimalHabitPickerWidth(safeWidth: Dp): Dp = when (windowClass) {
        NativeWindowClass.PHONE_LANDSCAPE -> (safeWidth * 0.62f).coerceIn(420.dp, 540.dp).coerceAtMost(safeWidth * 0.68f)
        else -> (safeWidth * 0.42f).coerceIn(340.dp, 440.dp).coerceAtMost(safeWidth * 0.58f)
    }

    companion object {
        val Compact = NativeWindowLayout(
            windowWidth = 412.dp,
            windowHeight = 915.dp,
            contentWidth = 412.dp,
            contentHeight = 915.dp,
            windowClass = NativeWindowClass.COMPACT,
        )

        fun classify(windowWidth: Dp, windowHeight: Dp): NativeWindowClass = when {
            windowWidth >= 840.dp && windowHeight >= 500.dp -> NativeWindowClass.TABLET_LANDSCAPE
            windowWidth >= 600.dp && windowHeight < 500.dp -> NativeWindowClass.PHONE_LANDSCAPE
            windowWidth >= 600.dp -> NativeWindowClass.TABLET_PORTRAIT
            else -> NativeWindowClass.COMPACT
        }

        fun from(
            windowWidth: Dp,
            windowHeight: Dp,
            railVisible: Boolean,
            contentWidth: Dp = windowWidth,
            contentHeight: Dp = windowHeight,
        ): NativeWindowLayout {
            val wClass = classify(windowWidth, windowHeight)
            val effectiveRail = if (railVisible) when (wClass) {
                NativeWindowClass.COMPACT -> 0.dp
                NativeWindowClass.PHONE_LANDSCAPE -> 72.dp
                NativeWindowClass.TABLET_PORTRAIT, NativeWindowClass.TABLET_LANDSCAPE -> 80.dp
            } else 0.dp
            val resolvedContentW = if (contentWidth == windowWidth && effectiveRail > 0.dp) {
                (windowWidth - effectiveRail).coerceAtLeast(0.dp)
            } else contentWidth
            return NativeWindowLayout(
                windowWidth = windowWidth,
                windowHeight = windowHeight,
                contentWidth = resolvedContentW,
                contentHeight = contentHeight,
                windowClass = wClass,
            )
        }

        /** Compute left world width for wide Timer workbench, capping the right workbench at 420dp on large tablets so the 3D settlement shines. */
        fun wideWorldWidth(totalContentWidth: Dp, safeLeft: Dp, safeRight: Dp): Dp {
            val usable = (totalContentWidth - safeLeft - safeRight).coerceAtLeast(0.dp)
            val rightPanel = (usable * (1f - WIDE_WORLD_FRACTION))
                .coerceIn(300.dp, 420.dp)
                .coerceAtMost(usable * 0.48f)
            return safeLeft + (usable - rightPanel).coerceAtLeast(usable * 0.50f)
        }
    }
}

/**
 * Keep ordinary phones at the original half/half split until the controls have enough room.
 * On taller phones the interactive world gets the surplus. Use the same integer divider for
 * Compose, SurfaceView clipping, input ownership, and the frozen mode-transition frame.
 */
internal fun Density.normalTimerWorldHeight(availablePx: Int, wide: Boolean, windowClass: NativeWindowClass): Int {
    val height = availablePx.coerceAtLeast(0)
    if (wide) return height
    val half = height / 2
    if (windowClass != NativeWindowClass.COMPACT) return half
    val enlargedText = (fontScale - 1f).coerceIn(0f, 1f)
    val panelBudget = (352.dp + 160.dp * enlargedText).roundToPx()
    // On short phones an enlarged clock and buttons can need more than half the screen.
    // Lend them room before resorting to scrolling, but keep at least 40% world visible.
    val shortWorld = (height - (352.dp * enlargedText).roundToPx()).coerceIn(height * 2 / 5, half)
    return maxOf(shortWorld, height - panelBudget)
}

/** Lending more space to enlarged text must not immediately re-enable the spacious chrome. */
internal fun compactTimerWorkbench(panelHeight: Dp, fontScale: Float): Boolean =
    panelHeight < 310.dp + 64.dp * (fontScale - 1f).coerceIn(0f, 1f)

internal val LocalNativeWindowLayout = compositionLocalOf { NativeWindowLayout.Compact }
