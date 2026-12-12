package com.blockcolc.preview

import com.blockcolc.focus.DeadlineTicket
import org.junit.Assert.*
import org.junit.Test

class FocusNoticeActionTest {
    @Test fun staleButtonsAreDistinctButARepaintKeepsTheSameButton() {
        val ready=PreviewSnapshot(roomContext="db:2",planId="plan",phase="READY",round=1,rounds=3)
        val key=checkNotNull(ready.focusNoticeKey())
        assertEquals(key,ready.copy(heading="Updated display",detail="Other copy").focusNoticeKey())
        assertNotEquals(key,ready.copy(round=2).focusNoticeKey())
        assertNotEquals(key,ready.copy(roomContext="db:3").focusNoticeKey())
        assertNotEquals(key,ready.copy(roomContext="other-db:2").focusNoticeKey())
        assertNotEquals(key,ready.copy(planId="new-plan").focusNoticeKey())
        val first=DeadlineTicket("db",2,"plan",null,"REST","2026-11-02T00:01:00.000Z")
        val rest=ready.copy(phase="REST",ticket=first)
        assertNotEquals(key,rest.focusNoticeKey())
        assertNotEquals(rest.focusNoticeKey(),rest.copy(ticket=first.copy(end="2026-11-02T00:02:00.000Z")).focusNoticeKey())
        assertNull(ready.copy(roomContext=null).focusNoticeKey())
        assertNull(ready.copy(planId=null).focusNoticeKey())
        assertNull(ready.copy(phase="FOCUS").focusNoticeKey())
    }
}
