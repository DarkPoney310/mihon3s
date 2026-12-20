package mihon.feature.sync

import io.kotest.matchers.maps.shouldContainExactly
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class SyncedPreferencesTest {

    private val stored = mapOf(
        "int" to 1,
        "long" to 2L,
        "float" to 1.5f,
        "boolean" to true,
        "string" to "a:b",
        "set" to setOf("b", "a"),
        Preference.privateKey("token") to "secret",
    )
    private val preferenceStore = mockk<PreferenceStore>(relaxed = true) { every { getAll() } returns stored }
    private val preferences = SyncedPreferences(preferenceStore)

    @Test
    fun `settings are read with their type and without private ones`() {
        preferences.getAll() shouldContainExactly mapOf(
            "int" to "int:1",
            "long" to "long:2",
            "float" to "float:1.5",
            "boolean" to "boolean:true",
            "string" to "string:a:b",
            "set" to """set:["a","b"]""",
        )
    }

    @Test
    fun `settings are written as they were read`() {
        every { preferenceStore.getInt(any(), any()) } answers { preference(firstArg()) }
        every { preferenceStore.getLong(any(), any()) } answers { preference(firstArg()) }
        every { preferenceStore.getFloat(any(), any()) } answers { preference(firstArg()) }
        every { preferenceStore.getBoolean(any(), any()) } answers { preference(firstArg()) }
        every { preferenceStore.getString(any(), any()) } answers { preference(firstArg()) }
        every { preferenceStore.getStringSet(any(), any()) } answers { preference(firstArg()) }

        preferences.setAll(preferences.getAll() + mapOf("new" to "int:5", "gone" to ""))

        written shouldContainExactly
            stored.filterKeys { !Preference.isPrivate(it) } + mapOf("new" to 5, "gone" to null)
    }

    @Test
    fun `a setting of another type is left as it is`() {
        preferences.setAll(mapOf("int" to "string:big"))

        verify(exactly = 0) { val _ = preferenceStore.getString("int", any()) }
    }

    private val written = mutableMapOf<String, Any?>()

    private inline fun <reified T> preference(key: String): Preference<T> = mockk(relaxed = true) {
        every { set(any()) } answers { written[key] = firstArg() }
        every { delete() } answers { written[key] = null }
    }
}
