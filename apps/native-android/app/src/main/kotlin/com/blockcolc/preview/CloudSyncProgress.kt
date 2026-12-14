package com.blockcolc.preview

import com.blockcolc.cloud.CloudTransfer
import com.blockcolc.domain.StrictJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class SyncStage {
    CHECKING, PREPARING, CHECKING_ASSETS, UPLOADING_ASSETS, UPLOADING, WAITING,
    DOWNLOADING, DECODING, VERIFYING, ASSEMBLING, READING_ASSETS, APPLYING, FINISHING,
}

/** A stage-local measure, never an estimate of time or total sync completion.
 * Assets are counted once per digest; cached ones need no network transfer. */
internal data class CloudSyncProgress(
    val stage: SyncStage,
    val completed: Int = 0,
    val total: Int = 0,
    val bytes: Long? = null,
    val size: Long? = null,
) {
    val fraction: Double? get() {
        val part = if (size != null && size > 0 && bytes != null && bytes in 0..size) bytes.toDouble() / size else null
        return when {
            total == 0 -> part
            total == 1 && stage != SyncStage.VERIFYING && part == null -> null
            else -> ((completed + (part ?: 0.0)) / total).coerceIn(0.0, 1.0)
        }
    }
}

/** Owned by the serial sync worker. Only an open account sheet or retry banner
 * collects progress; do not re-publish the world and friend state for every read. */
internal class CloudSyncTracker {
    private val current = MutableStateFlow<CloudSyncProgress?>(null)
    val state = current.asStateFlow()

    fun <T> track(work: () -> T): T {
        try {
            stage(SyncStage.CHECKING)
            return work()
        } finally {
            current.value = null
        }
    }

    fun stage(stage: SyncStage, completed: Int = 0, total: Int = 0) =
        update(CloudSyncProgress(stage, completed, total))

    private fun update(next: CloudSyncProgress) {
        // Keep the last read even when a burst is followed by a stalled socket.
        // Conflate only at the UI; the worker may not receive any more callbacks.
        current.value = next
    }

    fun workspace(body: String?): CloudTransfer {
        val size = body?.let(StrictJson::utf8Size)
        if (size == null) stage(SyncStage.WAITING)
        else update(CloudSyncProgress(SyncStage.UPLOADING, bytes = 0, size = size))
        return CloudTransfer(
            sent = if (size == null) null else { n -> update(CloudSyncProgress(SyncStage.UPLOADING, bytes = n, size = size)) },
            awaitingResponse = { stage(SyncStage.WAITING) },
            received = { n, length -> update(CloudSyncProgress(SyncStage.DOWNLOADING, bytes = n, size = length)) },
            decoding = { stage(SyncStage.DECODING) },
        )
    }

    fun readAsset(completed: Int, total: Int): CloudTransfer {
        val asset = CloudSyncProgress(SyncStage.READING_ASSETS, completed, total)
        update(asset)
        return CloudTransfer(received = { n, length -> update(asset.copy(bytes = n, size = length)) })
    }

    fun uploadAsset(completed: Int, total: Int, body: String): CloudTransfer {
        val asset = CloudSyncProgress(SyncStage.UPLOADING_ASSETS, completed, total, 0, StrictJson.utf8Size(body))
        update(asset)
        return CloudTransfer(sent = { n -> update(asset.copy(bytes = n)) })
    }
}
