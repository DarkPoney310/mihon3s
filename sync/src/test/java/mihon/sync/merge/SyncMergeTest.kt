package mihon.sync.merge

import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import mihon.sync.codec.SyncCodec
import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.MangaUserFields
import mihon.sync.model.PreferencesSyncState
import mihon.sync.model.RecordId
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.TrackSyncState
import org.junit.jupiter.api.Test
import kotlin.random.Random

class SyncMergeTest {

    @Test
    fun `each group of fields keeps its latest change`() {
        val local = manga().copy(
            favoriteAt = Stamped(null, Stamp(5, "a")),
            categories = Stamped(setOf("old"), Stamp(1, "a")),
        )
        val remote = manga().copy(
            favoriteAt = Stamped(1, Stamp(1, "b")),
            categories = Stamped(setOf("new"), Stamp(5, "b")),
        )

        val merged = SyncMerge.manga(local, remote)

        merged.favoriteAt shouldBe local.favoriteAt
        merged.categories shouldBe remote.categories
    }

    @Test
    fun `sets are replaced as a whole`() {
        val local = manga().copy(excludedScanlators = Stamped(setOf("x", "y"), Stamp(1, "a")))
        val remote = manga().copy(excludedScanlators = Stamped(setOf("z"), Stamp(2, "b")))

        SyncMerge.manga(local, remote).excludedScanlators.value shouldBe setOf("z")
    }

    @Test
    fun `read on one device and unread older on other stays read`() {
        val local = chapter(read = Stamped(false, Stamp(1, "a")))
        val remote = chapter(read = Stamped(true, Stamp(2, "b")))

        mergeChapter(local, remote).read shouldBe remote.read
    }

    @Test
    fun `explicit unread newer than read wins`() {
        val local = chapter(read = Stamped(false, Stamp(3, "a")))
        val remote = chapter(read = Stamped(true, Stamp(2, "b")))

        mergeChapter(local, remote).read shouldBe local.read
    }

    @Test
    fun `clock far behind does not lose remote reads`() {
        val threeDays = 3 * 24 * 60 * 60 * 1_000L
        val read = chapter(read = Stamped(true, Stamp(threeDays + 1_000, "a")))
        val lateClock = chapter(read = Stamped(false, Stamp(1_000, "b")))

        mergeChapter(read, lateClock).read shouldBe read.read
        mergeChapter(lateClock, read).read shouldBe read.read
    }

    @Test
    fun `a chapter never touched on one side takes the other side`() {
        val remote = chapter(bookmark = Stamped(true, Stamp(1, "b")))

        mergeChapter(chapter(), remote).bookmark shouldBe remote.bookmark
    }

    @Test
    fun `last page is reset when merged chapter is read`() {
        val local = chapter(lastPageRead = Stamped(12, Stamp(5, "a")))
        val remote = chapter(read = Stamped(true, Stamp(2, "b")))

        mergeChapter(local, remote).lastPageRead shouldBe Stamped(0, Stamp(5, "a"))
    }

    @Test
    fun `latest last page wins when merged chapter is not read`() {
        val local = chapter(lastPageRead = Stamped(12, Stamp(5, "a")))
        val remote = chapter(lastPageRead = Stamped(20, Stamp(4, "b")))

        mergeChapter(local, remote).lastPageRead shouldBe local.lastPageRead
    }

    @Test
    fun `a page reset by an earlier merge stays reset on both sides`() {
        val reset = chapter(lastPageRead = Stamped(0, Stamp(5, "a")))
        val notReset = chapter(lastPageRead = Stamped(12, Stamp(5, "a")))

        mergeChapter(reset, notReset).lastPageRead shouldBe reset.lastPageRead
        mergeChapter(notReset, reset).lastPageRead shouldBe reset.lastPageRead
    }

    @Test
    fun `history keeps latest readAt and max duration`() {
        val local = chapter(history = HistorySyncState(readAt = 10, readDurationMs = 500))
        val remote = chapter(history = HistorySyncState(readAt = 20, readDurationMs = 100))

        mergeChapter(local, remote).history shouldBe HistorySyncState(readAt = 20, readDurationMs = 500)
    }

