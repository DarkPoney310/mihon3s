package mihon.feature.sync

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.sync.interactor.GetMissingExtensions
import mihon.domain.sync.interactor.GetSyncStatus
import mihon.domain.sync.interactor.ReplaceWithSyncedData
import mihon.domain.sync.interactor.RunSync
import mihon.domain.sync.interactor.SignInToSync
import mihon.domain.sync.interactor.SyncStatus
import mihon.sync.RemoteProblem
import mihon.sync.SyncRemoteException
import mihon.sync.SyncUsage
import mihon.sync.supabase.InvalidSupabaseConfigException
import mihon.sync.supabase.SupabaseAuthException
import mihon.sync.supabase.SupabaseConfig
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import kotlin.time.Duration.Companion.seconds

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class SyncSettingsViewModel(
    private val accountManager: SyncAccountManager,
    private val runSync: RunSync,
    private val signInToSync: SignInToSync,
    private val replaceWithSyncedData: ReplaceWithSyncedData,
    getSyncStatus: GetSyncStatus,
    getMissingExtensions: GetMissingExtensions,
    val preferences: SyncPreferences,
    @AppCoroutineScope private val appScope: CoroutineScope,
) : ViewModel() {

    private val dialog = MutableStateFlow<Dialog?>(null)
    private val usage = MutableStateFlow<SyncUsage?>(null)

    private val _messages = Channel<StringResource>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Null until it's known whether the user is signed in. */
    val state: StateFlow<State?> = combine(
        accountManager.account,
        getSyncStatus.subscribe(),
        // The extensions take a while to load after the app has started
        getMissingExtensions.subscribe().map { it.size }.onStart { emit(0) },
        usage,
        dialog,
        ::State,
    )
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), null)

    fun showDialog(dialog: Dialog) {
        this.dialog.value = dialog
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun signIn(
        url: String,
        key: String,
        email: String,
        password: String,
        isNewAccount: Boolean,
        erasePrevious: Boolean,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            updateSignIn { it.copy(isProcessing = true, error = null) }
            val error = try {
                val config = SupabaseConfig.parse(url, key)
                if (signInToSync.await(config, email.trim(), password, isNewAccount, erasePrevious)) {
                    dismissDialog()
                    return@launch
                }
                SignInError(MR.strings.sync_error_confirm_email)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidSupabaseConfigException) {
                SignInError(e.reason.message)
            } catch (e: SupabaseAuthException) {
                authError(e)
            } catch (e: SyncRemoteException) {
                SignInError(e.problem.signInMessage)
            }
            updateSignIn { it.copy(isProcessing = false, error = error) }
        }
    }

    private fun updateSignIn(change: (Dialog.SignIn) -> Dialog.SignIn) {
        val current = dialog.value
        if (current is Dialog.SignIn) dialog.value = change(current)
    }

    private fun authError(e: SupabaseAuthException): SignInError = when (e.code) {
        "invalid_credentials" -> SignInError(MR.strings.sync_error_credentials)
        "email_not_confirmed" -> SignInError(MR.strings.sync_error_confirm_email)
        "user_already_exists", "email_exists" -> SignInError(MR.strings.sync_error_account_exists)
        else -> SignInError(MR.strings.unknown_error, details = e.message)
    }

    // These go on after the user has left the screen

    fun syncNow() {
        appScope.launch { val _ = runSync.await() }
    }

    fun setHistoryRetention(retention: HistoryRetention) {
        preferences.historyRetention.set(retention)
        // For the cleanup to apply it right away
        preferences.lastCleanupAt.delete()
        syncNow()
    }

    fun signOut() {
        dismissDialog()
        appScope.launch { accountManager.signOut() }
    }

    fun replaceLocalData() {
        dismissDialog()
        appScope.launch {
            val message = try {
                when (replaceWithSyncedData.await()) {
                    ReplaceWithSyncedData.Result.Done -> MR.strings.sync_replace_done
                    ReplaceWithSyncedData.Result.AccountIsEmpty -> MR.strings.sync_replace_empty
                    ReplaceWithSyncedData.Result.Failed -> MR.strings.sync_replace_failed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Couldn't replace the data of the device" }
                MR.strings.sync_replace_failed
            }
            _messages.send(message)
        }
    }

    fun loadUsage() {
        viewModelScope.launch(Dispatchers.IO) {
            val account = accountManager.getAccount() ?: return@launch
            usage.value = try {
                accountManager.getConnector(account).usage()
            } catch (_: SyncRemoteException) {
                null
            }
        }
    }

    sealed interface Dialog {
        data class SignIn(
            /** Set when the user is signed in and wants another project or account. */
            val isChange: Boolean,
            val isProcessing: Boolean = false,
            val error: SignInError? = null,
        ) : Dialog

        data object ReplaceLocalData : Dialog

        data object SignOut : Dialog
    }

    /** [details] come from the service, in English. */
    data class SignInError(val message: StringResource, val details: String? = null)

    @Immutable
    data class State(
        val account: SyncAccount?,
        val status: SyncStatus,
        val missingExtensionCount: Int,
        val usage: SyncUsage?,
        val dialog: Dialog?,
    )
}

private val InvalidSupabaseConfigException.Reason.message: StringResource
    get() = when (this) {
        InvalidSupabaseConfigException.Reason.Url -> MR.strings.sync_error_url
        InvalidSupabaseConfigException.Reason.InsecureUrl -> MR.strings.sync_error_insecure_url
        InvalidSupabaseConfigException.Reason.SecretKey -> MR.strings.sync_error_secret_key
    }

private val RemoteProblem.signInMessage: StringResource
    get() = when (this) {
        // Nobody is signed in yet, so it's the key that was refused
        RemoteProblem.Unauthorized -> MR.strings.sync_error_key
        RemoteProblem.Unknown -> MR.strings.sync_error_not_supabase
        else -> message
    }

val RemoteProblem.message: StringResource
    get() = when (this) {
        RemoteProblem.Offline -> MR.strings.sync_problem_offline
        RemoteProblem.ReadOnly -> MR.strings.sync_read_only_title
        RemoteProblem.Paused -> MR.strings.sync_problem_paused
        RemoteProblem.Unauthorized -> MR.strings.sync_problem_unauthorized
        RemoteProblem.NotSetUp -> MR.strings.sync_problem_not_set_up
        RemoteProblem.Unknown -> MR.strings.sync_problem_unknown
    }
