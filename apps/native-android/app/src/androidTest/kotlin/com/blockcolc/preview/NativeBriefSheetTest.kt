package com.blockcolc.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.presentation.UiResources
import com.blockcolc.preview.ui.NativeBriefSheet
import com.blockcolc.preview.ui.NativeSheet
import com.blockcolc.preview.ui.NativeText
import com.blockcolc.preview.ui.NativeTheme
import com.blockcolc.updates.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NativeBriefSheetTest {
    @get:Rule val compose = createComposeRule()

    private val edition = UpdateBrief(
        BriefBuild("9.8.7-beta.6", 876),
        listOf(
            BriefItem(BriefKind.NEW, BriefCopy("任务排序", "在任务页拖动卡片，调整任务顺序。"),
                BriefCopy("Task order", "Drag task cards to reorder them.")),
            BriefItem(BriefKind.IMPROVED, BriefCopy("查看进度", "在任务卡片上查看剩余轮次。"),
                BriefCopy("Progress", "See remaining rounds on each task card.")),
            BriefItem(BriefKind.EXPERIENCE_FIX, BriefCopy("返回计时页", "切换页面后，计时页会保留上次查看的位置。"),
                BriefCopy("Returning to the timer", "The timer keeps your position when you return.")),
        ),
    )

    @Test fun priorDialogAndUnreadyWorkspaceDeferTheSingleVisibleSheet() {
        val resources = UiResources.load()
        var eligible by mutableStateOf(false)
        var blocker by mutableStateOf(true)
        var language by mutableStateOf("zh-CN")
        var issue by mutableStateOf<UpdateBrief?>(edition)
        val showing = mutableStateOf(false)
        var claims = 0
        var visible = false
        var closes = 0
        compose.setContent {
            val actual = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(actual.density, if (language == "en") 2f else 1f)) {
                NativeTheme(ClientPreferences(language = language, themeMode = if (language == "en") "dark" else "light"), resources) {
                    Box(Modifier.fillMaxSize())
                    NativeSheet(Unit.takeIf { blocker }, { "Prior dialog" }, { blocker = false }) {
                        NativeText("Prior action")
                    }
                    issue?.let { news ->
                        NativeBriefSheet(
                            news, eligible, showing,
                            claim = { ++claims == 1 },
                            onVisible = { visible = true },
                            onClosed = { closes++; issue = null },
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("Prior action").assertIsDisplayed()
        compose.runOnIdle { eligible = true }
        compose.waitForIdle()
        compose.onNodeWithTag("update-brief").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, claims); eligible = false; blocker = false }
        compose.waitForIdle()
        compose.onNodeWithTag("update-brief").assertDoesNotExist()
        compose.runOnIdle { assertFalse(visible); eligible = true }
        compose.waitUntil(6000) { compose.onAllNodesWithTag("update-brief").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("新功能速递").assertIsDisplayed()
        compose.onNodeWithText("v9.8.7-beta.6").assertIsDisplayed()
        edition.items.forEach { compose.onNodeWithText(it.zh.title, useUnmergedTree = true).performScrollTo().assertIsDisplayed() }
        compose.runOnIdle { assertTrue(visible); language = "en"; eligible = false }
        compose.onNodeWithText("What’s new").assertIsDisplayed()
        edition.items.forEach {
            compose.onNodeWithText(it.en.sentence, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("update-brief-dismiss").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(6000) { issue == null }
        compose.runOnIdle { eligible = true }
        compose.onNodeWithTag("update-brief").assertDoesNotExist()
        compose.runOnIdle { assertFalse(showing.value); assertEquals(1, claims); assertEquals(1, closes) }
    }
}
