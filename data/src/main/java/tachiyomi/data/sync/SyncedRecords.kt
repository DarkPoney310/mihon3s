package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import mihon.sync.SyncDeviceState
import mihon.sync.codec.SyncCodec
import mihon.sync.merge.SyncMerge
import mihon.sync.model.DeviceExtensionsState
import mihon.sync.model.ExtensionStoreSyncState
import mihon.sync.model.PreferencesSyncState
import mihon.sync.model.RecordId
import mihon.sync.model.Stamp
import mihon.sync.model.Stamped
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import tachiyomi.data.Database

/**
 * The settings, extension stores and extensions. No trigger tells when they change, so they are compared with how they
 * last were.
 */
internal class SyncedRecords(
    private val database: Database,
    private val deviceState: SyncDeviceState,
    private val devices: SyncDevices,
) {

    /** [extensions] are those of this device, null when they aren't known yet. */
    suspend fun capture(extensions: DeviceExtensionsState?) {
        capturePreferences()
        captureStores()
        if (extensions != null) captureExtensions(extensions)
    }

    private suspend fun capturePreferences() {
        val changes = findChanges(SyncEntity.PREFERENCES, deviceState.preferences()) ?: return
        val removed = changes.removed.filter(deviceState::isSynced).associateWith { "" }
        val changed = (changes.changed + removed).mapValues { Stamped(it.value, changes.at) }
        if (changed.isEmpty()) return

        val known = read(PREFERENCES_ID)?.let { SyncCodec.decodePreferences(it.payload) } ?: PreferencesSyncState()
        writePending(PREFERENCES_ID, SyncCodec.encode(PreferencesSyncState(known.values + changed)))
    }

    private suspend fun captureStores() {
        val stores = database.extension_storeQueries.getAll().awaitAsList()
            .associate { it.index_url to ExtensionStoreSyncState(it.name, it.contact_website) }
        val changes = findChanges(SyncEntity.EXTENSION_STORE, stores.mapValues { "${it.value}" }) ?: return

        changes.changed.keys.forEach { url ->
            val id = RecordId(SyncEntity.EXTENSION_STORE, url)
            writePending(id, SyncCodec.encodeExtensionStore(Stamped(stores.getValue(url), changes.at)))
            database.syncQueries.clearTombstone(id.entity.name, id.key, deletedAt = Long.MAX_VALUE)
        }
        changes.removed.forEach { url ->
            database.syncQueries.deleteRecord(SyncEntity.EXTENSION_STORE.name, url)
            val isOnService = database.syncQueries.getRemoteVersion(SyncEntity.EXTENSION_STORE.name, url)
                .awaitAsOneOrNull() != null
            if (isOnService) {
                database.syncQueries.insertTombstone(SyncEntity.EXTENSION_STORE.name, url, changes.at.millis)
            }
        }
    }

    private suspend fun captureExtensions(state: DeviceExtensionsState) {
        val id = RecordId(SyncEntity.DEVICE_EXTENSIONS, devices.thisDevice)
        val sorted = state.copy(extensions = state.extensions.toSortedMap())
        val changes = findChanges(id.entity, mapOf(id.key to "$sorted")) ?: return
        writePending(id, SyncCodec.encodeDeviceExtensions(Stamped(sorted, changes.at)))
    }

    private suspend fun findChanges(entity: SyncEntity, current: Map<String, String>): Changes? {
        val seen = database.syncQueries.getSeen(entity.name).awaitAsList().associate { it.sync_key to it.value_ }
        val isFirstTime = LOOKED_AT !in seen
        val changed = current.filter { (key, value) -> seen[key] != value }
        val removed = seen.keys - LOOKED_AT - current.keys
        if (!isFirstTime && changed.isEmpty() && removed.isEmpty()) return null

        setSeen(entity, changed, removed)
        database.syncQueries.tick()
        // What was there before is as old as can be, for an account that has it already to keep its own
        val millis = if (isFirstTime) 0 else database.syncQueries.getClock().awaitAsOne()
        return Changes(changed, removed, Stamp(millis, devices.thisDevice))
    }

    private suspend fun setSeen(entity: SyncEntity, changed: Map<String, String>, removed: Set<String>) {
        database.syncQueries.setSeen(entity.name, LOOKED_AT, value = "")
        changed.forEach { (key, value) -> database.syncQueries.setSeen(entity.name, key, value) }
        removed.forEach { database.syncQueries.deleteSeen(entity.name, it) }
    }

    suspend fun read(id: RecordId): SyncRecord? =
        database.syncQueries.getRecord(id.entity.name, id.key).awaitAsOneOrNull()
            ?.let { SyncRecord(id, it, deletedAt = null) }

    /** What to merge with a remote record. [isKnown] is false for one the service has that this device never saw. */
    suspend fun readForMerge(remote: SyncRecord, isKnown: Boolean): SyncRecord? {
        val local = read(remote.id) ?: return null
        if (remote.id.entity != SyncEntity.PREFERENCES || isKnown) return local

        val remoteKeys = SyncCodec.decodePreferences(remote.payload).values.keys
        val values = SyncCodec.decodePreferences(local.payload).values
            .filterNot { (key, value) -> value.at.millis == 0L && key in remoteKeys }
        return SyncRecord(local.id, SyncCodec.encode(PreferencesSyncState(values)), deletedAt = null)
    }

    suspend fun write(record: SyncRecord) {
        val id = record.id
        if (record.deletedAt != null) {
            database.syncQueries.deleteRecord(id.entity.name, id.key)
            if (id.entity == SyncEntity.EXTENSION_STORE) database.extension_storeQueries.delete(id.key)
            database.syncQueries.deleteSeen(id.entity.name, id.key)
        } else {
            database.syncQueries.setRecord(id.entity.name, id.key, record.payload)
            if (id.entity == SyncEntity.PREFERENCES) writePreferences(SyncCodec.decodePreferences(record.payload))
        }
        database.syncQueries.advanceClock(SyncMerge.lastChange(record).millis)
    }

    private suspend fun writePreferences(state: PreferencesSyncState) {
        val current = deviceState.preferences()
        val changed = state.values
            .mapValues { it.value.value }
            .filter { (key, value) -> deviceState.isSynced(key) && current[key].orEmpty() != value }
        deviceState.setPreferences(changed)

        // What this device made of them, for that not to pass for a change of the user
        val new = deviceState.preferences()
        setSeen(SyncEntity.PREFERENCES, new.filter { (key, value) -> current[key] != value }, current.keys - new.keys)
    }

    private suspend fun writePending(id: RecordId, payload: ByteArray) {
        database.syncQueries.setPendingRecord(id.entity.name, id.key, payload)
    }

    private class Changes(val changed: Map<String, String>, val removed: Set<String>, val at: Stamp)

    private companion object {
        val PREFERENCES_ID = RecordId(SyncEntity.PREFERENCES, "app")
        const val LOOKED_AT = ""
    }
}
