package mihon.sync

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import mihon.sync.codec.SyncCodec
import mihon.sync.model.SyncEntity
import mihon.sync.model.VersionedRecord
import org.junit.jupiter.api.Test

class SyncEngineTest {

    private var now = 1_000L
    private val service = FakeConnector()
    private val a = Device("a")
    private val b = Device("b")

    @Test
    fun `read on A appears on B after both sync`() = runTest {
        a.store.addManga("/manga")
        syncAll(a, b)

        a.store.setRead("/manga", "/1")
        a.sync() shouldBe SyncOutcome.Success(pushed = 1, pulled = 1)
        b.sync() shouldBe SyncOutcome.Success(pushed = 0, pulled = 1)

        b.store.readChapters("/manga") shouldBe setOf("/1")
    }

    @Test
    fun `first sync merges both libraries without loss`() = runTest {
        a.store.setCategory("one", "One")
        a.store.addManga("/a", categories = setOf("one"))
        a.store.addManga("/both")
        a.store.setRead("/both", "/1")
        b.store.setCategory("two", "Two")
        b.store.addManga("/b", categories = setOf("two"))
        b.store.addManga("/both")
        b.store.setRead("/both", "/2")

        a.sync(SyncMode.FirstSync)
        b.sync(SyncMode.FirstSync)
        a.sync()

        listOf(a, b).forEach { device ->
            device.store.mangaUrls() shouldBe setOf("/a", "/b", "/both")
            device.store.readChapters("/both") shouldBe setOf("/1", "/2")
            device.store.categoryNames() shouldBe setOf("One", "Two")
        }
    }

    @Test
    fun `first sync only pushes what the account lacks`() = runTest {
        a.store.addManga("/a")
        syncAll(a, b)
        b.store.addManga("/b")

        b.sync(SyncMode.FirstSync) shouldBe SyncOutcome.Success(pushed = 1, pulled = 1)
    }

    @Test
    fun `an interrupted first sync is done again by the next one`() = runTest {
        a.store.addManga("/manga")
        a.sync()
        val newService = FakeConnector()
        val engine = SyncEngine(a.store, newService, a.cursor)
        newService.pullProblem = RemoteProblem.Offline
        engine.sync(SyncMode.FirstSync) shouldBe SyncOutcome.RemoteUnavailable(RemoteProblem.Offline)
        a.cursor.cursor.shouldBeNull()

        newService.pullProblem = null
        engine.sync() shouldBe SyncOutcome.Success(pushed = 1, pulled = 0)

        newService.records.size shouldBe 1
    }

    @Test
    fun `replace local takes account data only`() = runTest {
        a.store.addManga("/a")
        a.sync()
        b.store.addManga("/b")

        b.sync(SyncMode.ReplaceLocal)

        b.store.mangaUrls() shouldBe setOf("/a")
        service.records.size shouldBe 1
    }

    @Test
    fun `replace local keeps everything when the account can't be received`() = runTest {
        b.store.addManga("/b")
        service.pullProblem = RemoteProblem.Offline

        b.sync(SyncMode.ReplaceLocal) shouldBe SyncOutcome.RemoteUnavailable(RemoteProblem.Offline)

        b.store.mangaUrls() shouldBe setOf("/b")
    }

    @Test
    fun `concurrent writes on one manga both survive`() = runTest {
        a.store.addManga("/manga")
        syncAll(a, b)
        a.store.setRead("/manga", "/1")
        b.store.setRead("/manga", "/2")
        // B writes between A's pull and push
        service.beforePush = {
            service.beforePush = {}
            b.sync()
        }

        a.sync()
        b.sync()

        a.store.readChapters("/manga") shouldBe setOf("/1", "/2")
        b.store.readChapters("/manga") shouldBe setOf("/1", "/2")
        a.store.pendingRecords(10).shouldBeEmpty()
        b.store.pendingRecords(10).shouldBeEmpty()
    }

