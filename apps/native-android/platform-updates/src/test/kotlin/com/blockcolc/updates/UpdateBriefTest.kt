package com.blockcolc.updates

import org.junit.Assert.*
import org.junit.Test

class UpdateBriefTest {
    private val old = BriefBuild("3.2.0", 147)
    private val beta = BriefBuild("3.3.0-beta.3", 150)
    private val stable = BriefBuild("3.3.0", 151)
    private val item = BriefItem(
        BriefKind.NEW,
        BriefCopy("任务排序", "在任务页拖动卡片，调整任务顺序。"),
        BriefCopy("Task order", "Drag cards on the Tasks page to reorder them."),
    )
    private val news = UpdateBrief(beta, listOf(item))

    private fun observe(
        saved: String? = null, installed: BriefBuild = beta, content: Boolean = true,
        workspace: Boolean = true, first: Long = 100, updated: Long = 200,
    ) = BriefReceipt.observe(saved, installed, content, workspace, first, updated)

    @Test fun newInstallAndNewDeviceRestoreAreSilentEvenWithAValidBrief() {
        assertFalse(observe(workspace = false, updated = 100).pending)
        assertFalse(observe(workspace = true, updated = 100).pending)
        assertFalse(observe(workspace = false).pending)
        assertFalse(observe(first = 0).pending)
        assertFalse(observe(first = 300).pending)
        // Same-version replacement after setup cannot turn a baseline into an upgrade.
        val baseline = observe(updated = 100)
        assertEquals(baseline, observe(baseline.encode(100), updated = 300))
    }

    @Test fun firstRolloutToUsedOldInstallAndOrdinaryUpgradeAreEligible() {
        assertTrue(observe().pending)
        val baseline = observe(installed = old, content = false)
        val replacement = observe(baseline.encode(100), updated = 100)
        assertEquals(BriefReceipt(beta, true), replacement)
        // Real version history outranks a clock change or a temporarily empty workspace.
        assertTrue(observe(baseline.encode(100), workspace = false, updated = 40).pending)
    }

    @Test fun restoredPreferenceFromAnotherInstallationNeverCountsAsAnUpgrade() {
        val foreign = BriefReceipt(old, true).encode(50)
        assertEquals(BriefReceipt(beta, false), observe(foreign))
        assertEquals(BriefReceipt(beta, false), observe(foreign, updated = 100))
        assertFalse(observe(BriefReceipt(beta, true).encode(50)).pending)
    }

    @Test fun blockedPresentationSurvivesRestartAndAckSurvivesReinstall() {
        val waiting = observe()
        assertEquals(waiting, observe(waiting.encode(100)))
        val displayed = waiting.copy(pending = false)
        assertFalse(observe(displayed.encode(100), updated = 900).pending)
        assertTrue(observe(displayed.encode(100), stable).pending)
    }

    @Test fun skipsMultipleBuildsAndDropsOldPendingNewsRatherThanQueueingIt() {
        val pending = BriefReceipt(old, true)
        assertEquals(BriefReceipt(stable, true), observe(pending.encode(100), stable))
        val silent = observe(pending.encode(100), stable, content = false)
        assertEquals(BriefReceipt(stable, false), silent)
        assertFalse(observe(silent.encode(100), stable).pending)
        assertFalse(observe(BriefReceipt(beta, true).encode(100), content = false).pending)
    }

    @Test fun downgradesAndRebuildsCannotResurrectAnAnnouncement() {
        val waiting = BriefReceipt(stable, true)
        val rolledBack = observe(waiting.encode(100), old)
        assertEquals(waiting.copy(pending = false), rolledBack)
        assertFalse(observe(rolledBack.encode(100), stable).pending)
        assertFalse(observe(waiting.encode(100), BriefBuild("3.3.0", 152)).pending)
        assertFalse(observe(waiting.encode(100), BriefBuild("3.4.0", 151)).pending)
        assertFalse(observe(waiting.encode(100), BriefBuild("3.3.0-beta.10", 153)).pending)
        assertTrue(observe(BriefReceipt(beta, false).encode(100), BriefBuild("3.3.0-beta.10", 157)).pending)
    }

    @Test fun malformedReceiptsFailClosedInsteadOfBeingTreatedAsMigration() {
        listOf("", "?", "100/0/3.2.0/1", "100/0147/3.2.0/1", "100/147/x/1", "100/147/3.2.0/x", "1".repeat(1024)).forEach {
            assertEquals(BriefReceipt(beta, false), observe(it))
        }
    }

    @Test fun installedVersionAndBuildMustBothMatchTheSingleBilingualCard() {
        assertEquals(news, news.forInstall(beta))
        assertNull(news.forInstall(stable))
        assertNull(news.forInstall(beta.copy(code = 151)))
        assertNull(news.forInstall(beta.copy(version = "3.3.0-beta.4")))
        assertNull(news.copy(items = emptyList()).forInstall(beta))
        assertNull(news.copy(items = listOf(item, item)).forInstall(beta))
        val three = (1..3).map { i ->
            item.copy(zh = item.zh.copy(title = "任务排序$i"), en = item.en.copy(title = "Task order $i"))
        }
        assertNotNull(news.copy(items = three).forInstall(beta))
        assertNull(news.copy(items = three + item).forInstall(beta))
        assertNull(news.copy(items = listOf(item, item.copy(zh = BriefCopy("另一标题", item.zh.sentence)))).forInstall(beta))
    }

    @Test fun bothLanguagesRejectInternalPlaceholderPromotionalAndUnboundedText() {
        fun rejects(bad: BriefItem) = assertNull(bad.toString(), UpdateBrief(beta, listOf(bad)).forInstall(beta))
        listOf("占位", "任务\n排序", "重磅升级", "内部测试", "任务".repeat(8), "**新内容**", "TODO", "任务abcdef0").forEach {
            rejects(item.copy(zh = item.zh.copy(title = it)))
        }
        listOf("更多功能，敬请期待。", "先打开任务页。再保存。", "先打开任务页", "在任务页点击 https://example.org。",
            "更新了构建号和依赖。", "点击任务" + "再".repeat(44) + "。").forEach {
            rejects(item.copy(zh = item.zh.copy(sentence = it)))
        }
        listOf("New", "", "Changes coming soon", "Use the new API.", "Changed 123abcd for this.",
            "Two lines.\nMore.", "Two phrases. More.", "Try **this** now.", "Find your user ID here.",
            "Updated dependencies.", "Try this" + " word".repeat(24) + ".").forEach {
            rejects(item.copy(en = item.en.copy(sentence = it)))
        }
        rejects(item.copy(en = item.en.copy(title = "任务排序")))
        rejects(item.copy(en = item.en.copy(title = "A".repeat(45))))
    }
}
