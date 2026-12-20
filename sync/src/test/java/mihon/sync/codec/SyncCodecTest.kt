package mihon.sync.codec

import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import mihon.sync.model.CategorySyncState
import mihon.sync.model.ChapterSyncState
import mihon.sync.model.DeviceExtensionsState
import mihon.sync.model.ExtensionStoreSyncState
import mihon.sync.model.HistorySyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.MangaUserFields
import mihon.sync.model.PreferencesSyncState
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.TrackSyncState
import org.junit.jupiter.api.Test
import kotlin.random.Random

class SyncCodecTest {

    @Test
    fun `manga state round trips`() {
        val manga = realisticManga(1, readChapters = 5)

        SyncCodec.decodeManga(SyncCodec.encode(manga)) shouldBe manga
    }

    @Test
    fun `manga state with nothing set round trips`() {
        val at = Stamp(0, "a")
        val manga = MangaSyncState(
            sourceId = -1,
            url = "/a",
            title = "",
            cover = null,
            author = null,
            sourceName = "",
            sourceLang = "",
            favoriteAt = Stamped(null, at),
            categories = Stamped(emptySet(), at),
            user = Stamped(MangaUserFields(notes = "", readerFlags = 0, chapterFlags = 0), at),
            excludedScanlators = Stamped(emptySet(), at),
            tracks = emptyMap(),
            chapters = mapOf(
                "/a/1" to ChapterSyncState(
                    name = "",
                    number = null,
                    order = 0,
                    read = null,
                    bookmark = null,
                    lastPageRead = null,
                    history = null,
                ),
            ),
        )

        SyncCodec.decodeManga(SyncCodec.encode(manga)) shouldBe manga
    }

    @Test
    fun `stamps from several devices and history older than them round trip`() {
        val manga = realisticManga(1, readChapters = 1)
        val chapter = ChapterSyncState(
            name = "Chapter 1",
            number = "1",
            order = 0,
            read = Stamped(false, Stamp(7_000, "c")),
            bookmark = Stamped(true, Stamp(7_000, "b")),
            lastPageRead = Stamped(0, Stamp(7_001, "a")),
            history = HistorySyncState(readAt = 3, readDurationMs = 0),
            historyClearedUntil = 2,
        )
        val mixed = manga.copy(
            chapters = mapOf("/1" to chapter),
            tracks = mapOf(1L to Stamped(null, Stamp(7_002, "b"))),
        )

        SyncCodec.decodeManga(SyncCodec.encode(mixed)) shouldBe mixed
    }

    @Test
    fun `manga key is stable and distinct per source`() {
        SyncCodec.mangaKey(1, "/a") shouldBe SyncCodec.mangaKey(1, "/a")
        SyncCodec.mangaKey(1, "/a") shouldNotBe SyncCodec.mangaKey(2, "/a")
        SyncCodec.mangaKey(1, "2/a") shouldNotBe SyncCodec.mangaKey(12, "/a")
        SyncCodec.parseMangaKey(SyncCodec.mangaKey(-1, "https://a:80/b")) shouldBe (-1L to "https://a:80/b")
    }

    @Test
    fun `other states round trip`() {
        val at = Stamp(1_766_000_000_000, "a")
        val category = Stamped(CategorySyncState(name = "Action", order = 0, flags = 0), at)
        val store = Stamped(
            ExtensionStoreSyncState(
                name = "Store",
                badgeLabel = "S",
                signingKey = "key",
                contactWebsite = "https://example.com",
                contactDiscord = null,
                isLegacy = false,
                extensionListUrl = null,
                iconUrl = "https://example.com/icon.png",
            ),
            at,
        )
        val extensions = DeviceExtensionsState("Pixel", mapOf("com.example.one" to 12L))
        val preferences = PreferencesSyncState(mapOf("theme" to Stamped("", at)))

        SyncCodec.decodeCategory(SyncCodec.encodeCategory(category)) shouldBe category
        SyncCodec.decodeExtensionStore(SyncCodec.encodeExtensionStore(store)) shouldBe store
        SyncCodec.decodeDeviceExtensions(SyncCodec.encode(extensions)) shouldBe extensions
        SyncCodec.decodePreferences(SyncCodec.encode(preferences)) shouldBe preferences
        SyncCodec.decodePreferences(SyncCodec.encode(PreferencesSyncState())) shouldBe PreferencesSyncState()
    }

    @Test
    fun `1000 mangas with 100 read chapters fit under 10 MB`() {
        val total = (1..1_000).sumOf { SyncCodec.encode(realisticManga(it, readChapters = 100)).size }

        println("1000 mangas with 100 read chapters take $total bytes")
        total shouldBeLessThan 10 * 1024 * 1024
    }

    private fun realisticManga(seed: Int, readChapters: Int): MangaSyncState {
        val random = Random(seed)
        fun words(count: Int) = List(count) { WORDS.random(random) }
        fun uuid() = List(32) { "0123456789abcdef".random(random) }.joinToString("")
        fun stamp() = Stamp(random.nextLong(1_700_000_000_000, 1_766_000_000_000), DEVICES.random(random))

        val slug = words(4).joinToString("-") + "-$seed"
        val url = "https://example-source.com/manga/$slug"
        return MangaSyncState(
            sourceId = random.nextLong(),
            url = url,
            title = words(4).joinToString(" "),
            cover = "https://cdn.example-source.com/covers/${uuid()}.jpg",
            author = words(2).joinToString(" "),
            sourceName = "Example Source",
            sourceLang = "en",
            favoriteAt = Stamped(stamp().millis, stamp()),
            categories = Stamped(setOf(uuid(), uuid()), stamp()),
            user = Stamped(MangaUserFields(words(6).joinToString(" "), readerFlags = 2, chapterFlags = 513), stamp()),
            excludedScanlators = Stamped(setOf(words(2).joinToString(" ")), stamp()),
            tracks = mapOf(
                2L to Stamped(
                    TrackSyncState(
                        remoteId = random.nextLong(200_000),
                        remoteUrl = "https://anilist.co/manga/${random.nextInt(200_000)}",
                        libraryId = null,
                        title = words(4).joinToString(" "),
                        lastChapterRead = readChapters.toDouble(),
                        totalChapters = 0,
                        status = 1,
                        score = 8.5,
                        startDate = stamp().millis,
                        finishDate = null,
                        private = false,
                    ),
                    stamp(),
                ),
            ),
            chapters = (1..readChapters).associate { number ->
                "$url/chapter-$number" to ChapterSyncState(
                    name = "Chapter $number: ${words(3).joinToString(" ")}",
                    number = "$number",
                    order = (readChapters - number).toLong(),
                    read = Stamped(true, stamp()),
                    bookmark = Stamped(true, stamp()).takeIf { random.nextInt(20) == 0 },
                    lastPageRead = Stamped(random.nextInt(60), stamp()),
                    history = HistorySyncState(stamp().millis, random.nextLong(60_000, 1_200_000)),
                )
            },
        )
    }

    private companion object {
        val DEVICES = listOf("3f0c8a51-5d0e-4c3b-9a55-0c9f5a6f7e10", "b1d7e2c4-88aa-4f0e-8d13-6a2b9c4d5e6f")
        val WORDS = (
            "the of shadow hero moon blade garden silent king return academy dragon winter promise secret village " +
                "storm first last night memory demon flower stranger battle brother sister gate tower dream crown " +
                "letter journey ocean fire summer teacher rival truth beginning farewell"
            ).split(" ")
    }
}
