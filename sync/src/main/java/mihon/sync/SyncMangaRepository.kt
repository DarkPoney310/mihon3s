package mihon.sync

import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

/**
 * The manga other devices added to the library that were never fetched from their source here. Sync only brings the
 * chapters the user did something with, so their list is incomplete until then.
 */
interface SyncMangaRepository {

    fun getUnfetchedAsFlow(): Flow<List<UnfetchedManga>>

    suspend fun isUnfetched(mangaId: Long): Boolean

    /** Gives the chapters sync brought a fetch date, once the source has completed them. */
    suspend fun setFetched(mangaId: Long, fetchedAt: Instant)
}

data class UnfetchedManga(val id: Long, val sourceId: Long)
