package mihon.feature.sync

import android.content.Context
import androidx.core.app.NotificationCompat
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notify
import mihon.sync.RemoteProblem
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

@Inject
class SyncNotifier(
    private val context: Context,
) {

    /** [share] is how much of the storage is used, from 0 to 1. */
    fun showStorageWarning(account: SyncAccount, share: Double) {
        show(
            id = Notifications.ID_SYNC_STORAGE,
            account = account,
            title = storageTitle(share),
            text = context.stringResource(MR.strings.sync_storage_warning_text),
        )
    }

    fun showStorageAlmostFull(account: SyncAccount, share: Double, hasReducedHistory: Boolean) {
        val text = if (hasReducedHistory) {
            MR.strings.sync_storage_reduced_history_text
        } else {
            MR.strings.sync_storage_warning_text
        }
        show(Notifications.ID_SYNC_STORAGE, account, storageTitle(share), context.stringResource(text))
    }

    /** Only tells of the problems the user has to solve on the service itself. */
    fun showProblem(account: SyncAccount, problem: RemoteProblem) {
        val (title: StringResource, text: StringResource) = when (problem) {
            RemoteProblem.Paused -> MR.strings.sync_paused_title to MR.strings.sync_paused_text
            RemoteProblem.ReadOnly -> MR.strings.sync_read_only_title to MR.strings.sync_read_only_text
            else -> return
        }
        show(Notifications.ID_SYNC_PROBLEM, account, context.stringResource(title), context.stringResource(text))
    }

    fun showEraseFailed(account: SyncAccount) = show(
        id = Notifications.ID_SYNC_PROBLEM,
        account = account,
        title = context.stringResource(MR.strings.sync_erase_failed_title),
        text = context.stringResource(MR.strings.sync_erase_failed_text, account.config.projectUrl.host),
    )

    fun cancelProblem() = context.cancelNotification(Notifications.ID_SYNC_PROBLEM)

    private fun storageTitle(share: Double) =
        context.stringResource(MR.strings.sync_storage_title, (share * 100).toInt())

    private fun show(id: Int, account: SyncAccount, title: String, text: String) {
        context.notify(id, Notifications.CHANNEL_SYNC) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle(title)
            setContentText(text)
            setStyle(NotificationCompat.BigTextStyle().bigText(text))
            setAutoCancel(true)
            account.config.dashboardUrl?.let { setContentIntent(NotificationHandler.openUrl(context, it)) }
        }
    }
}
