package com.blockcolc.preview

import com.blockcolc.cloud.CloudSession
import com.blockcolc.domain.StrictJson
import com.blockcolc.preview.world.WorldRequestIdentity
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DurationProjectionReaderTest {
    private val session = CloudSession("test", "owner", "user", "fixture")
    private val world = AtomicReference(WorldRequestIdentity("db", 1L, 1L))
    private val state = AtomicReference(CloudView(account = JSONObject().put("id", "owner")))
    private val changes = LinkedBlockingQueue<CloudView>()
    private fun reader(read: () -> String) = DurationProjectionReader(
        { session }, world::get, { read() }, state::get,
        { update -> changes.add(state.updateAndGet { update(it) }) },
    )
    private fun wire(epoch: String): String {
        val body = JSONObject().put("kind", "duration-construction-v1").put("accountId", "owner")
            .put("epoch", epoch).put("revision", 0).put("projection", JSONObject.NULL)
        return StrictJson.render(body.put("digest", StrictJson.sha(StrictJson.render(body))))
    }

    @Test fun restoringLocallyRefreshesTheGenerationWithoutAProfileOrEpochChange() {
        val calls = LinkedBlockingQueue<Thread>()
        val reader = reader { calls.add(Thread.currentThread()); wire("same") }
        try {
            reader.refresh(session, "same", "db", false)
            assertEquals(1L, changes.poll(3, TimeUnit.SECONDS)?.duration?.generation)
            assertNotSame(Thread.currentThread(), calls.remove())
            world.set(WorldRequestIdentity("db", 1L, 2L))
            reader.refresh(session, "same", "db", false)
            world.set(WorldRequestIdentity("db", 2L, 3L))
            reader.refresh(session, "same", "db", false)
            assertEquals(2L, changes.poll(3, TimeUnit.SECONDS)?.duration?.generation)
            assertEquals(1, calls.size)
            reader.refresh(session, "same", "db", true)
            assertEquals(2L, changes.poll(3, TimeUnit.SECONDS)?.duration?.generation)
            assertEquals(2, calls.size)
        } finally { reader.shutdownNow(); reader.awaitTermination(3) }
    }

    @Test fun responseAfterEpochChangeDoesNotOverwriteNewerBinding() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        var first = true
        val reader = reader {
            if (first) {
                first = false
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                wire("old")
            } else wire("new")
        }
        try {
            reader.refresh(session, "old", "db", false)
            assertTrue(started.await(3, TimeUnit.SECONDS))
            reader.adoptEpoch("new")
            reader.refresh(session, "new", "db", false)
            release.countDown()
            assertEquals("new", changes.poll(3, TimeUnit.SECONDS)?.duration?.snapshot?.epoch)
            assertTrue(changes.isEmpty())
        } finally { release.countDown(); reader.shutdownNow(); reader.awaitTermination(3) }
    }

    @Test fun transientFailurePreservesVerifiedBindingAndLogoutFencesLateResults() {
        var attempts = 0
        val waiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reader = reader {
            when (++attempts) {
                2 -> throw IOException("offline")
                3 -> { waiting.countDown(); check(release.await(3, TimeUnit.SECONDS)) }
            }
            wire("account")
        }
        try {
            reader.refresh(session, "account", "db", true)
            val initial = checkNotNull(changes.poll(3, TimeUnit.SECONDS)).duration
            assertNotNull(initial)
            reader.refresh(session, "account", "db", true)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (waiting.count > 0 && System.nanoTime() < deadline) {
                reader.refresh(session, "account", "db", false)
                waiting.await(10, TimeUnit.MILLISECONDS)
            }
            assertEquals(0L, waiting.count)
            reader.invalidate()
            release.countDown()
            reader.shutdownNow()
            reader.awaitTermination(3)
            assertTrue(changes.isEmpty())
            assertSame(initial, state.get().duration)
        } finally { release.countDown(); reader.shutdownNow(); reader.awaitTermination(3) }
    }
}
