package mihon.sync.codec

import kotlinx.serialization.KSerializer
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.serializer
import mihon.sync.model.CategorySyncState
import mihon.sync.model.DeviceExtensionsState
import mihon.sync.model.ExtensionStoreSyncState
import mihon.sync.model.MangaSyncState
import mihon.sync.model.PreferencesSyncState
import mihon.sync.model.Stamped
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Turns the synced states into the payloads stored by the sync service, as gzipped protobuf. */
object SyncCodec {

    fun mangaKey(sourceId: Long, url: String): String = "$sourceId:$url"

    /** The source ID and URL [key] was made of. */
    fun parseMangaKey(key: String): Pair<Long, String> = key.substringBefore(':').toLong() to key.substringAfter(':')

    fun encode(state: MangaSyncState): ByteArray = encode(serializer(), state.toProto())

    fun decodeManga(bytes: ByteArray): MangaSyncState = decode(serializer<MangaProto>(), bytes).toState()

    fun encodeCategory(state: Stamped<CategorySyncState>): ByteArray = encode(serializer(), state)

    fun decodeCategory(bytes: ByteArray): Stamped<CategorySyncState> = decode(serializer(), bytes)

    fun encodeExtensionStore(state: Stamped<ExtensionStoreSyncState>): ByteArray = encode(serializer(), state)

    fun decodeExtensionStore(bytes: ByteArray): Stamped<ExtensionStoreSyncState> = decode(serializer(), bytes)

    fun encodeDeviceExtensions(state: Stamped<DeviceExtensionsState>): ByteArray = encode(serializer(), state)

    fun decodeDeviceExtensions(bytes: ByteArray): Stamped<DeviceExtensionsState> = decode(serializer(), bytes)

    fun encode(state: PreferencesSyncState): ByteArray = encode(serializer(), state)

    fun decodePreferences(bytes: ByteArray): PreferencesSyncState = decode(serializer(), bytes)

    private fun <T> encode(serializer: KSerializer<T>, value: T): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(ProtoBuf.encodeToByteArray(serializer, value)) }
        return output.toByteArray()
    }

    private fun <T> decode(serializer: KSerializer<T>, bytes: ByteArray): T {
        val content = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
        return ProtoBuf.decodeFromByteArray(serializer, content)
    }
}