    @Test
    fun `track keeps max lastChapterRead`() {
        val local = manga().copy(
            tracks = mapOf(1L to Stamped(track(status = 1, lastChapterRead = 30.0), Stamp(1, "a"))),
        )
        val remote = manga().copy(
            tracks = mapOf(1L to Stamped(track(status = 2, lastChapterRead = 12.0), Stamp(2, "b"))),
        )

        SyncMerge.manga(local, remote).tracks shouldBe
            mapOf(1L to Stamped(track(status = 2, lastChapterRead = 30.0), Stamp(2, "b")))
    }

    @Test
    fun `cleared history stays cleared and later reading is kept`() {
        val cleared = chapter(historyClearedUntil = 20)

        mergeChapter(cleared, chapter(history = HistorySyncState(readAt = 20, readDurationMs = 1))).history shouldBe
            null
        mergeChapter(cleared, chapter(history = HistorySyncState(readAt = 21, readDurationMs = 1))).history shouldBe
            HistorySyncState(readAt = 21, readDurationMs = 1)
    }

    @Test
    fun `a removed track stays removed until it is linked again`() {
        val removed = manga().copy(tracks = mapOf(1L to Stamped(null, Stamp(2, "a"))))
        val older = manga().copy(tracks = mapOf(1L to Stamped(track(), Stamp(1, "b"))))
        val newer = manga().copy(tracks = mapOf(1L to Stamped(track(), Stamp(3, "b"))))

        SyncMerge.manga(removed, older).tracks shouldBe removed.tracks
        SyncMerge.manga(removed, newer).tracks shouldBe newer.tracks
    }

    @Test
    fun `chapters and tracks known only on one side are kept`() {
        val local = manga().copy(
            chapters = mapOf("/1" to chapter(read = Stamped(true, Stamp(1, "a")))),
            tracks = mapOf(1L to Stamped(track(), Stamp(1, "a"))),
        )
        val remote = manga().copy(
            chapters = mapOf("/2" to chapter(bookmark = Stamped(true, Stamp(1, "b")))),
            tracks = mapOf(2L to Stamped(track(), Stamp(1, "b"))),
        )

        val merged = SyncMerge.manga(local, remote)

        merged.chapters shouldBe local.chapters + remote.chapters
        merged.tracks shouldBe local.tracks + remote.tracks
    }

    @Test
    fun `a manga known only on one side is kept`() {
        val manga = manga().copy(chapters = mapOf("/1" to chapter(read = Stamped(true, Stamp(1, "a")))))

        SyncMerge.manga(manga, null) shouldBe manga
        SyncMerge.manga(null, manga) shouldBe manga
    }

    @Test
    fun `display fields come from the latest favorite change`() {
        val local = manga().copy(title = "Old", favoriteAt = Stamped(1, Stamp(1, "a")))
        val remote = manga().copy(title = "New", favoriteAt = Stamped(1, Stamp(2, "b")))

        SyncMerge.manga(local, remote).title shouldBe "New"
        SyncMerge.manga(remote, local).title shouldBe "New"
    }

    @Test
    fun `equal stamps resolve to smaller device id on both sides`() {
        val a = manga().copy(categories = Stamped(setOf("a"), Stamp(1, "a")))
        val b = manga().copy(categories = Stamped(setOf("b"), Stamp(1, "b")))

        SyncMerge.manga(a, b).categories shouldBe a.categories
        SyncMerge.manga(b, a).categories shouldBe a.categories
    }

    @Test
    fun `category keeps its latest change`() {
        val local = Stamped(CategorySyncState(name = "Old", order = 1, flags = 0), Stamp(1, "a"))
        val remote = Stamped(CategorySyncState(name = "New", order = 2, flags = 0), Stamp(2, "b"))

        SyncMerge.category(local, remote) shouldBe remote
        SyncMerge.category(local, null) shouldBe local
        SyncMerge.category(null, remote) shouldBe remote
    }

    @Test
    fun `preferences merge key by key`() {
        val local = PreferencesSyncState(
            mapOf("theme" to Stamped("dark", Stamp(2, "a")), "columns" to Stamped("3", Stamp(1, "a"))),
        )
        val remote = PreferencesSyncState(
            mapOf("theme" to Stamped("light", Stamp(1, "b")), "language" to Stamped("fr", Stamp(1, "b"))),
        )

        SyncMerge.preferences(local, remote).values.mapValues { it.value.value } shouldBe
            mapOf("theme" to "dark", "columns" to "3", "language" to "fr")
        SyncMerge.preferences(null, remote) shouldBe remote
    }

