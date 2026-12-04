package com.blockcolc.preview.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

abstract class BaseBlockcolcWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val snapshot = BlockcolcWidgets.read(context)
        val views = WidgetRenderer.renderFor(context, javaClass, snapshot)
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val snapshot = BlockcolcWidgets.read(context)
        appWidgetManager.updateAppWidget(appWidgetId, WidgetRenderer.renderFor(context, javaClass, snapshot))
    }
}

/** 1. Dual-pane rounded glass + solid obsidian focus & building card (4x2). */
class SplitGlassFocusWidgetProvider : BaseBlockcolcWidgetProvider()

/** 2. Reversed dual-pane sharp Gallery paper + smoked translucent 24h timeline (4x2). */
class SplitPaperSmokeWidgetProvider : BaseBlockcolcWidgetProvider()

/** 3. Dark architectural blueprint dot-grid 18-week heatmap (4x2). */
class BlueprintHeatmapWidgetProvider : BaseBlockcolcWidgetProvider()

/** 4. Pure matte Gallery paper/ink daily rhythm square (2x2). */
class GalleryGoalSquareWidgetProvider : BaseBlockcolcWidgetProvider()

/** 5. Full translucent frosted mist quick notes / checklist card (4x2). */
class FrostedNotesWidgetProvider : BaseBlockcolcWidgetProvider()

/** 6. Compact dark stele countdown & live focus strip (4x1). */
class CountdownSteleWidgetProvider : BaseBlockcolcWidgetProvider()
