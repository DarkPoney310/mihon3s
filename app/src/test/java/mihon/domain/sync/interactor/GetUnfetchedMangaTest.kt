package mihon.domain.sync.interactor

import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.sync.SyncMangaRepository
import mihon.sync.UnfetchedManga
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.service.SourceManager

class GetUnfetchedMangaTest {

    @Test
    fun `installing an extension brings in the manga of its sources`() = runTest {
        val installed = MutableStateFlow(listOf(source(1)))
        val repository = mockk<SyncMangaRepository> {
            every { getUnfetchedAsFlow() } returns
                flowOf(listOf(UnfetchedManga(10, sourceId = 1), UnfetchedManga(20, sourceId = 2)))
        }
        val sourceManager = mockk<SourceManager> { every { sources } returns installed }
        val seen = mutableListOf<Set<Long>>()

        val job = launch { GetUnfetchedManga(repository, sourceManager).subscribe().collect(seen::add) }
        runCurrent()
        installed.value = listOf(source(1), source(2))
        runCurrent()
        // An extension none of them is from
        installed.value = listOf(source(1), source(2), source(3))
        runCurrent()
        job.cancel()

        seen shouldBe listOf(setOf(10L), setOf(10L, 20L))
    }

    private fun source(sourceId: Long): Source = mockk { every { id } returns sourceId }
}
