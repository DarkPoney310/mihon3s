package mihon.sync

import kotlinx.coroutines.flow.Flow
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.VersionedRecord

/**
 * Moves records to and from the service the user picked. Merging is left to the caller. Everything here throws a
 * [SyncRemoteException] when the service can't be used.
 */
interface SyncConnector {

    /**
     * Writes the records the service has in the expected version, or doesn't have, and reports the others as conflicts.
     */
    suspend fun push(records: List<VersionedRecord>): PushResult

    /** Returns the records written after [cursor], oldest first, or all of them when it's null. */
    suspend fun pull(cursor: SyncCursor?): SyncPull

    /**
     * Deletes for good the [records] still in the given version, and those deleted before a time in epoch milliseconds.
     * Other devices aren't told.
     */
    suspend fun purge(records: Map<RecordId, Long>, deletedBefore: Long)

    /** Deletes everything the user has on the service. */
    suspend fun eraseAll()

    /** Emits when another device has written, or may have while nothing was listening. */
    fun remoteChanges(): Flow<Unit>

    suspend fun usage(): SyncUsage
}

data class PushResult(val written: Map<RecordId, Long>, val conflicts: Set<RecordId>)

@JvmInline
value class SyncCursor(val value: String)

data class SyncPull(val records: List<RemoteRecord>, val cursor: SyncCursor, val hasMore: Boolean)

/** [limitBytes] is null when the service doesn't tell its limit. */
data class SyncUsage(val usedBytes: Long, val limitBytes: Long?)

class SyncRemoteException(
    val problem: RemoteProblem,
    cause: Throwable? = null,
) : Exception("Sync service unavailable: $problem", cause)

enum class RemoteProblem {
    Offline,
    ReadOnly,
    Paused,
    Unauthorized,

    /** The service is there but wasn't prepared for the sync. */
    NotSetUp,
    Unknown,
}
