package mihon.sync.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class CategorySyncState(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val order: Long,
    @ProtoNumber(3) val flags: Long,
)

@Serializable
data class ExtensionStoreSyncState(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val badgeLabel: String,
    @ProtoNumber(3) val signingKey: String,
    @ProtoNumber(4) val contactWebsite: String,
    @ProtoNumber(5) val contactDiscord: String? = null,
    @ProtoNumber(6) val isLegacy: Boolean,
    @ProtoNumber(7) val extensionListUrl: String? = null,
    @ProtoNumber(8) val iconUrl: String? = null,
)

@Serializable
data class DeviceExtensionsState(
    @ProtoNumber(1) val deviceName: String,
    /** Version codes by package name. */
    @ProtoNumber(2) val extensions: Map<String, Long> = emptyMap(),
)

@Serializable
data class PreferencesSyncState(
    /** Serialized values by preference key. */
    @ProtoNumber(1) val values: Map<String, Stamped<String>> = emptyMap(),
)
