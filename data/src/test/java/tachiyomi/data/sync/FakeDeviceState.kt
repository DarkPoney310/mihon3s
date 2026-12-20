package tachiyomi.data.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onStart
import mihon.sync.SyncDeviceState
import mihon.sync.model.DeviceExtensionsState

class FakeDeviceState : SyncDeviceState {
    val preferences = mutableMapOf<String, String>()
    var extensions: DeviceExtensionsState? = null
    val changes = MutableSharedFlow<Unit>()

    /** Stands for a setting of another type here. */
    var refusedPreference: String? = null

    override fun changes(): Flow<Unit> = changes.onStart { emit(Unit) }

    override fun preferences(): Map<String, String> = preferences.filterKeys(::isSynced)

    override fun isSynced(preferenceKey: String): Boolean = !preferenceKey.startsWith("device")

    override fun setPreferences(values: Map<String, String>) {
        values.forEach { (key, value) ->
            when {
                key == refusedPreference -> Unit
                value.isEmpty() -> preferences -= key
                else -> preferences[key] = value
            }
        }
    }

    override suspend fun extensions(): DeviceExtensionsState? = extensions
}
