package tachiyomi.data.sync

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mihon.sync.PushedRecord
import mihon.sync.codec.SyncCodec
import mihon.sync.merge.MergedRecord
import mihon.sync.merge.SyncMerge
import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.MangaUserFields
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.TrackSyncState
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.DatabaseBindings

class SyncLocalStoreImplTest {

    private val database = TestDatabase.create()
    private val store = SyncLocalStoreImpl(DatabaseBindings.providesDatabase(database.driver), FakeDeviceState())

    @AfterEach
    fun close() = database.close()

    @Test
    fun `dirty manga encodes chapters with user state only`() = runTest {
        database.insertManga(1, favoriteAt = 5, notes = "note")
        database.insertChapter(10, mangaId = 1, read = true)
        database.insertChapter(11, mangaId = 1)
        database.insertChapter(12, mangaId = 1)
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 12, 7, 8)")

        val manga = pendingManga().single()

        manga.url shouldBe "/manga/1"
        manga.title shouldBe "Manga 1"
        manga.favoriteAt.value shouldBe 5
        manga.user.value.notes shouldBe "note"
        manga.chapters.keys shouldBe setOf("/chapter/10", "/chapter/12")
        manga.chapters.getValue("/chapter/10").read?.value shouldBe true
        manga.chapters.getValue("/chapter/10").bookmark.shouldBeNull()
        manga.chapters.getValue("/chapter/12").history shouldBe HistorySyncState(readAt = 7, readDurationMs = 8)
    }

    @Test
    fun `state from before the sync is encoded with the oldest stamps`() = runTest {
        database.execute("UPDATE sync_state SET applying = 1")
        database.insertManga(1, favoriteAt = 5, notes = "note")
        database.insertManga(2)
        database.insertChapter(10, mangaId = 1, read = true)
        insertTrack()
        database.execute("UPDATE sync_state SET applying = 0")

        store.forgetRemote()
        val manga = pendingManga().single()

        manga.favoriteAt shouldBe Stamped(5L, Stamp(5, deviceId()))
        manga.user.at.millis shouldBe 1
        manga.categories.at.millis shouldBe 0
        manga.chapters.getValue("/chapter/10").read shouldBe Stamped(true, Stamp(0, deviceId()))
        manga.tracks.getValue(2).at.millis shouldBe 0
    }

    @Test
    fun `everything is pending with categories first once the remote is forgotten`() = runTest {
        apply(categoryRecord("cat", Stamped(CategorySyncState("A", 0, 0), Stamp(50, "b"))), remoteManga())
        database.insertManga(20)
        store.pendingRecords(10).shouldBeEmpty()

        store.forgetRemote()

        val pending = store.pendingRecords(10).map { it.versioned }
        pending.take(2).map { it.record.id.key }.toSet() shouldBe setOf("default", "cat")
        pending.drop(2).map { it.record.id.key } shouldContainExactly listOf("99:/new")
        pending.mapNotNull { it.expectedVersion }.shouldBeEmpty()
    }

    @Test
    fun `apply creates manga without installed source`() = runTest {
        apply(remoteManga(chapters = mapOf("/chapter/1" to readChapter())))

        database.rows("SELECT source_id, remote_url, remote_title, user_favorite_at, state_initialized FROM manga")
            .single() shouldBe listOf("99", "/new", "New", "1000", "0")
        database.rows("SELECT name, language FROM source WHERE id = 99").single() shouldBe listOf("Source", "fr")
        database.rows("SELECT remote_url, remote_name, remote_number, user_read FROM chapter").single() shouldBe
            listOf("/chapter/1", "Chapter 1", "1", "1")
        database.rows("SELECT read_at, read_duration FROM history").single() shouldBe listOf("900", "60")
    }

    @Test
    fun `created chapters don't show up as updates`() = runTest {
        apply(remoteManga(chapters = mapOf("/chapter/1" to readChapter())))

        database.rows("SELECT * FROM updatesView").shouldBeEmpty()
    }

    @Test
    fun `applied state is read back as it was`() = runTest {
        val category = Stamped(CategorySyncState("A", order = 0, flags = 4), Stamp(50, "b"))
        val manga = remoteManga(
            chapters = mapOf(
                "/chapter/1" to readChapter(),
                "/chapter/2" to ChapterSyncState(
                    name = "Chapter 2",
                    number = null,
                    order = 3,
                    read = Stamped(false, Stamp(60, "c")),
                    bookmark = Stamped(true, Stamp(61, "b")),
                    lastPageRead = Stamped(4, Stamp(62, "c")),
                    history = null,
                    historyClearedUntil = 40,
                ),
            ),
            categories = setOf("cat"),
        )
        apply(categoryRecord("cat", category), manga)

        store.forgetRemote()
        pendingManga().single() shouldBe SyncCodec.decodeManga(manga.payload)
    }

    @Test
    fun `apply does not dirty what it writes`() = runTest {
        apply(
            categoryRecord("cat", Stamped(CategorySyncState("A", 0, 0), Stamp(50, "b"))),
            remoteManga(chapters = mapOf("/chapter/1" to readChapter()), categories = setOf("cat")),
        )

        store.pendingRecords(10).shouldBeEmpty()
        database.string("SELECT applying FROM sync_state") shouldBe "0"
    }

    @Test
    fun `apply keeps local changes the remote doesn't have`() = runTest {
        apply(remoteManga(chapters = mapOf("/chapter/1" to readChapter())))
        val mangaId = database.long("SELECT id FROM manga")!!
        database.insertChapter(20, mangaId, read = true)

        apply(remoteManga(chapters = mapOf("/chapter/2" to readChapter("Chapter 2"))))

        database.rows(
            "SELECT remote_url FROM chapter WHERE user_read = 1 ORDER BY remote_url",
        ).flatten() shouldContainExactly
            listOf("/chapter/1", "/chapter/2", "/chapter/20")
        pendingManga().single().chapters.keys shouldBe setOf("/chapter/1", "/chapter/2", "/chapter/20")
    }

    @Test
    fun `local changes are stamped after what was applied`() = runTest {
        val future = System.currentTimeMillis() + 1_000_000
        apply(
            remoteManga(
                chapters = mapOf("/chapter/1" to readChapter().copy(read = Stamped(true, Stamp(future, "b")))),
            ),
        )

        database.execute("UPDATE chapter SET user_read = 0")

        pendingManga().single().chapters.values.single().read shouldBe Stamped(false, Stamp(future + 1, deviceId()))
    }

    @Test
    fun `a failed apply changes nothing and tracks changes again`() = runTest {
        runCatching {
            store.apply(listOf(RemoteRecord(remoteManga(), 1), RemoteRecord(remoteManga(), 1))) { local, remote ->
                check(local == null)
                SyncMerge.record(local, remote)
            }
        }.isFailure shouldBe true

        database.rows("SELECT * FROM manga").shouldBeEmpty()
        database.string("SELECT applying FROM sync_state") shouldBe "0"
    }

    @Test
    fun `apply merges category by name and adopts remote sync id`() = runTest {
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'action', 0, 0)")

        apply(categoryRecord("cat", Stamped(CategorySyncState("Action", 0, 4), Stamp(Long.MAX_VALUE / 8, "b"))))

        database.rows(
            "SELECT C.id, C.name, C.flags, S.sync_id FROM category C JOIN sync_category S ON S.category_id = C.id WHERE C.id > 0",
        )
            .single() shouldBe listOf("1", "Action", "4", "cat")
    }

    @Test
    fun `a category already synced isn't merged with another of the same name`() = runTest {
        apply(categoryRecord("one", Stamped(CategorySyncState("Action", 0, 0), Stamp(1, "b"))))
        apply(categoryRecord("two", Stamped(CategorySyncState("Action", 0, 0), Stamp(2, "b"))))

        categoriesInOrder() shouldContainExactly listOf("one", "two")
    }

    @Test
    fun `categories take the remote order`() = runTest {
        fun order(one: Long, two: Long, at: Long) = arrayOf(
            categoryRecord("one", Stamped(CategorySyncState("1", one, 0), Stamp(at, "b"))),
            categoryRecord("two", Stamped(CategorySyncState("2", two, 0), Stamp(at, "b"))),
        )
        apply(*order(one = 0, two = 1, at = 1))
        categoriesInOrder() shouldContainExactly listOf("one", "two")

        apply(*order(one = 1, two = 0, at = 2))

        categoriesInOrder() shouldContainExactly listOf("two", "one")
        database.rows("SELECT id, `order` FROM category WHERE id = 0").single() shouldBe listOf("0", "-1")
    }

    @Test
    fun `apply with tombstone removes manga from library but keeps history`() = runTest {
        apply(remoteManga(chapters = mapOf("/chapter/1" to readChapter())))
        val id = remoteManga().id

        apply(SyncRecord(id, ByteArray(0), Stamp(5_000, "b")))

        database.string("SELECT user_favorite_at FROM manga").shouldBeNull()
        database.rows("SELECT * FROM history").size shouldBe 1
        store.pendingRecords(10).shouldBeEmpty()
    }

    @Test
    fun `apply with tombstone deletes the category but not its manga`() = runTest {
        apply(
            categoryRecord("cat", Stamped(CategorySyncState("A", 0, 0), Stamp(50, "b"))),
            remoteManga(categories = setOf("cat")),
        )

        apply(SyncRecord(RecordId(SyncEntity.CATEGORY, "cat"), ByteArray(0), Stamp(60, "b")))

        categoriesInOrder().shouldBeEmpty()
        database.string("SELECT user_favorite_at FROM manga").shouldNotBeNull()
    }

    @Test
    fun `a manga deleted here is pending until it is pushed`() = runTest {
        database.insertManga(1, favoriteAt = 5)
        store.markPushed(store.pendingRecords(10).map { PushedRecord(it, version = 4) })
        store.pendingRecords(10).shouldBeEmpty()
        database.execute("DELETE FROM manga")

        val pending = store.pendingRecords(10).single()
        pending.versioned.record.id shouldBe RecordId(SyncEntity.MANGA, "7:/manga/1")
        pending.versioned.record.deletedAt?.deviceId shouldBe deviceId()
        pending.versioned.expectedVersion shouldBe 4

        store.markPushed(listOf(PushedRecord(pending, version = 5)))
        store.pendingRecords(10).shouldBeEmpty()
    }

    @Test
    fun `merge sees a local deletion and can bring the manga back`() = runTest {
        apply(remoteManga())
        database.execute("DELETE FROM manga")
        var local: SyncRecord? = null

        store.apply(listOf(RemoteRecord(remoteManga(), 2))) { found, remote ->
            local = found
            MergedRecord(toApply = remote, toPush = false)
        }

        local?.deletedAt.shouldNotBeNull()
        database.rows("SELECT * FROM manga").size shouldBe 1
        store.pendingRecords(10).shouldBeEmpty()
    }

    @Test
    fun `a deletion newer than the remote stays pending`() = runTest {
        apply(remoteManga())
        database.execute("DELETE FROM manga")

        apply(remoteManga())

        database.rows("SELECT * FROM manga").shouldBeEmpty()
        store.pendingRecords(10).single().versioned.record.deletedAt.shouldNotBeNull()
    }

    @Test
    fun `a change the service already has is no longer pending`() = runTest {
        database.insertManga(1, favoriteAt = 5)
        val pushed = store.pendingRecords(10).map { it.versioned.record }

        apply(*pushed.toTypedArray())

        store.pendingRecords(10).shouldBeEmpty()
    }

    @Test
    fun `what the service lost becomes pending again`() = runTest {
        val read = remoteManga(chapters = mapOf("/chapter/1" to readChapter()))
        val category = Stamped(CategorySyncState("New", 0, 0), Stamp(60, "b"))
        apply(categoryRecord("cat", category), read)
        store.pendingRecords(10).shouldBeEmpty()

        apply(categoryRecord("cat", Stamped(CategorySyncState("Old", 0, 0), Stamp(50, "b"))), remoteManga())

        store.pendingRecords(10).map { it.versioned.record.id.key } shouldContainExactly listOf("cat", "99:/new")
        pendingManga().single().chapters.keys shouldBe setOf("/chapter/1")
    }

    @Test
    fun `a change made while pushing stays pending`() = runTest {
        database.insertManga(1, favoriteAt = 5)
        val pending = store.pendingRecords(10)
        database.execute("UPDATE manga SET user_notes = 'later'")

        store.markPushed(pending.map { PushedRecord(it, version = 1) })

        val left = store.pendingRecords(10).single().versioned
        SyncCodec.decodeManga(left.record.payload).user.value.notes shouldBe "later"
        left.expectedVersion shouldBe 1
    }

    @Test
    fun `removed tracks and cleared history are synced both ways`() = runTest {
        val track = TrackSyncState(3, "", null, "T", 1.0, 0, 1, 0.0, null, null, false)
        apply(
            remoteManga(
                chapters = mapOf("/chapter/1" to readChapter()),
                tracks = mapOf(2L to Stamped(track, Stamp(1, "b")), 3L to Stamped(track, Stamp(1, "b"))),
            ),
        )
        database.execute("DELETE FROM manga_track WHERE tracker_id = 2")
        database.execute("DELETE FROM history")

        val pushed = pendingManga().single()
        pushed.tracks.mapValues { it.value.value } shouldContainExactly mapOf(2L to null, 3L to track)
        pushed.chapters.values.single().historyClearedUntil shouldBe 900

        TestDatabase.create().use { other ->
            val otherStore = SyncLocalStoreImpl(DatabaseBindings.providesDatabase(other.driver), FakeDeviceState())
            listOf(remoteManga(mapOf("/chapter/1" to readChapter())), record(pushed)).forEach {
                otherStore.apply(listOf(RemoteRecord(it, version = 1))) { local, remote ->
                    SyncMerge.record(local, remote)
                }
            }

            other.rows("SELECT tracker_id FROM manga_track").flatten() shouldContainExactly listOf("3")
            other.rows("SELECT * FROM history").shouldBeEmpty()
        }
    }

    @Test
    fun `clearUserState keeps the device id and syncs nothing`() = runTest {
        val deviceId = deviceId()
        database.insertManga(1, favoriteAt = 5, notes = "note")
        database.insertChapter(10, mangaId = 1, read = true)
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (1, 10, 7, 8)")
        database.execute("INSERT INTO category(id, name, `order`, flags) VALUES (1, 'A', 0, 0)")
        database.execute("INSERT INTO manga_category(manga_id, category_id) VALUES (1, 1)")
        insertTrack()

        store.clearUserState()

        deviceId() shouldBe deviceId
        store.pendingRecords(10).shouldBeEmpty()
        store.forgetRemote()
        store.pendingRecords(10).map { it.versioned.record.id.key } shouldContainExactly listOf("default")
        database.rows("SELECT user_favorite_at, user_notes FROM manga").single() shouldBe listOf(null, "")
        database.long("SELECT sum(user_read) FROM chapter") shouldBe 0
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `local changes are told, but not those received or pushed`() = runTest(UnconfinedTestDispatcher()) {
        val queries = DatabaseBindings.providesDatabase(database.driver)
        database.insertManga(1, favoriteAt = 5)
        var changes = 0
        val job = launch { store.localChanges().collect { changes++ } }
        // What was pending already
        changes shouldBe 1

        queries.categoryQueries.updateName(name = "Other", id = 0)
        changes shouldBe 2

        store.markPushed(store.pendingRecords(10).map { PushedRecord(it, version = 1) })
        apply(remoteManga())
        changes shouldBe 2

        queries.categoryQueries.updateName(name = "Another", id = 0)
        changes shouldBe 3
        job.cancel()
    }

    @Test
    fun `history in a time makes its manga pending`() = runTest {
        (1L..3L).forEach { id ->
            database.insertManga(id, favoriteAt = 5)
            database.insertChapter(id * 10, mangaId = id, read = true)
            database.execute(
                "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES ($id, ${id * 10}, ${id * 100}, 1)",
            )
        }
        store.markPushed(store.pendingRecords(10).map { PushedRecord(it, version = 1) })

        store.markHistoryPending(from = 200, until = 300)

        pendingManga().map { it.url } shouldContainExactly listOf("/manga/2")
    }

    @Test
    fun `purge never removes library or read chapters`() = runTest {
        // Each of them but the first is kept for a reason
        (1L..7L).forEach { database.insertManga(it, favoriteAt = 5) }
        database.insertChapter(30, mangaId = 3, read = true)
        database.insertChapter(40, mangaId = 4)
        database.execute("INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (4, 40, 7, 8)")
        database.execute("UPDATE manga SET user_favorite_at = NULL WHERE id != 2")
        database.execute("UPDATE manga SET user_notes = 'note' WHERE id = 5")
        store.markPushed(store.pendingRecords(10).map { PushedRecord(it, version = 4) })
        database.execute("UPDATE manga SET user_reader_flags = 1 WHERE id = 6")
        database.execute("DELETE FROM sync_remote_version WHERE sync_key = '7:/manga/7'")
        val id = RecordId(SyncEntity.MANGA, "7:/manga/1")

        store.abandonedRecords(changedBefore = Long.MAX_VALUE) shouldContainExactly mapOf(id to 4L)
        store.abandonedRecords(changedBefore = 1_000).keys.shouldBeEmpty()

        store.markPurged(setOf(id))
        store.abandonedRecords(changedBefore = Long.MAX_VALUE).keys.shouldBeEmpty()
        database.rows("SELECT * FROM manga").size shouldBe 7
    }

    private suspend fun apply(vararg records: SyncRecord) =
        store.apply(records.map { RemoteRecord(it, version = 1) }) { local, remote -> SyncMerge.record(local, remote) }

    private suspend fun pendingManga(): List<MangaSyncState> = store.pendingRecords(10)
        .map { it.versioned.record }
        .filter { it.id.entity == SyncEntity.MANGA }
        .map { SyncCodec.decodeManga(it.payload) }

    private fun record(manga: MangaSyncState) = SyncRecord(
        RecordId(SyncEntity.MANGA, SyncCodec.mangaKey(manga.sourceId, manga.url)),
        SyncCodec.encode(manga),
        deletedAt = null,
    )

    private fun categoryRecord(syncId: String, category: Stamped<CategorySyncState>) =
        SyncRecord(RecordId(SyncEntity.CATEGORY, syncId), SyncCodec.encodeCategory(category), deletedAt = null)

    private fun remoteManga(
        chapters: Map<String, ChapterSyncState> = emptyMap(),
        categories: Set<String> = emptySet(),
        tracks: Map<Long, Stamped<TrackSyncState?>> = emptyMap(),
    ) = record(
        MangaSyncState(
            sourceId = 99,
            url = "/new",
            title = "New",
            cover = "cover",
            author = "Author",
            sourceName = "Source",
            sourceLang = "fr",
            favoriteAt = Stamped(1_000, Stamp(1_000, "b")),
            categories = Stamped(categories, Stamp(1_001, "c")),
            user = Stamped(MangaUserFields(notes = "n", readerFlags = 1, chapterFlags = 2), Stamp(1_002, "b")),
            excludedScanlators = Stamped(setOf("x"), Stamp(1_003, "b")),
            tracks = tracks,
            chapters = chapters,
        ),
    )

    private fun readChapter(name: String = "Chapter 1") = ChapterSyncState(
        name = name,
        number = "1",
        order = 2,
        read = Stamped(true, Stamp(950, "b")),
        bookmark = null,
        lastPageRead = null,
        history = HistorySyncState(readAt = 900, readDurationMs = 60),
    )

    private fun insertTrack() = database.execute(
        """
        INSERT INTO manga_track(
            manga_id, tracker_id, remote_id, remote_url, title, last_chapter_read, total_chapters, status, score
        )
        VALUES (1, 2, 3, '', '', 0, 0, 1, 0)
        """,
    )

    private fun deviceId() = database.string("SELECT device_id FROM sync_device WHERE id = 0")!!

    private fun categoriesInOrder() = database.rows(
        "SELECT sync_id FROM sync_category S JOIN category C ON C.id = S.category_id WHERE C.id > 0 ORDER BY C.`order`",
    ).flatten()
}
