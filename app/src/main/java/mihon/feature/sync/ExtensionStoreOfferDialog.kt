package mihon.feature.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MissingExtensionsRoute
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

/** Asks to add a store another device has, then shows what can be installed from it. */
@Composable
fun ExtensionStoreOfferDialog() {
    val navigator = LocalNavigator.current
    val viewModel = metroViewModel<ExtensionStoreOfferViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val offer = state ?: return

    AlertDialog(
        // Only the buttons answer it, so a tap beside it doesn't count as a choice
        onDismissRequest = {},
        title = { Text(text = stringResource(MR.strings.sync_store_offer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = offer.store.name, style = MaterialTheme.typography.titleSmall)
                Text(text = offer.store.indexUrl, style = MaterialTheme.typography.bodySmall)
                Text(text = stringResource(MR.strings.sync_store_offer_text))
                offer.errorMessage?.let {
                    Text(text = it, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.add(offer.store) {
                        if (navigator.routes.none { it is MissingExtensionsRoute }) {
                            navigator.push(MissingExtensionsRoute)
                        }
                    }
                },
                enabled = !offer.isAdding,
            ) {
                val label = if (offer.isAdding) {
                    MR.strings.extensionStoresScreen_addStore_processing
                } else {
                    MR.strings.action_add
                }
                Text(text = stringResource(label))
            }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.postpone(offer.store) }, enabled = !offer.isAdding) {
                Text(text = stringResource(MR.strings.action_not_now))
            }
        },
    )
}
