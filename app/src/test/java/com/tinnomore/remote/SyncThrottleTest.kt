package com.tinnomore.remote

import com.tinnomore.data.remote.ApiSyncWorker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.5.9: la app abierta solo pide sincronizar cuando la última sincronización ya es antigua. */
class SyncThrottleTest {
    private val twoMinutes = 2 * 60_000L

    @Test fun neverSyncedIsStale() = assertTrue(ApiSyncWorker.isStale(0L, 1_000_000L, twoMinutes))
    @Test fun recentSyncIsNotRepeated() = assertFalse(ApiSyncWorker.isStale(1_000_000L, 1_000_000L + 60_000L, twoMinutes))
    @Test fun oldSyncIsStale() = assertTrue(ApiSyncWorker.isStale(1_000_000L, 1_000_000L + twoMinutes, twoMinutes))
    @Test fun clockMovedBackwardsForcesSync() = assertTrue(ApiSyncWorker.isStale(2_000_000L, 1_000_000L, twoMinutes))
}
