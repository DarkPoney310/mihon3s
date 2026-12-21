package eu.kanade.domain.chapter.interactor

import eu.kanade.domain.manga.interactor.GetExcludedScanlators
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.interactor.ShouldUpdateDbChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

class SyncChaptersWithSourceTest {

    private val added = mutableListOf<Chapter>()
    private val updateManga = mockk<UpdateManga>(relaxed = true)
    private val syncChaptersWithSource = SyncChaptersWithSource(
        downloadManager = mockk<DownloadManager>(relaxed = true),
        downloadProvider = mockk(relaxed = true),
        chapterRepository = mockk<ChapterRepository> {
            coEvery { getChapterByMangaId(any()) } returns
                listOf(Chapter.create().copy(id = 1, mangaId = 1, url = "/1", name = "Chapter 1", read = true))
            coEvery { updateFromRemote(any(), any(), any()) } answers {
                secondArg<List<Chapter>>().also { added += it }
            }
        },
        shouldUpdateDbChapter = mockk<ShouldUpdateDbChapter> { every { await(any(), any()) } returns false },
        updateManga = updateManga,
        getExcludedScanlators = mockk<GetExcludedScanlators> { coEvery { await(any<Long>()) } returns emptySet() },
        libraryPreferences = mockk(relaxed = true) {
            every { markDuplicateReadChapterAsRead.get() } returns emptySet()
        },
    )

    @Test
    fun `chapters completing a synced manga aren't told as new`() = runTest {
        val addedAt = Instant.fromEpochMilliseconds(5)

        sync(backCatalogueDate = addedAt).shouldBeEmpty()

        added.map { it.url } shouldContainExactly listOf("/3", "/2")
        added.map { it.dateFetch }.toSet() shouldBe setOf(addedAt)
        coVerify { updateManga.awaitUpdateFetchIntervalAndLastUpdate(any(), any(), any(), any(), false) }
    }

    @Test
    fun `chapters found by an update still are`() = runTest {
        sync(backCatalogueDate = null).map { it.url } shouldContainExactly listOf("/3", "/2")

        coVerify { updateManga.awaitUpdateFetchIntervalAndLastUpdate(any(), any(), any(), any(), true) }
    }

    private suspend fun sync(backCatalogueDate: Instant?): List<Chapter> = syncChaptersWithSource.await(
        rawSourceChapters = listOf(3, 2, 1).map { number ->
            SChapter.create().apply {
                url = "/$number"
                name = "Chapter $number"
            }
        },
        manga = Manga.create().copy(id = 1, title = "Manga"),
        source = mockk<Source> { every { id } returns 7 },
        backCatalogueDate = backCatalogueDate,
    )
}
