package mihon.feature.sync

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.settings.screen.browse.components.ExtensionStoreConfirmDialog
import eu.kanade.tachiyomi.extension.model.InstallStep
import mihon.core.navigation.LocalNavigator
import mihon.domain.sync.interactor.MissingExtension
import mihon.sync.UnknownExtensionStore
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen

@Composable
fun MissingExtensionsScreen() {
    val navigator = LocalNavigator.current
    val viewModel = metroViewModel<MissingExtensionsViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(MR.strings.sync_missing_extensions),
                navigateUp = navigator::pop,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { contentPadding ->
        val success = state as? MissingExtensionsViewModel.State.Success ?: run {
            LoadingScreen()
            return@Scaffold
        }
        if (success.extensions.isEmpty() && success.stores.isEmpty()) {
            EmptyScreen(MR.strings.sync_no_missing_extensions)
            return@Scaffold
        }

        ScrollbarLazyColumn(contentPadding = contentPadding) {
            if (success.stores.isNotEmpty()) {
                item { ListGroupHeader(stringResource(MR.strings.sync_unknown_stores)) }
                items(success.stores, key = { it.indexUrl }) { store ->
                    StoreItem(store, onAdd = { viewModel.showAddStore(store) }, Modifier.animateItem())
                }
            }
            if (success.extensions.isNotEmpty()) {
                item { ListGroupHeader(stringResource(MR.strings.label_extensions)) }
                items(success.extensions, key = { it.pkgName }) { extension ->
                    ExtensionItem(
                        extension = extension,
                        installStep = success.installSteps[extension.pkgName] ?: InstallStep.Idle,
                        onInstall = { extension.available?.let(viewModel::install) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
        success.dialog?.let { dialog ->
            ExtensionStoreConfirmDialog(
                onDismissRequest = viewModel::dismissDialog,
                onCreate = { viewModel.addStore(dialog.url) },
                storeIndexUrl = dialog.url,
                storeAlreadyExists = false,
                processing = dialog.isProcessing,
                errorMessage = dialog.errorMessage,
            )
        }
    }
}

@Composable
private fun StoreItem(store: UnknownExtensionStore, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        modifier = modifier,
        supportingContent = { Text(text = store.indexUrl) },
        trailingContent = {
            TextButton(onClick = onAdd) { Text(text = stringResource(MR.strings.action_add)) }
        },
    ) {
        Text(text = store.name)
    }
}

@Composable
private fun ExtensionItem(
    extension: MissingExtension,
    installStep: InstallStep,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isOlder = extension.installedVersionCode != null
    ListItem(
        modifier = modifier,
        supportingContent = {
            val version = if (isOlder) {
                stringResource(MR.strings.sync_extension_older, extension.versionName)
            } else {
                extension.versionName
            }
            val devices = stringResource(MR.strings.sync_extension_used_on, extension.usedOn.joinToString())
            val note = when {
                installStep == InstallStep.Error -> stringResource(MR.strings.sync_extension_install_failed)
                extension.available == null -> stringResource(MR.strings.sync_extension_no_store)
                else -> null
            }
            Text(text = listOfNotNull(version, devices, note).joinToString("\n"))
        },
        trailingContent = {
            when {
                !installStep.isCompleted() -> CircularProgressIndicator()
                extension.available != null -> TextButton(onClick = onInstall) {
                    Text(text = stringResource(if (isOlder) MR.strings.ext_update else MR.strings.ext_install))
                }
            }
        },
    ) {
        Text(text = extension.name)
    }
}
