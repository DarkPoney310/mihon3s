package mihon.sync

import kotlinx.coroutines.flow.Flow
import mihon.sync.model.RemoteRecord
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord

/** This device's side of the sync. */
interface SyncLocalStore {

    /** What changed since it was last pushed, categories before the manga in them. */
    suspend fun pendingRecords(limit: Int): List<PendingRecord>

    /** Everything that is synced, changed or not, categories before the manga in them. */
    fun allRecords(batchSize: Int): Flow<List<PendingRecord>>

    /**
     * Writes the record [merge] makes of each remote one and of what this device has, or nothing when it returns null.
     * Both happen in one transaction, so a change the user makes meanwhile isn't lost. The categories a manga is in have
     * to come before it or along with it, as it leaves those that are unknown.
     */
    suspend fun apply(remote: List<RemoteRecord>, merge: (local: SyncRecord?, remote: SyncRecord) -> SyncRecord?)

    suspend fun markPushed(pushed: List<PushedRecord>)

    /** Takes everything out of the library and forgets what the user did, without syncing it. */
    suspend fun clearUserState()
}

/** [changedAt] tells the change that was read from one made since. */
data class PendingRecord(val versioned: VersionedRecord, val changedAt: Long)

data class PushedRecord(val pending: PendingRecord, val version: Long)
