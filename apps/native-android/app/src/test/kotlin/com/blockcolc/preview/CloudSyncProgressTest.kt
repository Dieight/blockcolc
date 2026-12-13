package com.blockcolc.preview

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class CloudSyncProgressTest {
    @Test fun progressIsLocalToRealWorkAndClearsOnAllExits() {
        val tracker = CloudSyncTracker()
        for (failure in listOf(null, IllegalStateException("disk"), CancellationException("stop"), InterruptedException())) {
            val error = runCatching {
                tracker.track {
                    assertEquals(SyncStage.CHECKING, tracker.state.value!!.stage)
                    tracker.stage(SyncStage.VERIFYING, 247, 494)
                    assertEquals(.5, tracker.state.value!!.fraction!!, 0.0)
                    tracker.stage(SyncStage.APPLYING)
                    assertNull(tracker.state.value!!.fraction)
                    if (failure != null) throw failure
                }
            }.exceptionOrNull()
            assertSame(failure, error)
            assertNull(tracker.state.value)
        }
    }

    @Test fun bytesAndDistinctAssetsAreDifferentUnits() {
        assertNull(CloudSyncProgress(SyncStage.DOWNLOADING, bytes = 8192).fraction)
        assertEquals(.25, CloudSyncProgress(SyncStage.DOWNLOADING, bytes = 8192, size = 32768).fraction!!, 0.0)
        assertNull(CloudSyncProgress(SyncStage.DOWNLOADING, bytes = 12, size = 10).fraction)
        assertNull(CloudSyncProgress(SyncStage.READING_ASSETS, 0, 1, bytes = 120).fraction)
        assertEquals(.25, CloudSyncProgress(SyncStage.READING_ASSETS, 1, 4, bytes = 120).fraction!!, 0.0)
        assertEquals(.375, CloudSyncProgress(SyncStage.READING_ASSETS, 1, 4, 120, 240).fraction!!, 0.0)
        assertEquals(.5, CloudSyncProgress(SyncStage.READING_ASSETS, 2, 4).fraction!!, 0.0)
    }

    @Test fun lastReadSurvivesABurstFollowedByAStall() {
        val tracker = CloudSyncTracker()
        tracker.track {
            tracker.stage(SyncStage.VERIFYING, 0, 10000)
            repeat(10000) { tracker.stage(SyncStage.VERIFYING, it, 10000) }
            assertEquals(9999, tracker.state.value!!.completed)
            tracker.stage(SyncStage.ASSEMBLING)
            assertNull(tracker.state.value!!.fraction)
            tracker.workspace("树🌳")
            assertEquals(7L, tracker.state.value!!.size)
            tracker.workspace(null)
            assertEquals(SyncStage.WAITING, tracker.state.value!!.stage)
            assertNull(tracker.state.value!!.size)
        }
        assertNull(tracker.state.value)
    }
}
