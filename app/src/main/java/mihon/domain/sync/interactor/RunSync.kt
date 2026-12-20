package mihon.domain.sync.interactor

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import mihon.feature.sync.StoredSyncCursor
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncAccountManager
import mihon.feature.sync.SyncPreferences
import mihon.sync.CursorStore
import mihon.sync.RemoteProblem
import mihon.sync.SyncCursor
import mihon.sync.SyncEngine
import mihon.sync.SyncLocalStore
import mihon.sync.SyncMode
import mihon.sync.SyncOutcome
import tachiyomi.core.common.util.system.logcat
import kotlin.time.Clock

@Inject
@SingleIn(AppScope::class)
class RunSync(
    private val accountManager: SyncAccountManager,
    private val store: SyncLocalStore,
    private val preferences: SyncPreferences,
    private val createLocalBackup: CreateLocalBackup,
) {
    private val lock = Mutex()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    /** Waits for the sync that is running, if any. Returns null when there is no account to sync with. */
    suspend fun await(mode: SyncMode = SyncMode.Normal): SyncOutcome? = lock.withLock {
        val account = accountManager.getAccount() ?: return null

        _isRunning.value = true
        try {
            if (mode == SyncMode.ReplaceLocal) createLocalBackup.await()

            val outcome = sync(account, mode)
            logcat { "Sync in $mode mode: $outcome" }
            when (outcome) {
                is SyncOutcome.Success -> {
                    preferences.lastSuccessAt.set(Clock.System.now().toEpochMilliseconds())
                    preferences.lastProblem.set(null)
                }
                is SyncOutcome.RemoteUnavailable -> preferences.lastProblem.set(outcome.reason)
            }
            outcome
        } finally {
            _isRunning.value = false
        }
    }

    private suspend fun sync(account: SyncAccount, mode: SyncMode): SyncOutcome = try {
        SyncEngine(store, accountManager.getConnector(account), AccountCursorStore(account)).sync(mode)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Nobody watches most syncs, so the user only learns of it from the status
        logcat(LogPriority.ERROR, e) { "Sync failed" }
        SyncOutcome.RemoteUnavailable(RemoteProblem.Unknown)
    }

    /** Has no cursor for an account that was never synced with, which makes it a first sync. */
    private inner class AccountCursorStore(private val account: SyncAccount) : CursorStore {

        override suspend fun get(): SyncCursor? =
            preferences.cursor.get()?.takeIf { it.accountId == account.id }?.let { SyncCursor(it.value) }

        override suspend fun set(cursor: SyncCursor?) {
            if (cursor == null) {
                preferences.cursor.delete()
            } else {
                preferences.cursor.set(StoredSyncCursor(account.id, cursor.value))
            }
        }
    }
}
