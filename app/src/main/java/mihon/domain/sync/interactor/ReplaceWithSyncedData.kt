package mihon.domain.sync.interactor

import dev.zacsweers.metro.Inject
import mihon.feature.sync.SyncAccountManager
import mihon.sync.SyncMode
import mihon.sync.SyncOutcome

/** Drops what this device has for what the account has, after saving a backup. */
@Inject
class ReplaceWithSyncedData(
    private val accountManager: SyncAccountManager,
    private val runSync: RunSync,
) {

    suspend fun await(): Result {
        val account = accountManager.getAccount() ?: return Result.Failed
        // It would leave the device empty
        if (accountManager.getConnector(account).pull(cursor = null).records.isEmpty()) return Result.AccountIsEmpty

        val outcome = runSync.await(SyncMode.ReplaceLocal)
        return if (outcome is SyncOutcome.Success) Result.Done else Result.Failed
    }

    enum class Result {
        Done,
        AccountIsEmpty,
        Failed,
    }
}
