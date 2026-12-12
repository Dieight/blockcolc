package com.blockcolc.preview.world

import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.ui.NativeUi
import org.junit.Assert.*
import org.junit.Test

class WorldAccessibilityActionsTest {
    private val ui = NativeUi(UiResources.load(), "en", false, false)

    @Test fun everyBuildingCanBeReachedInBothDirectionsWithinThePlatformLimit() {
        for (count in listOf(0, 1, 29, 30, 31, 32, 33, 58, 59, 75, 4095)) {
            val targets = List(count) { "building-$it" }
            val picked = mutableListOf<String>()
            val labels = targets.associateWith { "Same title" }
            var page = 0
            fun actions() = worldAccessibilityActions(ui, targets, labels, page, { page = it }, { picked.add(it) })
            val first = actions().map { it.label }
            if (count <= 31) {
                assertEquals(count, first.size)
                if (count > 0) assertEquals("View Same title", first.first())
            }
            do {
                val available = actions()
                assertTrue(available.size < 32)
                if (count > 31) assertEquals(available.size, available.distinctBy { it.label }.size)
                available.filter { it.label.startsWith("View ") }.forEach { assertTrue(it.action()) }
                val next = available.singleOrNull { it.label.startsWith("Next · ") } ?: break
                val prior = page
                assertTrue(next.action()); assertEquals(prior + 1, page)
            } while (page <= count)
            assertEquals(targets, picked)
            while (page > 0) {
                val prior = page
                assertTrue(actions().single { it.label.startsWith("Previous · ") }.action())
                assertEquals(prior - 1, page)
            }
            assertEquals(first, actions().map { it.label })
        }
    }

    @Test fun labelsAndNavigationAreLocalisedAndPageIsClampedAfterRemovingTargets() {
        val targets = List(32) { "id-$it" }
        val zh = ui.copy(language = "zh-CN")
        val last = worldAccessibilityActions(zh, targets, emptyMap(), 99, {}, {})
        assertEquals("上一页 · 第 1 页，共 2 页", last.first().label)
        assertEquals("查看 32 · id-31", last.last().label)
        val first = worldAccessibilityActions(zh, targets.take(1), emptyMap(), 1, {}, {})
        assertEquals("查看 id-0", first.single().label)
    }
}
