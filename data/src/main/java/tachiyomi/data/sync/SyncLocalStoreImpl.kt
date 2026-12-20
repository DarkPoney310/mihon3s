package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import mihon.sync.PendingRecord
import mihon.sync.PushedRecord
import mihon.sync.SyncLocalStore
import mihon.sync.codec.SyncCodec
import mihon.sync.model.MangaSyncState
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.Stamp
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord
import tachiyomi.data.Database

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SyncLocalStoreImpl(
    private val database: Database,
) : SyncLocalStore {

    override suspend fun pendingRecords(limit: Int): List<PendingRecord> = database.transactionWithResult {
        val devices = SyncDevices.load(database)
        val reader = SyncStateReader(database, devices)

        val changed = database.syncQueries.getDirty(limit.toLong()).awaitAsList().map {
            pending(reader.read(SyncEntity.valueOf(it.entity), it.local_id), it.changed_at)
        }
        val deleted = database.syncQueries.getTombstones(limit.toLong() - changed.size).awaitAsList().map {
            val id = RecordId(SyncEntity.valueOf(it.entity), it.sync_key)
            pending(tombstone(id, it.deleted_at, devices), it.deleted_at)
        }
        changed + deleted
    }

    override fun allRecords(batchSize: Int): Flow<List<PendingRecord>> = flow {
        val categoryIds = database.syncQueries.getCategoryIds().awaitAsList()
        val mangaIds = database.syncQueries.getSyncedMangaIds().awaitAsList()
        val batches = categoryIds.chunked(batchSize).map { SyncEntity.CATEGORY to it } +
            mangaIds.chunked(batchSize).map { SyncEntity.MANGA to it }

        batches.forEach { (entity, localIds) ->
            val records = database.transactionWithResult {
                val reader = SyncStateReader(database, SyncDevices.load(database))
                val readAt = database.syncQueries.getClock().awaitAsOne()
                localIds.map { pending(reader.read(entity, it), readAt) }
            }
            emit(records)
        }
    }

    override suspend fun apply(
        remote: List<RemoteRecord>,
        merge: (local: SyncRecord?, remote: SyncRecord) -> SyncRecord?,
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
            database.syncQueries.setApplying(false)
        }
    }

    private suspend fun applyCategory(
        remote: RemoteRecord,
        merge: (local: SyncRecord?, remote: SyncRecord) -> SyncRecord?,
        devices: SyncDevices,
        reader: SyncStateReader,
        writer: SyncStateWriter,
        categoryOrders: MutableMap<Long, Long>,
    ) {
        val id = remote.record.id
        val localId = database.syncQueries.getCategoryIdBySyncId(id.key).awaitAsOneOrNull()
        val local = findTombstone(id, devices) ?: localId?.let { reader.readCategory(it) }
        val merged = merge(local, remote.record)
        setRemoteVersion(id, remote.version)
        if (merged == null) return

        clearTombstone(id)
        val deletedAt = merged.deletedAt
        if (deletedAt != null) {
            writer.deleteCategory(id.key)
            advanceClock(deletedAt)
        } else {
            val category = SyncCodec.decodeCategory(merged.payload)
            categoryOrders[writer.writeCategory(id.key, category)] = category.value.order
            advanceClock(category.at)
        }
    }

    private suspend fun applyManga(
        remote: RemoteRecord,
        merge: (local: SyncRecord?, remote: SyncRecord) -> SyncRecord?,
        devices: SyncDevices,
        reader: SyncStateReader,
        writer: SyncStateWriter,
    ) {
        val id = remote.record.id
        val localId = findMangaId(id)
        val current = localId?.let { reader.readManga(it) }
        val merged = merge(findTombstone(id, devices) ?: current?.let(::mangaRecord), remote.record)
        setRemoteVersion(id, remote.version)
        if (merged == null) return

        clearTombstone(id)
        val deletedAt = merged.deletedAt
        if (deletedAt != null) {
            if (localId != null) {
                writer.deleteManga(localId, deletedAt)
                // The deletion won over what was changed here
                clearDirty(id.entity, localId, changedAt = Long.MAX_VALUE)
            }
            advanceClock(deletedAt)
        } else {
            val manga = SyncCodec.decodeManga(merged.payload)
            writer.writeManga(manga, localId, current)
            advanceClock(manga.stamps().max())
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
                    findLocalId(record.id)?.let { clearDirty(record.id.entity, it, pending.changedAt) }
                }
            }
        }
    }

    override suspend fun clearUserState() {
        database.transaction {
            database.syncQueries.setApplying(true)
            database.syncQueries.clearUserState().await()
            database.syncQueries.setApplying(false)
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
}
