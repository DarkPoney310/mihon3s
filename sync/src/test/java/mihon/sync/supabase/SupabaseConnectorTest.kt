package mihon.sync.supabase

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mihon.sync.RemoteProblem
import mihon.sync.SyncCursor
import mihon.sync.SyncRemoteException
import mihon.sync.SyncUsage
import mihon.sync.model.RecordId
import mihon.sync.model.Stamp
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.UnknownHostException

class SupabaseConnectorTest {

    private val server = MockWebServer()
    private val sessions = InMemorySessions()
    private var now = 1_000_000L
    private var isOnline = true

    @BeforeEach
    fun start() = server.start()

    @AfterEach
    fun close() = server.close()

    @Test
    fun `sign in stores session and sends bearer token`() = runTest {
        respond(SESSION)
        respond("[]")

        auth().signIn("me@example.com", "secret")
        connector().pull(null).records.size shouldBe 0

        sessions.session shouldBe
            SupabaseSession("access", "refresh", "user", expiresAt = now + 3_600_000, email = "me@example.com")
        val signIn = server.takeRequest()
        signIn.url.encodedPath shouldBe "/auth/v1/token"
        signIn.url.queryParameter("grant_type") shouldBe "password"
        signIn.headers["apikey"] shouldBe "public-key"
        signIn.headers["Authorization"].shouldBeNull()
        signIn.json() shouldBe json("""{"email": "me@example.com", "password": "secret"}""")
        val pull = server.takeRequest()
        pull.headers["apikey"] shouldBe "public-key"
        pull.headers["Authorization"] shouldBe "Bearer access"
    }

    @Test
    fun `a refused sign in tells why and keeps no session`() = runTest {
        respond("""{"code": 400, "error_code": "invalid_credentials", "msg": "Invalid login credentials"}""", 400)

        val error = shouldThrow<SupabaseAuthException> { auth().signIn("me@example.com", "wrong") }

        error.code shouldBe "invalid_credentials"
        error.message shouldBe "Invalid login credentials"
        sessions.session.shouldBeNull()
    }

    @Test
    fun `sign up waits for the email to be confirmed when the project asks for it`() = runTest {
        respond("""{"id": "user", "email": "me@example.com"}""")
        respond(SESSION)

        auth().signUp("me@example.com", "secret") shouldBe false
        sessions.session.shouldBeNull()

        auth().signUp("me@example.com", "secret") shouldBe true
        sessions.session?.accessToken shouldBe "access"
    }

    @Test
    fun `an address that isn't a Supabase project is an unknown problem`() = runTest {
        respond("<html></html>")
        respond("<html></html>")

        problemOf { auth().signUp("me@example.com", "secret") } shouldBe RemoteProblem.Unknown
        problemOf { auth().signIn("me@example.com", "secret") } shouldBe RemoteProblem.Unknown
    }

    @Test
    fun `sign out only ends the session of this device, even when offline`() = runTest {
        signedIn()
        respond("", 204)

        auth().signOut()

        sessions.session.shouldBeNull()
        val request = server.takeRequest()
        request.url.encodedPath shouldBe "/auth/v1/logout"
        request.url.queryParameter("scope") shouldBe "local"

        signedIn()
        val offline = SupabaseAuth(api(url = "https://project.supabase.co".toHttpUrl()), sessions)
        offline.signOut()
        sessions.session.shouldBeNull()
    }

    @Test
    fun `expired token is refreshed before a call`() = runTest {
        signedIn(accessToken = "old", expiresAt = now + 59_000)
        respond(SESSION)
        respond("[]")

        connector().pull(null).hasMore shouldBe false

        val refresh = server.takeRequest()
        refresh.url.queryParameter("grant_type") shouldBe "refresh_token"
        refresh.json() shouldBe json("""{"refresh_token": "refresh"}""")
        server.takeRequest().headers["Authorization"] shouldBe "Bearer access"
    }

    @Test
    fun `a token is refreshed once for calls made together`() = runTest {
        signedIn(accessToken = "old", expiresAt = now)
        respond(SESSION)
        val auth = auth()

        val tokens = List(3) { async { auth.validSession().accessToken } }.awaitAll()

        tokens shouldContainExactly List(3) { "access" }
        server.requestCount shouldBe 1
    }

