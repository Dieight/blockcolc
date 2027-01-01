package com.blockcolc.world.filament

import android.os.Handler
import android.view.Choreographer
import com.google.android.filament.Engine
import com.google.android.filament.Fence
import java.util.concurrent.atomic.AtomicBoolean

private const val FENCE_TIMEOUT_NS = 30_000_000_000L
private const val FENCE_POLL_DELAY_MS = 8L

/** Manages zero-timeout GPU fence polling and two-vsync display acknowledgements
 * for generated scene, projection window, and interior room presentations. */
internal class FramePresentationFences(
    private val main: Handler,
    private val render: Handler,
) {
    private class ProjectionReceipt(val surfaceWidth: Int, val callback: () -> Unit) {
        val delivered = AtomicBoolean(false)
    }

    private var presentationFence: Fence? = null
    private var projectionFence: Fence? = null
    private var interiorFence: Fence? = null

    @Volatile var projectionTicket = 0L
        private set
    private var projectionReceipt: ProjectionReceipt? = null
    var pendingProjectionFrame = false

    @Volatile var interiorSequence = 0L
        private set
    var interiorReadySequence = 0L
        private set
    var pendingInteriorFrame = false
    private var interiorPresented: (() -> Unit)? = null

    var generatedReadyFrames = 0L
        private set
    var generatedGpuCompleteNs = 0L
        private set
    @Volatile var generatedNotifiedFrames = 0L
        private set
    @Volatile var generatedUiFrame = 0
        private set

    val isPresentationFencePending: Boolean
        get() = presentationFence != null

    fun cancelPresentation(engine: Engine?) {
        presentationFence?.let { engine?.destroyFence(it) }
        presentationFence = null
    }

    fun cancelProjection(engine: Engine?, clear: Boolean = true) {
        projectionTicket++
        projectionFence?.let { engine?.destroyFence(it) }
        projectionFence = null
        if (clear || projectionReceipt?.delivered?.get() == true) projectionReceipt = null
        pendingProjectionFrame = projectionReceipt != null
    }

    fun cancelInterior(engine: Engine?, clear: Boolean = true) {
        interiorFence?.let { engine?.destroyFence(it) }
        interiorFence = null
        if (clear) {
            interiorPresented = null
            pendingInteriorFrame = false
        }
    }

    fun cancelAllOnSurfaceDetach(engine: Engine?) {
        cancelPresentation(engine)
        cancelProjection(engine, clear = false)
        cancelInterior(engine, clear = false)
        if (interiorReadySequence < interiorSequence) pendingInteriorFrame = true
    }

    fun cancelAllOnPause(engine: Engine?) {
        cancelProjection(engine, clear = false)
        cancelInterior(engine, clear = false)
        if (interiorReadySequence < interiorSequence) pendingInteriorFrame = true
    }

    fun scheduleProjection(engine: Engine?, surfaceWidth: Int, onPresented: (() -> Unit)?) {
        cancelProjection(engine)
        projectionReceipt = onPresented?.let { ProjectionReceipt(surfaceWidth, it) }
        pendingProjectionFrame = onPresented != null
    }

    fun canAwaitProjection(viewportWidth: Int): Boolean =
        pendingProjectionFrame && projectionReceipt?.let { it.surfaceWidth == 0 || it.surfaceWidth == viewportWidth } == true

    fun beginInteriorUpdate(engine: Engine?) {
        cancelInterior(engine)
        interiorSequence++
    }

    fun armInteriorPresentation(onPresented: (() -> Unit)?) {
        interiorPresented = onPresented
        pendingInteriorFrame = true
    }

    private fun postAfterTwoDisplayFrames(
        isCurrent: () -> Boolean,
        onFirstFrame: (() -> Unit)? = null,
        onSecondFrame: () -> Unit,
    ) {
        main.post {
            if (isCurrent()) Choreographer.getInstance().postFrameCallback {
                onFirstFrame?.invoke()
                if (isCurrent()) Choreographer.getInstance().postFrameCallback {
                    if (isCurrent()) onSecondFrame()
                }
            }
        }
    }

    private fun pollFence(
        engine: Engine,
        fence: Fence,
        startedNs: Long,
        immediate: Boolean,
        isAlive: () -> Boolean,
        onSatisfied: () -> Unit,
        onTimeout: () -> Unit,
        onFailure: (Fence.FenceStatus) -> Unit,
    ) {
        fun step() {
            if (!isAlive()) return
            when (val outcome = fence.wait(Fence.Mode.FLUSH, 0)) {
                Fence.FenceStatus.CONDITION_SATISFIED -> {
                    engine.destroyFence(fence)
                    onSatisfied()
                }
                Fence.FenceStatus.TIMEOUT_EXPIRED -> {
                    if (System.nanoTime() - startedNs < FENCE_TIMEOUT_NS) {
                        render.postDelayed({ step() }, FENCE_POLL_DELAY_MS)
                    } else {
                        onTimeout()
                    }
                }
                else -> onFailure(outcome)
            }
        }
        if (immediate) step() else render.post { step() }
    }

    /** endFrame only schedules display. GLES 1.56 has no supported completed-
     * frame callback; use a zero-timeout fence poll on this render thread. */
    fun awaitGenerated(
        engine: Engine,
        identity: Triple<Long, Long, Long>,
        surfaceTicket: Long,
        isDisplayCurrent: () -> Boolean,
        isFailed: () -> Boolean,
        onPresented: (Long, Long, Long) -> Unit,
        onError: (Boolean) -> Unit,
    ) {
        cancelPresentation(engine)
        val fence = engine.createFence()
        presentationFence = fence
        engine.flush()
        pollFence(
            engine = engine,
            fence = fence,
            startedNs = System.nanoTime(),
            immediate = false,
            isAlive = { isDisplayCurrent() && !isFailed() && presentationFence === fence },
            onSatisfied = {
                presentationFence = null
                generatedReadyFrames++
                if (BuildConfig.NATIVE_DIAGNOSTICS) generatedGpuCompleteNs = System.nanoTime()
                postAfterTwoDisplayFrames(
                    isCurrent = isDisplayCurrent,
                    onFirstFrame = { generatedUiFrame = 1 },
                    onSecondFrame = {
                        generatedUiFrame = 2
                        generatedNotifiedFrames++
                        onPresented(identity.first, identity.second, identity.third)
                    },
                )
            },
            onTimeout = {
                android.util.Log.e("BlockcolcWorld", "Scene frame fence timed out: presentation=${identity.third}, surface=$surfaceTicket")
                engine.destroyFence(fence)
                presentationFence = null
                onError(true)
            },
            onFailure = { outcome ->
                android.util.Log.e("BlockcolcWorld", "Scene frame fence failed: $outcome, presentation=${identity.third}, surface=$surfaceTicket")
                engine.destroyFence(fence)
                presentationFence = null
                onError(false)
            },
        )
    }

    /** Independent from a scene's first-frame fence: camera preparation must
     * never cancel or impersonate a new scene's presentation receipt. */
    fun awaitProjection(
        engine: Engine,
        surfaceTicket: Long,
        isActiveAndHealthy: () -> Boolean,
        isNotClosedOnSurface: (Long) -> Boolean,
        onError: (Boolean) -> Unit,
    ) {
        val receipt = projectionReceipt ?: return
        val fence = engine.createFence()
        projectionFence = fence
        engine.flush()
        val ticket = projectionTicket
        fun displayCurrent() = projectionTicket == ticket && isNotClosedOnSurface(surfaceTicket)
        pollFence(
            engine = engine,
            fence = fence,
            startedNs = System.nanoTime(),
            immediate = true,
            isAlive = { isActiveAndHealthy() && projectionFence === fence && displayCurrent() },
            onSatisfied = {
                projectionFence = null
                // Keep the request until display acknowledgement so a replaced
                // Surface can rearm it after the GPU completes.
                postAfterTwoDisplayFrames(isCurrent = ::displayCurrent) {
                    if (receipt.delivered.compareAndSet(false, true)) {
                        render.post { if (projectionReceipt === receipt) projectionReceipt = null }
                        receipt.callback()
                    }
                }
            },
            onTimeout = {
                android.util.Log.e("BlockcolcWorld", "Projection frame fence timed out: request=$ticket, surface=$surfaceTicket")
                cancelProjection(engine)
                onError(true)
            },
            onFailure = { outcome ->
                android.util.Log.e("BlockcolcWorld", "Projection frame fence failed: $outcome, request=$ticket, surface=$surfaceTicket")
                cancelProjection(engine)
                onError(false)
            },
        )
    }

    /** A submitted replacement is not yet a displayed room. Keep its cover
     * until the GPU fence and two display opportunities have both completed. */
    fun awaitInterior(
        engine: Engine,
        surfaceTicket: Long,
        sequence: Long,
        isClosed: () -> Boolean,
        isFailed: () -> Boolean,
        isActive: () -> Boolean,
        isSurfaceCurrent: (Long) -> Boolean,
        requestFrame: () -> Unit,
        onError: (Boolean) -> Unit,
    ) {
        val fence = engine.createFence()
        interiorFence = fence
        engine.flush()
        fun current() = !isClosed() && isActive() && interiorSequence == sequence && isSurfaceCurrent(surfaceTicket)
        pollFence(
            engine = engine,
            fence = fence,
            startedNs = System.nanoTime(),
            immediate = true,
            isAlive = {
                if (interiorFence !== fence) return@pollFence false
                if (isClosed() || isFailed() || !isActive() || interiorSequence != sequence || !isSurfaceCurrent(surfaceTicket)) {
                    engine.destroyFence(fence)
                    interiorFence = null
                    if (!isClosed() && !isFailed() && interiorSequence == sequence) {
                        pendingInteriorFrame = true
                        if (isActive()) requestFrame()
                    }
                    return@pollFence false
                }
                true
            },
            onSatisfied = {
                interiorFence = null
                val callback = interiorPresented
                val delivered = AtomicBoolean(false)
                postAfterTwoDisplayFrames(isCurrent = ::current) {
                    if (delivered.compareAndSet(false, true)) {
                        render.post {
                            if (!isClosed() && interiorSequence == sequence) {
                                interiorReadySequence = sequence
                                interiorPresented = null
                            }
                        }
                        callback?.invoke()
                    }
                }
            },
            onTimeout = {
                cancelInterior(engine)
                onError(true)
            },
            onFailure = {
                cancelInterior(engine)
                onError(false)
            },
        )
    }
}
