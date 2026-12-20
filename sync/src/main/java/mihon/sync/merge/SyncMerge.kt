package mihon.sync.merge

import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.PreferencesSyncState
import mihon.sync.model.Stamped
import mihon.sync.model.TrackSyncState

/**
 * Merges what two devices know about the same item. The result doesn't depend on which side is local, so every device
 * ends up with the same state.
 */
object SyncMerge {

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

    private fun <T> latest(a: Stamped<T>, b: Stamped<T>): Stamped<T> = if (a.at >= b.at) a else b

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