    @Test
    fun `three devices end up with the same state`() = runTest {
        val c = Device("c")
        val devices = listOf(a, b, c)
        devices.forEachIndexed { index, device ->
            device.store.addManga("/manga")
            device.store.setRead("/manga", "/$index")
        }

        repeat(2) { syncAll(a, b, c) }

        devices.forEach { it.store.manga("/manga") shouldBe a.store.manga("/manga") }
        a.store.readChapters("/manga") shouldBe setOf("/0", "/1", "/2")
    }

    @Test
    fun `pending changes survive a read-only remote`() = runTest {
        a.store.addManga("/manga")
        syncAll(a, b)
        b.store.setRead("/manga", "/2")
        b.sync()
        service.pushProblem = RemoteProblem.ReadOnly
        a.store.setRead("/manga", "/1")

        a.sync() shouldBe SyncOutcome.RemoteUnavailable(RemoteProblem.ReadOnly)
        // What others did is still received
        a.store.readChapters("/manga") shouldBe setOf("/1", "/2")

        service.pushProblem = null
        syncAll(a, b)

        b.store.readChapters("/manga") shouldBe setOf("/1", "/2")
    }

    @Test
    fun `first sync of 5000 mangas is batched`() = runTest {
        val service = FakeConnector(pageSize = 500)
        val a = Device("a", service)
        val b = Device("b", service)
        repeat(5_000) { a.store.addManga("/$it") }

        a.sync(SyncMode.FirstSync) shouldBe SyncOutcome.Success(pushed = 5_000, pulled = 0)
        b.sync(SyncMode.FirstSync) shouldBe SyncOutcome.Success(pushed = 0, pulled = 5_000)

        service.pushes.maxOf { it.size } shouldBeLessThanOrEqualTo 200
        b.store.mangaUrls().size shouldBe 5_000
    }

    @Test
    fun `conflict retries at most three times then reports Unknown`() = runTest {
        a.store.addManga("/manga")
        syncAll(a, b)
        a.store.setRead("/manga", "/a")
        var attempts = 0
        suspend fun writeFromB() {
            attempts++
            service.beforePush = {}
            b.store.setRead("/manga", "/$attempts")
            b.sync()
            service.beforePush = ::writeFromB
        }
        service.beforePush = ::writeFromB

        a.sync() shouldBe SyncOutcome.RemoteUnavailable(RemoteProblem.Unknown)

        attempts shouldBe 4
        a.store.pendingRecords(10).size shouldBe 1
    }

    @Test
    fun `a change made while pushing waits for the next sync`() = runTest {
        a.store.addManga("/manga")
        service.beforePush = { a.store.setRead("/manga", "/${service.pushes.size}") }

        a.sync() shouldBe SyncOutcome.Success(pushed = 1, pulled = 0)

        a.store.pendingRecords(10).size shouldBe 1
        service.beforePush = {}
        syncAll(a, b)
        b.store.readChapters("/manga") shouldBe setOf("/0")
    }

    @Test
    fun `categories are applied before the manga in them, whatever page they come in`() = runTest {
        a.store.addManga("/manga", categories = setOf("one"))
        a.sync()
        a.store.setCategory("one", "One")
        a.sync()
        val categoriesWhenApplied = mutableListOf<Set<String>>()
        b.store.beforeApply = { categoriesWhenApplied += b.store.categoryNames() }

        b.sync()

        categoriesWhenApplied shouldBe listOf(emptySet(), setOf("One"))
    }

    @Test
    fun `a deletion newer than a change wins on every device`() = runTest {
        a.store.addManga("/manga")
        syncAll(a, b)
        b.store.setRead("/manga", "/1")
        now += 10
        a.store.deleteManga("/manga")

        syncAll(a, b, a)

        a.store.mangaUrls().shouldBeEmpty()
        b.store.mangaUrls().shouldBeEmpty()
        service.records.values.single { it.record.id.entity == SyncEntity.MANGA }.record.deletedAt?.deviceId shouldBe
            "a"
    }

