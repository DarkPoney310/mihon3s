package mihon.domain.sync.interactor

import dev.zacsweers.metro.Inject
import mihon.feature.sync.HistoryRetention
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncNotifier
import mihon.feature.sync.SyncPreferences
import mihon.sync.SyncConnector
import mihon.sync.SyncLocalStore
import mihon.sync.SyncUsage
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/** Keeps what is synced small, and warns before the service is full. */
@Inject
class EnforceSyncQuota(
    private val store: SyncLocalStore,
    private val preferences: SyncPreferences,
    private val notifier: SyncNotifier,
) {

    /** Does its work once a day. [push] sends what it made pending. */
    suspend fun await(account: SyncAccount, connector: SyncConnector, push: suspend () -> Unit) {
        val now = Clock.System.now().toEpochMilliseconds()
        if (now - preferences.lastCleanupAt.get() < CLEANUP_INTERVAL.inWholeMilliseconds) return

        updateHistorySince(now, push)
        purge(now - KEPT_FOR.inWholeMilliseconds, connector)

        val share = connector.usage().share
        if (share != null) enforce(share, account, connector, now, push)
        preferences.lastCleanupAt.set(now)
    }

    private suspend fun updateHistorySince(now: Long, push: suspend () -> Unit) {
        val previous = preferences.historySince.get()
        val since = preferences.historyRetention.get().duration?.let { now - it.inWholeMilliseconds } ?: 0
        if (since == previous) return

        // The history in between is either dropped from the service or sent again
        store.markHistoryPending(from = minOf(previous, since), until = maxOf(previous, since))
        preferences.historySince.set(since)
        push()
    }

    private suspend fun purge(before: Long, connector: SyncConnector) {
        val abandoned = store.abandonedRecords(changedBefore = before)
        connector.purge(abandoned, deletedBefore = before)
        store.markPurged(abandoned.keys)
    }

    private suspend fun enforce(
        share: Double,
        account: SyncAccount,
        connector: SyncConnector,
        now: Long,
        push: suspend () -> Unit,
    ) {
        if (share < WARNING_SHARE) {
            preferences.warnedOfStorage.set(false)
            preferences.reducedHistory.set(false)
            return
        }
        if (share < FULL_SHARE) {
            if (!preferences.warnedOfStorage.get()) notifier.showStorageWarning(account, share)
            preferences.warnedOfStorage.set(true)
            return
        }

        preferences.warnedOfStorage.set(true)
        val reducesHistory = !preferences.reducedHistory.get() && preferences.historyRetention.get().isOverSixMonths
        if (reducesHistory) {
            preferences.historyRetention.set(HistoryRetention.SixMonths)
            preferences.reducedHistory.set(true)
            updateHistorySince(now, push)
        }
        val shareLeft = if (reducesHistory) connector.usage().share ?: share else share
        if (reducesHistory || shareLeft >= FULL_SHARE) {
            notifier.showStorageAlmostFull(account, shareLeft, hasReducedHistory = reducesHistory)
        }
    }

    private val SyncUsage.share: Double?
        get() = limitBytes?.let { usedBytes.toDouble() / it }

    private val HistoryRetention.isOverSixMonths: Boolean
        get() = duration == null || duration > HistoryRetention.SixMonths.duration!!

    private companion object {
        val CLEANUP_INTERVAL: Duration = 1.days
        val KEPT_FOR: Duration = 90.days
        const val WARNING_SHARE = 0.7
        const val FULL_SHARE = 0.9
    }
}
