package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import mihon.sync.codec.SyncCodec
import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.MangaUserFields
import mihon.sync.model.RecordId
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.TrackSyncState
import tachiyomi.data.Database
import tachiyomi.data.GetChaptersByMangaId
import tachiyomi.data.GetTracksByMangaId

internal class SyncStateReader(
    private val database: Database,
    private val devices: SyncDevices,
) {

    suspend fun readCategory(id: Long): SyncRecord {
        val category = database.syncQueries.getCategoryById(id).awaitAsOne()
        val state = CategorySyncState(name = category.name, order = category.order, flags = category.flags)
        val stamp = stamp(category.modified_at, category.modified_by, isSet = category.flags != 0L)
        return SyncRecord(
            id = RecordId(SyncEntity.CATEGORY, category.sync_id),
            payload = SyncCodec.encodeCategory(Stamped(state, stamp)),
            deletedAt = null,
        )
    }

    suspend fun readManga(id: Long): MangaSyncState {
        val manga = database.syncQueries.getMangaById(id).awaitAsOne()
        val favoriteAt = manga.user_favorite_at?.toEpochMilliseconds()
        val categories = database.syncQueries.getMangaCategorySyncIds(id).awaitAsList().toSet()
        val scanlators = database.excluded_scanlatorQueries.getExcludedScanlatorsByMangaId(id).awaitAsList().toSet()
        val user = MangaUserFields(manga.user_notes, manga.user_reader_flags, manga.user_chapter_flags)

        return MangaSyncState(
            sourceId = manga.source_id,
            url = manga.remote_url,
            title = manga.remote_title,
            cover = manga.remote_cover,
            author = manga.remote_author,
            sourceName = manga.source_name.orEmpty(),
            sourceLang = manga.source_language.orEmpty(),
            favoriteAt = Stamped(
                favoriteAt,
                // It tells when it was changed even before changes were tracked
                stamp(manga.favorite_at ?: favoriteAt?.takeIf { it > 0 }, manga.favorite_by, favoriteAt != null),
            ),
            categories = Stamped(categories, stamp(manga.categories_at, manga.categories_by, categories.isNotEmpty())),
            user = Stamped(user, stamp(manga.user_at, manga.user_by, user != DEFAULT_USER_FIELDS)),
            excludedScanlators = Stamped(
                scanlators,
                stamp(manga.excluded_scanlators_at, manga.excluded_scanlators_by, scanlators.isNotEmpty()),
            ),
            tracks = readTracks(id),
            chapters = database.syncQueries.getChaptersByMangaId(id).awaitAsList()
                .associate { it.remote_url to it.toState() },
        )
    }

    private suspend fun readTracks(mangaId: Long): Map<Long, Stamped<TrackSyncState?>> {
        val tracks = mutableMapOf<Long, Stamped<TrackSyncState?>>()
        database.syncQueries.getTracksByMangaId(mangaId).awaitAsList().forEach {
            tracks[it.tracker_id] = Stamped(it.toState(), stamp(it.modified_at, it.modified_by))
        }
        database.syncQueries.getRemovedTracksByMangaId(mangaId).awaitAsList().forEach {
            tracks[it.tracker_id] = Stamped(null, stamp(it.modified_at, it.modified_by))
        }
        return tracks
    }

    private fun GetTracksByMangaId.toState() = TrackSyncState(
        remoteId = remote_id,
        remoteUrl = remote_url,
        libraryId = library_id,
        title = title,
        lastChapterRead = last_chapter_read,
        totalChapters = total_chapters,
        status = status,
        score = score,
        startDate = start_date?.toEpochMilliseconds(),
        finishDate = finish_date?.toEpochMilliseconds(),
        private = private_,
    )

    private fun GetChaptersByMangaId.toState() = ChapterSyncState(
        name = remote_name,
        number = remote_number,
        order = remote_order,
        read = Stamped(user_read, stamp(read_at, read_by))
            .takeIf { read_at != null || user_read },
        bookmark = Stamped(user_bookmark, stamp(bookmark_at, bookmark_by))
            .takeIf { bookmark_at != null || user_bookmark },
        lastPageRead = Stamped(user_last_page_read, stamp(last_page_read_at, last_page_read_by))
            .takeIf { last_page_read_at != null || user_last_page_read != 0 },
        history = history_read_at?.let {
            HistorySyncState(readAt = it.toEpochMilliseconds(), readDurationMs = history_read_duration ?: 0)
        },
        historyClearedUntil = history_cleared_until,
    )

    /**
     * What was never stamped dates from before changes were tracked. It loses to any tracked change, and between two
     * devices the one where the value [isSet] wins, so that a first sync doesn't replace it with an empty one.
     */
    private fun stamp(at: Long?, by: Long?, isSet: Boolean = false): Stamp = when {
        at == null -> Stamp(if (isSet) 1 else 0, devices.thisDevice)
        by == null -> Stamp(at, devices.thisDevice)
        else -> Stamp(at, devices.getId(by))
    }

    private companion object {
        val DEFAULT_USER_FIELDS = MangaUserFields(notes = "", readerFlags = 0, chapterFlags = 0)
    }
}
