package com.blockcolc.preview

import androidx.test.platform.app.InstrumentationRegistry
import com.blockcolc.domain.DomainEngine
import com.blockcolc.domain.DomainTime
import com.blockcolc.focus.PlanRequest
import com.blockcolc.presentation.FocusDecision
import com.blockcolc.storage.BackupCodec
import com.blockcolc.storage.PlanMode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Verifies receiver-facing async completion hooks fire strictly after SQLite
 * commit and snapshot adoption so BroadcastReceiver.goAsync() is never released early. */
class P3ReceiverActionTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val runtime get() = PreviewRuntime.get(context)

    @Test fun startPlanAndEndRestInvokeOnFinishedOnlyAfterCommitAndExactlyOnce() {
        runtime.testDatabase(true).get(30, TimeUnit.SECONDS)
        var prefsIsolated = false
        try {
            runtime.testClientPreferences(true).get(30, TimeUnit.SECONDS)
            prefsIsolated = true
            val now = System.currentTimeMillis()
            val seeded = DomainEngine.execute(
                DomainEngine.initial("UTC"),
                DomainEngine.command(
                    "CreateProject",
                    "projectId" to "work",
                    "title" to "Work",
                    "blueprintId" to "builtin-small-workshop",
                    "subtasks" to JSONArray().put(JSONObject().put("id", "first").put("title", "One")),
                ),
                now - 60_000L,
            )
            check(seeded.ok) { seeded.error!! }
            runtime.testOperation { c ->
                c.importBackup("rx-seed", BackupCodec.read(BackupCodec.write(seeded.state, DomainTime.format(now - 60_000L))), now - 60_000L)
                c.confirm("rx-confirm", PlanRequest("rx-plan", "work", "first", PlanMode.MARATHON, 2, 60_000L, 60_000L), now - 5_000L)
            }.get(30, TimeUnit.SECONDS)
            assertEquals("READY", runtime.latest.phase)

            // Same phase and plan name in a replaced workspace must not start
            // the new round. Also verify the writer-side guard independently of
            // the receiver's preliminary snapshot check.
            val correctKey=checkNotNull(runtime.latest.focusNoticeKey())
            val staleKey=checkNotNull(runtime.latest.copy(roomContext="old-workspace:0").focusNoticeKey())
            val rejected=CountDownLatch(1)
            runtime.startPlan(null,staleKey){rejected.countDown()}
            assertTrue(rejected.await(15,TimeUnit.SECONDS))
            assertEquals("READY",runtime.latest.phase)

            // 1. startPlan(null, onFinished): callback must observe committed phase == "FOCUS"
            val startLatch = CountDownLatch(1)
            val startCalls = AtomicInteger(0)
            val startPhaseAtCallback = AtomicReference<String>()
            runtime.startPlan(null,correctKey) {
                startCalls.incrementAndGet()
                startPhaseAtCallback.set(runtime.latest.phase)
                startLatch.countDown()
            }
            assertTrue("startPlan onFinished did not run", startLatch.await(15, TimeUnit.SECONDS))
            assertEquals("FOCUS", startPhaseAtCallback.get())
            assertEquals(1, startCalls.get())

            // Complete round 1 normally via its saved deadline so plan enters REST
            runtime.testOperation { c ->
                val ticket = checkNotNull(c.deadline(c.load()))
                c.reconcile("rx-r1-end", DomainTime.millis(ticket.end) + 100L, ticket)
            }.get(30, TimeUnit.SECONDS)
            assertEquals("REST", runtime.latest.phase)

            // 2. decideFocus(EndRest, id, onFinished): callback must observe committed phase != "REST"
            val restLatch = CountDownLatch(1)
            val restCalls = AtomicInteger(0)
            val restPhaseAtCallback = AtomicReference<String>()
            runtime.decideFocus(FocusDecision.EndRest, UUID.randomUUID().toString(),checkNotNull(runtime.latest.focusNoticeKey())) {
                restCalls.incrementAndGet()
                restPhaseAtCallback.set(runtime.latest.phase)
                restLatch.countDown()
            }
            assertTrue("EndRest onFinished did not run", restLatch.await(15, TimeUnit.SECONDS))
            assertEquals("READY", restPhaseAtCallback.get())
            assertEquals(1, restCalls.get())
        } finally {
            if (prefsIsolated) runtime.testClientPreferences(false).get(30, TimeUnit.SECONDS)
            runtime.testDatabase(false).get(30, TimeUnit.SECONDS)
        }
    }
}
