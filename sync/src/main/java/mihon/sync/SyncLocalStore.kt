package mihon.sync

import kotlinx.coroutines.flow.Flow
import mihon.sync.merge.MergedRecord
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord

/** This device's side of the sync. */
interface SyncLocalStore {

    /** Tells this device from the others that sync with the account. */
    suspend fun deviceId(): String

    /** Emits when there is something new to push, including what was pending already. */
    fun localChanges(): Flow<Unit>

    /** What changed since it was last pushed, categories before the manga in them. */
    suspend fun pendingRecords(limit: Int): List<PendingRecord>

    /**
     * Writes what [merge] makes of each remote record and of what this device has. It becomes pending when the service
     * lacks something of it, and stops being when not. Both happen in one transaction, so a change the user makes meanwhile isn't lost. The categories a
     * manga is in have to come before it or along with it, as it leaves those that are unknown.
     */
    suspend fun apply(remote: List<RemoteRecord>, merge: (local: SyncRecord?, remote: SyncRecord) -> MergedRecord)

    suspend fun markPushed(pushed: List<PushedRecord>)

    /** Forgets what the service has, which makes everything pending, changed or not. */
    suspend fun forgetRemote()

    /** Makes pending the manga with history read in that time, in epoch milliseconds. */
    suspend fun markHistoryPending(from: Long, until: Long)

    /**
     * The versions of the manga that are of no use to the user anymore: out of the library, without history, notes or
     * anything read, and unchanged since [changedBefore].
     */
    suspend fun abandonedRecords(changedBefore: Long): Map<RecordId, Long>

    /** Forgets that the service has the [records]. */
    suspend fun markPurged(records: Set<RecordId>)

    /** Takes everything out of the library and forgets what the user did, without syncing it. */
    suspend fun clearUserState()
}

/** [changedAt] tells the change that was read from one made since. */
data class PendingRecord(val versioned: VersionedRecord, val changedAt: Long)

data class PushedRecord(val pending: PendingRecord, val version: Long)
