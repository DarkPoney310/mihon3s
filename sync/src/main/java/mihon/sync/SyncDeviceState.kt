package mihon.sync

import kotlinx.coroutines.flow.Flow
import mihon.sync.model.DeviceExtensionsState

/** What is synced of this device but isn't in its database. */
interface SyncDeviceState {

    /** Emits at first, and then when any of it may have changed. */
    fun changes(): Flow<Unit>

    /** The serialized settings by key, only those that are synced and set. */
    fun preferences(): Map<String, String>

    fun isSynced(preferenceKey: String): Boolean

    /** An empty value puts the setting back to its default. */
    fun setPreferences(values: Map<String, String>)

    /** Null when they aren't known yet. */
    suspend fun extensions(): DeviceExtensionsState?
}
