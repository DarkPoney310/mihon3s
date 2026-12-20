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
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mihon.domain.extension.interactor.AddExtensionStore
import mihon.domain.sync.interactor.GetMissingExtensions
import mihon.domain.sync.interactor.MissingExtension
import mihon.sync.SyncExtensionRepository
import mihon.sync.UnknownExtensionStore
import kotlin.time.Duration.Companion.seconds

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class MissingExtensionsViewModel(
    getMissingExtensions: GetMissingExtensions,
    repository: SyncExtensionRepository,
    private val extensionManager: ExtensionManager,
    private val addExtensionStore: AddExtensionStore,
) : ViewModel() {

    private val installSteps = MutableStateFlow(emptyMap<String, InstallStep>())
    private val dialog = MutableStateFlow<AddStoreDialog?>(null)

    val state: StateFlow<State> = combine(
        getMissingExtensions.subscribe(),
        repository.getUnknownStoresAsFlow(),
        installSteps,
        dialog,
    ) { extensions, stores, steps, dialog ->
        State.Success(extensions, stores, steps, dialog)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), State.Loading)

    init {
        viewModelScope.launch(Dispatchers.IO) { extensionManager.findAvailableExtensions() }
    }

    fun install(extension: Extension.Available) {
        viewModelScope.launch(Dispatchers.IO) {
            extensionManager.installExtension(extension).collect { step ->
                installSteps.update { it + (extension.pkgName to step) }
            }
        }
    }

    fun showAddStore(store: UnknownExtensionStore) {
        dialog.value = AddStoreDialog(store.indexUrl)
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun addStore(url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            dialog.value = AddStoreDialog(url, isProcessing = true)
            addExtensionStore(url)
                .onSuccess {
                    dismissDialog()
                    extensionManager.findAvailableExtensions()
                }
                .onFailure { dialog.value = AddStoreDialog(url, errorMessage = it.message ?: it.toString()) }
        }
    }

    data class AddStoreDialog(val url: String, val isProcessing: Boolean = false, val errorMessage: String? = null)

    sealed interface State {
        data object Loading : State

        @Immutable
        data class Success(
            val extensions: List<MissingExtension>,
            val stores: List<UnknownExtensionStore>,
            /** By package name. */
            val installSteps: Map<String, InstallStep>,
            val dialog: AddStoreDialog?,
        ) : State
    }
}
