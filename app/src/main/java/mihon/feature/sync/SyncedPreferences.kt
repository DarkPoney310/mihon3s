package mihon.feature.sync

import dev.zacsweers.metro.Inject
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore

/** Reads and writes the synced settings as text that keeps their type, such as `int:5`. */
@Inject
class SyncedPreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun getAll(): Map<String, String> = preferenceStore.getAll()
        .filterKeys(SyncedPreferenceFilter::isSynced)
        .mapNotNull { (key, value) -> serialize(value)?.let { key to it } }
        .toMap()

    /** An empty value puts the setting back to its default. Those of another type than the current one are left out. */
    fun setAll(values: Map<String, String>) {
        val current = preferenceStore.getAll()
        values.forEach { (key, value) ->
            val type = value.substringBefore(':')
            val content = value.substringAfter(':')
            val currentType = serialize(current[key])?.substringBefore(':')
            if (value.isNotEmpty() && currentType != null && currentType != type) return@forEach

            when (type) {
                "" -> preferenceStore.getString(key).delete()
                "int" -> preferenceStore.getInt(key).set(content.toInt())
                "long" -> preferenceStore.getLong(key).set(content.toLong())
                "float" -> preferenceStore.getFloat(key).set(content.toFloat())
                "boolean" -> preferenceStore.getBoolean(key).set(content.toBoolean())
                "string" -> preferenceStore.getString(key).set(content)
                "set" -> preferenceStore.getStringSet(key).set(Json.decodeFromString(content))
            }
        }
    }

    private fun serialize(value: Any?): String? = when (value) {
        is Int -> "int:$value"
        is Long -> "long:$value"
        is Float -> "float:$value"
        is Boolean -> "boolean:$value"
        is String -> "string:$value"
        is Set<*> -> "set:" + Json.encodeToString(value.map { it.toString() }.sorted())
        else -> null
    }
}
