package tachiyomi.data.sync

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mihon.sync.UnfetchedManga
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.DatabaseBindings
import kotlin.time.Instant

class SyncMangaRepositoryImplTest {

    private val database = TestDatabase.create()
    private val repository = SyncMangaRepositoryImpl(DatabaseBindings.providesDatabase(database.driver))

    @AfterEach
    fun close() = database.close()

    @Test
    fun `only what another device added and the source never completed is unfetched`() = runTest {
        // With and without chapters read elsewhere
        insertFromSync(1)
        database.insertChapter(10, mangaId = 1, read = true)
        insertFromSync(2)
        // Fetched since
        insertFromSync(3)
        database.insertChapter(30, mangaId = 3, read = true)
        database.insertChapter(31, mangaId = 3)
        database.execute("UPDATE chapter SET state_date_fetch = 9 WHERE id = 31")
        // Added here, even without a fetch date as from an old backup
        database.insertManga(4, favoriteAt = 5)
        database.insertChapter(40, mangaId = 4)
        // Not in the library anymore
        insertFromSync(5)
        takeOut(5)

        repository.getUnfetchedAsFlow().first() shouldContainExactly
            listOf(UnfetchedManga(id = 1, sourceId = 7), UnfetchedManga(id = 2, sourceId = 7))
        repository.isUnfetched(1) shouldBe true
        repository.isUnfetched(3) shouldBe false
    }

    @Test
    fun `completing a manga dates its chapters without telling other devices`() = runTest {
        insertFromSync(1)
        database.insertChapter(10, mangaId = 1, read = true)
        database.execute("DELETE FROM sync_dirty")

        repository.setFetched(1, Instant.fromEpochMilliseconds(5))

        repository.isUnfetched(1) shouldBe false
        database.long("SELECT state_date_fetch FROM chapter") shouldBe 5
        database.rows("SELECT * FROM sync_dirty") shouldBe emptyList()
    }

    private fun insertFromSync(id: Long) {
        database.insertManga(id, favoriteAt = 5)
        database.execute("INSERT OR IGNORE INTO sync_device(id, device_id) VALUES (1, 'other')")
        database.execute(
            "INSERT INTO sync_manga(manga_id, favorite_at, favorite_by) VALUES ($id, 5, 1) " +
                "ON CONFLICT(manga_id) DO UPDATE SET favorite_by = 1",
        )
    }

    private fun takeOut(id: Long) {
        database.execute("UPDATE manga SET user_favorite_at = NULL WHERE id = $id")
        database.execute("UPDATE sync_manga SET favorite_by = 1 WHERE manga_id = $id")
    }
}