    @Test
    fun `merge is commutative and idempotent`() {
        repeat(200) { seed ->
            val random = Random(seed)
            val a = randomManga(random)
            val b = randomManga(random)

            withClue("seed $seed") {
                val merged = SyncMerge.manga(a, b)
                SyncMerge.manga(b, a) shouldBe merged
                SyncMerge.manga(a, merged) shouldBe merged
                SyncMerge.manga(b, merged) shouldBe merged
            }
        }
    }

    @Test
    fun `a record unknown here is applied as it is`() {
        val remote = record(manga())

        SyncMerge.record(null, remote) shouldBe MergedRecord(toApply = remote, toPush = false)
    }

    @Test
    fun `a record with the same user state changes nothing`() {
        val local = manga().copy(title = "Refreshed", chapters = mapOf("/1" to chapter().copy(order = 5)))
        val remote = manga().copy(chapters = mapOf("/1" to chapter()))

        SyncMerge.record(record(local), record(remote)) shouldBe MergedRecord(toApply = null, toPush = false)
    }

    @Test
    fun `a record is pushed only when the service lacks something`() {
        val base = manga()
        val changed = base.copy(categories = Stamped(setOf("new"), Stamp(5, "a")))

        SyncMerge.record(record(changed), record(base)) shouldBe MergedRecord(toApply = null, toPush = true)

        val (toApply, toPush) = SyncMerge.record(record(base), record(changed))
        SyncCodec.decodeManga(toApply!!.payload) shouldBe changed
        toPush shouldBe false
    }

    @Test
    fun `resetting the page of a read chapter isn't pushed`() {
        val remote = manga().copy(
            chapters = mapOf(
                "/1" to chapter(read = Stamped(true, Stamp(1, "b")), lastPageRead = Stamped(3, Stamp(2, "b"))),
            ),
        )

        val (toApply, toPush) = SyncMerge.record(record(manga()), record(remote))

        SyncCodec.decodeManga(toApply!!.payload).chapters.getValue("/1").lastPageRead?.value shouldBe 0
        toPush shouldBe false
    }

    @Test
    fun `the latest of a deletion and a change wins`() {
        val change = record(manga().copy(categories = Stamped(emptySet(), Stamp(5, "a"))))
        val older = change.copyDeleted(Stamp(4, "b"))
        val newer = change.copyDeleted(Stamp(6, "b"))
        val same = change.copyDeleted(Stamp(5, "a"))

        SyncMerge.record(change, older) shouldBe MergedRecord(toApply = null, toPush = true)
        SyncMerge.record(older, change) shouldBe MergedRecord(toApply = change, toPush = false)
        SyncMerge.record(change, newer) shouldBe MergedRecord(toApply = newer, toPush = false)
        SyncMerge.record(newer, change) shouldBe MergedRecord(toApply = null, toPush = true)
        // Both sides have to settle a tie the same way
        SyncMerge.record(change, same) shouldBe MergedRecord(toApply = same, toPush = false)
        SyncMerge.record(same, change) shouldBe MergedRecord(toApply = null, toPush = true)
        SyncMerge.record(older, newer) shouldBe MergedRecord(toApply = newer, toPush = false)
    }

    @Test
    fun `category records are merged too`() {
        fun category(name: String, at: Stamp) = SyncRecord(
            id = RecordId(SyncEntity.CATEGORY, "one"),
            payload = SyncCodec.encodeCategory(Stamped(CategorySyncState(name, order = 0, flags = 0), at)),
            deletedAt = null,
        )
        val old = category("Old", Stamp(1, "a"))
        val new = category("New", Stamp(2, "b"))

        SyncMerge.record(old, new) shouldBe MergedRecord(toApply = new, toPush = false)
        SyncMerge.record(new, old) shouldBe MergedRecord(toApply = null, toPush = true)
        SyncMerge.record(new, new).toApply.shouldBeNull()
        SyncMerge.record(new.copyDeleted(Stamp(1, "b")), new) shouldBe MergedRecord(toApply = new, toPush = false)
    }

    @Test
    fun `settings records are merged too`() {
        fun record(vararg values: Pair<String, Stamped<String>>) = SyncRecord(
            id = RecordId(SyncEntity.PREFERENCES, "app"),
            payload = SyncCodec.encode(PreferencesSyncState(mapOf(*values))),
            deletedAt = null,
        )
        val local = record("theme" to Stamped("dark", Stamp(2, "a")), "old" to Stamped("1", Stamp(1, "a")))
        val remote = record("old" to Stamped("2", Stamp(2, "b")))

        val (toApply, toPush) = SyncMerge.record(local, remote)

        SyncCodec.decodePreferences(toApply!!.payload).values.mapValues { it.value.value } shouldBe
            mapOf("theme" to "dark", "old" to "2")
        toPush shouldBe true
        SyncMerge.record(toApply, toApply) shouldBe MergedRecord(toApply = null, toPush = false)
    }

