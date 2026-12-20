package mihon.sync.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class CategorySyncState(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val order: Long,
    @ProtoNumber(3) val flags: Long,
)

/** Enough for the user to recognise a store. The rest comes from its index once it is added. */
@Serializable
data class ExtensionStoreSyncState(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val website: String,
)

@Serializable
data class DeviceExtensionsState(
    @ProtoNumber(1) val deviceName: String,
    /** By package name. */
    @ProtoNumber(2) val extensions: Map<String, ExtensionSyncState> = emptyMap(),
)

@Serializable
data class ExtensionSyncState(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val versionName: String,
    @ProtoNumber(3) val versionCode: Long,
    @ProtoNumber(4) val storeUrl: String? = null,
)

@Serializable
data class PreferencesSyncState(
    /** Serialized values by preference key, empty for the default. */
    @ProtoNumber(1) val values: Map<String, Stamped<String>> = emptyMap(),
)
