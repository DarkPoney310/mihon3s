package tachiyomi.data.sync

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import mihon.sync.CursorStore
import mihon.sync.PushResult
import mihon.sync.SyncConnector
import mihon.sync.SyncCursor
import mihon.sync.SyncEngine
import mihon.sync.SyncMode
import mihon.sync.SyncOutcome
import mihon.sync.SyncPull
import mihon.sync.SyncUsage
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.VersionedRecord
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.DatabaseBindings

/** Runs whole syncs between the databases of two devices. */
class SyncBetweenDevicesTest {

    private val service = InMemoryService()
    private val a = Device()
    private val b = Device()

    @AfterEach
    fun close() {
        a.database.close()
        b.database.close()
    }

    @Test
    fun `libraries from before the sync are merged`() = runTest {
        a.beforeSync {
            insertManga(1, favoriteAt = 5, notes = "note")
            insertChapter(10, mangaId = 1, read = true)
            insertChapter(11, mangaId = 1)
            execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'Action', 0, 0)")
            execute("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 1)")
        }
        b.beforeSync {
            // The same manga and category, with other local IDs
            insertManga(2, favoriteAt = 6)
            execute("UPDATE manga SET remote_url = '/manga/1'")
            insertChapter(11, mangaId = 2, read = true)
            insertManga(3, favoriteAt = 7)
            execute("INSERT INTO category(id, name, `order`, flags) VALUES (4, 'Other', 0, 0), (5, 'action', 1, 0)")
            execute("INSERT INTO manga_category(manga_id, category_id) VALUES (3, 5)")
        }

        a.sync(SyncMode.FirstSync)
        b.sync(SyncMode.FirstSync)
        a.sync()

