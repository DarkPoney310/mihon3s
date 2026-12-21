package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import mihon.sync.SyncMangaRepository
import mihon.sync.UnfetchedManga
import tachiyomi.data.Database
import tachiyomi.data.subscribeToList
import kotlin.time.Instant

@Inject
@ContributesBinding(AppScope::class)
class SyncMangaRepositoryImpl(
    private val database: Database,
) : SyncMangaRepository {

    override fun getUnfetchedAsFlow(): Flow<List<UnfetchedManga>> =
        database.syncQueries.getUnfetchedManga(mangaId = null, ::UnfetchedManga).subscribeToList()

    override suspend fun isUnfetched(mangaId: Long): Boolean =
        database.syncQueries.getUnfetchedManga(mangaId, ::UnfetchedManga).awaitAsList().isNotEmpty()

    override suspend fun setFetched(mangaId: Long, fetchedAt: Instant) {
        database.syncQueries.setFetchDateOfSyncedChapters(fetchedAt = fetchedAt, mangaId = mangaId)
    }
}
