package com.blockcolc.preview.updates

import com.blockcolc.preview.BuildConfig
import org.junit.Assert.*
import org.junit.Test

class NativeBriefCatalogTest {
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
