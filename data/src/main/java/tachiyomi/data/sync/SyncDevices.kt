package tachiyomi.data.sync

import app.cash.sqldelight.async.coroutines.awaitAsList
import tachiyomi.data.Database

/** The devices stamps come from, stored as small numbers since every stamp has one. */
internal class SyncDevices private constructor(
    private val database: Database,
    private val idsByIndex: MutableMap<Long, String>,
) {
    val thisDevice: String get() = getId(THIS_DEVICE)

    fun getId(index: Long): String = idsByIndex.getValue(index)

    suspend fun getIndex(id: String): Long = findIndex(id) ?: run {
        database.syncQueries.insertDevice(id)
        idsByIndex += read(database)
        idsByIndex.entries.first { it.value == id }.key
    }

    private fun findIndex(id: String): Long? = idsByIndex.entries.firstOrNull { it.value == id }?.key

    companion object {
        private const val THIS_DEVICE = 0L

        suspend fun load(database: Database) = SyncDevices(database, read(database).toMutableMap())

        private suspend fun read(database: Database): Map<Long, String> =
            database.syncQueries.getDevices().awaitAsList().associate { it.id to it.device_id }
    }
}
