package com.blockcolc.world.filament

import com.google.android.filament.Engine
import com.google.android.filament.Fence

/** Render-thread only. Filament's normal frame admission is used until a
 * drag or an opening moves the camera. Additional frames carry a GPU fence. */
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
