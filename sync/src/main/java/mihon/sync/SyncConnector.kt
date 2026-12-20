package mihon.sync

import kotlinx.coroutines.flow.Flow
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.VersionedRecord

/** Moves records to and from the service the user picked. Merging is left to the caller. */
interface SyncConnector {

    /** Writes the records whose expected version still matches and reports the others as conflicts. */
    suspend fun push(records: List<VersionedRecord>): PushResult

    /** Returns the records written after [cursor], or all of them when it's null. */
    suspend fun pull(cursor: SyncCursor?): SyncPull

    /** Emits when another device has written. */
    fun remoteChanges(): Flow<Unit>

    suspend fun usage(): SyncUsage
}

data class PushResult(val written: Map<RecordId, Long>, val conflicts: Set<RecordId>)

@JvmInline
value class SyncCursor(val value: String)

data class SyncPull(val records: List<RemoteRecord>, val cursor: SyncCursor, val hasMore: Boolean)

/** [limitBytes] is null when the service doesn't tell its limit. */
data class SyncUsage(val usedBytes: Long, val limitBytes: Long?)
