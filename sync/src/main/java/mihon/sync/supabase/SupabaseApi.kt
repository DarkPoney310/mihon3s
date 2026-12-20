package mihon.sync.supabase

import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.jsonMime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import mihon.sync.RemoteProblem
import mihon.sync.SyncRemoteException
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.net.UnknownHostException

/** [publicKey] is the project's publishable key, or its older anon key. */
data class SupabaseConfig(val projectUrl: HttpUrl, val publicKey: String) {

    /** False when the user runs Supabase on their own server. */
    val isHosted: Boolean get() = projectUrl.host.endsWith(".supabase.co")

    /** Where the user manages their project, null on their own server as there is no telling. */
    val dashboardUrl: String?
        get() = if (isHosted) "https://supabase.com/dashboard/project/${projectUrl.host.substringBefore('.')}" else null
}

/** Sends requests to the project and turns what goes wrong into a [SyncRemoteException]. */
class SupabaseApi(
    private val client: OkHttpClient,
    val config: SupabaseConfig,
    private val isOnline: () -> Boolean,
) {

    internal val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        // The error codes of the authentication come as numbers, and those of the REST API as text
        isLenient = true
    }

    internal fun url(path: String): HttpUrl.Builder = config.projectUrl.newBuilder().addPathSegments(path)

    internal suspend fun get(url: HttpUrl, accessToken: String): SupabaseResponse =
        send(Request.Builder().url(url), accessToken)

    internal suspend fun post(url: HttpUrl, body: String, accessToken: String? = null): SupabaseResponse =
        send(Request.Builder().url(url).post(body.toRequestBody(jsonMime)), accessToken)

    internal fun openWebSocket(url: HttpUrl, listener: WebSocketListener): WebSocket =
        client.newWebSocket(Request.Builder().url(url).build(), listener)

    private suspend fun send(request: Request.Builder, accessToken: String?): SupabaseResponse {
        request.header("apikey", config.publicKey)
        if (accessToken != null) request.header("Authorization", "Bearer $accessToken")

        return try {
            client.newCall(request.build()).await().use { response ->
                SupabaseResponse(response.code, withContext(Dispatchers.IO) { response.body.string() })
            }
        } catch (e: IOException) {
            throw SyncRemoteException(connectionProblem(e), e)
        }
    }

    // The address of a paused project doesn't exist anymore
    private fun connectionProblem(e: IOException): RemoteProblem =
        if (config.isHosted && e.isUnknownHost() && isOnline()) RemoteProblem.Paused else RemoteProblem.Offline

    private fun IOException.isUnknownHost() = generateSequence<Throwable>(this) { it.cause }
        .any { it is UnknownHostException }

    /** A response that isn't the expected one doesn't come from a Supabase project. */
    internal inline fun <reified T> decode(response: SupabaseResponse): T = try {
        json.decodeFromString<T>(response.body)
    } catch (_: SerializationException) {
        throw exception(response)
    }

    internal fun error(response: SupabaseResponse): SupabaseError = try {
        json.decodeFromString(response.body)
    } catch (_: SerializationException) {
        SupabaseError()
    }

    internal fun problem(response: SupabaseResponse): RemoteProblem = when {
        response.code == HTTP_PROJECT_PAUSED -> RemoteProblem.Paused
        "read-only transaction" in response.body -> RemoteProblem.ReadOnly
        error(response).code in NOT_SET_UP_CODES -> RemoteProblem.NotSetUp
        response.code == HTTP_UNAUTHORIZED -> RemoteProblem.Unauthorized
        else -> RemoteProblem.Unknown
    }

    internal fun exception(response: SupabaseResponse) =
        SyncRemoteException(problem(response), IOException("HTTP ${response.code}: ${response.body.take(500)}"))

    internal companion object {
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_PROJECT_PAUSED = 540

        /** The function or table isn't there, or isn't granted, for the REST API and for Postgres. */
        val NOT_SET_UP_CODES = setOf("PGRST202", "PGRST205", "42P01", "42883", "42501")
    }
}

internal class SupabaseResponse(val code: Int, val body: String) {
    val isSuccessful: Boolean get() = code in 200..299
}

/** Errors of the REST API have [code] and [message], those of the authentication [errorCode] and [authMessage]. */
@Serializable
internal class SupabaseError(
    val code: String? = null,
    val message: String? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("msg") val authMessage: String? = null,
)
