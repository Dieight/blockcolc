package com.blockcolc.preview

import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.preview.world.WorldRequestIdentity
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** The optional read model must never queue ahead of workspace writes, a
 * takeover or logout. A local import can change generation without a cloud
 * epoch change. Only the current binding may publish a network result. */
internal class DurationProjectionReader(
    private val currentSession: () -> CloudSession?,
    private val world: () -> WorldRequestIdentity?,
    private val read: (CloudSession) -> String,
    private val view: () -> CloudView,
    private val publish: ((CloudView) -> CloudView) -> Unit,
) {
    private class Request(val login: CloudSession, val epoch: String, val database: String, val generation: Long)
    private val selected = AtomicReference<Request?>()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "blockcolc-cloud-construction") }

    fun invalidate() { selected.set(null) }

    fun adoptEpoch(epoch: String) {
        val prior = selected.get()
        if (prior != null && prior.epoch != epoch) selected.compareAndSet(prior, null)
    }

    fun refresh(login: CloudSession, epoch: String, database: String, force: Boolean) {
        val identity = world()?.takeIf { it.database == database } ?: return
        val generation = identity.replacementGeneration
        val prior = selected.get()
        if (!force && prior?.login === login && prior.epoch == epoch &&
            prior.database == database && prior.generation == generation) return
        val request = Request(login, epoch, database, generation)
        selected.set(request)
        fun current() = selected.get() === request && currentSession() === login &&
            world()?.let { it.database == database && it.replacementGeneration == generation } == true
        worker.execute {
            if (!current()) return@execute
            val previous = view().duration?.snapshot
            val next = try {
                val raw = read(login)
                if (!current()) return@execute
                DurationConstruction.read(raw, login.account, epoch, previous)
            } catch (failure: CloudFailure) {
                if (!failure.code.startsWith("DURATION_") && failure.code !in setOf("UNAUTHORIZED", "NOT_FOUND")) {
                    selected.compareAndSet(request, null)
                    return@execute
                }
                null
            } catch (_: IOException) {
                // Preserve the verified, same-generation view. Retry on the next successful sync.
                selected.compareAndSet(request, null)
                return@execute
            } catch (_: Exception) { null }
            if (current()) publish { state ->
                if (!current() || state.account?.optString("id") != login.account || state.error == "UNAUTHORIZED") state
                else state.copy(duration = next?.let { BoundConstruction(it, database, generation) })
            }
        }
    }

    fun shutdownNow() {
        invalidate()
        worker.shutdownNow()
    }

    fun awaitTermination(seconds: Long) { worker.awaitTermination(seconds, TimeUnit.SECONDS) }
}
