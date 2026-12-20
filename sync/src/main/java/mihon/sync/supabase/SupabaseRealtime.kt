package mihon.sync.supabase

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mihon.sync.RemoteProblem
import mihon.sync.SyncRemoteException
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Listens to the user's row in `sync_heads`, which changes with every push. Follows version 1.0.0 of
 * https://supabase.com/docs/guides/realtime/protocol
 */
internal class SupabaseRealtime(
    private val api: SupabaseApi,
    private val auth: SupabaseAuth,
    private val deviceId: String,
    private val heartbeatInterval: Duration = 25.seconds,
    private val firstRetryDelay: Duration = 1.seconds,
) {

    /** Stays connected for as long as it's collected, and only fails when the user has to sign in again. */
    fun changes(): Flow<Unit> = flow {
        var retryDelay = firstRetryDelay
        while (true) {
            try {
                emitAll(
                    messages().transformWhile { message ->
                        // Only a connection that lasts makes up for those that failed
                        if (message.isHeartbeatReply) retryDelay = firstRetryDelay
                        if (message.isSubscribed || message.isChangeFromOtherDevice) emit(Unit)
                        !message.isEnd
                    },
                )
            } catch (e: SyncRemoteException) {
                if (e.problem == RemoteProblem.Unauthorized) throw e
            } catch (_: SerializationException) {
                // Whatever answered isn't Supabase, such as the sign in page of a public network
            }
            delay(retryDelay)
            retryDelay = minOf(retryDelay * 2, MAX_RETRY_DELAY)
        }
    }
        .conflate()

    /** The messages of one connection, until it ends for any reason. */
    private fun messages(): Flow<Message> = callbackFlow {
        val session = auth.validSession()
        val isAlive = AtomicBoolean(true)
        val socket = api.openWebSocket(
            url = api.url("realtime/v1/websocket")
                .addQueryParameter("apikey", api.config.publicKey)
                .addQueryParameter("vsn", "1.0.0")
                .build(),
            listener = object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    isAlive.set(true)
                    trySend(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    close()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    close()
                }
            },
        )
        socket.send(CHANNEL, "phx_join", joinPayload(session))

        val heartbeat = launch {
            var accessToken = session.accessToken
            while (true) {
                delay(heartbeatInterval)
                // Nothing came since the last heartbeat, not even its reply
                if (!isAlive.getAndSet(false)) break
                socket.send(HEARTBEAT_TOPIC, "heartbeat", JsonObject(emptyMap()))

                val currentAccessToken = auth.validSession().accessToken
                if (currentAccessToken != accessToken) {
                    accessToken = currentAccessToken
                    socket.send(CHANNEL, "access_token", buildJsonObject { put("access_token", accessToken) })
                }
            }
            close()
        }
        awaitClose {
            heartbeat.cancel()
            socket.close(NORMAL_CLOSURE, null)
        }
    }
        .map { api.json.decodeFromString(it) }

    private fun joinPayload(session: SupabaseSession) = buildJsonObject {
        putJsonObject("config") {
            putJsonArray("postgres_changes") {
                add(
                    buildJsonObject {
                        put("event", "*")
                        put("schema", "public")
                        put("table", "sync_heads")
                        put("filter", "user_id=eq.${session.userId}")
                    },
                )
            }
        }
        put("access_token", session.accessToken)
    }

    private fun WebSocket.send(topic: String, event: String, payload: JsonObject) {
        // The socket reports a failure by itself when it can't send
        val _ = send(api.json.encodeToString(Message(topic, event, payload, ref = event, joinRef = JOIN_REF)))
    }

    /** Changes made before this one weren't told, so there may be some to receive. */
    private val Message.isSubscribed: Boolean
        get() = event == "system" && text("extension") == "postgres_changes" && text("status") == "ok"

    private val Message.isChangeFromOtherDevice: Boolean
        get() = event == "postgres_changes" && text("data", "record", "device_id") != deviceId

    private val Message.isHeartbeatReply: Boolean
        get() = event == "phx_reply" && topic == HEARTBEAT_TOPIC

    private val Message.isEnd: Boolean
        get() = event == "phx_close" || event == "phx_error" || (event == "phx_reply" && text("status") == "error")

    private fun Message.text(vararg path: String): String? {
        val value = path.fold(payload as JsonElement?) { element, key -> (element as? JsonObject)?.get(key) }
        return (value as? JsonPrimitive)?.contentOrNull
    }

    @Serializable
    private class Message(
        val topic: String,
        val event: String,
        val payload: JsonElement,
        val ref: String? = null,
        @SerialName("join_ref") val joinRef: String? = null,
    )

    private companion object {
        const val CHANNEL = "realtime:sync"
        const val HEARTBEAT_TOPIC = "phoenix"
        const val JOIN_REF = "1"
        const val NORMAL_CLOSURE = 1000
        val MAX_RETRY_DELAY = 60.seconds
    }
}
