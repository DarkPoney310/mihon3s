package mihon.sync

import kotlinx.coroutines.flow.Flow
import mihon.sync.model.DeviceExtensionsState

/** What other devices tell of their extensions. */
interface SyncExtensionRepository {

    fun getOtherDevicesAsFlow(): Flow<List<DeviceExtensionsState>>

    /** The extension stores this device doesn't have. The user has to add them, as they decide what code to trust. */
    fun getUnknownStoresAsFlow(): Flow<List<UnknownExtensionStore>>
}

data class UnknownExtensionStore(val indexUrl: String, val name: String, val website: String)