    @Test
    fun `a change newer than a deletion brings the manga back`() = runTest {
        a.store.addManga("/manga")
        syncAll(a, b)
        a.store.deleteManga("/manga")
        now += 10
        b.store.setRead("/manga", "/1")

        syncAll(a, b, a)

        a.store.readChapters("/manga") shouldBe setOf("/1")
        b.store.readChapters("/manga") shouldBe setOf("/1")
    }

    @Test
    fun `a device put back to an older state undoes nothing`() = runTest {
        a.store.addManga("/manga")
        syncAll(a, b)
        val olderStore = a.store.copy()
        a.store.setRead("/manga", "/1")
        syncAll(a, b)

        // Its cursor tells it has received everything, and its state that it hasn't
        olderStore.setRead("/manga", "/2")
        val outcome = SyncEngine(olderStore, service, a.cursor).sync()
        b.sync()

        outcome shouldBe SyncOutcome.Success(pushed = 1, pulled = 1)
        olderStore.readChapters("/manga") shouldBe setOf("/1", "/2")
        b.store.readChapters("/manga") shouldBe setOf("/1", "/2")
    }

    @Test
    fun `a device that knows more than the service tells it again`() = runTest {
        a.store.addManga("/manga")
        a.sync()
        val older = service.records.values.single()
        a.store.setRead("/manga", "/1")
        syncAll(a, b)

        val current = service.records.values.single()
        val _ = service.push(listOf(VersionedRecord(older.record, current.version)))
        syncAll(a, b, a, b)

        SyncCodec.decodeManga(service.records.values.single().record.payload).chapters.keys shouldBe setOf("/1")
        val pushes = service.pushes.size
        syncAll(a, b)
        service.pushes.size shouldBe pushes
    }

    @Test
    fun `devices that leave old history out don't send it back and forth`() = runTest {
        a.store.addManga("/manga")
        a.store.setRead("/manga", "/old")
        syncAll(a, b)
        now += 1_000
        val since = now
        a.store.setRead("/manga", "/new")

        repeat(3) {
            listOf(a, b).forEach { val _ = SyncEngine(it.store, service, it.cursor, historySince = since).sync() }
        }

        service.pushes.size shouldBe 2
        b.store.manga("/manga").chapters.values.all { it.history != null } shouldBe true
    }

    @Test
    fun `old history isn't sent and what it was about stays read`() = runTest {
        a.store.addManga("/manga")
        a.store.setRead("/manga", "/old")
        now += 1_000
        a.store.setRead("/manga", "/new")

        val since = now
        val _ = SyncEngine(a.store, service, a.cursor, historySince = since).sync()
        syncAll(b, a)

        b.store.readChapters("/manga") shouldBe setOf("/old", "/new")
        b.store.manga("/manga").chapters.mapValues { it.value.history != null } shouldBe
            mapOf("/old" to false, "/new" to true)
        a.store.manga("/manga").chapters.values.all { it.history != null } shouldBe true
    }

    @Test
    fun `nothing is sent back and forth once in sync`() = runTest {
        a.store.addManga("/manga")
        a.store.setRead("/manga", "/1")
        repeat(2) { syncAll(a, b) }
        val pushes = service.pushes.size

        repeat(2) { syncAll(a, b) }

        service.pushes.size shouldBe pushes
        a.sync() shouldBe SyncOutcome.Success(pushed = 0, pulled = 0)
    }

    private suspend fun syncAll(vararg devices: Device) = devices.forEach { it.sync() }

    private inner class Device(id: String, connector: SyncConnector = service) {
        val store = FakeLocalStore(id) { now }
        val cursor = FakeCursorStore()
        private val engine = SyncEngine(store, connector, cursor)

        @IgnorableReturnValue
        suspend fun sync(mode: SyncMode = SyncMode.Normal): SyncOutcome = engine.sync(mode)
    }
}
