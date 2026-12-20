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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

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

    /** How much of the history this device sends to the service. All of it stays here. */
    val historyRetention: Preference<HistoryRetention> = preferenceStore.getEnum(
        Preference.appStateKey("sync_history_retention"),
        HistoryRetention.All,
    )

    /** What [historyRetention] comes down to since the last cleanup, in epoch milliseconds. */
    val historySince: Preference<Long> = preferenceStore.getLong(Preference.appStateKey("sync_history_since"))

    val lastCleanupAt: Preference<Long> = preferenceStore.getLong(Preference.appStateKey("sync_last_cleanup_at"))

    val warnedOfStorage: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("sync_warned_of_storage"),
    )

    /** Set once the retention was reduced to save space, for the user to be able to undo it. */
    val reducedHistory: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("sync_reduced_history"),
    )

    /** Index URLs of the stores of other devices the user put off adding, so they aren't offered again. */
    val postponedStores: Preference<Set<String>> = preferenceStore.getStringSet(
        Preference.appStateKey("sync_postponed_stores"),
    )
}

enum class HistoryRetention(val duration: Duration?) {
    All(null),
    OneYear(365.days),
    SixMonths(182.days),
    ThreeMonths(91.days),
}

enum class SyncService {
    Disabled,
    Supabase,
}

/** A cursor means nothing for another account, so it goes with its own. */
@Serializable
data class StoredSyncCursor(val accountId: String, val value: String)
