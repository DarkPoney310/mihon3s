package mihon.feature.sync

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.util.system.networkAvailableAsFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.sync.interactor.GetUnfetchedManga
import mihon.domain.sync.interactor.RunSync
import mihon.sync.SyncLocalStore
import tachiyomi.core.common.util.system.logcat
import kotlin.time.Duration.Companion.seconds

/** Runs a sync when something changes here or elsewhere, for as long as the user is signed in. */
@Inject
@SingleIn(AppScope::class)
class SyncScheduler(
    private val context: Context,
    @AppCoroutineScope private val scope: CoroutineScope,
    private val accountManager: SyncAccountManager,
    private val store: SyncLocalStore,
    private val runSync: RunSync,
    private val getUnfetchedManga: GetUnfetchedManga,
) {
    private val isForeground = MutableStateFlow(false)
    private val isReaderOpen = MutableStateFlow(false)

    // What is requested while a sync runs ends up in a single one after it
    private val requests = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        scope.launch {
            for (request in requests) {
                val _ = runSync.await()
            }
        }
        scope.launch {
            accountManager.account.collectLatest { account ->
                SyncWorker.setupTask(context, isEnabled = account != null)
                if (account != null) follow(account)
            }
        }
    }

    fun onAppForeground() {
        isForeground.value = true
    }

    fun onAppBackground() {
        isForeground.value = false
    }

    fun onReaderOpened() {
        isReaderOpen.value = true
    }

    fun onReaderClosed() {
        isReaderOpen.value = false
    }

    private suspend fun follow(account: SyncAccount) = coroutineScope {
        launch {
            store.localChanges().collectLatest {
                delay(LOCAL_CHANGE_DELAY)
                // The progress is saved page after page, and each time the whole manga would be sent
                withTimeoutOrNull(READER_CHANGE_DELAY - LOCAL_CHANGE_DELAY) { isReaderOpen.first { !it } }
                requests.send(Unit)
            }
        }
        launch {
            getUnfetchedManga.subscribe()
                // A first sync brings them a few at a time
                .debounce(UNFETCHED_DELAY)
                .filter { it.isNotEmpty() }
                .collect { LibraryUpdateWorker.fetchUnfetched(context) }
        }

        // The process can also start in the background, where there is nothing to do yet
        isForeground.dropWhile { !it }.collectLatest { isForeground ->
            if (isForeground) {
                // Waiting for the next attempt to connect would keep changes for up to a minute after being offline
                context.networkAvailableAsFlow().collectLatest {
                    requests.send(Unit)
                    accountManager.getConnector(account).remoteChanges()
                        .catch { logcat(LogPriority.WARN, it) { "Stopped listening to the sync service" } }
                        .collect { requests.send(Unit) }
                }
            } else {
                // The process may not live long enough to push the last changes by itself
                SyncWorker.startNow(context)
            }
        }
    }

    private companion object {
        val LOCAL_CHANGE_DELAY = 5.seconds
        val READER_CHANGE_DELAY = 60.seconds
        val UNFETCHED_DELAY = 10.seconds
    }
}
