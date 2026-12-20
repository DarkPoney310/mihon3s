package mihon.sync.merge

import mihon.sync.codec.SyncCodec
import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.PreferencesSyncState
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.TrackSyncState

/**
 * Merges what two devices know about the same item. The result doesn't depend on which side is local, so every device
 * ends up with the same state.
 */
object SyncMerge {

    /** Between a deletion and a change, the latest wins. History from before [historySince] isn't pushed. */
    fun record(local: SyncRecord?, remote: SyncRecord, historySince: Long = 0): MergedRecord {
        // A deletion is applied even to what isn't here, for later changes to be stamped after it
        if (local == null) return MergedRecord(toApply = remote, toPush = false)
        if (local.deletedAt == null && remote.deletedAt == null) return mergeStates(local, remote, historySince)

        val localChange = lastChange(local)
        val remoteChange = lastChange(remote)
        val isLocalKept = localChange > remoteChange || (localChange == remoteChange && remote.deletedAt == null)
        return if (isLocalKept) {
            MergedRecord(toApply = null, toPush = true)
        } else {
            MergedRecord(toApply = remote, toPush = false)
        }
    }

    fun lastChange(record: SyncRecord): Stamp = record.deletedAt ?: when (record.id.entity) {
        SyncEntity.MANGA -> SyncCodec.decodeManga(record.payload).stamps().max()
        SyncEntity.CATEGORY -> SyncCodec.decodeCategory(record.payload).at
        SyncEntity.EXTENSION_STORE -> SyncCodec.decodeExtensionStore(record.payload).at
        SyncEntity.DEVICE_EXTENSIONS -> SyncCodec.decodeDeviceExtensions(record.payload).at
        SyncEntity.PREFERENCES -> SyncCodec.decodePreferences(record.payload).values.values.maxOf { it.at }
    }

    private fun mergeStates(
        local: SyncRecord,
        remote: SyncRecord,
        historySince: Long,
    ): MergedRecord = when (local.id.entity) {
        SyncEntity.MANGA -> {
            val localManga = SyncCodec.decodeManga(local.payload)
            val remoteManga = SyncCodec.decodeManga(remote.payload)
            val merged = manga(localManga, remoteManga)
            MergedRecord(
                toApply = SyncRecord(local.id, SyncCodec.encode(merged), deletedAt = null)
                    .takeUnless { merged.hasSameUserState(localManga) },
                // Every device resets the page of read chapters by itself, so that alone isn't worth pushing
                toPush = !merged.withoutHistoryBefore(historySince)
                    .hasSameUserState(manga(null, remoteManga).withoutHistoryBefore(historySince)),
            )
        }
        SyncEntity.CATEGORY -> mergeLatest(local, remote, SyncCodec::decodeCategory)
        SyncEntity.EXTENSION_STORE -> mergeLatest(local, remote, SyncCodec::decodeExtensionStore)
        SyncEntity.DEVICE_EXTENSIONS -> mergeLatest(local, remote, SyncCodec::decodeDeviceExtensions)
        SyncEntity.PREFERENCES -> {
            val localPreferences = SyncCodec.decodePreferences(local.payload)
            val remotePreferences = SyncCodec.decodePreferences(remote.payload)
            val merged = preferences(localPreferences, remotePreferences)
            MergedRecord(
                toApply = SyncRecord(local.id, SyncCodec.encode(merged), deletedAt = null)
                    .takeUnless { merged == localPreferences },
                toPush = merged != remotePreferences,
            )
        }
    }

    private fun <T> mergeLatest(
        local: SyncRecord,
        remote: SyncRecord,
        decode: (ByteArray) -> Stamped<T>,
    ): MergedRecord {
        val localState = decode(local.payload)
        val remoteState = decode(remote.payload)
        val merged = latest(localState, remoteState)
        return MergedRecord(
            toApply = remote.takeUnless { merged == localState },
            toPush = merged != remoteState,
        )
    }

