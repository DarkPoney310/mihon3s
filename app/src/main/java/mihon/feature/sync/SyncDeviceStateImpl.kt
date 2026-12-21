package mihon.feature.sync

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.preference.PreferenceManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import mihon.sync.SyncDeviceState
import mihon.sync.model.DeviceExtensionsState
import mihon.sync.model.ExtensionSyncState

@Inject
@ContributesBinding(AppScope::class)
class SyncDeviceStateImpl(
    private val context: Context,
    private val syncedPreferences: SyncedPreferences,
    private val extensionManager: Lazy<ExtensionManager>,
) : SyncDeviceState {

    override fun changes(): Flow<Unit> = merge(preferenceChanges(), extensionChanges()).conflate()

    private fun preferenceChanges(): Flow<Unit> = callbackFlow {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || isSynced(key)) trySend(Unit)
        }
        sharedPreferences.registerOnSharedPreferenceChangeListener(listener)
        send(Unit)
        awaitClose { sharedPreferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun extensionChanges(): Flow<Unit> = flow {
        ProcessLifecycleOwner.get().lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
        emitAll(merge(extensionManager.value.loadedExtensionsFlow, extensionManager.value.notLoadedExtensionsFlow))
    }
        .map { }

    override fun preferences(): Map<String, String> = syncedPreferences.getAll()

    override fun isSynced(preferenceKey: String): Boolean = SyncedPreferenceFilter.isSynced(preferenceKey)

    override fun setPreferences(values: Map<String, String>) = syncedPreferences.setAll(values)

    override suspend fun extensions(): DeviceExtensionsState? {
        // Loading every extension is too much for a sync in the background, and they barely change there
        if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return null

        val extensions = extensionManager.value.getLoadedExtensions() + extensionManager.value.getNotLoadedExtensions()
        return DeviceExtensionsState(
            deviceName = deviceName(),
            extensions = extensions.associate {
                it.pkgName to ExtensionSyncState(it.name, it.versionName, it.versionCode, it.store?.indexUrl)
            },
        )
    }

    /** The name the user gave it in the settings of Android, as many models are only a code. */
    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: Build.MODEL
}
