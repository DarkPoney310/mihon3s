package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.source.Source
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.storage.ListedFile
import tachiyomi.core.common.storage.listFilesWithType
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import java.io.File
import kotlin.time.Duration.Companion.seconds

class DownloadCacheTest {

    @TempDir
    lateinit var cacheDir: File

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val installedSources = MutableStateFlow<List<Source>>(emptyList())
    private val stubSources = MutableStateFlow<List<StubSource>>(emptyList())

    private val sourceManager = mockk<SourceManager> {
        every { sources } returns installedSources
        coEvery { getOnlineSources() } returns emptyList()
        coEvery { getStubSources() } answers { stubSources.value }
    }

    private val stubSourceRepository = mockk<StubSourceRepository> {
        every { subscribeAll() } returns stubSources
    }

    init {
        mockkStatic("tachiyomi.core.common.storage.UniFileExtensionsKt")
    }

    private val alphaChapters = MutableStateFlow(listOf(listedDirectory("Chapter 1")))
    private val alphaMangaLastModified = MutableStateFlow(1L)
    private val alphaMangaDir = directory { alphaChapters.value }

    private val alphaDir = directory {
        listOf(listedDirectory("Alpha manga", alphaMangaDir, alphaMangaLastModified.value))
    }

    private val betaMangaDir = directory { listOf(listedDirectory("Chapter 1")) }
    private val betaDir = directory { listOf(listedDirectory("Beta manga", betaMangaDir)) }

    private val downloadsDir = directory {
        listOf(listedDirectory("Alpha (EN)", alphaDir), listedDirectory("Beta (FR)", betaDir))
    }

    private val storageManager = mockk<StorageManager> {
        every { changes } returns MutableSharedFlow()
        every { getDownloadsDirectory() } returns downloadsDir
    }

    @BeforeEach
    fun setUp() {
        mockkConstructor(AtomicFile::class)
        every { anyConstructed<AtomicFile>().baseFile } returns File(cacheDir, "index")
        every { anyConstructed<AtomicFile>().delete() } returns Unit
        every { anyConstructed<AtomicFile>().startWrite() } returns File(cacheDir, "index").outputStream()
        every { anyConstructed<AtomicFile>().finishWrite(any()) } returns Unit
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        unmockkAll()
    }

    @Test
    fun `indexes the downloads of a source that becomes known after the index was built`() = runBlocking<Unit> {
        stubSources.value = listOf(StubSource(BETA_ID, "fr", "Beta"))
        val cache = downloadCache()

        eventually(5.seconds) { cache.getDownloadCount(manga(BETA_ID, "Beta manga")) shouldBe 1 }
        cache.getDownloadCount(manga(ALPHA_ID, "Alpha manga")) shouldBe 0

        stubSources.value += StubSource(ALPHA_ID, "en", "Alpha")

        eventually(5.seconds) { cache.getDownloadCount(manga(ALPHA_ID, "Alpha manga")) shouldBe 1 }
    }

    @Test
    fun `lists again only the manga folders that changed`() = runBlocking<Unit> {
        stubSources.value = listOf(StubSource(ALPHA_ID, "en", "Alpha"))
        val cache = downloadCache()
        eventually(5.seconds) { cache.getDownloadCount(alphaManga) shouldBe 1 }

        cache.invalidateCache()
        awaitListingsOf(downloadsDir, 2)
        cache.getDownloadCount(alphaManga) shouldBe 1

        alphaChapters.value += listedDirectory("Chapter 2")
        alphaMangaLastModified.value = 2L
        cache.invalidateCache()

        eventually(5.seconds) { cache.getDownloadCount(alphaManga) shouldBe 2 }
        verify(exactly = 2) { alphaMangaDir.listFilesWithType(any()) }
    }

    @Test
    fun `lists every manga folder again when asked to`() = runBlocking<Unit> {
        stubSources.value = listOf(StubSource(ALPHA_ID, "en", "Alpha"))
        val cache = downloadCache()
        eventually(5.seconds) { cache.getDownloadCount(alphaManga) shouldBe 1 }

        alphaChapters.value += listedDirectory("Chapter 2")
        cache.invalidateCache(relistAll = true)

        eventually(5.seconds) { cache.getDownloadCount(alphaManga) shouldBe 2 }
    }

    @Test
    fun `lists a manga folder again when it had just changed`() = runBlocking<Unit> {
        alphaMangaLastModified.value = System.currentTimeMillis()
        stubSources.value = listOf(StubSource(ALPHA_ID, "en", "Alpha"))
        val cache = downloadCache()
        eventually(5.seconds) { cache.getDownloadCount(alphaManga) shouldBe 1 }

        alphaChapters.value += listedDirectory("Chapter 2")
        cache.invalidateCache()

        eventually(5.seconds) { cache.getDownloadCount(alphaManga) shouldBe 2 }
    }

    private suspend fun awaitListingsOf(dir: UniFile, count: Int) {
        eventually(5.seconds) { verify(atLeast = count) { dir.listFilesWithType(any()) } }
    }

    private fun downloadCache(): DownloadCache {
        val provider = DownloadProvider(mockk(), storageManager, LibraryPreferences(InMemoryPreferenceStore()))
        val context = mockk<Context> { every { cacheDir } returns this@DownloadCacheTest.cacheDir }
        return DownloadCache(scope, context, provider, sourceManager, stubSourceRepository, storageManager)
    }

    private fun manga(source: Long, title: String) = Manga.create().copy(id = source, source = source, title = title)

    private val alphaManga get() = manga(ALPHA_ID, "Alpha manga")

    private fun directory(children: () -> List<ListedFile>): UniFile {
        val dir = mockk<UniFile> { every { uri } returns mockk<Uri>() }
        every { dir.listFilesWithType(any()) } answers { children() }
        return dir
    }

    private fun listedDirectory(name: String, file: UniFile? = null, lastModified: Long? = null) =
        ListedFile(name, isDirectory = true, lastModified) { file }

    companion object {
        private const val ALPHA_ID = 1L
        private const val BETA_ID = 2L
    }
}