    /** At least one side must be known. */
    fun manga(local: MangaSyncState?, remote: MangaSyncState?): MangaSyncState {
        val a = requireNotNull(local ?: remote)
        val b = remote ?: a

        return maxOf(a, b, displayOrder).copy(
            favoriteAt = latest(a.favoriteAt, b.favoriteAt),
            categories = latest(a.categories, b.categories),
            user = latest(a.user, b.user),
            excludedScanlators = latest(a.excludedScanlators, b.excludedScanlators),
            tracks = mergeValues(a.tracks, b.tracks, ::track),
            chapters = mergeValues(a.chapters, b.chapters, ::chapter),
        )
    }

    /** At least one side must be known. */
    fun category(
        local: Stamped<CategorySyncState>?,
        remote: Stamped<CategorySyncState>?,
    ): Stamped<CategorySyncState> = requireNotNull(latestOrNull(local, remote))

    fun preferences(local: PreferencesSyncState?, remote: PreferencesSyncState?) = PreferencesSyncState(
        mergeValues(local?.values.orEmpty(), remote?.values.orEmpty(), ::latest),
    )

    private fun chapter(a: ChapterSyncState, b: ChapterSyncState): ChapterSyncState {
        val read = latestOrNull(a.read, b.read)
        val lastPageRead = listOfNotNull(a.lastPageRead, b.lastPageRead).maxWithOrNull(lastPageReadOrder)
        val historyClearedUntil = listOfNotNull(a.historyClearedUntil, b.historyClearedUntil).maxOrNull()
        return maxOf(a, b, chapterDisplayOrder).copy(
            read = read,
            bookmark = latestOrNull(a.bookmark, b.bookmark),
            lastPageRead = if (read?.value == true) lastPageRead?.copy(value = 0) else lastPageRead,
            history = history(a.history, b.history)
                ?.takeIf { historyClearedUntil == null || it.readAt > historyClearedUntil },
            historyClearedUntil = historyClearedUntil,
        )
    }

    private fun history(a: HistorySyncState?, b: HistorySyncState?): HistorySyncState? {
        if (a == null || b == null) return a ?: b
        return HistorySyncState(
            readAt = maxOf(a.readAt, b.readAt),
            // Adding them up would count the same reading twice
            readDurationMs = maxOf(a.readDurationMs, b.readDurationMs),
        )
    }

    private fun track(a: Stamped<TrackSyncState?>, b: Stamped<TrackSyncState?>): Stamped<TrackSyncState?> {
        val latest = latest(a, b)
        val trackA = a.value
        val trackB = b.value
        // Linking again after unlinking starts over
        if (trackA == null || trackB == null) return latest

        val lastChapterRead = maxOf(trackA.lastChapterRead, trackB.lastChapterRead)
        return latest.copy(value = latest.value?.copy(lastChapterRead = lastChapterRead))
    }

    /** A device may not be able to keep a value as it is. [b] being the remote one, it doesn't send it back then. */
    private fun <T> latest(a: Stamped<T>, b: Stamped<T>): Stamped<T> = if (a.at > b.at) a else b

    private fun <T> latestOrNull(a: Stamped<T>?, b: Stamped<T>?): Stamped<T>? =
        if (a == null || b == null) a ?: b else latest(a, b)

    /** A value known only on one side is merged with itself, to come out as it would from any later merge. */
    private fun <K, V> mergeValues(a: Map<K, V>, b: Map<K, V>, merge: (V, V) -> V): Map<K, V> =
        (a.keys + b.keys).associateWith { key ->
            val value = a[key] ?: b.getValue(key)
            merge(value, b[key] ?: value)
        }

    // Display fields have no stamp of their own and can differ between devices, so ties are settled by their content

    private val displayOrder = compareBy<MangaSyncState> { it.favoriteAt.at }
        .thenBy { it.title }
        .thenBy { it.cover }
        .thenBy { it.author }
        .thenBy { it.sourceName }
        .thenBy { it.sourceLang }

    private val chapterDisplayOrder = compareBy<ChapterSyncState>({ it.name }, { it.number }, { it.order })

    // A merge resets the page of a read chapter without stamping it again, so the reset has to win against its origin
    private val lastPageReadOrder = compareBy<Stamped<Int>> { it.at }.thenByDescending { it.value }
}

/** [toApply] is null when this device has it all, and [toPush] is false when the service does. */
data class MergedRecord(val toApply: SyncRecord?, val toPush: Boolean)
