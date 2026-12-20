package eu.kanade.tachiyomi.ui.updates

import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.datetime.LocalDate

data class UpdatesGroupKey(
    val mangaId: Long,
    val date: LocalDate,
)

val UpdatesItem.groupKey: UpdatesGroupKey
    get() = UpdatesGroupKey(mangaId = update.mangaId, date = update.dateFetch.toLocalDate())

/**
 * Brings the chapters of one manga fetched on the same day together, where the newest of them was. Expects the newest
 * chapters first and keeps them so within a group.
 */
fun List<UpdatesItem>.sortedByGroup(): List<UpdatesItem> {
    return groupBy { it.groupKey }
        .values
        .flatten()
}
