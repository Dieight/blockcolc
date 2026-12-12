package com.blockcolc.preview

import android.os.SystemClock
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.StrictJson
import com.blockcolc.focus.FocusFailure
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal interface FocusReservation {
    fun reserve(done: (Result<Boolean>) -> Unit)
    fun isCurrent(): Boolean
    fun cancel()
}

/** Handles focus-start reservation holds and socket warmup on dedicated
 * executors isolated from the main sync lane. */
internal class CloudFocusReservations(
    private val transport: CloudTransport,
    private val cancelExecutor: ExecutorService,
    private val currentSession: () -> CloudSession?,
    private val currentExecution: () -> Long,
    private val ioAllowed: () -> Boolean,
) {
    private val focusWorker = Executors.newSingleThreadExecutor { Thread(it, "blockcolc-cloud-focus-start") }
    private val warmupWorker = Executors.newSingleThreadExecutor { Thread(it, "blockcolc-cloud-warmup") }
    private var lastWarmup = -4000L

    fun create(request: String): FocusReservation? {
        val login = currentSession() ?: return null
        val generation = currentExecution()
        if (generation <= 0 || !ioAllowed()) return null
        return object : FocusReservation {
            override fun isCurrent() = currentSession() === login && currentExecution() == generation && ioAllowed()
            override fun reserve(done: (Result<Boolean>) -> Unit) {
                focusWorker.execute {
                    done(runCatching {
                        if (!isCurrent()) throw FocusFailure("CLOUD_VIEW_ONLY")
                        requestReservation(login, generation, request)
                    })
                }
            }
            override fun cancel() {
                // Use the token and request that created the hold even if
                // logout or a device handover happened while it was in flight.
                cancelExecutor.execute {
                    runCatching {
                        transport.request(
                            "/v1/execution/focus/cancel",
                            "POST",
                            login.token,
                            StrictJson.render(JSONObject().put("request", request)),
                            timeoutMillis = 2200,
                        )
                    }
                }
            }
        }
    }

    private fun requestReservation(login: CloudSession, generation: Long, request: String): Boolean {
        val body = JSONObject().put("generation", generation).put("request", request)
        return try {
            transport.request("/v1/execution/focus/start", "POST", login.token, StrictJson.render(body), timeoutMillis = 2200)
            true
        } catch (failure: CloudFailure) {
            when (failure.code) {
                "NOT_FOUND", "HTTP_404", "REQUEST_TIMEOUT" -> false
                "UNAUTHORIZED", "EXECUTION_CHANGED" -> throw FocusFailure("CLOUD_VIEW_ONLY")
                else -> throw FocusFailure(failure.code)
            }
        } catch (_: IOException) {
            // Offline intervals are still checked when the device reconnects.
            false
        }
    }

    @Synchronized fun warmConnection() {
        val login = currentSession() ?: return
        val now = SystemClock.elapsedRealtime()
        if (currentExecution() <= 0 || !ioAllowed() || now - lastWarmup < 4000L) return
        lastWarmup = now
        // The same HTTPS transport can reuse the warmed socket. A slow
        // health check must never queue ahead of a real reservation.
        warmupWorker.execute {
            if (currentSession() === login && ioAllowed()) {
                runCatching { transport.request("/healthz", timeoutMillis = 1200) }
            }
        }
    }

    fun shutdownNow() {
        focusWorker.shutdownNow()
        warmupWorker.shutdownNow()
    }

    fun awaitTermination(timeoutSeconds: Long) {
        focusWorker.awaitTermination(timeoutSeconds, TimeUnit.SECONDS)
        warmupWorker.awaitTermination(timeoutSeconds, TimeUnit.SECONDS)
    }
}
