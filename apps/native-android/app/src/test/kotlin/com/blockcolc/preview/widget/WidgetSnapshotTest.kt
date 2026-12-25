package com.blockcolc.preview.widget

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WidgetSnapshotTest {
    @Test fun jsonRoundTripPreservesAllFieldsAndArrays() {
        val quarters = IntArray(96) { -1 }.apply {
            this[9 * 4] = 0
            this[9 * 4 + 1] = 1
            this[21 * 4] = 2
            this[21 * 4 + 1] = 2
            this[21 * 4 + 2] = 4
        }
        val days = WidgetSnapshot.HEATMAP_DAYS
        val levels = IntArray(days) { it % 5 }
        val gold = BooleanArray(days) { it % 7 == 0 }
        val original = WidgetSnapshot(
            savedAtMs = 1_700_000_123L,
            hasWorkspace = true,
            language = "en",
            themeMode = "dark",
            todayDate = "2026-12-04",
            environment = "mosaic-coast",
            phase = "FOCUS",
            deadlineMs = 1_700_001_623L,
            extensionStartedAtMs = null,
            currentRound = 2,
            totalRounds = 4,
            activeProjectTitle = "Harbor Lighthouse",
            activeProjectHabit = false,
            activeProjectProgress = 6800,
            activeProjectOrdinal = 3,
            activeSubtaskTitle = "Lantern Glass",
            activeSubtaskProgress = 5000,
            habitCycle = null,
            habitCompleted = 0,
            habitTarget = 0,
            todayDurationMs = 8_100_000L,
            todayCompletedRounds = 4,
            todayTargetRounds = 6,
            todayGoalEnabled = true,
            todayGoalReached = false,
            monumentCount = 14,
            totalFocusMs = 180_000_000L,
            todayQuarters = quarters,
            heatmapLevels = levels,
            heatmapGoalMet = gold,
            heatmapActiveDays = levels.count { it > 0 },
            notesEnabled = true,
            activeNotes = listOf("Check lantern", "Pack bricks"),
            activeNotesTotal = 5,
            topSubtasks = listOf(WidgetSubtaskItem(1, "Lantern Glass", 50), WidgetSubtaskItem(2, "Dock Ramp", 0)),
            countdownTitle = "New Year",
            countdownDate = "2027-01-01",
        )
        val decoded = WidgetSnapshot.fromJson(original.toJson())
        assertEquals(original, decoded)
        assertEquals(21, decoded?.peakHour())
        assertEquals(original.contentFingerprint(), original.copy(savedAtMs = 999L).contentFingerprint())
        assertNotEquals(original.contentFingerprint(), original.copy(todayCompletedRounds = 5).contentFingerprint())
    }

    @Test fun corruptOrUnsupportedSchemaReturnsNull() {
        assertNull(WidgetSnapshot.fromJson(null))
        assertNull(WidgetSnapshot.fromJson(""))
        assertNull(WidgetSnapshot.fromJson("{not-json"))
        assertNull(WidgetSnapshot.fromJson("""{"schema":999}"""))
    }

    @Test fun midnightRolloverClearsDailyTotalsAndShiftsHeatmap() {
        val days = WidgetSnapshot.HEATMAP_DAYS
        val levels = IntArray(days).apply {
            this[days - 2] = 2
            this[days - 1] = 4
        }
        val gold = BooleanArray(days).apply { this[days - 1] = true }
        val quarters = IntArray(96) { if (it == 40) 1 else -1 }
        val yesterday = WidgetSnapshot(
            hasWorkspace = true,
            todayDate = "2026-12-03",
            todayDurationMs = 12_000_000L,
            todayCompletedRounds = 6,
            todayTargetRounds = 6,
            todayGoalEnabled = true,
            todayGoalReached = true,
            monumentCount = 11,
            activeProjectTitle = "Keep Me",
            activeNotes = listOf("Persist note"),
            todayQuarters = quarters,
            heatmapLevels = levels,
            heatmapGoalMet = gold,
            heatmapActiveDays = 2,
            countdownTitle = "Launch",
            countdownDate = "2026-12-20",
        )
        val rolled = yesterday.normalizedFor(nowMs = 10_000L, currentLocalDate = LocalDate.of(2026, 12, 5))
        assertEquals("2026-12-05", rolled.todayDate)
        assertEquals(0L, rolled.todayDurationMs)
        assertEquals(0, rolled.todayCompletedRounds)
        assertFalse(rolled.todayGoalReached)
        assertTrue(rolled.todayQuarters.all { it == -1 })
        assertEquals(2, rolled.heatmapLevels[days - 4])
        assertEquals(4, rolled.heatmapLevels[days - 3])
        assertEquals(0, rolled.heatmapLevels[days - 2])
        assertEquals(0, rolled.heatmapLevels[days - 1])
        assertTrue(rolled.heatmapGoalMet[days - 3])
        assertFalse(rolled.heatmapGoalMet[days - 1])
        assertEquals(2, rolled.heatmapActiveDays)
        assertEquals(11, rolled.monumentCount)
        assertEquals("Keep Me", rolled.activeProjectTitle)
        assertEquals(listOf("Persist note"), rolled.activeNotes)
        assertEquals("Launch", rolled.countdownTitle)
    }

    @Test fun expiredDeadlineTransitionsPhaseButKeepsOvertimeRunning() {
        val day = LocalDate.of(2026, 12, 4)
        val expiredFocus = WidgetSnapshot(todayDate = "2026-12-04", phase = "FOCUS", deadlineMs = 5_000L)
            .normalizedFor(nowMs = 10_000L, currentLocalDate = day)
        assertEquals("REPORT", expiredFocus.phase)
        assertNull(expiredFocus.deadlineMs)

        val expiredRest = WidgetSnapshot(todayDate = "2026-12-04", phase = "REST", deadlineMs = 5_000L)
            .normalizedFor(nowMs = 10_000L, currentLocalDate = day)
        assertEquals("WAITING", expiredRest.phase)
        assertNull(expiredRest.deadlineMs)

        val overtime = WidgetSnapshot(todayDate = "2026-12-04", phase = "FOCUS", deadlineMs = 5_000L, extensionStartedAtMs = 5_000L)
            .normalizedFor(nowMs = 10_000L, currentLocalDate = day)
        assertEquals("FOCUS", overtime.phase)
        assertEquals(5_000L, overtime.extensionStartedAtMs)
    }

    @Test fun heatmapBandsMatchProductThresholds() {
        assertArrayEquals(
            intArrayOf(0, 1, 2, 3, 4),
            intArrayOf(
                WidgetSnapshot.heatmapBand(0L),
                WidgetSnapshot.heatmapBand(2L * 3600_000L),
                WidgetSnapshot.heatmapBand(3L * 3600_000L),
                WidgetSnapshot.heatmapBand(6L * 3600_000L),
                WidgetSnapshot.heatmapBand(9L * 3600_000L),
            ),
        )
    }

    @Test fun festiveOccasionAndHabitAwaitingFieldsRoundTripCleanly() {
        val festive = BooleanArray(WidgetSnapshot.HEATMAP_DAYS) { it == WidgetSnapshot.HEATMAP_DAYS - 1 }
        val snap = WidgetSnapshot(
            hasWorkspace = true,
            todayDate = "2026-12-25",
            activeProjectHabit = true,
            activeHabitAwaitingBuilding = true,
            habitCompleted = 0,
            habitTarget = 10,
            heatmapFestive = festive,
            todayOccasionName = "圣诞节",
            todayOccasionEmblem = "常青树",
        )
        val decoded = WidgetSnapshot.fromJson(snap.toJson())
        assertEquals(snap, decoded)
        assertTrue(decoded!!.activeHabitAwaitingBuilding)
        assertTrue(decoded.heatmapFestive[WidgetSnapshot.HEATMAP_DAYS - 1])
        assertEquals("圣诞节", decoded.todayOccasionName)
        assertEquals("常青树", decoded.todayOccasionEmblem)
    }
}
