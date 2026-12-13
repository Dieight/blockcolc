package com.blockcolc.preview

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

class CloudSocialCancellationTest {
    @Test fun droppingAQueuedCardNeverOpensTheConnection() = runBlocking {
        var queued: Runnable? = null
        var started = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            socialRequest(Executor { queued = it }) { _, _ -> started = true }
        }
        job.cancelAndJoin()
        checkNotNull(queued).run()
        assertFalse(started)
    }

    @Test fun droppingAnActiveCardDisconnectsTheBoundSocketWithoutWaitingForTimeout() = runBlocking {
        val started = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        val connection = object : HttpsURLConnection(URL("https://127.0.0.1")) {
            override fun disconnect() { closed.countDown() }
            override fun usingProxy() = false
            override fun connect() = Unit
            override fun getCipherSuite() = ""
            override fun getLocalCertificates() = emptyArray<Certificate>()
            override fun getServerCertificates() = emptyArray<Certificate>()
        }
        try {
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                socialRequest(worker) { bind, release ->
                    check(bind(connection))
                    started.countDown()
                    try { closed.await(10, TimeUnit.SECONDS) }
                    finally { release(connection) }
                }
            }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(closed.await(3, TimeUnit.SECONDS))
        } finally {
            closed.countDown()
            worker.shutdownNow()
        }
    }
}
