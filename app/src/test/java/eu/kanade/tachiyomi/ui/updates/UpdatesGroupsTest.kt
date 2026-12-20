package eu.kanade.tachiyomi.ui.updates

import eu.kanade.presentation.updates.UpdatesUiModel
import eu.kanade.tachiyomi.data.download.model.Download
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.time.Instant

@Execution(ExecutionMode.CONCURRENT)
class UpdatesGroupsTest {

    @Test
    fun `chapters of one manga on one day show the oldest unread one`() {
        val state = state(
            update(mangaId = 1, chapterId = 13, hour = 13),
            update(mangaId = 1, chapterId = 12, hour = 12),
            update(mangaId = 1, chapterId = 11, hour = 11),
            update(mangaId = 1, chapterId = 10, hour = 10, read = true),
        )

        state.rows() shouldBe listOf("day 20", "11 +3")
    }

    @Test
    fun `a group that is all read shows the newest chapter`() {
        val state = state(
            update(mangaId = 1, chapterId = 11, hour = 11, read = true),
            update(mangaId = 1, chapterId = 10, hour = 10, read = true),
        )

        state.rows() shouldBe listOf("day 20", "11 +1")
    }

    @Test
    fun `an expanded group lists unread chapters in reading order, then read ones`() {
        val state = state(
            update(mangaId = 1, chapterId = 14, hour = 14),
            update(mangaId = 1, chapterId = 13, hour = 13),
            update(mangaId = 1, chapterId = 12, hour = 12),
            update(mangaId = 1, chapterId = 11, hour = 11, read = true),
            update(mangaId = 1, chapterId = 10, hour = 10, read = true),
        ).let { it.copy(expandedGroups = setOf(it.items.first().groupKey)) }

        state.rows() shouldBe listOf("day 20", "12 -4", "13", "14", "10", "11")
    }

    @Test
    fun `a lone chapter isn't a group`() {
        val state = state(
            update(mangaId = 1, chapterId = 10, hour = 11),
            update(mangaId = 2, chapterId = 20, hour = 10),
        )

        state.rows() shouldBe listOf("day 20", "10", "20")
    }

    @Test
    fun `chapters fetched apart on the same day are one group, placed by the newest`() {
        val state = state(
            update(mangaId = 1, chapterId = 11, hour = 12),
            update(mangaId = 2, chapterId = 20, hour = 11),
            update(mangaId = 1, chapterId = 10, hour = 10),
        )

        state.rows() shouldBe listOf("day 20", "10 +1", "20")
    }

    @Test
    fun `each day has its own group`() {
        val state = state(
            update(mangaId = 1, chapterId = 13, day = 20, hour = 2),
            update(mangaId = 1, chapterId = 12, day = 20, hour = 1),
            update(mangaId = 1, chapterId = 11, day = 19, hour = 2),
            update(mangaId = 1, chapterId = 10, day = 19, hour = 1),
        ).let { it.copy(expandedGroups = setOf(it.items.first().groupKey)) }

        state.rows() shouldBe listOf("day 20", "12 -1", "13", "day 19", "10 +1")
    }

    @Test
    fun `items follow the order on screen, with collapsed ones kept`() {
        val state = state(
            update(mangaId = 1, chapterId = 11, hour = 12),
            update(mangaId = 2, chapterId = 20, hour = 11),
            update(mangaId = 1, chapterId = 10, hour = 10),
        )

        state.items.map { it.update.chapterId } shouldBe listOf(10L, 11L, 20L)
    }

    private fun state(vararg updates: UpdatesWithRelations): UpdatesViewModel.State {
        val items = updates.map {
            UpdatesItem(
                update = it,
                downloadStateProvider = { Download.State.NOT_DOWNLOADED },
                downloadProgressProvider = { 0 },
            )
        }
        return UpdatesViewModel.State(isLoading = false, items = items.sortedByGroup())
    }

    private fun UpdatesViewModel.State.rows(): List<String> = getUiModel().map { row ->
        when (row) {
            is UpdatesUiModel.Header -> "day ${row.date.day}"
            is UpdatesUiModel.Item -> {
                val group = row.group
                val suffix = when {
                    group == null -> ""
                    group.expanded -> " -${group.extraCount}"
                    else -> " +${group.extraCount}"
                }
                "${row.item.update.chapterId}$suffix"
            }
        }
    }

    private fun update(
        mangaId: Long,
        chapterId: Long,
        hour: Int,
        day: Int = 20,
        read: Boolean = false,
    ) = UpdatesWithRelations(
        mangaId = mangaId,
        mangaTitle = "Manga $mangaId",
        chapterId = chapterId,
        chapterName = "Chapter $chapterId",
        scanlator = null,
        chapterUrl = "/$chapterId",
        read = read,
        bookmark = false,
        lastPageRead = 0,
        sourceId = 1,
        dateFetch = LocalDateTime(2026, 12, day, hour, 0).toInstant(TimeZone.currentSystemDefault()),
        coverData = MangaCover(
            mangaId = mangaId,
            sourceId = 1,
            isMangaFavorite = true,
            url = null,
            lastModified = Instant.fromEpochMilliseconds(0),
        ),
    )
}
