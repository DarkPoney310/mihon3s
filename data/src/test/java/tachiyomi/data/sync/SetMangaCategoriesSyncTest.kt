package tachiyomi.data.sync

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.data.DatabaseBindings
import tachiyomi.data.manga.MangaRepositoryImpl

/** A stamp tells other devices the user changed something, so writing the same categories again mustn't make one. */
class SetMangaCategoriesSyncTest {

    private val database = TestDatabase.create()
    private val repository = MangaRepositoryImpl(DatabaseBindings.providesDatabase(database.driver))

    @BeforeEach
    fun setUp() {
        database.insertManga(1, favoriteAt = 5)
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0), (2, 'B', 1, 0)")
    }

    @AfterEach
    fun close() = database.close()

    @Test
    fun `setting the categories a manga already has stamps nothing`() = runTest {
        repository.setMangaCategories(1, listOf(1, 2))
        val categoriesAt = categoriesAt()
        database.execute("DELETE FROM sync_dirty")

        repository.setMangaCategories(1, listOf(2, 1))

        categoriesAt() shouldBe categoriesAt
        database.rows("SELECT * FROM sync_dirty").shouldBeEmpty()
    }

    @Test
    fun `changing them stamps them and keeps only the new ones`() = runTest {
        repository.setMangaCategories(1, listOf(1))
        val categoriesAt = categoriesAt()

        repository.setMangaCategories(1, listOf(2))

        categoriesAt() shouldBeGreaterThan categoriesAt
        database.rows("SELECT category_id FROM manga_category") shouldContainExactly listOf(listOf("2"))
    }

    @Test
    fun `removing all of them stamps them`() = runTest {
        repository.setMangaCategories(1, listOf(1, 2))
        val categoriesAt = categoriesAt()

        repository.setMangaCategories(1, emptyList())

        categoriesAt() shouldBeGreaterThan categoriesAt
        database.rows("SELECT * FROM manga_category").shouldBeEmpty()
    }

    private fun categoriesAt(): Long = database.long("SELECT categories_at FROM sync_manga WHERE manga_id = 1")!!
}
