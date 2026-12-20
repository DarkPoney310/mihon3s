package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.synchronous
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.data.Database
import java.io.File

class SyncMigrationTest {

    @TempDir
    lateinit var directory: File

    @Test
    fun `migrated database has the same schema as a new one`() {
        TestDatabase.createBeforeSync(directory).use { migrated ->
            migrated.migrate()

            TestDatabase.create().use { migrated.schema() shouldBe it.schema() }
        }
    }

    @Test
    fun `migration keeps user data and existing categories get a unique sync id`() {
        TestDatabase.createBeforeSync(directory).use { database ->
            database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0), (2, 'B', 1, 4)")
            database.insertManga(1, favoriteAt = 5, notes = "note")
            database.insertChapter(10, mangaId = 1, read = true)
            database.execute("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 2)")
            database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 5, 6)")
            val tables = listOf("category", "manga", "chapter", "manga_category", "history")
            val before = tables.map { database.rows("SELECT * FROM $it") }

            database.migrate()

            tables.map { database.rows("SELECT * FROM $it") } shouldBe before
            database.rows("SELECT * FROM sync_dirty").shouldBeEmpty()
            val syncIds = database.rows("SELECT sync_id FROM sync_category ORDER BY category_id").flatten()
            syncIds.first() shouldBe "default"
            syncIds.toSet().size shouldBe 3

            database.execute("UPDATE chapter SET user_read = 0")
            database.rows("SELECT entity, local_id FROM sync_dirty") shouldContainExactly listOf(listOf("MANGA", "1"))
        }
    }

    private fun TestDatabase.migrate() {
        Database.Schema.synchronous().migrate(
            driver,
            oldVersion = TestDatabase.VERSION_BEFORE_SYNC,
            newVersion = Database.Schema.version,
        ).value
    }

    private fun TestDatabase.schema(): Map<String?, String?> =
        rows("SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL").associate { (name, sql) ->
            name to sql?.replace("IF NOT EXISTS ", "")?.replace(Regex("\\s+"), " ")
        }
}
