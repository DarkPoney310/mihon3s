package mihon.domain.sync.interactor

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncAccountManager
import mihon.feature.sync.SyncNotifier
import mihon.sync.SyncConnector
import mihon.sync.SyncOutcome
import mihon.sync.SyncRemoteException
import mihon.sync.supabase.SupabaseConfig
import tachiyomi.core.common.util.system.logcat

/** Signs in to an account and merges this device with it, also when changing from another account or service. */
@Inject
class SignInToSync(
    private val accountManager: SyncAccountManager,
    private val runSync: RunSync,
    private val notifier: SyncNotifier,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    /**
     * Returns false when the user has to confirm their email first. With [erasePrevious], the account that was used until
     * now is emptied once everything is in the new one.
     */
    suspend fun await(
        config: SupabaseConfig,
        email: String,
        password: String,
        isNewAccount: Boolean,
        erasePrevious: Boolean = false,
    ): Boolean {
        val previous = accountManager.getAccount()
        val previousConnector = previous?.takeIf { erasePrevious }?.let { accountManager.getLastingConnector(it) }
        if (!accountManager.signIn(config, email, password, isNewAccount)) return false

        // It goes on after the user has left the screen
        scope.launch {
            val outcome = runSync.await()
            if (previousConnector != null && outcome is SyncOutcome.Success) erase(previous, previousConnector)
        }
        return true
    }

    private suspend fun erase(previous: SyncAccount, connector: SyncConnector) {
        // It may be the same account again, even at another address, or the user may have gone back to it already
        if (accountManager.getAccount()?.userId == previous.userId) return
        try {
            connector.eraseAll()
        } catch (e: SyncRemoteException) {
            logcat(LogPriority.ERROR, e) { "Couldn't erase the previous account" }
            notifier.showEraseFailed(previous)
        }
    }
}
