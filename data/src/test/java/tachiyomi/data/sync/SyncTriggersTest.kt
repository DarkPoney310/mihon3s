package tachiyomi.data.sync

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeBetween
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class SyncTriggersTest {

    private val database = TestDatabase.create()

    @AfterEach
    fun close() = database.close()

    @Test
    fun `marking a chapter read stamps it and dirties its manga`() {
        database.insertManga(1)
        database.insertChapter(10, mangaId = 1)
        dirty().shouldBeEmpty()

        // SQLite's clock is rounded differently, by up to a millisecond
        val before = System.currentTimeMillis() - 1
        database.execute("UPDATE chapter SET user_read = 1 WHERE id = 10")

        database.long("SELECT read_at FROM sync_chapter").shouldNotBeNull()
            .shouldBeBetween(before, System.currentTimeMillis() + 1)
        database.rows("SELECT bookmark_at, last_page_read_at FROM sync_chapter") shouldContainExactly
            listOf(listOf(null, null))
        dirty() shouldContainExactly listOf("MANGA 1")
    }

    @Test
    fun `each chapter field keeps its own stamp`() {
        database.insertManga(1)
        database.insertChapter(10, mangaId = 1)

        database.execute("UPDATE chapter SET user_read = 1 WHERE id = 10")
        val readAt = database.long("SELECT read_at FROM sync_chapter")
        database.execute("UPDATE chapter SET user_last_page_read = 5, user_read = user_read WHERE id = 10")

        database.long("SELECT read_at FROM sync_chapter") shouldBe readAt
        database.long("SELECT last_page_read_at FROM sync_chapter").shouldNotBeNull() shouldBeGreaterThan readAt!!
    }

    @Test
    fun `a local change takes over a value that came from another device`() {
        database.insertManga(1)
        database.insertChapter(10, mangaId = 1)
        database.execute(
            "INSERT INTO sync_chapter(chapter_id, read_at, read_by, bookmark_at, bookmark_by) VALUES (10, 1, 3, 1, 3)",
        )

        database.execute("UPDATE chapter SET user_read = 1 WHERE id = 10")

        database.rows("SELECT read_by, bookmark_by FROM sync_chapter") shouldContainExactly listOf(listOf("0", "3"))
    }

    @Test
    fun `a chapter inserted read is stamped and an untouched one is not`() {
        database.insertManga(1)
        database.insertChapter(10, mangaId = 1, read = true)
        database.insertChapter(11, mangaId = 1)

        database.rows("SELECT chapter_id FROM sync_chapter WHERE read_at IS NOT NULL") shouldContainExactly
            listOf(listOf("10"))
        dirty() shouldContainExactly listOf("MANGA 1")
    }

    @Test
    fun `updating remote fields does not stamp anything`() {
        database.insertManga(1)
        database.insertChapter(10, mangaId = 1)

        database.execute("UPDATE manga SET remote_title = 'New', state_initialized = 0, user_notes = user_notes")
        database.execute("UPDATE chapter SET remote_name = 'New', state_date_fetch = 5, user_read = user_read")

        database.rows("SELECT * FROM sync_manga").shouldBeEmpty()
        database.rows("SELECT * FROM sync_chapter").shouldBeEmpty()
        dirty().shouldBeEmpty()
    }

    @Test
    fun `manga changes stamp their own group`() {
        database.insertManga(1)

        database.execute("UPDATE manga SET user_favorite_at = 5")
        stampedMangaGroups() shouldBe setOf("favorite")
        database.execute("UPDATE manga SET user_notes = 'x'")
        stampedMangaGroups() shouldBe setOf("favorite", "user")
        database.execute("INSERT INTO excluded_scanlator(manga_id, scanlator) VALUES (1, 'x')")
        stampedMangaGroups() shouldBe setOf("favorite", "user", "excluded_scanlators")
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0)")
        database.execute("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 1)")
        stampedMangaGroups() shouldBe setOf("favorite", "user", "excluded_scanlators", "categories")
    }

    @Test
    fun `leaving the library is stamped`() {
        database.insertManga(1, favoriteAt = 5)
        val favoriteAt = database.long("SELECT favorite_at FROM sync_manga")!!

        database.execute("UPDATE manga SET user_favorite_at = NULL")

        database.long("SELECT favorite_at FROM sync_manga")!! shouldBeGreaterThan favoriteAt
    }

    @Test
    fun `changes while applying are not stamped nor dirtied`() {
        database.execute("UPDATE sync_state SET applying = 1")

        changeEverything()

        database.rows("SELECT * FROM sync_manga").shouldBeEmpty()
        database.rows("SELECT * FROM sync_chapter").shouldBeEmpty()
        database.rows("SELECT * FROM sync_track").shouldBeEmpty()
        database.rows("SELECT * FROM sync_extension_store").shouldBeEmpty()
        database.rows("SELECT * FROM sync_category WHERE modified_at IS NOT NULL").shouldBeEmpty()
        database.rows("SELECT * FROM sync_tombstone").shouldBeEmpty()
        dirty().shouldBeEmpty()
    }

    @Test
    fun `clock never goes backwards across updates`() {
        val future = System.currentTimeMillis() + 1_000_000
        database.execute("UPDATE sync_state SET clock = $future")
        database.insertManga(1, favoriteAt = 1)
        database.execute("UPDATE manga SET user_notes = 'x'")

        database.long("SELECT favorite_at FROM sync_manga") shouldBe future + 1
        database.long("SELECT user_at FROM sync_manga") shouldBe future + 2
    }

    @Test
    fun `deleting a synced manga writes a tombstone with its sync key`() {
        database.insertManga(1, favoriteAt = 5)
        database.insertChapter(10, mangaId = 1, read = true)
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 5, 5)")
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0)")
        database.execute("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 1)")
        insertTrack()
        database.execute("INSERT INTO excluded_scanlator(manga_id, scanlator) VALUES (1, 'x')")
        database.execute("INSERT INTO sync_remote_version(entity, sync_key, version) VALUES ('MANGA', '7:/manga/1', 3)")

        database.execute("DELETE FROM manga WHERE id = 1")

        tombstones() shouldContainExactly listOf("MANGA 7:/manga/1")
        dirty() shouldContainExactly listOf("CATEGORY 1")
        database.rows("SELECT * FROM sync_manga").shouldBeEmpty()
        database.rows("SELECT * FROM sync_chapter").shouldBeEmpty()
        database.rows("SELECT * FROM sync_track").shouldBeEmpty()
    }

    @Test
    fun `deleting a manga the service doesn't know leaves nothing behind`() {
        database.insertManga(1, favoriteAt = 5)

        database.execute("DELETE FROM manga WHERE id = 1")

        tombstones().shouldBeEmpty()
        dirty().shouldBeEmpty()
    }

    @Test
    fun `changing a manga added again cancels its tombstone`() {
        database.insertManga(1, favoriteAt = 5)
        database.execute("INSERT INTO sync_remote_version(entity, sync_key, version) VALUES ('MANGA', '7:/manga/1', 3)")
        database.execute("DELETE FROM manga WHERE id = 1")

        database.insertManga(1)
        tombstones() shouldContainExactly listOf("MANGA 7:/manga/1")
        database.execute("UPDATE manga SET user_favorite_at = 9")

        tombstones().shouldBeEmpty()
        dirty() shouldContainExactly listOf("MANGA 1")
    }

    @Test
    fun `a chapter removed by its source doesn't dirty the manga`() {
        database.insertManga(1)
        database.insertChapter(10, mangaId = 1, read = true)
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 5, 5)")
        database.execute("DELETE FROM sync_dirty")

        database.execute("DELETE FROM chapter WHERE id = 10")

        dirty().shouldBeEmpty()
    }

    @Test
    fun `reading history dirties the manga and clearing it is remembered`() {
        database.insertManga(1)
        database.insertChapter(10, mangaId = 1)
        database.insertChapter(11, mangaId = 1)
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 5, 5)")
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 11, 5, 5)")
        dirty() shouldContainExactly listOf("MANGA 1")
        database.rows("SELECT * FROM sync_chapter").shouldBeEmpty()
        database.execute("DELETE FROM sync_dirty")

        database.execute("UPDATE history SET read_at = NULL WHERE chapter_id = 10")
        database.execute("DELETE FROM history WHERE chapter_id = 11")

        database.rows(
            "SELECT chapter_id, history_cleared_until FROM sync_chapter ORDER BY chapter_id",
        ) shouldContainExactly
            listOf(listOf("10", "5"), listOf("11", "5"))
        dirty() shouldContainExactly listOf("MANGA 1")
    }

    @Test
    fun `tracking changes are stamped and a removed track keeps its stamp`() {
        database.insertManga(1)
        insertTrack()
        val addedAt = database.long("SELECT modified_at FROM sync_track")!!

        database.execute("UPDATE manga_track SET score = score")
        database.long("SELECT modified_at FROM sync_track") shouldBe addedAt
        database.execute("UPDATE manga_track SET score = 9")
        val changedAt = database.long("SELECT modified_at FROM sync_track")!!
        changedAt shouldBeGreaterThan addedAt
        database.execute("DELETE FROM manga_track")

        database.long("SELECT modified_at FROM sync_track")!! shouldBeGreaterThan changedAt
        dirty() shouldContainExactly listOf("MANGA 1")
    }

    @Test
    fun `categories get a sync id and the default one is the same everywhere`() {
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0)")
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (2, 'B', 1, 0)")

        val syncIds = database.rows("SELECT sync_id FROM sync_category ORDER BY category_id").flatten()
        syncIds.first() shouldBe "default"
        syncIds.toSet().size shouldBe 3
        dirty() shouldContainExactly listOf("CATEGORY 1", "CATEGORY 2")
    }

    @Test
    fun `changing and deleting a synced category is tracked`() {
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0)")
        database.insertManga(1)
        database.execute("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 1)")
        database.execute(
            "INSERT INTO sync_remote_version(entity, sync_key, version) SELECT 'CATEGORY', sync_id, 1 FROM sync_category WHERE category_id = 1",
        )
        val syncId = database.string("SELECT sync_id FROM sync_category WHERE category_id = 1")
        val modifiedAt = database.long("SELECT modified_at FROM sync_category WHERE category_id = 1")!!
        val categoriesAt = database.long("SELECT categories_at FROM sync_manga")!!

        database.execute("UPDATE category SET name = 'B' WHERE id = 1")
        database.long("SELECT modified_at FROM sync_category WHERE category_id = 1")!! shouldBeGreaterThan modifiedAt
        database.execute("DELETE FROM category WHERE id = 1")

        tombstones() shouldContainExactly listOf("CATEGORY $syncId")
        database.long("SELECT categories_at FROM sync_manga")!! shouldBeGreaterThan categoriesAt
        dirty() shouldContainExactly listOf("MANGA 1")
    }

    @Test
    fun `extension stores are stamped and leave a tombstone once synced`() {
        insertStore()
        val addedAt = database.long("SELECT modified_at FROM sync_extension_store")!!
        database.execute("UPDATE extension_store SET name = name")
        database.long("SELECT modified_at FROM sync_extension_store") shouldBe addedAt
        database.execute(
            "INSERT INTO sync_remote_version(entity, sync_key, version) VALUES ('EXTENSION_STORE', 'url', 1)",
        )

        database.execute("DELETE FROM extension_store")
        tombstones() shouldContainExactly listOf("EXTENSION_STORE url")
        insertStore()

        tombstones().shouldBeEmpty()
    }

    @Test
    fun `each database gets its own device id`() {
        val deviceId = database.string("SELECT device_id FROM sync_device WHERE id = 0")

        TestDatabase.create().use { it.string("SELECT device_id FROM sync_device WHERE id = 0") shouldNotBe deviceId }
    }

    private fun changeEverything() {
        database.insertManga(1, favoriteAt = 5)
        database.insertManga(2, favoriteAt = 5)
        database.insertChapter(10, mangaId = 1, read = true)
        database.execute("UPDATE manga SET user_favorite_at = 6, user_notes = 'x'")
        database.execute("UPDATE chapter SET user_read = 0, user_bookmark = 1, user_last_page_read = 3")
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0)")
        database.execute("UPDATE category SET name = 'B' WHERE id = 1")
        database.execute("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 1)")
        database.execute("INSERT INTO excluded_scanlator(manga_id, scanlator) VALUES (1, 'x')")
        database.execute("DELETE FROM excluded_scanlator")
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 5, 5)")
        database.execute("UPDATE history SET read_at = 6")
        database.execute("DELETE FROM history")
        insertTrack()
        database.execute("UPDATE manga_track SET score = 9")
        database.execute("DELETE FROM manga_track")
        insertStore()
        database.execute("UPDATE extension_store SET name = 'New'")
        database.execute("INSERT INTO sync_remote_version(entity, sync_key, version) VALUES ('MANGA', '7:/manga/2', 1)")
        database.execute(
            "INSERT INTO sync_remote_version(entity, sync_key, version) VALUES ('EXTENSION_STORE', 'url', 1)",
        )
        database.execute(
            "INSERT INTO sync_remote_version(entity, sync_key, version) SELECT 'CATEGORY', sync_id, 1 FROM sync_category",
        )
        database.execute("DELETE FROM manga WHERE id = 2")
        database.execute("DELETE FROM category WHERE id = 1")
        database.execute("DELETE FROM extension_store")
    }

    private fun insertTrack() = database.execute(
        """
        INSERT INTO manga_track(
            manga_id, tracker_id, remote_id, remote_url, title, last_chapter_read, total_chapters, status, score
        )
        VALUES (1, 2, 3, '', '', 0, 0, 1, 0)
        """,
    )

    private fun insertStore() = database.execute(
        """
        INSERT INTO extension_store(index_url, name, badge_label, signing_key, contact_website, is_legacy)
        VALUES ('url', 'Store', '', '', '', 0)
        """,
    )

    private fun dirty() = database.rows("SELECT entity || ' ' || local_id FROM sync_dirty ORDER BY 1").flatten()

    private fun tombstones() = database.rows("SELECT entity || ' ' || sync_key FROM sync_tombstone").flatten()

    private fun stampedMangaGroups(): Set<String> {
        val groups = listOf("favorite", "categories", "user", "excluded_scanlators")
        val stamps = database.rows("SELECT ${groups.joinToString { "${it}_at" }} FROM sync_manga").single()
        return groups.filterIndexed { index, _ -> stamps[index] != null }.toSet()
    }
}
