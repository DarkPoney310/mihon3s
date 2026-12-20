package mihon.domain.sync.interactor

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import mihon.feature.sync.SyncPreferences
import mihon.sync.RemoteProblem

@Inject
class GetSyncStatus(
    private val runSync: RunSync,
    private val preferences: SyncPreferences,
) {

    fun subscribe(): Flow<SyncStatus> = combine(
        runSync.isRunning,
        preferences.lastSuccessAt.changes(),
        preferences.lastProblem.changes(),
    ) { isRunning, lastSuccessAt, problem ->
        SyncStatus(isRunning, lastSuccessAt.takeIf { it > 0 }, problem)
    }
}

/** [lastSuccessAt] is in epoch milliseconds, null when it never succeeded. */
data class SyncStatus(val isRunning: Boolean, val lastSuccessAt: Long?, val problem: RemoteProblem?)
