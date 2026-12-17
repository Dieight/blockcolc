package com.blockcolc.world.filament

import com.google.android.filament.Engine
import com.google.android.filament.Fence

/** The last camera change wins, so a pinch supersedes a pending single-finger orbit. */
internal enum class CameraInput {
    NONE, ORBIT, DIRECT;

    /** Called only if the original motion and queue checks already allow a forced draw. */
    fun allowOverride(exterior: Boolean, opening: Boolean, transition: Boolean): Boolean =
        this != ORBIT || !exterior || opening || transition
}

/** Render-thread only. The engine fences bound pending driver commands, not display latency. */
internal class WorldFrameQueue(private val engine: Engine) {
    private val pending = ArrayDeque<Fence>(3)
    private var available = true

    val canContinueMotion: Boolean get() = available

    fun hasSpace(): Boolean {
        while (pending.isNotEmpty()) {
            when (pending.first().wait(Fence.Mode.DONT_FLUSH, 0)) {
                Fence.FenceStatus.CONDITION_SATISFIED -> engine.destroyFence(pending.removeFirst())
                Fence.FenceStatus.TIMEOUT_EXPIRED -> break
                Fence.FenceStatus.ERROR -> {
                    available = false
                    clear()
                }
            }
        }
        return pending.size < 3
    }

    fun submitted() {
        if (!available) return
        pending.addLast(engine.createFence())
        engine.flush()
    }

    fun clear() {
        while (pending.isNotEmpty()) engine.destroyFence(pending.removeFirst())
    }
}

/** Only cold, animated settlements need priming. The first swap can still
 * leave the next two back buffers unallocated. Count actual submissions,
 * never wall time or rejected beginFrame attempts. A replacement surface
 * or presentation owns its own warmup and must earn its own receipt. */
internal class OpeningWarmup {
    private var presentation = -1L
    private var surface = -1L
    private var frames = 0

    fun submitted(presentationId: Long, surfaceTicket: Long): Boolean {
        if (presentationId != presentation || surfaceTicket != surface) {
            presentation = presentationId
            surface = surfaceTicket
            frames = 0
        }
        return ++frames >= 3
    }
}
