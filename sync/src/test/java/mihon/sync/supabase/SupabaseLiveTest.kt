package mihon.sync.supabase

import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import mihon.sync.SyncPull
import mihon.sync.model.RecordId
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * Runs against a real project prepared with `docs/sync/supabase.sql`, with an account made for tests. It leaves three
 * small records behind.
 */
@EnabledIfEnvironmentVariable(named = "SUPABASE_TEST_URL", matches = ".+")
class SupabaseLiveTest {

    private val api = SupabaseApi(
        OkHttpClient(),
        SupabaseConfig(environment("SUPABASE_TEST_URL").toHttpUrl(), environment("SUPABASE_TEST_KEY")),
        isOnline = { true },
    )
    private val auth = SupabaseAuth(api, InMemorySessions())
    private val a = SupabaseConnector(api, auth, deviceId = "live-a-${UUID.randomUUID()}")
    private val b = SupabaseConnector(api, auth, deviceId = "live-b-${UUID.randomUUID()}")

    @Test
    fun `records go from one device to the other and conflicts are told`() = runTest {
        auth.signIn(environment("SUPABASE_TEST_EMAIL"), environment("SUPABASE_TEST_PASSWORD"))
        val start = pullAll(a)
        val one = record(1)
        val two = record(2)

        val versions = a.push(listOf(VersionedRecord(one, null), VersionedRecord(two, null))).written
        versions.getValue(two.id) shouldBeGreaterThan versions.getValue(one.id)

        a.pull(start.cursor).records.size shouldBe 0
        val received = b.pull(start.cursor)
        received.records.map { it.record.id } shouldBe listOf(one.id, two.id)
        received.records.first().record.payload.toList() shouldBe one.payload.toList()

        b.push(listOf(VersionedRecord(one, null))).conflicts shouldBe setOf(one.id)
        b.push(listOf(VersionedRecord(one, versions.getValue(one.id)))).written.keys shouldBe setOf(one.id)
        a.push(listOf(VersionedRecord(one, versions.getValue(one.id)))).conflicts shouldBe setOf(one.id)

        a.usage().usedBytes shouldBeGreaterThan 0
        val refreshed = auth.refreshedSession(auth.validSession().accessToken)
        auth.validSession() shouldBe refreshed
        auth.signOut()
    }

    @Test
    fun `a write is told to the other device within 5 seconds`() = runTest(timeout = 1.minutes) {
        withContext(Dispatchers.Default) {
            auth.signIn(environment("SUPABASE_TEST_EMAIL"), environment("SUPABASE_TEST_PASSWORD"))
            val changesOnA = Channel<Unit>(Channel.UNLIMITED)
            val changesOnB = Channel<Unit>(Channel.UNLIMITED)
            val listening = listOf(
                launch { a.remoteChanges().collect { changesOnA.send(it) } },
                launch { b.remoteChanges().collect { changesOnB.send(it) } },
            )
            // Both are listening
            withTimeout(30.seconds) {
                changesOnA.receive()
                changesOnB.receive()
            }

            val latency = measureTime {
                a.push(listOf(VersionedRecord(record(3), null))).conflicts shouldBe emptySet()
                withTimeout(5.seconds) { changesOnB.receive() }
            }
            println("The other device was told after $latency")

            withTimeoutOrNull(2.seconds) { changesOnA.receive() } shouldBe null
            listening.forEach { it.cancelAndJoin() }
            auth.signOut()
        }
    }

    private suspend fun pullAll(connector: SupabaseConnector): SyncPull {
        var page = connector.pull(null)
        while (page.hasMore) page = connector.pull(page.cursor)
        return page
    }

    private fun record(number: Byte) = SyncRecord(
        id = RecordId(SyncEntity.MANGA, "0:live-test-${UUID.randomUUID()}"),
        payload = byteArrayOf(0, -1, number),
        deletedAt = null,
    )

    private companion object {
        fun environment(name: String): String = checkNotNull(System.getenv(name)) { "$name is not set" }
    }
}
