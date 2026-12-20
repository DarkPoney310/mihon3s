package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.TrackSyncState
import tachiyomi.data.Database
import kotlin.time.Instant

internal class SyncStateWriter(
    private val database: Database,
    private val devices: SyncDevices,
) {

    /** Writes everything but the order, which [writeCategoryOrders] does once all are known. Returns the local ID. */
    suspend fun writeCategory(syncId: String, category: Stamped<CategorySyncState>): Long {
        val (state, stamp) = category
        val id = database.syncQueries.getCategoryIdBySyncId(syncId).awaitAsOneOrNull()
            ?: findUnsyncedCategory(state.name)
            ?: insertCategory(state)

        if (id != DEFAULT_CATEGORY_ID) database.categoryQueries.updateName(name = state.name, id = id)
        database.categoryQueries.updateFlags(flags = state.flags, id = id)
        database.syncQueries.updateCategoryStamp(
            syncId = syncId,
            modifiedAt = stamp.millis,
            modifiedBy = devices.getIndex(stamp.deviceId),
            categoryId = id,
        )
        return id
    }

    private suspend fun findUnsyncedCategory(name: String): Long? =
        database.syncQueries.getUnsyncedCategoryNames().awaitAsList()
            .firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.id

    private suspend fun insertCategory(state: CategorySyncState): Long {
        val lastOrder = database.syncQueries.getUserCategoryOrders().awaitAsList().maxOfOrNull { it.order } ?: -1
        return database.syncQueries.insertCategory(name = state.name, order = lastOrder + 1, flags = state.flags)
            .awaitAsOne()
    }

    /** Categories that want the same place are put one after the other, the same way on every device. */
    suspend fun writeCategoryOrders(ordersById: Map<Long, Long>) {
        val categories = database.syncQueries.getUserCategoryOrders().awaitAsList()
            .sortedWith(compareBy({ ordersById[it.id] ?: it.order }, { it.sync_id }))
        var nextOrder = 0L
        val newOrders = categories.map { category ->
            maxOf(nextOrder, ordersById[category.id] ?: category.order).also { nextOrder = it + 1 }
        }
        if (newOrders == categories.map { it.order }) return

        // Orders are unique, so they are all moved out of the way first. -1 is the default category's
        categories.forEachIndexed { index, category ->
            database.categoryQueries.updateOrder(order = -index - 2L, id = category.id)
        }
        categories.zip(newOrders).forEach { (category, order) ->
            database.categoryQueries.updateOrder(order = order, id = category.id)
        }
    }

    suspend fun deleteCategory(syncId: String) {
        val id = database.syncQueries.getCategoryIdBySyncId(syncId).awaitAsOneOrNull() ?: return
        if (id != DEFAULT_CATEGORY_ID) database.categoryQueries.delete(id)
    }

    /** Takes the manga out of the library. What was read of it stays, as when the user does it. */
    suspend fun deleteManga(id: Long, deletedAt: Stamp) {
        database.syncQueries.takeMangaOutOfLibrary(id)
        database.syncQueries.setFavoriteStamp(
            mangaId = id,
            favoriteAt = deletedAt.millis,
            favoriteBy = devices.getIndex(deletedAt.deviceId),
        )
    }

    /** Writes what differs from [current], the state of the manga with [currentId], which are null when it's unknown. */
    suspend fun writeManga(manga: MangaSyncState, currentId: Long?, current: MangaSyncState?) {
        if (manga.sourceName.isNotEmpty()) {
            database.syncQueries.insertSource(id = manga.sourceId, name = manga.sourceName, language = manga.sourceLang)
        }
        val id = currentId ?: insertManga(manga)

        writeMangaFields(id, manga, current)
        manga.tracks.forEach { (trackerId, track) ->
            if (track != current?.tracks?.get(trackerId)) writeTrack(id, trackerId, track)
        }
        manga.chapters.forEach { (url, chapter) ->
            val currentChapter = current?.chapters?.get(url)
            if (currentChapter == null || !chapter.hasSameUserState(currentChapter)) {
                val chapterId = writeChapterFields(id, url, chapter)
                if (chapter.history != currentChapter?.history) writeHistory(id, chapterId, chapter.history)
            }
        }
    }

    private suspend fun insertManga(manga: MangaSyncState): Long = database.syncQueries.insertManga(
        sourceId = manga.sourceId,
        remoteUrl = manga.url,
        remoteTitle = manga.title,
        remoteCover = manga.cover,
        remoteAuthor = manga.author,
        remoteLanguage = manga.sourceLang.ifEmpty { null },
    )
        .awaitAsOne()

    private suspend fun writeMangaFields(id: Long, manga: MangaSyncState, current: MangaSyncState?) {
        if (manga.categories != current?.categories) {
            database.manga_categoryQueries.deleteMangaCategoryByMangaId(id)
            manga.categories.value.forEach { database.syncQueries.addMangaCategory(mangaId = id, syncId = it) }
        }
        if (manga.excludedScanlators != current?.excludedScanlators) {
            database.syncQueries.deleteExcludedScanlators(id)
            manga.excludedScanlators.value.forEach { database.excluded_scanlatorQueries.insert(id, it) }
        }
        database.syncQueries.updateManga(
            favoriteAt = manga.favoriteAt.value?.let(Instant::fromEpochMilliseconds),
            notes = manga.user.value.notes,
            readerFlags = manga.user.value.readerFlags,
            chapterFlags = manga.user.value.chapterFlags,
            id = id,
        )
        database.syncQueries.setMangaStamps(
            mangaId = id,
            favoriteAt = manga.favoriteAt.at.millis,
            favoriteBy = devices.getIndex(manga.favoriteAt.at.deviceId),
            categoriesAt = manga.categories.at.millis,
            categoriesBy = devices.getIndex(manga.categories.at.deviceId),
            userAt = manga.user.at.millis,
            userBy = devices.getIndex(manga.user.at.deviceId),
            excludedScanlatorsAt = manga.excludedScanlators.at.millis,
            excludedScanlatorsBy = devices.getIndex(manga.excludedScanlators.at.deviceId),
        )
    }

    private suspend fun writeTrack(mangaId: Long, trackerId: Long, track: Stamped<TrackSyncState?>) {
        val state = track.value
        if (state == null) {
            database.manga_trackQueries.delete(mangaId = mangaId, trackerId = trackerId)
        } else {
            database.manga_trackQueries.upsert(
                mangaId = mangaId,
                trackerId = trackerId,
                remoteId = state.remoteId,
                remoteUrl = state.remoteUrl,
                libraryId = state.libraryId,
                title = state.title,
                lastChapterRead = state.lastChapterRead,
                totalChapters = state.totalChapters,
                status = state.status,
                score = state.score,
                startDate = state.startDate?.let(Instant::fromEpochMilliseconds),
                finishDate = state.finishDate?.let(Instant::fromEpochMilliseconds),
                private = state.private,
            )
        }
        database.syncQueries.setTrackStamp(
            mangaId = mangaId,
            trackerId = trackerId,
            modifiedAt = track.at.millis,
            modifiedBy = devices.getIndex(track.at.deviceId),
        )
    }

    /** Returns the local ID. */
    private suspend fun writeChapterFields(mangaId: Long, url: String, chapter: ChapterSyncState): Long {
        val read = chapter.read?.value ?: false
        val bookmark = chapter.bookmark?.value ?: false
        val lastPageRead = chapter.lastPageRead?.value ?: 0

        val currentId = database.syncQueries.getChapterId(mangaId = mangaId, remoteUrl = url).awaitAsOneOrNull()
        if (currentId != null) {
            database.syncQueries.updateChapter(
                read = read,
                bookmark = bookmark,
                lastPageRead = lastPageRead,
                id = currentId,
            )
        }
        val id = currentId ?: database.syncQueries.insertChapter(
            mangaId = mangaId,
            remoteUrl = url,
            remoteName = chapter.name,
            remoteNumber = chapter.number,
            remoteOrder = chapter.order,
            read = read,
            bookmark = bookmark,
            lastPageRead = lastPageRead,
        )
            .awaitAsOne()

        database.syncQueries.setChapterStamps(
            chapterId = id,
            readAt = chapter.read?.at?.millis,
            readBy = chapter.read?.let { devices.getIndex(it.at.deviceId) } ?: 0,
            bookmarkAt = chapter.bookmark?.at?.millis,
            bookmarkBy = chapter.bookmark?.let { devices.getIndex(it.at.deviceId) } ?: 0,
            lastPageReadAt = chapter.lastPageRead?.at?.millis,
            lastPageReadBy = chapter.lastPageRead?.let { devices.getIndex(it.at.deviceId) } ?: 0,
            historyClearedUntil = chapter.historyClearedUntil,
        )
        return id
    }

    private suspend fun writeHistory(mangaId: Long, chapterId: Long, history: HistorySyncState?) {
        if (history == null) {
            database.syncQueries.deleteHistory(chapterId)
        } else {
            database.syncQueries.setHistory(
                mangaId = mangaId,
                chapterId = chapterId,
                readAt = Instant.fromEpochMilliseconds(history.readAt),
                readDuration = history.readDurationMs,
            )
        }
    }

    private companion object {
        const val DEFAULT_CATEGORY_ID = 0L
    }
}
