package mihon.domain.sync.interactor

import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import mihon.sync.SyncExtensionRepository
import mihon.sync.model.DeviceExtensionsState
import mihon.sync.model.ExtensionSyncState
import org.junit.jupiter.api.Test

class GetMissingExtensionsTest {

    @Test
    fun `extension installed on other device but not here is missing`() = runTest {
        val missing = missing(
            devices = listOf(device("Phone", version = 3), device("Tablet", version = 5)),
            installed = emptyList(),
            available = listOf(available(version = 4), available(version = 6)),
        )
            .single()

        missing.name shouldBe "Ext"
        missing.versionCode shouldBe 5
        missing.installedVersionCode.shouldBeNull()
        missing.usedOn shouldBe listOf("Phone", "Tablet")
        missing.storeUrl shouldBe "store"
        missing.available?.versionCode shouldBe 6
    }

    @Test
    fun `extension with older version here is reported with both versions`() = runTest {
        val missing = missing(listOf(device("Phone", version = 3)), installed = listOf(loaded(version = 2))).single()

        missing.installedVersionCode shouldBe 2
        missing.versionCode shouldBe 3
        missing.available.shouldBeNull()
    }

    @Test
    fun `extension as recent here isn't reported`() = runTest {
        missing(listOf(device("Phone", version = 3)), installed = listOf(loaded(version = 3))).shouldBeEmpty()
        missing(listOf(device("Phone", version = 3)), notLoaded = listOf(notLoaded(version = 4))).shouldBeEmpty()
    }

    private suspend fun missing(
        devices: List<DeviceExtensionsState>,
        installed: List<Extension.Loaded> = emptyList(),
        notLoaded: List<Extension.NotLoaded> = emptyList(),
        available: List<Extension.Available> = emptyList(),
    ): List<MissingExtension> {
        val repository = mockk<SyncExtensionRepository> { every { getOtherDevicesAsFlow() } returns flowOf(devices) }
        val extensionManager = mockk<ExtensionManager> {
            every { loadedExtensionsFlow } returns flowOf(installed)
            every { notLoadedExtensionsFlow } returns flowOf(notLoaded)
            every { availableExtensionsFlow } returns MutableStateFlow(available)
        }
        return GetMissingExtensions(repository, extensionManager).subscribe().first()
    }

    private fun device(name: String, version: Long) =
        DeviceExtensionsState(name, mapOf("ext" to ExtensionSyncState("Ext", "1.4.$version", version, "store")))

    private fun loaded(version: Long) = mockk<Extension.Loaded> {
        every { pkgName } returns "ext"
        every { versionCode } returns version
    }

    private fun notLoaded(version: Long) = mockk<Extension.NotLoaded> {
        every { pkgName } returns "ext"
        every { versionCode } returns version
    }

    private fun available(version: Long) = mockk<Extension.Available> {
        every { pkgName } returns "ext"
        every { versionCode } returns version
    }
}
