package mihon.sync.supabase

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mihon.sync.RemoteProblem
import mihon.sync.SyncRemoteException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SupabaseRealtimeTest {

    private val server = MockWebServer()
    private val sessions = InMemorySessions(SupabaseSession("access", "refresh", "user", expiresAt = 3_600_000))
    private var now = 0L

    @BeforeEach
    fun start() = server.start()

    @AfterEach
    fun close() = server.close()

    @Test
    fun `emits when another device writes`() = listening { changes ->
        val connection = accept()

        connection.receive("phx_join").payload shouldBe Json.parseToJsonElement(
            """
            {
                "config": {
                    "postgres_changes": [
                        {"event": "*", "schema": "public", "table": "sync_heads", "filter": "user_id=eq.user"}
                    ]
                },
                "access_token": "access"
            }
            """,
        )
        connection.subscribe()
        changes.next()
        connection.send(change(deviceId = "other"))
        changes.next()

        val url = server.takeRequest().url
        url.encodedPath shouldBe "/realtime/v1/websocket"
        url.queryParameter("apikey") shouldBe "public-key"
        url.queryParameter("vsn") shouldBe "1.0.0"
    }

    @Test
    fun `ignores own device writes`() = listening { changes ->
        val connection = accept()
        connection.subscribe()
        changes.next()

        connection.send(change(deviceId = "device"))

        changes.shouldBeSilent()
    }

    @Test
    fun `reconnects after socket failure`() = listening { changes ->
        val first = accept()
        first.subscribe()
        changes.next()

        server.enqueue(MockResponse.Builder().code(503).build())
        first.socket.close(code = 1001, reason = "Going away") shouldBe true

        accept().subscribe()
        // Something may have been written meanwhile
        changes.next()
    }

    @Test
    fun `joins again when the channel ends or is refused`() = listening { changes ->
        accept().send(
            """{"topic": "realtime:sync", "event": "phx_reply", "ref": "phx_join",
                "payload": {"status": "error", "response": {"reason": "RealtimeRestarting: wait"}}}""",
        )
        accept().send("""{"topic": "realtime:sync", "event": "phx_close", "ref": "1", "payload": {}}""")
        accept().send("not the expected server")

        accept().subscribe()
        changes.next()
    }

    @Test
    fun `closes socket when collection stops`() = realTime {
        server.enqueue(upgrade())
        val job = launch { realtime().changes().collect() }
        val connection = connections.receive()
        connection.receive("phx_join")

        job.cancelAndJoin()

        connection.closed.receive() shouldBe 1000
    }

    @Test
    fun `a connection that went silent is replaced`() = listening(heartbeatInterval = 100.milliseconds) { changes ->
        val first = accept()
        first.receive("heartbeat").topic shouldBe "phoenix"

        accept().subscribe()
        changes.next()
    }

    @Test
    fun `a connection that answers is kept`() = listening(heartbeatInterval = 100.milliseconds) {
        val connection = accept()

        repeat(4) {
            connection.receive("heartbeat")
            connection.send("""{"topic": "phoenix", "event": "phx_reply", "ref": "1", "payload": {"status": "ok"}}""")
        }

        server.requestCount shouldBe 1
    }

    @Test
    fun `a new token is sent before the old one expires`() = listening(heartbeatInterval = 100.milliseconds) {
        val connection = accept()
        connection.receive("phx_join")
        server.enqueue(
            MockResponse.Builder()
                .body("""{"access_token": "new", "refresh_token": "r", "expires_in": 3600, "user": {"id": "user"}}""")
                .build(),
        )

        now = 3_590_000

        val message = connection.receive("access_token")
        message.topic shouldBe "realtime:sync"
        message.payload.getValue("access_token").jsonPrimitive.content shouldBe "new"
    }

    @Test
    fun `stops when the user has to sign in again`() = realTime {
        sessions.session = null

        shouldThrow<SyncRemoteException> { realtime().changes().collect() }.problem shouldBe RemoteProblem.Unauthorized
    }

    private val connections = Channel<Connection>(Channel.UNLIMITED)

    private fun realtime(heartbeatInterval: Duration = 1.minutes): SupabaseRealtime {
        val api = SupabaseApi(OkHttpClient(), SupabaseConfig(server.url("/"), "public-key")) { true }
        return SupabaseRealtime(
            api = api,
            auth = SupabaseAuth(api, sessions) { now },
            deviceId = "device",
            heartbeatInterval = heartbeatInterval,
            firstRetryDelay = 10.milliseconds,
        )
    }

    /** Sockets don't follow the virtual time of [runTest]. */
    private fun realTime(test: suspend CoroutineScope.() -> Unit) = runTest {
        withContext(Dispatchers.Default) { withTimeout(10.seconds) { coroutineScope { test() } } }
    }

    private fun listening(
        heartbeatInterval: Duration = 1.minutes,
        test: suspend CoroutineScope.(changes: Channel<Unit>) -> Unit,
    ) = realTime {
        val changes = Channel<Unit>(Channel.UNLIMITED)
        val job = launch { realtime(heartbeatInterval).changes().collect { changes.send(it) } }
        test(changes)
        job.cancelAndJoin()
    }

    private suspend fun accept(): Connection {
        server.enqueue(upgrade())
        return connections.receive()
    }

    private fun upgrade() = MockResponse.Builder().webSocketUpgrade(Connection()).build()

    private suspend fun Channel<Unit>.next() = withTimeout(5.seconds) { receive() }

    private suspend fun Channel<Unit>.shouldBeSilent() {
        withTimeoutOrNull(300.milliseconds) { receive() } shouldBe null
    }

    private fun change(deviceId: String) =
        """{"topic": "realtime:sync", "event": "postgres_changes", "ref": null, "payload": {
            "ids": [1],
            "data": {
                "schema": "public", "table": "sync_heads", "type": "UPDATE", "errors": null,
                "record": {"user_id": "user", "version": 2, "device_id": "$deviceId"}
            }
        }}"""

    private class ReceivedMessage(val topic: String, val payload: JsonObject)

    /** The server's side of a socket. */
    private inner class Connection : WebSocketListener() {
        lateinit var socket: WebSocket
        val closed = Channel<Int>(Channel.UNLIMITED)
        private val messages = Channel<String>(Channel.UNLIMITED)

        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
            socket = webSocket
            connections.trySend(this)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            messages.trySend(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            closed.trySend(code)
            webSocket.close(code, reason)
        }

        fun send(text: String) {
            socket.send(text) shouldBe true
        }

        fun subscribe() = send(
            """{"topic": "realtime:sync", "event": "system", "ref": null, "payload": {
                "message": "Subscribed to PostgreSQL", "status": "ok", "extension": "postgres_changes", "channel": "sync"
            }}""",
        )

        @IgnorableReturnValue
        suspend fun receive(event: String): ReceivedMessage {
            while (true) {
                val message = Json.parseToJsonElement(messages.receive()).jsonObject
                if (message.getValue("event").jsonPrimitive.content == event) {
                    return ReceivedMessage(
                        topic = message.getValue("topic").jsonPrimitive.content,
                        payload = message.getValue("payload").jsonObject,
                    )
                }
            }
        }
    }
}