        listOf(a, b).forEach { device ->
            device.library() shouldContainExactly listOf("/manga/1", "/manga/3")
            device.readChapters() shouldContainExactly listOf("/chapter/10", "/chapter/11")
            device.categories() shouldContainExactly listOf("Action", "Other")
            device.mangaIn("Action").last() shouldBe "/manga/3"
            device.store.pendingRecords(10) shouldBe emptyList()
        }
    }

    @Test
    fun `later changes go both ways`() = runTest {
        a.database.insertManga(1, favoriteAt = 5)
        a.database.insertChapter(10, mangaId = 1)
        a.sync()
        b.sync()
        b.database.insertChapter(10, mangaId = b.database.long("SELECT id FROM manga")!!)

        b.database.execute("UPDATE chapter SET user_read = 1")
        a.database.execute("UPDATE manga SET user_notes = 'from a'")
        a.sync()
        b.sync()
        a.sync()

        a.readChapters() shouldContainExactly listOf("/chapter/10")
        b.database.string("SELECT user_notes FROM manga") shouldBe "from a"
        a.sync()
        a.sync() shouldBe SyncOutcome.Success(pushed = 0, pulled = 0)
    }

    @Test
    fun `a manga deleted on one device leaves the library of the other`() = runTest {
        a.database.insertManga(1, favoriteAt = 5)
        a.sync()
        b.sync()

        a.database.execute("DELETE FROM manga")
        a.sync()
        b.sync()
        a.sync()

        b.database.string("SELECT user_favorite_at FROM manga").shouldBeNull()
        a.library() shouldBe emptyList()
    }

    @Test
    fun `replacing a device drops its data only there`() = runTest {
        a.database.insertManga(1, favoriteAt = 5)
        a.sync()
        b.database.insertManga(2, favoriteAt = 5)
        b.database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'Mine', 0, 0)")

        b.sync(SyncMode.ReplaceLocal)
        a.sync()

        b.library() shouldContainExactly listOf("/manga/1")
        b.categories() shouldBe emptyList()
        a.library() shouldContainExactly listOf("/manga/1")
    }

    @Test
    fun `history left out of the service stays on both devices`() = runTest {
        a.database.insertManga(1, favoriteAt = 5)
        a.database.insertChapter(10, mangaId = 1, read = true)
        a.database.insertChapter(11, mangaId = 1, read = true)
        a.database.execute(
            "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 100, 1), (1, 11, 200, 1)",
        )
        a.sync()
        b.sync()

        a.store.markHistoryPending(from = 0, until = 150)
        a.sync(historySince = 150)
        b.database.execute("UPDATE manga SET user_notes = 'b'")
        b.sync(historySince = 150)
        a.sync(historySince = 150)
        val c = Device()
        c.sync()

        a.historyTimes() shouldContainExactly listOf("100", "200")
        b.historyTimes() shouldContainExactly listOf("100", "200")
        c.historyTimes() shouldContainExactly listOf("200")
        c.readChapters() shouldContainExactly listOf("/chapter/10", "/chapter/11")
        c.database.close()
    }

    private inner class Device {
        val database = TestDatabase.create()
        val store = SyncLocalStoreImpl(DatabaseBindings.providesDatabase(database.driver))
        private val cursor = InMemoryCursor()

        @IgnorableReturnValue
        suspend fun sync(mode: SyncMode = SyncMode.Normal, historySince: Long = 0): SyncOutcome =
            SyncEngine(store, service, cursor, historySince).sync(mode)

        fun historyTimes() = database.rows("SELECT read_at FROM history ORDER BY read_at").flatten()

        fun beforeSync(fill: TestDatabase.() -> Unit) {
            database.execute("UPDATE sync_state SET applying = 1")
            database.fill()
            database.execute("UPDATE sync_state SET applying = 0")
        }

        fun library() = database
            .rows("SELECT remote_url FROM manga WHERE user_favorite_at IS NOT NULL ORDER BY remote_url")
            .flatten()

        fun readChapters() =
            database.rows("SELECT remote_url FROM chapter WHERE user_read = 1 ORDER BY remote_url").flatten()

        fun categories() = database.rows("SELECT name FROM category WHERE id > 0 ORDER BY lower(name)").flatten()

        fun mangaIn(category: String) = database.rows(
            """
            SELECT M.remote_url
            FROM manga M
            JOIN manga_category MC ON MC.manga_id = M.id
            JOIN category C ON C.id = MC.category_id
            WHERE C.name = '$category'
            ORDER BY M.remote_url
            """,
        ).flatten()
    }

    private class InMemoryCursor : CursorStore {
        private var cursor: SyncCursor? = null

        override suspend fun get() = cursor

        override suspend fun set(cursor: SyncCursor?) {
            this.cursor = cursor
        }
    }

    private class InMemoryService : SyncConnector {
        private val records = mutableMapOf<RecordId, RemoteRecord>()
        private var lastVersion = 0L

        override suspend fun push(records: List<VersionedRecord>): PushResult {
            val (accepted, refused) = records.partition { (record, expectedVersion) ->
                val current = this.records[record.id]
                current == null || current.version == expectedVersion
            }
            val written = accepted.associate { it.record.id to ++lastVersion }
            accepted.forEach { this.records[it.record.id] = RemoteRecord(it.record, written.getValue(it.record.id)) }
            return PushResult(written, conflicts = refused.map { it.record.id }.toSet())
        }

        override suspend fun pull(cursor: SyncCursor?): SyncPull {
            val seen = cursor?.value?.toLong() ?: 0
            val unseen = records.values.filter { it.version > seen }.sortedBy { it.version }
            return SyncPull(unseen, SyncCursor(lastVersion.toString()), hasMore = false)
        }

        override suspend fun purge(records: Map<RecordId, Long>, deletedBefore: Long) {
            records.keys.forEach { this.records -= it }
        }

        override fun remoteChanges() = emptyFlow<Unit>()

        override suspend fun usage() = SyncUsage(usedBytes = 0, limitBytes = null)
    }
}
