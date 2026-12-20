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
import mihon.sync.PushResult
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
import kotlin.time.TimeSource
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
    private val testStart = TimeSource.Monotonic.markNow()
    private val a = SupabaseConnector(api, auth, deviceId = "live-a-${UUID.randomUUID()}")
    private val b = SupabaseConnector(api, auth, deviceId = "live-b-${UUID.randomUUID()}")

    @Test
    fun `records go from one device to the other and conflicts are told`() = runTest {
        signIn()
        val start = pullAll(a)
        log("The account is at version ${start.cursor.value}")
        val one = record(1)
        val two = record(2)

        val versions = a.push(listOf(VersionedRecord(one, null), VersionedRecord(two, null))).written
        log("A sent 2 records, which got versions ${versions.values}")
        versions.getValue(two.id) shouldBeGreaterThan versions.getValue(one.id)

        val receivedByA = a.pull(start.cursor).records
        log("A received ${receivedByA.size} records, as it doesn't need its own")
        receivedByA.size shouldBe 0
        val receivedByB = b.pull(start.cursor).records
        log("B received ${receivedByB.size} records")
        receivedByB.map { it.record.id } shouldBe listOf(one.id, two.id)
        receivedByB.first().record.payload.toList() shouldBe one.payload.toList()

        val blindPush = b.push(listOf(VersionedRecord(one, null)))
        log("B changed a record without knowing its version: ${describe(blindPush)}")
        blindPush.conflicts shouldBe setOf(one.id)
        val goodPush = b.push(listOf(VersionedRecord(one, versions.getValue(one.id))))
        log("B changed it knowing its version: ${describe(goodPush)}")
        goodPush.written.keys shouldBe setOf(one.id)
        val stalePush = a.push(listOf(VersionedRecord(one, versions.getValue(one.id))))
        log("A changed it knowing only its old version: ${describe(stalePush)}")
        stalePush.conflicts shouldBe setOf(one.id)

        val usage = a.usage()
        log("${usage.usedBytes / 1_000_000.0} MB used out of ${usage.limitBytes?.div(1_000_000)}")
        usage.usedBytes shouldBeGreaterThan 0
        val refreshed = auth.refreshedSession(auth.validSession().accessToken)
        log("The session was renewed")
        auth.validSession() shouldBe refreshed
        signOut()
    }

    @Test
    fun `a write is told to the other device within 5 seconds`() = runTest(timeout = 1.minutes) {
        withContext(Dispatchers.Default) {
            signIn()
            val changesOnA = Channel<Unit>(Channel.UNLIMITED)
            val changesOnB = Channel<Unit>(Channel.UNLIMITED)
            val listening = listOf(
                launch { a.remoteChanges().collect { changesOnA.send(it) } },
                launch { b.remoteChanges().collect { changesOnB.send(it) } },
            )
            withTimeout(30.seconds) {
                changesOnA.receive()
                changesOnB.receive()
            }
            log("A and B are listening")

            val latency = measureTime {
                val push = a.push(listOf(VersionedRecord(record(3), null)))
                log("A sent a record: ${describe(push)}")
                push.conflicts shouldBe emptySet()
                withTimeout(5.seconds) { changesOnB.receive() }
            }
            log("B was told ${latency.inWholeMilliseconds} ms after A started sending")

            withTimeoutOrNull(2.seconds) { changesOnA.receive() } shouldBe null
            log("A wasn't told of its own record")
            listening.forEach { it.cancelAndJoin() }
            log("A and B stopped listening")
            signOut()
        }
    }

    private suspend fun signIn() {
        log("Signing in to ${api.config.projectUrl.host}")
        auth.signIn(environment("SUPABASE_TEST_EMAIL"), environment("SUPABASE_TEST_PASSWORD"))
        log("Signed in")
    }

    private suspend fun signOut() {
        auth.signOut()
        log("Signed out")
    }

    private fun describe(push: PushResult) =
        if (push.conflicts.isEmpty()) "accepted as version ${push.written.values.single()}" else "refused as a conflict"

    /** Shows how the test goes to whoever runs it, as it depends on a service that can't be looked into. */
    private fun log(message: String) =
        println("${testStart.elapsedNow().inWholeMilliseconds.toString().padStart(6)} ms  $message")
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