    private fun record(manga: MangaSyncState) =
        SyncRecord(RecordId(SyncEntity.MANGA, "1:/manga"), SyncCodec.encode(manga), deletedAt = null)

    private fun SyncRecord.copyDeleted(at: Stamp) = SyncRecord(id, payload = ByteArray(0), deletedAt = at)

    private fun mergeChapter(local: ChapterSyncState, remote: ChapterSyncState): ChapterSyncState =
        SyncMerge.manga(
            manga().copy(chapters = mapOf("/1" to local)),
            manga().copy(chapters = mapOf("/1" to remote)),
        ).chapters.getValue("/1")

    private fun manga() = MangaSyncState(
        sourceId = 1,
        url = "/manga",
        title = "Title",
        cover = null,
        author = null,
        sourceName = "Source",
        sourceLang = "en",
        favoriteAt = Stamped(1, Stamp(0, "a")),
        categories = Stamped(emptySet(), Stamp(0, "a")),
        user = Stamped(MangaUserFields(notes = "", readerFlags = 0, chapterFlags = 0), Stamp(0, "a")),
        excludedScanlators = Stamped(emptySet(), Stamp(0, "a")),
        tracks = emptyMap(),
        chapters = emptyMap(),
    )

    private fun chapter(
        read: Stamped<Boolean>? = null,
        bookmark: Stamped<Boolean>? = null,
        lastPageRead: Stamped<Int>? = null,
        history: HistorySyncState? = null,
        historyClearedUntil: Long? = null,
    ) = ChapterSyncState(
        name = "Chapter 1",
        number = "1",
        order = 0,
        read = read,
        bookmark = bookmark,
        lastPageRead = lastPageRead,
        history = history,
        historyClearedUntil = historyClearedUntil,
    )

    private fun track(status: Long = 1, lastChapterRead: Double = 0.0) = TrackSyncState(
        remoteId = 1,
        remoteUrl = "",
        title = "",
        lastChapterRead = lastChapterRead,
        totalChapters = 0,
        status = status,
        score = 0.0,
        private = false,
    )

    /** Few distinct stamps, to get ties. Values come from their stamp, as a device never stamps two changes alike. */
    private fun randomManga(random: Random): MangaSyncState {
        fun stamp() = Stamp(random.nextLong(6), listOf("a", "b", "c").random(random))
        fun Stamp.seed() = millis * 3 + (deviceId.first() - 'a')
        fun <T> stamped(value: (Long) -> T) = stamp().let { Stamped(value(it.seed()), it) }
        fun <T> maybe(value: () -> T): T? = if (random.nextInt(4) == 0) null else value()

        return manga().copy(
            title = "Title ${random.nextInt(3)}",
            cover = maybe { "Cover ${random.nextInt(3)}" },
            favoriteAt = stamped { seed -> seed.takeIf { it % 2 == 0L } },
            categories = stamped { setOf("$it") },
            user = stamped { MangaUserFields(notes = "$it", readerFlags = it, chapterFlags = it) },
            excludedScanlators = stamped { setOf("$it") },
            tracks = (1L..3L).filter { random.nextBoolean() }
                .associateWith {
                    stamped { seed ->
                        track(status = seed, lastChapterRead = seed % 5.0).takeIf {
                            seed % 7 !=
                                0L
                        }
                    }
                },
            chapters = (1..5).filter { random.nextBoolean() }.associate {
                "/$it" to ChapterSyncState(
                    name = "Chapter ${random.nextInt(3)}",
                    number = maybe { "${random.nextInt(3)}" },
                    order = random.nextLong(3),
                    read = maybe { stamped { seed -> seed % 2 == 0L } },
                    bookmark = maybe { stamped { seed -> seed % 3 == 0L } },
                    lastPageRead = maybe { stamped { seed -> seed.toInt() } },
                    history = maybe { HistorySyncState(random.nextLong(10), random.nextLong(10)) },
                    historyClearedUntil = random.nextLong(10).takeIf { random.nextInt(4) == 0 },
                )
            },
        )
    }
}
