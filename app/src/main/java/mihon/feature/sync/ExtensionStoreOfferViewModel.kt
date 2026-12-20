package mihon.feature.sync

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.sync.SyncExtensionRepository
import mihon.sync.UnknownExtensionStore
import kotlin.time.Duration.Companion.seconds

/** Offers the extension stores of the user's other devices, one at a time, as sync brings them. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class ExtensionStoreOfferViewModel(
    accountManager: SyncAccountManager,
    repository: SyncExtensionRepository,
    private val preferences: SyncPreferences,
    private val extensionManager: ExtensionManager,
    private val addExtensionStore: AddExtensionStore,
) : ViewModel() {

    private val progress = MutableStateFlow(Progress())

    val state: StateFlow<State?> = combine(
        accountManager.account,
        repository.getUnknownStoresAsFlow(),
        preferences.postponedStores.changes(),
        progress,
    ) { account, stores, postponed, progress ->
        // Stores of an account the user left aren't worth asking about
        if (account == null) return@combine null
        val store = stores.firstOrNull { it.indexUrl !in postponed } ?: return@combine null
        State(store, progress.isAdding, progress.errorMessage)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), null)

    /** Once it is added, the store isn't unknown anymore, and the next one is offered. */
    fun add(store: UnknownExtensionStore, onAdded: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            progress.value = Progress(isAdding = true)
            addExtensionStore(store.indexUrl)
                .onSuccess {
                    progress.value = Progress()
                    launch(Dispatchers.Main) { onAdded() }
                    extensionManager.findAvailableExtensions()
                }
                .onFailure { progress.value = Progress(errorMessage = it.message ?: it.toString()) }
        }
    }

    fun postpone(store: UnknownExtensionStore) {
        progress.value = Progress()
        preferences.postponedStores.set(preferences.postponedStores.get() + store.indexUrl)
    }

    private data class Progress(val isAdding: Boolean = false, val errorMessage: String? = null)

    @Immutable
    data class State(val store: UnknownExtensionStore, val isAdding: Boolean, val errorMessage: String?)
}
