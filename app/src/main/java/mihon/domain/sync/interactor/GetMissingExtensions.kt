package mihon.domain.sync.interactor

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import mihon.sync.SyncExtensionRepository

/** The extensions other devices have that are missing here, or older. */
@Inject
class GetMissingExtensions(
    private val repository: SyncExtensionRepository,
    private val extensionManager: ExtensionManager,
) {

    fun subscribe(): Flow<List<MissingExtension>> = combine(
        repository.getOtherDevicesAsFlow(),
        extensionManager.loadedExtensionsFlow,
        extensionManager.notLoadedExtensionsFlow,
        extensionManager.availableExtensionsFlow,
    ) { devices, loaded, notLoaded, available ->
        val installedVersions = (loaded + notLoaded).associate { it.pkgName to it.versionCode }

        devices.flatMap { device ->
            device.extensions.map { (pkgName, extension) -> Triple(pkgName, extension, device) }
        }
            .groupBy { (pkgName) -> pkgName }
            .mapNotNull { (pkgName, uses) ->
                val newest = uses.map { (_, extension) -> extension }.maxBy { it.versionCode }
                val installedVersion = installedVersions[pkgName]
                if (installedVersion != null && installedVersion >= newest.versionCode) return@mapNotNull null

                MissingExtension(
                    pkgName = pkgName,
                    name = newest.name,
                    versionName = newest.versionName,
                    versionCode = newest.versionCode,
                    installedVersionCode = installedVersion,
                    usedOn = uses.map { (_, _, device) -> device.deviceName }.distinct(),
                    storeUrl = newest.storeUrl,
                    available = available.filter { it.pkgName == pkgName }.maxByOrNull { it.versionCode },
                )
            }
            .sortedBy { it.name.lowercase() }
    }
}

/**
 * [installedVersionCode] is null when it isn't on this device at all. [available] is null when none of the stores of this
 * device has it, and [storeUrl] then tells which one the other device got it from, if known.
 */
data class MissingExtension(
    val pkgName: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val installedVersionCode: Long?,
    val usedOn: List<String>,
    val storeUrl: String?,
    val available: Extension.Available?,
)