    @Test
    fun `a token refused by the service is refreshed and the call made again`() = runTest {
        signedIn(accessToken = "old")
        respond("""{"code": "PGRST303", "message": "JWT expired"}""", 401)
        respond(SESSION)
        respond("[]")

        connector().pull(null).records.size shouldBe 0

        server.requestCount shouldBe 3
        sessions.session?.accessToken shouldBe "access"
    }

    @Test
    fun `being refused a new token needs signing in again`() = runTest {
        signedIn(expiresAt = now)
        respond("""{"code": 400, "error_code": "refresh_token_not_found", "msg": "Not found"}""", 400)

        problemOf { connector().pull(null) } shouldBe RemoteProblem.Unauthorized

        sessions.session.shouldBeNull()
        problemOf { connector().pull(null) } shouldBe RemoteProblem.Unauthorized
    }

    @Test
    fun `push sends expected versions and returns conflicts`() = runTest {
        signedIn()
        respond("[7, null]")
        val manga = SyncRecord(RecordId(SyncEntity.MANGA, "1:/a"), byteArrayOf(0, -1), deletedAt = null)
        val deleted = SyncRecord(RecordId(SyncEntity.CATEGORY, "one"), ByteArray(0), Stamp(5, "other"))

        val result = connector().push(listOf(VersionedRecord(manga, null), VersionedRecord(deleted, 3)))

        result.written shouldBe mapOf(manga.id to 7L)
        result.conflicts shouldBe setOf(deleted.id)
        val request = server.takeRequest()
        request.url.encodedPath shouldBe "/rest/v1/rpc/push_records"
        request.json() shouldBe json(
            """
            {
                "device_id": "device",
                "records": [
                    {"entity": "MANGA", "key": "1:/a", "payload": "AP8="},
                    {
                        "entity": "CATEGORY", "key": "one", "payload": "", "deleted_at": 5, "deleted_by": "other",
                        "expected_version": 3
                    }
                ]
            }
            """,
        )
    }

    @Test
    fun `pull pages by version cursor`() = runTest {
        signedIn()
        respond((1..500).joinToString(prefix = "[", postfix = "]") { row(version = it) })
        respond("[${row(version = 501)}]")
        respond("[]")
        val connector = connector()

        val first = connector.pull(null)
        val second = connector.pull(first.cursor)
        val later = connector.pull(second.cursor)

        first.hasMore shouldBe true
        first.records.map { it.version } shouldBe (1L..500L).toList()
        second.hasMore shouldBe false
        second.cursor shouldBe SyncCursor("501")
        later.cursor shouldBe SyncCursor("501")

        val requests = List(3) { server.takeRequest().url }
        requests.map { it.queryParameter("version") } shouldContainExactly listOf("gt.0", "gt.500", "gt.501")
        requests.map { it.queryParameter("order") }.toSet() shouldBe setOf("version")
        // Its own records are needed until it has received them all
        requests.map { it.queryParameter("device_id") } shouldContainExactly listOf(null, null, "neq.device")
    }

    @Test
    fun `pulled rows are decoded and those of later versions of the app skipped`() = runTest {
        signedIn()
        respond(
            """
            [
                {"entity": "MANGA", "key": "1:/a", "payload": "\\x00ff", "deleted_at": null, "deleted_by": null, "version": 1},
                {"entity": "CATEGORY", "key": "one", "payload": "\\x", "deleted_at": 5, "deleted_by": "b", "version": 2},
                {"entity": "NEW", "key": "k", "payload": "\\x", "deleted_at": null, "deleted_by": null, "version": 3}
            ]
            """,
        )

        val pull = connector().pull(null)

        val (manga, category) = pull.records
        manga.record.id shouldBe RecordId(SyncEntity.MANGA, "1:/a")
        manga.record.payload.toList() shouldBe listOf<Byte>(0, -1)
        manga.record.deletedAt.shouldBeNull()
        category.record.deletedAt shouldBe Stamp(5, "b")
        pull.records.size shouldBe 2
        pull.cursor shouldBe SyncCursor("3")
    }

    @Test
    fun `purge sends versions and the age of deletions`() = runTest {
        signedIn()
        respond("", 204)

        connector().purge(mapOf(RecordId(SyncEntity.MANGA, "1:/a") to 7L), deletedBefore = 100)

        val request = server.takeRequest()
        request.url.encodedPath shouldBe "/rest/v1/rpc/purge_records"
        request.json() shouldBe
            json("""{"records": [{"entity": "MANGA", "key": "1:/a", "version": 7}], "deleted_before": 100}""")
    }

