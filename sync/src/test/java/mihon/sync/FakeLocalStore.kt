package mihon.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import mihon.sync.codec.SyncCodec
import mihon.sync.merge.MergedRecord
import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.MangaUserFields
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord

/** A device in memory, with what its user can do to it. */
class FakeLocalStore(private val deviceId: String, private val now: () -> Long) : SyncLocalStore {

    private val clock = SyncClock(deviceId, now)
    private val records = mutableMapOf<RecordId, SyncRecord>()
    private val versions = mutableMapOf<RecordId, Long>()
    private val changedAt = mutableMapOf<RecordId, Long>()

    /** Runs each time records are about to be applied. */
    var beforeApply: () -> Unit = {}

    /** The same device with an older state, as when the data of the app is put back from a copy. */
    fun copy() = FakeLocalStore(deviceId, now).also {
        it.records += records
        it.versions += versions
        it.changedAt += changedAt
    }

    fun addManga(url: String, categories: Set<String> = emptySet()) {
        val stamp = clock.next()
        val manga = MangaSyncState(
            sourceId = SOURCE_ID,
            url = url,
            title = url,
            cover = null,
            author = null,
            sourceName = "Source",
            sourceLang = "en",
            favoriteAt = Stamped(stamp.millis, stamp),
            categories = Stamped(categories, stamp),
            user = Stamped(MangaUserFields(notes = "", readerFlags = 0, chapterFlags = 0), stamp),
            excludedScanlators = Stamped(emptySet(), stamp),
            tracks = emptyMap(),
            chapters = emptyMap(),
        )
        change(mangaRecord(manga), stamp)
    }

    fun setRead(url: String, chapter: String, read: Boolean = true) {
        val stamp = clock.next()
        val manga = manga(url)
        val state = ChapterSyncState(
            name = chapter,
            number = null,
            order = 0,
            read = Stamped(read, stamp),
            bookmark = null,
            lastPageRead = null,
            history = HistorySyncState(readAt = stamp.millis, readDurationMs = 1).takeIf { read },
        )
        change(mangaRecord(manga.copy(chapters = manga.chapters + (chapter to state))), stamp)
    }

    fun setCategory(syncId: String, name: String) {
        val stamp = clock.next()
        val category = Stamped(CategorySyncState(name, order = 0, flags = 0), stamp)
        change(SyncRecord(RecordId(SyncEntity.CATEGORY, syncId), SyncCodec.encodeCategory(category), null), stamp)
    }

    fun deleteManga(url: String) {
        val stamp = clock.next()
        change(SyncRecord(mangaId(url), payload = ByteArray(0), deletedAt = stamp), stamp)
    }

    fun mangaUrls(): Set<String> = records.values
        .filter { it.id.entity == SyncEntity.MANGA && it.deletedAt == null }
        .map { SyncCodec.parseMangaKey(it.id.key).second }
        .toSet()

    fun manga(url: String): MangaSyncState = SyncCodec.decodeManga(records.getValue(mangaId(url)).payload)

    fun readChapters(url: String): Set<String> = manga(url).chapters.filterValues { it.read?.value == true }.keys

    fun categoryNames(): Set<String> = records.values
        .filter { it.id.entity == SyncEntity.CATEGORY && it.deletedAt == null }
        .map { SyncCodec.decodeCategory(it.payload).value.name }
        .toSet()

    override suspend fun deviceId(): String = deviceId

    override fun localChanges(): Flow<Unit> = emptyFlow()

    override suspend fun pendingRecords(limit: Int): List<PendingRecord> = changedAt.entries
        .sortedWith(compareBy({ it.key.entity.name }, { it.value }))
        .take(limit)
        .map { (id, changedAt) ->
            PendingRecord(VersionedRecord(records.getValue(id), versions[id]), changedAt)
        }

    override suspend fun apply(
        remote: List<RemoteRecord>,
        merge: (local: SyncRecord?, remote: SyncRecord) -> MergedRecord,
    ) {
        beforeApply()
        remote.forEach { (record, version) ->
            val (toApply, toPush) = merge(records[record.id], record)
            if (toApply != null) {
                records[record.id] = toApply
                clock.observe(lastChange(toApply))
            }
            if (!toPush) {
                changedAt -= record.id
            } else if (record.id !in changedAt) {
                changedAt[record.id] = 0
            }
            versions[record.id] = version
        }
    }

    override suspend fun markPushed(pushed: List<PushedRecord>) {
        pushed.forEach { (pending, version) ->
            val id = pending.versioned.record.id
            versions[id] = version
            if (changedAt[id] == pending.changedAt) changedAt -= id
        }
    }

    override suspend fun forgetRemote() {
        versions.clear()
        records.keys.filter { it !in changedAt }.forEach { changedAt[it] = 0 }
    }

    override suspend fun markHistoryPending(from: Long, until: Long) = error("Not used by the engine")

    override suspend fun abandonedRecords(changedBefore: Long) = error("Not used by the engine")

    override suspend fun markPurged(records: Set<RecordId>) = error("Not used by the engine")

    override suspend fun clearUserState() {
        records.clear()
        versions.clear()
        changedAt.clear()
    }

    private fun change(record: SyncRecord, stamp: Stamp) {
        records[record.id] = record
        changedAt[record.id] = stamp.millis
    }

    private fun lastChange(record: SyncRecord): Stamp = record.deletedAt ?: when (record.id.entity) {
        SyncEntity.MANGA -> SyncCodec.decodeManga(record.payload).stamps().max()
        else -> SyncCodec.decodeCategory(record.payload).at
    }

    private fun mangaRecord(manga: MangaSyncState) =
        SyncRecord(mangaId(manga.url), SyncCodec.encode(manga), deletedAt = null)

    private fun mangaId(url: String) = RecordId(SyncEntity.MANGA, SyncCodec.mangaKey(SOURCE_ID, url))

    private companion object {
        const val SOURCE_ID = 1L
    }
}
