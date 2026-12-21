package eu.kanade.presentation.more.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.more.settings.screen.SettingsSyncScreen
import mihon.feature.sync.NotificationRequestAfterSignIn
import mihon.feature.sync.SupabaseSignInDialog
import mihon.feature.sync.SyncSettingsViewModel
import mihon.feature.sync.SyncSettingsViewModel.Dialog
import mihon.feature.sync.message
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Button
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

internal class SyncStep : OnboardingStep {

    private var isSignedIn by mutableStateOf(false)

    override val isComplete: Boolean = true

    override val isLeftForLater: Boolean
        get() = !isSignedIn

    @Composable
    override fun Content() {
        val handler = LocalUriHandler.current
        val viewModel = metroViewModel<SyncSettingsViewModel>()
        val state by viewModel.state.collectAsStateWithLifecycle()
        val account = state?.account

        LaunchedEffect(account) { isSignedIn = account != null }
        if (state != null) NotificationRequestAfterSignIn(account)

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            if (account != null) {
                Text(stringResource(MR.strings.onboarding_sync_done, account.email ?: account.config.projectUrl.host))
                state?.status?.problem?.let { Text(stringResource(it.message)) }
                return@Column
            }

            Text(stringResource(MR.strings.onboarding_sync_info))
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = { viewModel.showDialog(Dialog.SignIn(isChange = false)) },
            ) {
                Text(stringResource(MR.strings.sync_set_up))
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )

            Text(stringResource(MR.strings.onboarding_sync_help_info))
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = { handler.openUri(SettingsSyncScreen.GUIDE_URL) },
            ) {
                Text(stringResource(MR.strings.sync_guide))
            }
        }

        (state?.dialog as? Dialog.SignIn)?.let { SupabaseSignInDialog(it, account, viewModel) }
    }
}