    @Test
    fun `erasing deletes every record`() = runTest {
        signedIn()
        respond("", 204)

        connector().eraseAll()

        val request = server.takeRequest()
        request.method shouldBe "DELETE"
        request.url.encodedPath shouldBe "/rest/v1/sync_records"
        request.url.queryParameter("version") shouldBe "gt.0"
    }

    @Test
    fun `read only error maps to ReadOnly`() = runTest {
        signedIn()
        respond(
            """{"code": "25006", "message": "cannot execute INSERT in a read-only transaction", "details": null}""",
            405,
        )

        problemOf { connector().push(emptyList()) } shouldBe RemoteProblem.ReadOnly
    }

    @Test
    fun `a project without the script maps to NotSetUp`() = runTest {
        signedIn()
        respond("""{"code": "PGRST205", "message": "Could not find the table 'public.sync_records'"}""", 404)

        problemOf { connector().pull(null) } shouldBe RemoteProblem.NotSetUp
    }

    @Test
    fun `a paused project is told from being offline`() = runTest {
        signedIn()
        SupabaseConfig("https://project.supabase.co".toHttpUrl(), "key").dashboardUrl shouldBe
            "https://supabase.com/dashboard/project/project"
        SupabaseConfig("https://home.example".toHttpUrl(), "key").dashboardUrl.shouldBeNull()
        val hosted = connector("https://project.supabase.co".toHttpUrl())
        val selfHosted = connector("https://home.example".toHttpUrl())

        problemOf { hosted.pull(null) } shouldBe RemoteProblem.Paused
        problemOf { selfHosted.pull(null) } shouldBe RemoteProblem.Offline
        isOnline = false
        problemOf { hosted.pull(null) } shouldBe RemoteProblem.Offline

        respond("", 540)
        problemOf { connector().pull(null) } shouldBe RemoteProblem.Paused
    }

    @Test
    fun `self hosted url has no known limit`() = runTest {
        signedIn()
        respond("""{"records_bytes": 10, "database_bytes": 1000}""")

        connector().usage() shouldBe SyncUsage(usedBytes = 10, limitBytes = null)
    }

    @Test
    fun `hosted project counts the whole database against the free plan`() = runTest {
        signedIn()
        respond("""{"records_bytes": 10, "database_bytes": 1000}""")
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.newBuilder().scheme("http").host(server.hostName).port(server.port)
                chain.proceed(chain.request().newBuilder().url(url.build()).build())
            }
            .build()
        val api = SupabaseApi(client, SupabaseConfig("https://project.supabase.co".toHttpUrl(), "public-key")) { true }

        SupabaseConnector(api, SupabaseAuth(api, sessions) { now }, "device").usage() shouldBe
            SyncUsage(usedBytes = 1000, limitBytes = 500_000_000)
    }

    private fun signedIn(accessToken: String = "access", expiresAt: Long = now + 3_600_000) {
        sessions.session = SupabaseSession(accessToken, "refresh", "user", expiresAt)
    }

    private fun respond(body: String, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun row(version: Int) =
        """{"entity": "MANGA", "key": "1:/$version", "payload": "\\x00", "deleted_at": null, "deleted_by": null, "version": $version}"""

    private suspend fun problemOf(call: suspend () -> Any?): RemoteProblem =
        shouldThrow<SyncRemoteException> { call() }.problem

    /** Only the server of the test has an address. */
    private val client = OkHttpClient.Builder()
        .dns(
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname == server.hostName) Dns.SYSTEM.lookup(hostname) else throw UnknownHostException()
            },
        )
        .build()

    private fun api(url: HttpUrl = server.url("/")) =
        SupabaseApi(client, SupabaseConfig(url, "public-key")) { isOnline }

    private fun auth() = SupabaseAuth(api(), sessions) { now }

    private fun connector(url: HttpUrl = server.url("/")): SupabaseConnector {
        val api = api(url)
        return SupabaseConnector(api, SupabaseAuth(api, sessions) { now }, deviceId = "device")
    }

    private fun RecordedRequest.json() = json(body!!.utf8())

    private fun json(text: String) = Json.parseToJsonElement(text)

    private companion object {
        const val SESSION = """
            {
                "access_token": "access",
                "token_type": "bearer",
                "expires_in": 3600,
                "expires_at": 1,
                "refresh_token": "refresh",
                "user": {"id": "user", "email": "me@example.com"}
            }
        """
    }
}
