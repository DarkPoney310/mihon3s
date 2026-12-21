package mihon.feature.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import eu.kanade.presentation.util.rememberNotificationRequest
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Asks to allow notifications once the user has signed in, as sync only tells of a paused project or a full storage
 * through them. Goes where the sign-in dialog is shown, which is gone by then.
 */
@Composable
fun NotificationRequestAfterSignIn(account: SyncAccount?) {
    val requestNotifications = rememberNotificationRequest()
    var wasSignedOut by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(account) {
        if (account != null && wasSignedOut) requestNotifications()
        wasSignedOut = account == null
    }
}

/** [account] is the one the user is signed in to, if any. */
@Composable
fun SupabaseSignInDialog(
    dialog: SyncSettingsViewModel.Dialog.SignIn,
    account: SyncAccount?,
    viewModel: SyncSettingsViewModel,
) {
    SupabaseSignInDialog(
        dialog = dialog,
        // Going back to the same project is the likely case only after signing out
        initialUrl = if (dialog.isChange) "" else viewModel.preferences.supabaseUrl.get(),
        initialKey = if (dialog.isChange) "" else viewModel.preferences.supabaseKey.get(),
        initialEmail = account?.email.orEmpty(),
        onDismissRequest = viewModel::dismissDialog,
        onSignIn = viewModel::signIn,
    )
}

@Composable
private fun SupabaseSignInDialog(
    dialog: SyncSettingsViewModel.Dialog.SignIn,
    initialUrl: String,
    initialKey: String,
    initialEmail: String,
    onDismissRequest: () -> Unit,
    onSignIn: (
        url: String,
        key: String,
        email: String,
        password: String,
        isNewAccount: Boolean,
        erasePrevious: Boolean,
    ) -> Unit,
) {
    val url = rememberTextFieldState(initialUrl)
    val key = rememberTextFieldState(initialKey)
    val email = rememberTextFieldState(initialEmail)
    // Not kept when the app is closed in the background, as this would write it to the storage
    val password = remember { TextFieldState() }
    var erasePrevious by rememberSaveable { mutableStateOf(false) }

    val canSubmit = !dialog.isProcessing && listOf(url, key, email, password).all { it.text.isNotBlank() }
    val submit = { isNewAccount: Boolean ->
        onSignIn(
            url.text.toString(),
            key.text.toString(),
            email.text.toString(),
            password.text.toString(),
            isNewAccount,
            dialog.isChange && erasePrevious,
        )
    }

    AlertDialog(
        onDismissRequest = { if (!dialog.isProcessing) onDismissRequest() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(
                        if (dialog.isChange) MR.strings.sync_change_service else MR.strings.sync_set_up,
                    ),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismissRequest, enabled = !dialog.isProcessing) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Close,
                        contentDescription = stringResource(MR.strings.action_close),
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                Text(text = stringResource(MR.strings.sync_sign_in_info))
                SignInTextField(
                    state = url,
                    label = stringResource(MR.strings.sync_project_url),
                    placeholder = "https://….supabase.co",
                    keyboardType = KeyboardType.Uri,
                )
                SignInTextField(state = key, label = stringResource(MR.strings.sync_public_key))
                SignInTextField(
                    state = email,
                    label = stringResource(MR.strings.email),
                    keyboardType = KeyboardType.Email,
                    modifier = Modifier.semantics { contentType = ContentType.Username + ContentType.EmailAddress },
                )
                PasswordTextField(password)
                if (url.text.trim().startsWith("http://")) {
                    Text(
                        text = stringResource(MR.strings.sync_unencrypted_warning),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (dialog.isChange) {
                    LabeledCheckbox(
                        label = stringResource(MR.strings.sync_erase_previous),
                        checked = erasePrevious,
                        onCheckedChange = { erasePrevious = it },
                    )
                }
                dialog.error?.let { error ->
                    Text(
                        text = listOfNotNull(stringResource(error.message), error.details).joinToString("\n"),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Button(modifier = Modifier.fillMaxWidth(), enabled = canSubmit, onClick = { submit(false) }) {
                    Text(stringResource(if (dialog.isProcessing) MR.strings.logging_in else MR.strings.login))
                }
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = canSubmit, onClick = { submit(true) }) {
                    Text(stringResource(MR.strings.sync_create_account))
                }
            }
        },
    )
}

@Composable
private fun SignInTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Ascii,
) {
    OutlinedTextField(
        modifier = modifier.fillMaxWidth(),
        state = state,
        label = { Text(text = label) },
        placeholder = placeholder?.let { { Text(text = it) } },
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = keyboardType,
            imeAction = ImeAction.Next,
        ),
        lineLimits = TextFieldLineLimits.SingleLine,
    )
}

@Composable
private fun PasswordTextField(state: TextFieldState) {
    var isHidden by remember { mutableStateOf(true) }
    OutlinedSecureTextField(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentType = ContentType.Password },
        state = state,
        label = { Text(text = stringResource(MR.strings.password)) },
        trailingIcon = {
            IconButton(onClick = { isHidden = !isHidden }) {
                Icon(
                    imageVector = if (isHidden) {
                        MaterialSymbols.RoundedFilled.Visibility
                    } else {
                        MaterialSymbols.RoundedFilled.VisibilityOff
                    },
                    contentDescription = null,
                )
            }
        },
        textObfuscationMode = if (isHidden) TextObfuscationMode.Hidden else TextObfuscationMode.Visible,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    )
}
