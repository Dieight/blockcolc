package com.blockcolc.preview.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class P3WidgetRenderTest {
    private val providers: List<Triple<String, Class<*>, Pair<Int, Int>>> = listOf(
        Triple("goal_square", GalleryGoalSquareWidgetProvider::class.java, 176 to 176),
        Triple("today_rhythm", SplitPaperSmokeWidgetProvider::class.java, 356 to 176),
        Triple("heatmap", BlueprintHeatmapWidgetProvider::class.java, 356 to 176),
        Triple("notes", FrostedNotesWidgetProvider::class.java, 356 to 176),
        Triple("countdown", CountdownSteleWidgetProvider::class.java, 356 to 88),
    )

    @Test
    fun allFiveGalleryWidgetsInflateAndRenderAcrossThemesAndGoalStates() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val density = context.resources.displayMetrics.density
        val today = LocalDate.of(2026, 12, 5)
        val quarters = IntArray(96) { -1 }.apply {
            for (i in 36..41) this[i] = 0
            for (i in 44..47) this[i] = 1
            for (i in 56..63) this[i] = 0
            for (i in 68..71) this[i] = 2
            for (i in 80..85) this[i] = 1
        }
        val levels = IntArray(WidgetSnapshot.HEATMAP_DAYS) { idx ->
            val h = ((idx + 17) * 2654435761L).ushr(16).toInt() and 0xFF
            when {
                idx == WidgetSnapshot.HEATMAP_DAYS - 1 -> 4
                h < 72 -> 0
                h < 130 -> 1
                h < 186 -> 2
                h < 228 -> 3
                else -> 4
            }
        }
        val goldDays = BooleanArray(WidgetSnapshot.HEATMAP_DAYS) { idx ->
            levels[idx] >= 3 && ((idx * 7 + 3) % 4 == 0 || idx == WidgetSnapshot.HEATMAP_DAYS - 1)
        }
        val base = WidgetSnapshot(
            savedAtMs = System.currentTimeMillis(),
            hasWorkspace = true,
            language = "zh-CN",
            themeMode = "light",
            todayDate = today.toString(),
            phase = "IDLE",
            activeProjectTitle = "海岸灯塔计划",
            activeProjectProgress = 6800,
            activeProjectOrdinal = 1,
            activeSubtaskTitle = "塔身砌筑与采光窗",
            activeSubtaskProgress = 6800,
            todayDurationMs = 195 * 60_000L,
            todayCompletedRounds = 6,
            todayTargetRounds = 8,
            todayGoalEnabled = true,
            todayGoalReached = false,
            monumentCount = 12,
            totalFocusMs = 128 * 3600_000L,
            todayQuarters = quarters,
            heatmapLevels = levels,
            heatmapGoalMet = goldDays,
            heatmapActiveDays = levels.count { it > 0 },
            notesEnabled = true,
            activeNotes = listOf("核对第 10 版小组件字体与边距", "整理 ColorOS 流体云实测截图", "复核统一汇报余时归属"),
            activeNotesTotal = 4,
            topSubtasks = listOf(
                WidgetSubtaskItem(1, "塔身砌筑与采光窗", 68),
                WidgetSubtaskItem(2, "旋转透镜安装", 25),
                WidgetSubtaskItem(3, "礁石防波堤", 0),
            ),
            countdownTitle = "冬季作品展",
            countdownDate = today.plusDays(18).toString(),
        )
        val variants = listOf(
            "light" to base,
            "dark_gold" to base.copy(
                themeMode = "dark",
                todayDurationMs = 260 * 60_000L,
                todayCompletedRounds = 8,
                todayGoalReached = true,
            ),
            "light_gold_en" to base.copy(
                language = "en",
                themeMode = "light",
                todayCompletedRounds = 9,
                todayGoalReached = true,
                phase = "FOCUS",
                currentRound = 2,
                totalRounds = 3,
                deadlineMs = System.currentTimeMillis() + 18 * 60_000L,
            ),
            "empty_dark" to WidgetSnapshot(
                hasWorkspace = false,
                language = "zh-CN",
                themeMode = "dark",
                todayDate = today.toString(),
            ),
        )
        val outDir = File(context.filesDir, "widget-live-verify").apply { mkdirs() }
        instrumentation.runOnMainSync {
            for ((variantName, snap) in variants) {
                for ((name, cls, dpSize) in providers) {
                    val rv = WidgetRenderer.renderFor(context, cls, snap)
                    val host = FrameLayout(context)
                    val view = rv.apply(context, host)
                    val wPx = (dpSize.first * density).toInt()
                    val hPx = (dpSize.second * density).toInt()
                    view.measure(
                        View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY),
                    )
                    view.layout(0, 0, wPx, hPx)
                    assertTrue("$variantName/$name width", view.width == wPx)
                    assertTrue("$variantName/$name height", view.height == hPx)
                    if (variantName == "light" || variantName == "dark_gold") {
                        val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        canvas.drawColor(if (variantName == "dark_gold") 0xFF0A0C0A.toInt() else 0xFFE3E0D8.toInt())
                        view.draw(canvas)
                        FileOutputStream(File(outDir, "${variantName}_${name}.png")).use {
                            bmp.compress(Bitmap.CompressFormat.PNG, 95, it)
                        }
                        bmp.recycle()
                    }
                }
            }
        }
        assertTrue(File(outDir, "light_heatmap.png").length() > 1000L)
        assertTrue(File(outDir, "dark_gold_today_rhythm.png").length() > 1000L)
    }
}
