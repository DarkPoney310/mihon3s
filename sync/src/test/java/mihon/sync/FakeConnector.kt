package mihon.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.VersionedRecord

/** A service in memory, shared by the devices of a test. */
class FakeConnector(private val pageSize: Int = 2) : SyncConnector {

    val records = mutableMapOf<RecordId, RemoteRecord>()
    val pushes = mutableListOf<List<RecordId>>()
    var pullProblem: RemoteProblem? = null
    var pushProblem: RemoteProblem? = null

    /** Runs before each push is handled, as if another device was faster. */
    var beforePush: suspend () -> Unit = {}

    private var lastVersion = 0L

    override suspend fun push(records: List<VersionedRecord>): PushResult {
        beforePush()
        pushProblem?.let { throw SyncRemoteException(it) }
        pushes += records.map { it.record.id }

        val (accepted, refused) = records.partition { (record, expectedVersion) ->
            val current = this.records[record.id]
            current == null || current.version == expectedVersion
        }
        accepted.forEach { this.records[it.record.id] = RemoteRecord(it.record, ++lastVersion) }
        return PushResult(
            written = accepted.associate { it.record.id to this.records.getValue(it.record.id).version },
            conflicts = refused.map { it.record.id }.toSet(),
        )
    }

    override suspend fun pull(cursor: SyncCursor?): SyncPull {
        pullProblem?.let { throw SyncRemoteException(it) }
        val seen = cursor?.value?.toLong() ?: 0
        val unseen = records.values.filter { it.version > seen }.sortedBy { it.version }
        val page = unseen.take(pageSize)
        return SyncPull(
            records = page,
            cursor = SyncCursor((page.lastOrNull()?.version ?: seen).toString()),
            hasMore = unseen.size > page.size,
        )
    }

    override suspend fun purge(records: Map<RecordId, Long>, deletedBefore: Long) {
        this.records.values.removeAll { (record, version) ->
            records[record.id] == version || record.deletedAt?.let { it.millis < deletedBefore } == true
        }
    }

    override suspend fun eraseAll() = records.clear()

    override fun remoteChanges(): Flow<Unit> = emptyFlow()

    override suspend fun usage() = SyncUsage(
        usedBytes = records.values.sumOf { it.record.payload.size.toLong() },
        limitBytes = null,
    )
}

class FakeCursorStore : CursorStore {
    var cursor: SyncCursor? = null

    override suspend fun get(): SyncCursor? = cursor

    override suspend fun set(cursor: SyncCursor?) {
        this.cursor = cursor
    }
}
