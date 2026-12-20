package eu.kanade.presentation.more.settings.screen

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.widget.BasePreferenceWidget
import eu.kanade.presentation.more.settings.widget.PrefsHorizontalPadding
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.serialization.Serializable
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MissingExtensionsRoute
import mihon.domain.sync.interactor.SyncStatus
import mihon.feature.sync.HistoryRetention
import mihon.feature.sync.SupabaseSignInDialog
import mihon.feature.sync.SyncAccount
import mihon.feature.sync.SyncSettingsViewModel
import mihon.feature.sync.SyncSettingsViewModel.Dialog
import mihon.feature.sync.message
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Help
import mihon.sync.SyncUsage
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.secondaryItemAlpha

@Serializable
data object SettingsSyncScreen : SearchableSettings {

    private const val GUIDE_URL = "https://github.com/DarkPoney310/mihon3s/blob/main/docs/sync/supabase-cloud.md"

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_sync

    @Composable
    override fun RowScope.AppBarAction() {
        val uriHandler = LocalUriHandler.current
        IconButton(onClick = { uriHandler.openUri(GUIDE_URL) }) {
            Icon(
                imageVector = MaterialSymbols.AutoMirroredRounded.Help,
                contentDescription = stringResource(MR.strings.sync_guide),
            )
        }
    }

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val viewModel = metroViewModel<SyncSettingsViewModel>()
        val currentState by viewModel.state.collectAsStateWithLifecycle()

        LaunchedEffect(Unit) {
            viewModel.messages.collect(context::toast)
        }
        val state = currentState ?: return emptyList()
        Dialogs(state, viewModel)

