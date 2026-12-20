package mihon.feature.sync

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.storage.service.StoragePreferences

class SyncedPreferenceFilterTest {

    @Test
    fun `private and app state keys are never synced`() {
        SyncedPreferenceFilter.isSynced(Preference.privateKey("track_token_1")) shouldBe false
        SyncedPreferenceFilter.isSynced(Preference.appStateKey("last_version_code")) shouldBe false
    }

    @Test
    fun `nothing of the sync itself is synced`() {
        val preferences = SyncPreferences(InMemoryPreferenceStore())

        SyncPreferences::class.java.methods
            .filter { it.parameterCount == 0 && it.returnType == Preference::class.java }
            .map { (it.invoke(preferences) as Preference<*>).key() }
            .filter(SyncedPreferenceFilter::isSynced)
            .shouldBeEmpty()
    }

    @Test
    fun `storage directory is never synced`() {
        val key = StoragePreferences(mockk(relaxed = true), InMemoryPreferenceStore()).baseStorageDirectory.key()

        SyncedPreferenceFilter.isSynced(key) shouldBe false
    }

    @Test
    fun `settings with category IDs, for the screen or for security stay on the device`() {
        listOf(
            "default_category",
            "library_update_categories",
            "download_new_categories_exclude",
            "pref_filter_updates_included_categories",
            "custom_brightness_value",
            "pref_default_orientation_type_key",
            "pref_dual_page_split",
            "webgpu_upscaler",
            "use_biometric_lock",
            "secure_screen_v2",
        )
            .filter(SyncedPreferenceFilter::isSynced)
            .shouldBeEmpty()
    }

    @Test
    fun `the others are synced`() {
        listOf("pref_app_theme", "pref_default_reading_mode_key", "source_languages", "library_sorting_mode")
            .filterNot(SyncedPreferenceFilter::isSynced)
            .shouldBeEmpty()
    }
}
