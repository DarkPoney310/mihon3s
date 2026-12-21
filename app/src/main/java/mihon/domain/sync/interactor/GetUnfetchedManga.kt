package mihon.domain.sync.interactor

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import mihon.sync.SyncMangaRepository
import tachiyomi.domain.source.service.SourceManager

/** The manga sync brought whose chapters are incomplete, and whose source is here to complete them. */
@Inject
class GetUnfetchedManga(
    private val repository: SyncMangaRepository,
    private val sourceManager: SourceManager,
) {

    /** Their IDs. */
    fun subscribe(): Flow<Set<Long>> = combine(
        repository.getUnfetchedAsFlow(),
        sourceManager.sources,
    ) { manga, sources ->
        val sourceIds = sources.mapTo(mutableSetOf()) { it.id }
        manga.filter { it.sourceId in sourceIds }.mapTo(mutableSetOf()) { it.id }
    }
        .distinctUntilChanged()

    suspend fun await(): Set<Long> = subscribe().first()
}
