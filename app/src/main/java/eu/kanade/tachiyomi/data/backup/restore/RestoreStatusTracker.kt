package eu.kanade.tachiyomi.data.backup.restore

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** What the running or last restore is at, for the app to show it. Null when there is nothing to show. */
@Inject
@SingleIn(AppScope::class)
class RestoreStatusTracker {

    val status: StateFlow<RestoreStatus?>
        field = MutableStateFlow<RestoreStatus?>(null)

    /** The user hid the status to do something else, which leaves only the banner. */
    val isHidden: StateFlow<Boolean>
        field = MutableStateFlow(false)

    fun start() {
        status.value = RestoreStatus.Running(startedAt = System.currentTimeMillis())
        isHidden.value = false
    }

    fun update(transform: (RestoreStatus.Running) -> RestoreStatus.Running) {
        status.update { if (it is RestoreStatus.Running) transform(it) else it }
    }

    fun complete(durationMs: Long, entriesRestored: Int, errorCount: Int, errorLog: Uri?) {
        status.value = RestoreStatus.Completed(durationMs, entriesRestored, errorCount, errorLog)
    }

    fun fail(message: String?) {
        status.value = RestoreStatus.Failed(message)
    }

    fun hide() {
        isHidden.value = true
    }

    fun show() {
        isHidden.value = false
    }

    /** Once the user has seen how it ended. */
    fun dismiss() {
        status.update { if (it is RestoreStatus.Running) it else null }
        isHidden.value = false
    }
}

sealed interface RestoreStatus {

    data class Running(
        val startedAt: Long,
        /** What is being restored, such as a step or the title of an entry. Empty while the backup is read. */
        val current: String = "",
        /** Steps and entries together, 0 while it isn't known yet. */
        val done: Int = 0,
        val total: Int = 0,
        val entriesDone: Int = 0,
        val entriesTotal: Int = 0,
        val errorCount: Int = 0,
    ) : RestoreStatus

    data class Completed(
        val durationMs: Long,
        val entriesRestored: Int,
        val errorCount: Int,
        /** Null when nothing went wrong. */
        val errorLog: Uri?,
    ) : RestoreStatus

    data class Failed(val message: String?) : RestoreStatus
}
