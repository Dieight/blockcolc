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

/** 1. Gallery · Project Dot-Matrix Dial (2x2). */
class GalleryGoalSquareWidgetProvider : BaseBlockcolcWidgetProvider()

/** 2. Gallery · Today Rhythm & 24h Pixel Skyline (4x2). */
class SplitPaperSmokeWidgetProvider : BaseBlockcolcWidgetProvider()

/** 3. Gallery · 18-Week Pixel Focus Heatmap (4x2). */
class BlueprintHeatmapWidgetProvider : BaseBlockcolcWidgetProvider()

/** 4. Gallery · Notes & Build Checklist (4x2). */
class FrostedNotesWidgetProvider : BaseBlockcolcWidgetProvider()

/** 5. Gallery · Countdown & Live Focus Nameplate (4x1). */
class CountdownSteleWidgetProvider : BaseBlockcolcWidgetProvider()
