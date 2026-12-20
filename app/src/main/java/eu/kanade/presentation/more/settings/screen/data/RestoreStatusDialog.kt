package eu.kanade.presentation.more.settings.screen.data

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.RestoreBannerState
import eu.kanade.tachiyomi.data.backup.restore.RestoreStatus
import kotlinx.coroutines.delay
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Composable
fun RestoreStatusDialog(
    status: RestoreStatus,
    onHide: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onShowErrors: () -> Unit,
) {
    when (status) {
        is RestoreStatus.Running -> RunningDialog(status, onHide, onCancel)
        is RestoreStatus.Completed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(text = stringResource(MR.strings.restore_completed)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = pluralStringResource(
                            MR.plurals.restore_status_entries_restored,
                            status.entriesRestored,
                            status.entriesRestored,
                            formatDuration(status.durationMs),
                        ),
                    )
                    if (status.errorCount > 0) {
                        Text(
                            text = pluralStringResource(
                                MR.plurals.restore_status_errors,
                                status.errorCount,
                                status.errorCount,
                            ),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text(text = stringResource(MR.strings.action_ok)) }
            },
            dismissButton = if (status.errorLog != null) {
                {
                    TextButton(onClick = onShowErrors) { Text(text = stringResource(MR.strings.action_show_errors)) }
                }
            } else {
                null
            },
        )
        is RestoreStatus.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(text = stringResource(MR.strings.restoring_backup_error)) },
            text = status.message?.let { message -> { Text(text = message) } },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text(text = stringResource(MR.strings.action_ok)) }
            },
        )
    }
}

@Composable
private fun RunningDialog(status: RestoreStatus.Running, onHide: () -> Unit, onCancel: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1.seconds)
            now = System.currentTimeMillis()
        }
    }

    AlertDialog(
        // Hiding is a choice of its own, so a tap beside the window doesn't do it
        onDismissRequest = {},
        title = { Text(text = stringResource(MR.strings.restoring_backup)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (status.total == 0) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { status.done.toFloat() / status.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    text = status.current.ifEmpty { stringResource(MR.strings.restore_status_reading) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
                if (status.entriesTotal > 0) {
                    Text(
                        text = stringResource(
                            MR.strings.restore_status_entries,
                            status.entriesDone,
                            status.entriesTotal,
                        ),
                    )
                }
                Text(
                    text = stringResource(
                        MR.strings.restore_status_elapsed,
                        formatDuration(now - status.startedAt),
                    ),
                )
                if (status.errorCount > 0) {
                    Text(
                        text = pluralStringResource(
                            MR.plurals.restore_status_errors,
                            status.errorCount,
                            status.errorCount,
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = stringResource(MR.strings.restore_status_hide_info),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onHide) { Text(text = stringResource(MR.strings.action_hide)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(text = stringResource(MR.strings.action_cancel)) }
        },
    )
}

@Composable
private fun formatDuration(millis: Long): String {
    val duration = millis.coerceAtLeast(0).milliseconds
    val minutes = duration.inWholeMinutes
    val seconds = duration.inWholeSeconds - minutes * 60
    return stringResource(MR.strings.restore_duration, minutes, seconds)
}

@Composable
fun restoreBannerState(status: RestoreStatus): RestoreBannerState = when (status) {
    is RestoreStatus.Running -> {
        val percent = if (status.total == 0) 0 else status.done * 100 / status.total
        RestoreBannerState(stringResource(MR.strings.restore_banner_running, percent), isRunning = true)
    }
    is RestoreStatus.Completed -> RestoreBannerState(
        stringResource(MR.strings.restore_banner_completed),
        isRunning = false,
    )
    is RestoreStatus.Failed -> RestoreBannerState(stringResource(MR.strings.restore_banner_failed), isRunning = false)
}
