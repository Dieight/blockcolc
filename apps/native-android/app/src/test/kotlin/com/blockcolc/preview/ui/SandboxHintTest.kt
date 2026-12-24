package com.blockcolc.preview.ui

import com.blockcolc.presentation.UiResources
import org.junit.Assert.assertEquals
import org.junit.Test

class SandboxHintTest {
    private val resources = UiResources.load()
    private fun ui(language: String) = NativeUi(resources, language, false, false)

    @Test
    fun sandboxStatusFormatsNumbersAndLocalizedSubjectsInBothLanguages() {
        val move = SandboxHint.Copy("已移动至 ({0}, {1})", listOf(-8, 13))
        assertEquals("Moved to (-8, 13)", move.render(ui("en")))
        assertEquals("已移动至 (-8, 13)", move.render(ui("zh")))

        val added = SandboxHint.Copy("已添加{0}", listOf(SandboxHint.Copy("次级广场")))
        assertEquals("Added: Secondary square", added.render(ui("en")))
        assertEquals("已添加次级广场", added.render(ui("zh")))
    }

    @Test
    fun userWrittenTitleIsUnchangedEvenWhenItMatchesAKey() {
        assertEquals("主广场", SandboxHint.Title("主广场").render(ui("en")))
    }

    @Test
    fun sandboxPolishHintsTranslateCleanlyInBothLanguages() {
        val centered = SandboxHint.Copy("已居中：{0}", listOf(SandboxHint.Title("主工坊")))
        assertEquals("Centered on 主工坊", centered.render(ui("en")))
        assertEquals("已居中：主工坊", centered.render(ui("zh")))

        assertEquals("Redid last step", SandboxHint.Copy("已重做上一步").render(ui("en")))
        assertEquals(
            "Reserved lot size or type does not match",
            SandboxHint.Copy("该预留地尺寸或类型不匹配").render(ui("en")),
        )
    }
}
