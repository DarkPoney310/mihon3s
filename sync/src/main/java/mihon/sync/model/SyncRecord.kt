package mihon.sync.model

enum class SyncEntity {
    MANGA,
    CATEGORY,
    EXTENSION_STORE,
    DEVICE_EXTENSIONS,
    PREFERENCES,
}

/** Identifies the same item on every device, unlike the IDs of the local database. */
data class RecordId(val entity: SyncEntity, val key: String)

class SyncRecord(val id: RecordId, val payload: ByteArray, val deletedAt: Stamp?)

/** A record to write only if the remote still has [expectedVersion], or doesn't have the record when it's null. */
data class VersionedRecord(val record: SyncRecord, val expectedVersion: Long?)

data class RemoteRecord(val record: SyncRecord, val version: Long)
