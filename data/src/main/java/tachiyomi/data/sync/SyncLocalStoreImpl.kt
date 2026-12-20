package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import mihon.sync.PendingRecord
import mihon.sync.PushedRecord
import mihon.sync.SyncDeviceState
import mihon.sync.SyncLocalStore
import mihon.sync.codec.SyncCodec
import mihon.sync.merge.MergedRecord
import mihon.sync.model.MangaSyncState
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.Stamp
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord
import tachiyomi.data.Database
import tachiyomi.data.subscribeToOne
import kotlin.time.Instant

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SyncLocalStoreImpl(
    private val database: Database,
    private val deviceState: SyncDeviceState,
) : SyncLocalStore {

    override suspend fun deviceId(): String = SyncDevices.load(database).thisDevice

    override fun localChanges(): Flow<Unit> = channelFlow {
        launch {
            val storeChanges = database.extension_storeQueries.getCount().subscribeToOne()
            merge(deviceState.changes(), storeChanges).collect { captureDeviceState() }
        }

        var latest = 0L
        database.syncQueries.getLastChange().subscribeToOne().collect { changedAt ->
            // It goes back as changes are pushed
            if (changedAt > latest) {
                latest = changedAt
                send(Unit)
            }
        }
    }

    private suspend fun captureDeviceState() {
        val extensions = deviceState.extensions()
        database.transaction {
            SyncedRecords(database, deviceState, SyncDevices.load(database)).capture(extensions)
        }
    }

    override suspend fun pendingRecords(limit: Int): List<PendingRecord> {
        captureDeviceState()
        return database.transactionWithResult { readPendingRecords(limit) }
    }

    private suspend fun readPendingRecords(limit: Int): List<PendingRecord> {
        val devices = SyncDevices.load(database)
        val reader = SyncStateReader(database, devices)

        val changed = database.syncQueries.getDirty(limit.toLong()).awaitAsList().map {
            pending(reader.read(SyncEntity.valueOf(it.entity), it.local_id), it.changed_at)
        }
        val deleted = database.syncQueries.getTombstones(limit.toLong() - changed.size).awaitAsList().map {
            val id = RecordId(SyncEntity.valueOf(it.entity), it.sync_key)
            pending(tombstone(id, it.deleted_at, devices), it.deleted_at)
        }
        val left = limit.toLong() - changed.size - deleted.size
        val others = database.syncQueries.getPendingRecords(left).awaitAsList().map {
            val id = RecordId(SyncEntity.valueOf(it.entity), it.sync_key)
            pending(SyncRecord(id, it.payload, deletedAt = null), it.pending_at)
        }
        return changed + deleted + others
    }

    override suspend fun apply(
        remote: List<RemoteRecord>,
        merge: (local: SyncRecord?, remote: SyncRecord) -> MergedRecord,
    ) {
        database.transaction {
            database.syncQueries.setApplying(true)
            val devices = SyncDevices.load(database)
            val reader = SyncStateReader(database, devices)
            val writer = SyncStateWriter(database, devices)

            val categoryOrders = mutableMapOf<Long, Long>()
            remote.filter { it.record.id.entity == SyncEntity.CATEGORY }.forEach {
                applyCategory(it, merge, devices, reader, writer, categoryOrders)
            }
            if (categoryOrders.isNotEmpty()) writer.writeCategoryOrders(categoryOrders)

            remote.filter { it.record.id.entity == SyncEntity.MANGA }.forEach {
                currentCoroutineContext().ensureActive()
                applyManga(it, merge, devices, reader, writer)
            }

            val others = remote.filter { it.record.id.entity !in ENTITIES_WITH_TABLES }
            if (others.isNotEmpty()) {
                val records = SyncedRecords(database, deviceState, devices)
                // The user may have changed a setting since the sync began
                records.capture(extensions = null)
                others.forEach { applyRecord(it, merge, devices, records) }
            }
            database.syncQueries.setApplying(false)
        }
    }

    private suspend fun applyCategory(
        remote: RemoteRecord,
        merge: (local: SyncRecord?, remote: SyncRecord) -> MergedRecord,
        devices: SyncDevices,
        reader: SyncStateReader,
        writer: SyncStateWriter,
        categoryOrders: MutableMap<Long, Long>,
    ) {
        val id = remote.record.id
        val localId = database.syncQueries.getCategoryIdBySyncId(id.key).awaitAsOneOrNull()
        val local = findTombstone(id, devices) ?: localId?.let { reader.readCategory(it) }
        val (toApply, toPush) = merge(local, remote.record)
        if (toApply != null) {
            val deletedAt = toApply.deletedAt
            if (deletedAt != null) {
                writer.deleteCategory(id.key)
                advanceClock(deletedAt)
            } else {
                val category = SyncCodec.decodeCategory(toApply.payload)
                categoryOrders[writer.writeCategory(id.key, category)] = category.value.order
                advanceClock(category.at)
            }
        }
        finishApplying(remote, toPush)
    }

    private suspend fun applyManga(
        remote: RemoteRecord,
        merge: (local: SyncRecord?, remote: SyncRecord) -> MergedRecord,
        devices: SyncDevices,
        reader: SyncStateReader,
        writer: SyncStateWriter,
    ) {
        val id = remote.record.id
        val localId = findMangaId(id)
        val current = localId?.let { reader.readManga(it) }
        val (toApply, toPush) = merge(findTombstone(id, devices) ?: current?.let(::mangaRecord), remote.record)
        if (toApply != null) {
            val deletedAt = toApply.deletedAt
            if (deletedAt != null) {
                if (localId != null) writer.deleteManga(localId, deletedAt)
                advanceClock(deletedAt)
            } else {
                val manga = SyncCodec.decodeManga(toApply.payload)
                writer.writeManga(manga, localId, current)
                advanceClock(manga.stamps().max())
            }
        }
        finishApplying(remote, toPush)
    }

    private suspend fun applyRecord(
        remote: RemoteRecord,
        merge: (local: SyncRecord?, remote: SyncRecord) -> MergedRecord,
        devices: SyncDevices,
        records: SyncedRecords,
    ) {
        val id = remote.record.id
        val isKnown = database.syncQueries.getRemoteVersion(id.entity.name, id.key).awaitAsOneOrNull() != null
        val local = findTombstone(id, devices) ?: records.readForMerge(remote.record, isKnown)
        val (toApply, toPush) = merge(local, remote.record)
        if (toApply != null) records.write(toApply)
        finishApplying(remote, toPush)
    }

    private suspend fun finishApplying(remote: RemoteRecord, toPush: Boolean) {
        val id = remote.record.id
        setRemoteVersion(id, remote.version)
        if (toPush) {
            markPending(id)
        } else {
            clearTombstone(id)
            clearPending(id)
        }
    }

    /** It usually is already, unless another device has put back an older state. */
    private suspend fun markPending(id: RecordId) {
        // A deletion is pending for as long as there is a tombstone
        if (database.syncQueries.getTombstone(id.entity.name, id.key).awaitAsOneOrNull() != null) return
        if (id.entity in ENTITIES_WITH_TABLES) {
            findLocalId(id)?.let { database.syncQueries.markDirty(entity = id.entity.name, localId = it) }
        } else {
            database.syncQueries.markRecordPending(entity = id.entity.name, syncKey = id.key)
        }
    }

    private suspend fun clearPending(id: RecordId, changedAt: Long = Long.MAX_VALUE) {
        if (id.entity in ENTITIES_WITH_TABLES) {
            findLocalId(id)?.let { clearDirty(id.entity, it, changedAt) }
        } else {
            database.syncQueries.clearPendingRecord(entity = id.entity.name, syncKey = id.key, changedAt = changedAt)
        }
    }

    override suspend fun markPushed(pushed: List<PushedRecord>) {
        database.transaction {
            pushed.forEach { (pending, version) ->
                val record = pending.versioned.record
                setRemoteVersion(record.id, version)
                if (record.deletedAt != null) {
                    clearTombstone(record.id, pending.changedAt)
                } else {
                    clearPending(record.id, pending.changedAt)
                }
            }
        }
    }

    override suspend fun forgetRemote() {
        captureDeviceState()
        database.syncQueries.forgetRemote().await()
    }

    override suspend fun markHistoryPending(from: Long, until: Long) {
        database.syncQueries.markHistoryPending(
            from = Instant.fromEpochMilliseconds(from),
            until = Instant.fromEpochMilliseconds(until),
        )
    }

    override suspend fun abandonedRecords(changedBefore: Long): Map<RecordId, Long> =
        database.syncQueries.getAbandonedManga(changedBefore).awaitAsList()
            .associate { RecordId(SyncEntity.MANGA, it.sync_key) to it.version }

    override suspend fun markPurged(records: Set<RecordId>) {
        database.transaction {
            records.forEach { database.syncQueries.deleteRemoteVersion(entity = it.entity.name, syncKey = it.key) }
        }
    }

    override suspend fun clearUserState() {
        database.transaction {
            database.syncQueries.setApplying(true)
            database.syncQueries.clearUserState().await()
            database.syncQueries.setApplying(false)
            deviceState.setPreferences(deviceState.preferences().mapValues { "" })
        }
    }

    private suspend fun SyncStateReader.read(entity: SyncEntity, localId: Long): SyncRecord = when (entity) {
        SyncEntity.CATEGORY -> readCategory(localId)
        SyncEntity.MANGA -> mangaRecord(readManga(localId))
        else -> error("$entity has no local ID")
    }

    private fun mangaRecord(manga: MangaSyncState) = SyncRecord(
        id = RecordId(SyncEntity.MANGA, SyncCodec.mangaKey(manga.sourceId, manga.url)),
        payload = SyncCodec.encode(manga),
        deletedAt = null,
    )

    private fun tombstone(id: RecordId, deletedAt: Long, devices: SyncDevices) =
        SyncRecord(id, payload = ByteArray(0), deletedAt = Stamp(deletedAt, devices.thisDevice))

    private suspend fun pending(record: SyncRecord, changedAt: Long): PendingRecord {
        val version = database.syncQueries.getRemoteVersion(record.id.entity.name, record.id.key).awaitAsOneOrNull()
        return PendingRecord(VersionedRecord(record, version), changedAt)
    }

    private suspend fun findLocalId(id: RecordId): Long? = when (id.entity) {
        SyncEntity.CATEGORY -> database.syncQueries.getCategoryIdBySyncId(id.key).awaitAsOneOrNull()
        SyncEntity.MANGA -> findMangaId(id)
        else -> null
    }

    private suspend fun findMangaId(id: RecordId): Long? {
        val (sourceId, url) = SyncCodec.parseMangaKey(id.key)
        return database.syncQueries.getMangaId(sourceId = sourceId, remoteUrl = url).awaitAsOneOrNull()
    }

    private suspend fun findTombstone(id: RecordId, devices: SyncDevices): SyncRecord? =
        database.syncQueries.getTombstone(id.entity.name, id.key).awaitAsOneOrNull()
            ?.let { tombstone(id, it, devices) }

    private suspend fun clearTombstone(id: RecordId, deletedAt: Long = Long.MAX_VALUE) {
        database.syncQueries.clearTombstone(entity = id.entity.name, syncKey = id.key, deletedAt = deletedAt)
    }

    private suspend fun clearDirty(entity: SyncEntity, localId: Long, changedAt: Long) {
        database.syncQueries.clearDirty(entity = entity.name, localId = localId, changedAt = changedAt)
    }

    private suspend fun setRemoteVersion(id: RecordId, version: Long) {
        database.syncQueries.setRemoteVersion(entity = id.entity.name, syncKey = id.key, version = version)
    }

    private suspend fun advanceClock(stamp: Stamp) {
        database.syncQueries.advanceClock(stamp.millis)
    }

    private companion object {
        val ENTITIES_WITH_TABLES = setOf(SyncEntity.CATEGORY, SyncEntity.MANGA)
    }
}
