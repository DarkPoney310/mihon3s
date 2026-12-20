package tachiyomi.data.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import mihon.sync.SyncExtensionRepository
import mihon.sync.UnknownExtensionStore
import mihon.sync.codec.SyncCodec
import mihon.sync.model.DeviceExtensionsState
import tachiyomi.data.Database
import tachiyomi.data.subscribeToList

@Inject
@ContributesBinding(AppScope::class)
class SyncExtensionRepositoryImpl(
    private val database: Database,
) : SyncExtensionRepository {

    override fun getOtherDevicesAsFlow(): Flow<List<DeviceExtensionsState>> =
        database.syncQueries.getOtherDevices().subscribeToList().map { devices ->
            devices.map { SyncCodec.decodeDeviceExtensions(it).value }
        }

    override fun getUnknownStoresAsFlow(): Flow<List<UnknownExtensionStore>> =
        database.syncQueries.getUnknownStores().subscribeToList().map { stores ->
            stores.map {
                val store = SyncCodec.decodeExtensionStore(it.payload).value
                UnknownExtensionStore(indexUrl = it.sync_key, name = store.name, website = store.website)
            }
        }
}
