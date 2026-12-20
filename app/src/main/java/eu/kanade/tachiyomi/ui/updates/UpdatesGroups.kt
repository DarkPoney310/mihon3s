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
 * Brings the chapters of one manga fetched on the same day together, where the newest of them was. The next chapter to
 * read comes first as it stands for the group while collapsed, then the other unread chapters in reading order and the
 * read ones.
 *
 * Expects the newest chapters first.
 */
fun List<UpdatesItem>.sortedByGroup(): List<UpdatesItem> {
    return groupBy { it.groupKey }
        .values
        .flatMap { newestFirst ->
            val (read, unread) = newestFirst.partition { it.update.read }
            if (unread.isEmpty()) {
                val newest = newestFirst.first()
                listOf(newest) + newestFirst.drop(1).asReversed()
            } else {
                unread.asReversed() + read.asReversed()
            }
        }
}
