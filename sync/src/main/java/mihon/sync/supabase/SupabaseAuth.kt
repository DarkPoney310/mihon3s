package mihon.sync.supabase

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import mihon.sync.RemoteProblem
import mihon.sync.SyncRemoteException
import okhttp3.HttpUrl
import kotlin.time.Duration.Companion.seconds

@Serializable
data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    /** By this device's clock, in epoch milliseconds. */
    val expiresAt: Long,
    val email: String? = null,
)

interface SessionStore {
    suspend fun get(): SupabaseSession?

    suspend fun set(session: SupabaseSession?)
}

class InMemorySessionStore(private var session: SupabaseSession? = null) : SessionStore {
    override suspend fun get(): SupabaseSession? = session

    override suspend fun set(session: SupabaseSession?) {
        this.session = session
    }
}

/** The service refused to sign in or up. [code] is one of its error codes, such as `invalid_credentials`. */
class SupabaseAuthException(val code: String?, message: String?) : Exception(message)

/** The user's account on their project. */
class SupabaseAuth(
    private val api: SupabaseApi,
    private val store: SessionStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    // A refresh token can only be used once
    private val refreshLock = Mutex()

    /** Returns whether the user is signed in. If not, they have to confirm their email first. */
    suspend fun signUp(email: String, password: String): Boolean {
        val response = api.post(api.url("auth/v1/signup").build(), credentials(email, password))
        if (!response.isSuccessful) throw authException(response)

        val isConfirmed = "access_token" in api.decode<JsonObject>(response)
        if (!isConfirmed) return false
        store.set(decodeSession(response))
        return true
    }

    suspend fun signIn(email: String, password: String) {
        val response = api.post(tokenUrl("password"), credentials(email, password))
        if (!response.isSuccessful) throw authException(response)

        store.set(decodeSession(response))
    }

    /** Forgets the session even when the service can't be told. */
    suspend fun signOut() {
        val session = store.get() ?: return
        store.set(null)
        // By default, it would sign out the user's other devices too
        val url = api.url("auth/v1/logout").addQueryParameter("scope", "local").build()
        try {
            val _ = api.post(url, body = "", session.accessToken)
        } catch (_: SyncRemoteException) {
            // The session ends by itself
        }
    }

    suspend fun validSession(): SupabaseSession {
        val session = currentSession()
        val isFresh = session.expiresAt - now() > REFRESH_MARGIN.inWholeMilliseconds
        return if (isFresh) session else refreshedSession(session.accessToken)
    }

    /** Replaces the session that has [staleToken], unless it already was. */
    internal suspend fun refreshedSession(staleToken: String): SupabaseSession = refreshLock.withLock {
        val session = currentSession()
        if (session.accessToken != staleToken) return session

        val body = api.json.encodeToString(RefreshBody(session.refreshToken))
        val response = api.post(tokenUrl("refresh_token"), body)
        if (!response.isSuccessful) {
            // What's refused is the token, while a server error may pass
            if (response.code !in REFUSED_CODES) throw api.exception(response)
            store.set(null)
            throw SyncRemoteException(RemoteProblem.Unauthorized)
        }
        val newSession = decodeSession(response)
        store.set(newSession)
        newSession
    }

    private suspend fun currentSession(): SupabaseSession =
        store.get() ?: throw SyncRemoteException(RemoteProblem.Unauthorized)

    private fun tokenUrl(grantType: String): HttpUrl =
        api.url("auth/v1/token").addQueryParameter("grant_type", grantType).build()

    private fun credentials(email: String, password: String): String =
        api.json.encodeToString(CredentialsBody(email, password))

    private fun decodeSession(response: SupabaseResponse): SupabaseSession {
        val body = api.decode<SessionBody>(response)
        return SupabaseSession(
            accessToken = body.accessToken,
            refreshToken = body.refreshToken,
            userId = body.user.id,
            // The server's own time can't be compared with the clock of a device that is wrong
            expiresAt = now() + body.expiresIn.seconds.inWholeMilliseconds,
            email = body.user.email,
        )
    }

    private fun authException(response: SupabaseResponse): Exception {
        val error = api.error(response)
        val isRefusal = response.code in 400..499 && error.errorCode != null
        return if (isRefusal) SupabaseAuthException(error.errorCode, error.authMessage) else api.exception(response)
    }

    @Serializable
    private class CredentialsBody(val email: String, val password: String)

    @Serializable
    private class RefreshBody(@SerialName("refresh_token") val refreshToken: String)

    @Serializable
    private class SessionBody(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String,
        @SerialName("expires_in") val expiresIn: Long,
        val user: User,
    )

    @Serializable
    private class User(val id: String, val email: String? = null)

    private companion object {
        val REFRESH_MARGIN = 60.seconds
        val REFUSED_CODES = setOf(400, 401, 403)
    }
}
