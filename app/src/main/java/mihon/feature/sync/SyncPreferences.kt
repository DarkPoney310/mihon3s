package mihon.feature.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.sync.RemoteProblem
import mihon.sync.supabase.SupabaseSession
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum

/** All of it is app state, as a backup restored on another device must not make it pass for this one. */
@Inject
@SingleIn(AppScope::class)
class SyncPreferences(
    preferenceStore: PreferenceStore,
) {

    val service: Preference<SyncService> = preferenceStore.getEnum(
        Preference.appStateKey("sync_service"),
        SyncService.Disabled,
    )

    val supabaseUrl: Preference<String> = preferenceStore.getString(Preference.appStateKey("sync_supabase_url"))

    val supabaseKey: Preference<String> = preferenceStore.getString(Preference.appStateKey("sync_supabase_key"))

    val supabaseSession: Preference<SupabaseSession?> = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("sync_supabase_session"),
        defaultValue = null,
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString(it) },
    )

    val cursor: Preference<StoredSyncCursor?> = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("sync_cursor"),
        defaultValue = null,
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString(it) },
    )

    /** In epoch milliseconds, 0 when it never succeeded. */
    val lastSuccessAt: Preference<Long> = preferenceStore.getLong(Preference.appStateKey("sync_last_success_at"))

    /** What went wrong the last time, null when nothing did. */
    val lastProblem: Preference<RemoteProblem?> = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("sync_last_problem"),
        defaultValue = null,
        serializer = { it?.name.orEmpty() },
        deserializer = { name -> RemoteProblem.entries.find { it.name == name } },
    )
}

enum class SyncService {
    Disabled,
    Supabase,
}

/** A cursor means nothing for another account, so it goes with its own. */
@Serializable
data class StoredSyncCursor(val accountId: String, val value: String)
