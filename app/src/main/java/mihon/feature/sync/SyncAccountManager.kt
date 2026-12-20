package mihon.feature.sync

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.activeNetworkState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import mihon.sync.SyncConnector
import mihon.sync.SyncLocalStore
import mihon.sync.supabase.InMemorySessionStore
import mihon.sync.supabase.SessionStore
import mihon.sync.supabase.SupabaseApi
import mihon.sync.supabase.SupabaseAuth
import mihon.sync.supabase.SupabaseConfig
import mihon.sync.supabase.SupabaseConnector
import mihon.sync.supabase.SupabaseSession
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The account the user is signed in to, on the service they picked. */
data class SyncAccount(val config: SupabaseConfig, val userId: String, val email: String? = null) {
    val id: String get() = "$userId@${config.projectUrl}"
}

@Inject
@SingleIn(AppScope::class)
class SyncAccountManager(
    private val context: Context,
    private val preferences: SyncPreferences,
    private val store: SyncLocalStore,
    private val networkHelper: Lazy<NetworkHelper>,
) {

    /** Null when sync is off or the user has to sign in. */
    val account: Flow<SyncAccount?> = combine(
        preferences.service.changes(),
        preferences.supabaseUrl.changes(),
        preferences.supabaseKey.changes(),
        preferences.supabaseSession.changes(),
    ) { service, url, key, session ->
        val projectUrl = url.toHttpUrlOrNull()
        if (service == SyncService.Disabled || projectUrl == null || session == null) return@combine null
        SyncAccount(SupabaseConfig(projectUrl, key), session.userId, session.email)
    }
        .distinctUntilChanged()

    private var client: SupabaseClient? = null

    suspend fun getAccount(): SyncAccount? = account.first()

    suspend fun getConnector(account: SyncAccount): SyncConnector {
        val client = getClient(account.config)
        return SupabaseConnector(client.api, client.auth, store.deviceId())
    }

    /** One that keeps working with the current account after the user left it. */
    suspend fun getLastingConnector(account: SyncAccount): SyncConnector {
        val api = createApi(account.config)
        val sessions = InMemorySessionStore(preferences.supabaseSession.get())
        return SupabaseConnector(api, SupabaseAuth(api, sessions), store.deviceId())
    }

    /**
     * Leaves the current account, if any, for this one. Returns false when the user has to confirm their email first, and
     * nothing changes when it fails.
     */
    suspend fun signIn(config: SupabaseConfig, email: String, password: String, isNewAccount: Boolean): Boolean {
        val sessions = InMemorySessionStore()
        val auth = SupabaseAuth(createApi(config), sessions)
        if (isNewAccount) {
            if (!auth.signUp(email, password)) return false
        } else {
            auth.signIn(email, password)
        }

        // Without a session in between, what is set isn't taken for an account before it's complete
        preferences.supabaseSession.delete()
        preferences.supabaseUrl.set(config.projectUrl.toString())
        preferences.supabaseKey.set(config.publicKey)
        preferences.service.set(SyncService.Supabase)
        preferences.lastProblem.set(null)
        preferences.lastSuccessAt.delete()
        preferences.supabaseSession.set(sessions.get())
        return true
    }

    /** What was synced stays on both sides. */
    suspend fun signOut() {
        val account = getAccount()
        preferences.service.set(SyncService.Disabled)
        preferences.lastProblem.set(null)
        if (account != null) getClient(account.config).auth.signOut()
        preferences.supabaseSession.delete()
    }

    private fun createApi(config: SupabaseConfig) =
        SupabaseApi(networkHelper.value.client, config) { context.activeNetworkState().isOnline }

    /** Shared by all that use the session, for them not to renew it at the same time. */
    @Synchronized
    private fun getClient(config: SupabaseConfig): SupabaseClient {
        client?.takeIf { it.api.config == config }?.let { return it }

        val api = createApi(config)
        return SupabaseClient(api, SupabaseAuth(api, PreferenceSessionStore())).also { client = it }
    }

    private class SupabaseClient(val api: SupabaseApi, val auth: SupabaseAuth)

    private inner class PreferenceSessionStore : SessionStore {
        override suspend fun get(): SupabaseSession? = preferences.supabaseSession.get()

        override suspend fun set(session: SupabaseSession?) {
            if (session == null) preferences.supabaseSession.delete() else preferences.supabaseSession.set(session)
        }
    }
}
