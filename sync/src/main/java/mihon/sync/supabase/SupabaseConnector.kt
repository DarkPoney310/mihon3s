package mihon.sync.supabase

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mihon.sync.PushResult
import mihon.sync.SyncConnector
import mihon.sync.SyncCursor
import mihon.sync.SyncPull
import mihon.sync.SyncUsage
import mihon.sync.model.RecordId
import mihon.sync.model.RemoteRecord
import mihon.sync.model.Stamp
import mihon.sync.model.SyncEntity
import mihon.sync.model.SyncRecord
import mihon.sync.model.VersionedRecord
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString

/** Keeps the records in a Supabase project prepared with `docs/sync/supabase.sql`. */
class SupabaseConnector(
    private val api: SupabaseApi,
    private val auth: SupabaseAuth,
    private val deviceId: String,
) : SyncConnector {

    override suspend fun push(records: List<VersionedRecord>): PushResult {
        val body = PushBody(
            deviceId = deviceId,
            records = records.map { (record, expectedVersion) ->
                PushedRow(
                    entity = record.id.entity.name,
                    key = record.id.key,
                    payload = record.payload.toByteString().base64(),
                    deletedAt = record.deletedAt?.millis,
                    deletedBy = record.deletedAt?.deviceId,
                    expectedVersion = expectedVersion,
                )
            },
        )
        val response = withToken { token ->
            api.post(api.url("rest/v1/rpc/push_records").build(), api.json.encodeToString(body), token)
        }

        val versions = records.map { it.record.id }.zip(api.decode<List<Long?>>(response))
        return PushResult(
            written = versions.mapNotNull { (id, version) -> version?.let { id to it } }.toMap(),
            conflicts = versions.filter { (_, version) -> version == null }.map { (id, _) -> id }.toSet(),
        )
    }

    override suspend fun pull(cursor: SyncCursor?): SyncPull {
        val position = PullPosition.parse(cursor)
        val url = api.url("rest/v1/sync_records")
            .addQueryParameter("select", "entity,key,payload,deleted_at,deleted_by,version")
            .addQueryParameter("version", "gt.${position.version}")
            .addQueryParameter("order", "version")
            .addQueryParameter("limit", "$PAGE_SIZE")
            .apply {
                // What this device wrote is only news to it when it starts over
                if (!position.isFromStart) addQueryParameter("device_id", "neq.$deviceId")
            }
            .build()
        val response = withToken { api.get(url, it) }

        val rows = api.decode<List<PulledRow>>(response)
        val hasMore = rows.size == PAGE_SIZE
        val next = PullPosition(
            version = rows.lastOrNull()?.version ?: position.version,
            isFromStart = position.isFromStart && hasMore,
        )
        return SyncPull(rows.mapNotNull { it.toRemoteRecord() }, next.toCursor(), hasMore)
    }

    override suspend fun purge(records: Map<RecordId, Long>, deletedBefore: Long) {
        val body = PurgeBody(
            records = records.map { (id, version) -> PurgedRow(id.entity.name, id.key, version) },
            deletedBefore = deletedBefore,
        )
        val _ = withToken { api.post(api.url("rest/v1/rpc/purge_records").build(), api.json.encodeToString(body), it) }
    }

    override suspend fun eraseAll() {
        val url = api.url("rest/v1/sync_records").addQueryParameter("version", "gt.0").build()
        val _ = withToken { api.delete(url, it) }
    }

    override fun remoteChanges(): Flow<Unit> = SupabaseRealtime(api, auth, deviceId).changes()

    override suspend fun usage(): SyncUsage {
        val response = withToken { api.post(api.url("rest/v1/rpc/sync_usage").build(), body = "{}", it) }
        val usage = api.decode<UsageBody>(response)
        return if (api.config.isHosted) {
            SyncUsage(usage.databaseBytes, FREE_PLAN_BYTES)
        } else {
            SyncUsage(usage.recordsBytes, limitBytes = null)
        }
    }

    private suspend fun withToken(request: suspend (token: String) -> SupabaseResponse): SupabaseResponse {
        val token = auth.validSession().accessToken
        var response = request(token)
        if (response.code == SupabaseApi.HTTP_UNAUTHORIZED) {
            response = request(auth.refreshedSession(token).accessToken)
        }
        if (!response.isSuccessful) throw api.exception(response)
        return response
    }

    /** Returns null for what only a later version of the app syncs. */
    private fun PulledRow.toRemoteRecord(): RemoteRecord? {
        val entity = SyncEntity.entries.find { it.name == entity } ?: return null
        val record = SyncRecord(
            id = RecordId(entity, key),
            payload = payload.removePrefix("\\x").decodeHex().toByteArray(),
            deletedAt = if (deletedAt != null && deletedBy != null) Stamp(deletedAt, deletedBy) else null,
        )
        return RemoteRecord(record, version)
    }

    /** Pages received from the start are told apart, as they have this device's own records too. */
    private class PullPosition(val version: Long, val isFromStart: Boolean) {

        fun toCursor() = SyncCursor(if (isFromStart) "$FROM_START_PREFIX$version" else "$version")

        companion object {
            private const val FROM_START_PREFIX = "start:"

            fun parse(cursor: SyncCursor?) = PullPosition(
                version = cursor?.value?.removePrefix(FROM_START_PREFIX)?.toLong() ?: 0,
                isFromStart = cursor == null || cursor.value.startsWith(FROM_START_PREFIX),
            )
        }
    }

    @Serializable
    private class PushBody(
        @SerialName("device_id") val deviceId: String,
        val records: List<PushedRow>,
    )

    @Serializable
    private class PushedRow(
        val entity: String,
        val key: String,
        val payload: String,
        @SerialName("deleted_at") val deletedAt: Long?,
        @SerialName("deleted_by") val deletedBy: String?,
        @SerialName("expected_version") val expectedVersion: Long?,
    )

    @Serializable
    private class PulledRow(
        val entity: String,
        val key: String,
        val payload: String,
        @SerialName("deleted_at") val deletedAt: Long?,
        @SerialName("deleted_by") val deletedBy: String?,
        val version: Long,
    )

    @Serializable
    private class PurgeBody(
        val records: List<PurgedRow>,
        @SerialName("deleted_before") val deletedBefore: Long,
    )

    @Serializable
    private class PurgedRow(val entity: String, val key: String, val version: Long)

    @Serializable
    private class UsageBody(
        @SerialName("records_bytes") val recordsBytes: Long,
        @SerialName("database_bytes") val databaseBytes: Long,
    )

    private companion object {
        const val PAGE_SIZE = 500
        const val FREE_PLAN_BYTES = 500_000_000L
    }
}
