package mihon.feature.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.util.system.workManager
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import mihon.domain.sync.interactor.RunSync
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, workerParams: WorkerParameters) : CoroutineWorker(context, workerParams) {

    private val graph: AppGraph = context.metroGraph()

    @Inject private lateinit var runSync: RunSync

    /** A failure isn't retried, as the periodic work soon comes again. */
    override suspend fun doWork(): Result {
        graph.inject(this)

        val _ = runSync.await()
        return Result.success()
    }

    companion object {
        private const val TAG_PERIODIC = "Sync"
        private const val TAG_ONCE = "Sync:once"

        private val constraints = Constraints(requiredNetworkType = NetworkType.CONNECTED)

        fun setupTask(context: Context, isEnabled: Boolean) {
            if (!isEnabled) {
                context.workManager.cancelUniqueWork(TAG_PERIODIC)
                context.workManager.cancelUniqueWork(TAG_ONCE)
                return
            }

            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .addTag(TAG_PERIODIC)
                .build()
            context.workManager.enqueueUniquePeriodicWork(TAG_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun startNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .addTag(TAG_ONCE)
                .build()
            context.workManager.enqueueUniqueWork(TAG_ONCE, ExistingWorkPolicy.KEEP, request)
        }
    }
}
