package mihon.sync

import mihon.sync.codec.SyncCodec
import mihon.sync.merge.MergedRecord
import mihon.sync.merge.SyncMerge
import mihon.sync.model.RemoteRecord
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord

/**
 * Brings this device and the service to the same state. Only one sync can run at a time. History from before
 * [historySince], in epoch milliseconds, stays on this device.
 */
class SyncEngine(
    private val store: SyncLocalStore,
    private val connector: SyncConnector,
    private val cursorStore: CursorStore,
    private val historySince: Long = 0,
) {

    /** What couldn't be pushed stays pending for the next sync. */
    suspend fun sync(mode: SyncMode = SyncMode.Normal): SyncOutcome = try {
        val pulled = when (mode) {
            SyncMode.Normal -> {
                // Without a cursor, the first sync never got to its end
                if (cursorStore.get() == null) store.forgetRemote()
                pull()
            }
            SyncMode.FirstSync -> {
                cursorStore.set(null)
                store.forgetRemote()
                pull()
            }
            SyncMode.ReplaceLocal -> replaceLocal()
        }
        val pushed = pushPending()
        SyncOutcome.Success(pushed = pushed.pushed, pulled = pulled + pushed.pulled)
    } catch (e: SyncRemoteException) {
        SyncOutcome.RemoteUnavailable(e.problem)
    }

    private suspend fun pull(): Int = applyPulled(fetch(cursorStore.get()))

    /** What can't be explained by the last changes takes everything again, as after an older copy of the app's data. */
    private suspend fun pullConflicts(retries: Int): Int =
        applyPulled(fetch(if (retries == 1) cursorStore.get() else null))

    private suspend fun replaceLocal(): Int {
        // Nothing is cleared before all there is to replace it has been received
        val account = fetch(cursor = null)
        cursorStore.set(null)
        store.clearUserState()
        return applyPulled(account)
    }

    /** Gets every page before any is applied, as a manga may come before a category it is in. */
    private suspend fun fetch(cursor: SyncCursor?): SyncPull {
        val records = mutableListOf<RemoteRecord>()
        var page = connector.pull(cursor)
        records += page.records
        while (page.hasMore) {
            page = connector.pull(page.cursor)
            records += page.records
        }
        return page.copy(records = records)
    }

    /** Applies in small batches, to let the app write in between. Starting over after some of them does no harm. */
    private suspend fun applyPulled(pull: SyncPull): Int {
        val (categories, others) = pull.records.partition { it.record.id.entity == SyncEntity.CATEGORY }
        if (categories.isNotEmpty()) store.apply(categories, ::merge)
        others.chunked(APPLY_BATCH_SIZE).forEach { store.apply(it, ::merge) }
        cursorStore.set(pull.cursor)
        return pull.records.size
    }

    private fun merge(local: SyncRecord?, remote: SyncRecord): MergedRecord =
        SyncMerge.record(local, remote, historySince)

    private suspend fun pushPending(): PushCount {
        var count = PushCount(pushed = 0, pulled = 0)
        var retries = 0
        while (true) {
            val batch = store.pendingRecords(PUSH_BATCH_SIZE)
            if (batch.isEmpty()) return count

            val result = connector.push(batch.map { it.versioned.withoutOldHistory() })
            val pushed = batch.mapNotNull { pending ->
                result.written[pending.versioned.record.id]?.let { PushedRecord(pending, it) }
            }
            store.markPushed(pushed)
            count = count.copy(pushed = count.pushed + pushed.size)

            if (result.conflicts.isNotEmpty()) {
                if (retries == MAX_RETRIES) throw SyncRemoteException(RemoteProblem.Unknown)
                retries++
                count = count.copy(pulled = count.pulled + pullConflicts(retries))
            } else {
                retries = 0
                // What changes meanwhile is left to the next sync, or this one would go on for as long as someone reads
                if (batch.size < PUSH_BATCH_SIZE) return count
            }
        }
    }

    private fun VersionedRecord.withoutOldHistory(): VersionedRecord {
        val isManga = record.id.entity == SyncEntity.MANGA && record.deletedAt == null
        if (!isManga || historySince == 0L) return this

        val manga = SyncCodec.decodeManga(record.payload)
        val trimmed = manga.withoutHistoryBefore(historySince)
        if (trimmed == manga) return this
        return copy(record = SyncRecord(record.id, SyncCodec.encode(trimmed), deletedAt = null))
    }

    private data class PushCount(val pushed: Int, val pulled: Int)

    private companion object {
        const val PUSH_BATCH_SIZE = 200
        const val APPLY_BATCH_SIZE = 20
        const val MAX_RETRIES = 3
    }
}

enum class SyncMode {
    Normal,

    /** Merges all of this device with all of the account, after signing in or changing service. */
    FirstSync,

    /** Drops what this device has for what the account has. */
    ReplaceLocal,
}

sealed interface SyncOutcome {
    data class Success(val pushed: Int, val pulled: Int) : SyncOutcome

    data class RemoteUnavailable(val reason: RemoteProblem) : SyncOutcome
}

/** Keeps how far this device has received the account's records. */
interface CursorStore {
    suspend fun get(): SyncCursor?

    suspend fun set(cursor: SyncCursor?)
}
