package com.blockcolc.preview

import android.app.Notification
import android.app.NotificationManager
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.domain.DomainTime
import com.blockcolc.focus.DeadlineTicket
import com.blockcolc.presentation.ClientPreferences
import org.junit.Assert.*
import org.junit.Test

/** Construction/capability contracts only. No post, setting change, user DB or alarm mutation. */
class P3NotificationContractTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val platform=FocusPlatform(context)
    private fun ticket()=DeadlineTicket("test",1,"p","s","FOCUS",DomainTime.format(System.currentTimeMillis()+60000))
    @Test fun absoluteCountdownExpiresAndCarriesSavedTicket(){
        val t=ticket();val n=platform.notification(PreviewSnapshot(phase="FOCUS",rounds=3,planId="p",generation=1),t)
        assertEquals(DomainTime.millis(t.end),n.`when`)
        assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        if(android.os.Build.VERSION.SDK_INT>=26)assertTrue(n.timeoutAfter in 1..60000)
        assertEquals(t.json().toString(),n.extras.getString("blockcolc.focus.ticket"))
        assertEquals(Notification.CATEGORY_STOPWATCH,n.category)
        assertEquals("blockcolc-focus-audio",n.group)
    }
    @Test fun expiredCountdownAndReminderNeverCountBelowZero(){
        val t=ticket().copy(end=DomainTime.format(System.currentTimeMillis()-1000))
        assertFalse(platform.notification(PreviewSnapshot(),t).extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        val reminder=platform.notification(PreviewSnapshot(phase="READY",preferences=ClientPreferences(language="en")),null)
        assertFalse(reminder.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals("Ready for the next round",reminder.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertFalse(reminder.extras.containsKey("notification.superx.scene"))
    }
    @Test fun promotionAndOriginOsAreCapabilityGated(){
        val n=platform.notification(PreviewSnapshot(phase="FOCUS"),ticket())
        assertEquals(platform.promotedAllowed(),n.extras.getBoolean("android.requestPromotedOngoing"))
        if(!OriginOsTimerSurface.allowed(context))assertFalse(n.extras.containsKey("notification.superx.scene"))
        assertTrue(OriginOsTimerSurface.ownsTag("VIVO_SUPERX_TAG","ours"))
        assertFalse(OriginOsTimerSurface.ownsTag("unrelated","ours"))
    }
    @Test fun colorOsFocusRestAndWaitingKeepTheLegacyIconAndTheWaitingChipHasNoClock(){
        assertEquals("专注中",platform.compactFocusLabel(PreviewSnapshot(phase="FOCUS",planId="p",round=0,rounds=1)))
        assertEquals("加时中",platform.compactFocusLabel(PreviewSnapshot(phase="FOCUS",planId="p",round=1,rounds=2,extensionStartedAt=DomainTime.format(System.currentTimeMillis()))))
        for((phase,label) in listOf("FOCUS" to "专注 2/2","REST" to "休息 2/2","READY" to "等待中")){
            val state=PreviewSnapshot(phase=phase,planId="p",round=1,rounds=2)
            val waiting=phase=="READY"
            val notice=platform.notification(state,ticket().takeUnless{waiting},waitingLive=waiting,colorOs=true)
            assertEquals(label,platform.compactFocusLabel(state))
            assertEquals(R.drawable.ic_focus_coloros,notice.smallIcon.resId)
            assertTrue(notice.flags and Notification.FLAG_ONGOING_EVENT!=0)
            assertEquals(!waiting,notice.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        }
    }
    @Test fun powerEntryTargetsThisAppAndDoesNotRequestBatteryWhitelist(){
        val power=platform.settingsIntent("battery")
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,power.action)
        assertEquals("package:${context.packageName}",power.data.toString())
    }
    @Test fun publicFocusAndReminderNoticesOnlyExposeTheStage(){
        for((phase,expected) in mapOf("FOCUS" to "Focus","REST" to "Break","READY" to "Ready for the next round","REPORT" to "Focus completed")){
            val state=PreviewSnapshot(phase=phase,heading="Private heading",detail="Study notes",planId="p",preferences=ClientPreferences(language="en"))
            val live=phase=="FOCUS"||phase=="REST"
            val full=platform.notification(state,ticket().takeIf{live},colorOs=false)
            assertEquals(Notification.VISIBILITY_PRIVATE,full.visibility)
            assertEquals("Study notes",full.extras.getCharSequence(Notification.EXTRA_TEXT))
            val redacted=checkNotNull(full.publicVersion)
            assertEquals(Notification.VISIBILITY_PUBLIC,redacted.visibility)
            assertEquals(expected,redacted.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertNull(redacted.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertNull(redacted.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
            assertFalse(redacted.extras.containsKey("blockcolc.focus.ticket"))
            assertFalse(redacted.extras.containsKey("notification.superx.island"))
            assertTrue(redacted.actions.isNullOrEmpty())
        }
    }
    @Test fun promotedCapsuleNeverReceivesTaskText(){
        if(android.os.Build.VERSION.SDK_INT<36)return
        val state=PreviewSnapshot(phase="FOCUS",detail="Study notes",planId="p",todayGoalReached=true)
        val full=platform.notification(state,ticket(),colorOs=true)
        assertNull(full.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        assertNull(full.extras.getCharSequence(Notification.EXTRA_TEXT))
    }
    @Test fun fluidSegmentWeightsOmitZeroRestAndScaleProportionalBreaks(){
        assertEquals(listOf(true to 60,true to 60,true to 60),platform.fluidSegmentWeights(3,3600_000L,0L))
        assertEquals(listOf(true to 60,false to 12,true to 60),platform.fluidSegmentWeights(2,25*60_000L,5*60_000L))
        assertEquals(listOf(true to 60,false to 5,true to 60),platform.fluidSegmentWeights(2,60*60_000L,5*60_000L))
        assertEquals(listOf(true to 60,false to 3,true to 60),platform.fluidSegmentWeights(2,60*60_000L,60_000L))
    }
    @Test fun notificationSubTextDoesNotRepeatRoundCounterOrDetail(){
        val t=ticket()
        val minimal=platform.notification(PreviewSnapshot(phase="FOCUS",heading="专注中 · 第 2/3 轮",planId="p",round=1,rounds=3,planMode=com.blockcolc.storage.PlanMode.MINIMAL),t,colorOs=true)
        assertNotEquals("2/3",minimal.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString())
        val singleEn=platform.notification(PreviewSnapshot(phase="FOCUS",planId="p",round=0,rounds=1,preferences=ClientPreferences(language="en")),t,colorOs=true)
        assertEquals("Focus",singleEn.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        val extended=platform.notification(PreviewSnapshot(phase="FOCUS",planId="p",round=1,rounds=2,extendAfterPlan=true,extensionStartedAt=DomainTime.format(System.currentTimeMillis()-5000L)),t,colorOs=true)
        if(android.os.Build.VERSION.SDK_INT>=26)assertEquals(0L,extended.timeoutAfter)
    }
}
