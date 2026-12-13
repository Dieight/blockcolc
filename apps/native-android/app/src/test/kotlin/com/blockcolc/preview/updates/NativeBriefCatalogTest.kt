package com.blockcolc.preview.updates

import com.blockcolc.preview.BuildConfig
import com.blockcolc.updates.*
import org.junit.Assert.*
import org.junit.Test

class NativeBriefCatalogTest {
    @Test fun recreationReturnsAnUnseenIssueButNeverReplaysAVisibleOne() {
        val issue = UpdateBrief(BriefBuild("9.8.7-beta.6", 876), listOf(
            BriefItem(BriefKind.NEW,
                BriefCopy("任务排序", "在任务页拖动卡片，调整任务顺序。"),
                BriefCopy("Task order", "Drag task cards to reorder them."))))
        val seen = mutableListOf<String>()
        val gate = BriefPresentation { seen.add(it) }
        val old = Any()
        val replacement = Any()
        gate.offer(issue, "ack")
        assertTrue(gate.claim(old))
        assertFalse(gate.claim(replacement))
        gate.release(replacement)
        assertFalse(gate.available)
        gate.release(old)
        assertSame(issue, gate.issue)
        assertTrue(gate.claim(replacement))
        gate.visible(old)
        gate.release(old)
        assertTrue(seen.isEmpty())
        gate.visible(replacement)
        gate.visible(replacement)
        assertEquals(listOf("ack"), seen)
        gate.release(replacement)
        assertNull(gate.issue)
        assertFalse(gate.claim(Any()))
    }

    @Test fun bundledEditionIsValidAndCannotAnnounceANeighbouringBuild() {
        val issue = releaseBrief ?: return // An editorially silent release is valid.
        if (BuildConfig.APPLICATION_ID == "com.blockcolc.app") {
            assertEquals("Review the card or clear it for a silent release", BuildConfig.VERSION_NAME, issue.build.version)
            assertEquals(BuildConfig.VERSION_CODE, issue.build.code)
        }
        assertSame("Check both languages against docs/TESTING.md", issue, issue.forInstall(issue.build))
        assertNull(issue.forInstall(issue.build.copy(code = issue.build.code + 1)))
        assertTrue(issue.items.all { it.zh.title != it.en.title && it.zh.sentence != it.en.sentence })
    }
}