        val account = state.account ?: return getSignedOutPreferences(state, viewModel)
        return listOf(
            getStatusGroup(account, state, viewModel),
            getExtensionsGroup(state.missingExtensionCount),
            getAdvancedGroup(viewModel),
        )
    }

    @Composable
    private fun getSignedOutPreferences(
        state: SyncSettingsViewModel.State,
        viewModel: SyncSettingsViewModel,
    ): List<Preference> {
        val uriHandler = LocalUriHandler.current
        return listOf(
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.sync_set_up),
                subtitle = state.status.problem?.let { stringResource(it.message) }
                    ?: stringResource(MR.strings.sync_set_up_summary),
                onClick = { viewModel.showDialog(Dialog.SignIn(isChange = false)) },
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.sync_guide),
                subtitle = stringResource(MR.strings.sync_guide_summary),
                onClick = { uriHandler.openUri(GUIDE_URL) },
            ),
            Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.sync_info)),
        )
    }

    @Composable
    private fun getStatusGroup(
        account: SyncAccount,
        state: SyncSettingsViewModel.State,
        viewModel: SyncSettingsViewModel,
    ) = Preference.PreferenceGroup(
        title = account.email ?: account.config.projectUrl.host,
        preferenceItems = listOf(
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.sync_now),
                subtitle = statusText(state.status),
                onClick = viewModel::syncNow,
            ),
            Preference.PreferenceItem.CustomPreference(
                title = stringResource(MR.strings.sync_storage),
            ) {
                // Here and not above, as the settings search reads the titles of every screen
                LaunchedEffect(state.status.lastSuccessAt) { viewModel.loadUsage() }
                state.usage?.let { StorageWidget(it) }
            },
            Preference.PreferenceItem.ListPreference(
                preference = viewModel.preferences.historyRetention,
                entries = mapOf(
                    HistoryRetention.All to stringResource(MR.strings.sync_history_all),
                    HistoryRetention.OneYear to stringResource(MR.strings.sync_history_one_year),
                    HistoryRetention.SixMonths to stringResource(MR.strings.sync_history_six_months),
                    HistoryRetention.ThreeMonths to stringResource(MR.strings.sync_history_three_months),
                ),
                title = stringResource(MR.strings.sync_history),
                onValueChanged = {
                    viewModel.setHistoryRetention(it)
                    true
                },
            ),
        ),
    )

    @Composable
    private fun getExtensionsGroup(missingCount: Int): Preference.PreferenceGroup {
        val navigator = LocalNavigator.current
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.label_extensions),
            preferenceItems = listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.sync_missing_extensions),
                    subtitle = if (missingCount > 0) {
                        pluralStringResource(MR.plurals.sync_missing_extensions_count, missingCount, missingCount)
                    } else {
                        stringResource(MR.strings.sync_missing_extensions_summary)
                    },
                    onClick = { navigator.push(MissingExtensionsRoute) },
                ),
            ),
        )
    }

    @Composable
    private fun getAdvancedGroup(viewModel: SyncSettingsViewModel) = Preference.PreferenceGroup(
        title = stringResource(MR.strings.pref_category_advanced),
        preferenceItems = listOf(
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.sync_change_service),
                subtitle = stringResource(MR.strings.sync_change_service_summary),
                onClick = { viewModel.showDialog(Dialog.SignIn(isChange = true)) },
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.sync_replace),
                subtitle = stringResource(MR.strings.sync_replace_summary),
                onClick = { viewModel.showDialog(Dialog.ReplaceLocalData) },
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(MR.strings.logout),
                subtitle = stringResource(MR.strings.sync_sign_out_summary),
                onClick = { viewModel.showDialog(Dialog.SignOut) },
            ),
        ),
    )

    @Composable
    private fun statusText(status: SyncStatus): String {
        if (status.isRunning) return stringResource(MR.strings.sync_running)

        val lastSuccess = status.lastSuccessAt?.let {
            stringResource(MR.strings.sync_last_success, relativeTimeSpanString(it))
        }
        return listOfNotNull(status.problem?.let { stringResource(it.message) }, lastSuccess)
            .joinToString("\n")
            .ifEmpty { stringResource(MR.strings.sync_never) }
    }

    @Composable
    private fun StorageWidget(usage: SyncUsage) {
        val context = LocalContext.current
        val used = Formatter.formatShortFileSize(context, usage.usedBytes)
        val limit = usage.limitBytes
        BasePreferenceWidget(
            title = stringResource(MR.strings.sync_storage),
            subcomponent = {
                Column(
                    modifier = Modifier.padding(horizontal = PrefsHorizontalPadding),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                ) {
                    if (limit != null) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.small)
                                .fillMaxWidth()
                                .height(12.dp),
                            progress = { (usage.usedBytes / limit.toFloat()).coerceIn(0f, 1f) },
                        )
                    }
                    Text(
                        text = if (limit != null) {
                            val total = Formatter.formatShortFileSize(context, limit)
                            stringResource(MR.strings.sync_storage_used_of, used, total)
                        } else {
                            stringResource(MR.strings.used_cache, used)
                        },
                        modifier = Modifier.secondaryItemAlpha(),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
        )
    }

    @Composable
    private fun Dialogs(state: SyncSettingsViewModel.State, viewModel: SyncSettingsViewModel) {
        when (val dialog = state.dialog) {
            null -> {}
            is Dialog.SignIn -> SupabaseSignInDialog(
                dialog = dialog,
                // Going back to the same project is the likely case only after signing out
                initialUrl = if (dialog.isChange) "" else viewModel.preferences.supabaseUrl.get(),
                initialKey = if (dialog.isChange) "" else viewModel.preferences.supabaseKey.get(),
                initialEmail = state.account?.email.orEmpty(),
                onDismissRequest = viewModel::dismissDialog,
                onSignIn = viewModel::signIn,
            )
            Dialog.ReplaceLocalData -> ConfirmDialog(
                title = MR.strings.sync_replace,
                text = MR.strings.sync_replace_confirm,
                confirm = MR.strings.sync_replace_action,
                onConfirm = viewModel::replaceLocalData,
                onDismissRequest = viewModel::dismissDialog,
            )
            Dialog.SignOut -> ConfirmDialog(
                title = MR.strings.logout,
                text = MR.strings.sync_sign_out_confirm,
                confirm = MR.strings.logout,
                onConfirm = viewModel::signOut,
                onDismissRequest = viewModel::dismissDialog,
            )
        }
    }

    @Composable
    private fun ConfirmDialog(
        title: StringResource,
        text: StringResource,
        confirm: StringResource,
        onConfirm: () -> Unit,
        onDismissRequest: () -> Unit,
    ) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            title = { Text(text = stringResource(title)) },
            text = { Text(text = stringResource(text)) },
            confirmButton = {
                TextButton(onClick = onConfirm) { Text(text = stringResource(confirm)) }
            },
            dismissButton = {
                TextButton(onClick = onDismissRequest) { Text(text = stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}
