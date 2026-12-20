package mihon.feature.sync

import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.library.service.LibraryPreferences

/** Tells the settings every device shares from those that only make sense, or are only safe, on one. */
object SyncedPreferenceFilter {

    fun isSynced(key: String): Boolean =
        !Preference.isPrivate(key) &&
            !Preference.isAppState(key) &&
            key !in DEVICE_ONLY_KEYS &&
            DEVICE_ONLY_PREFIXES.none(key::startsWith)

    // The database of each device gives categories its own IDs
    private val CATEGORY_KEYS = LibraryPreferences.categoryPreferenceKeys +
        DownloadPreferences.categoryPreferenceKeys +
        setOf(
            "pref_filter_updates_included_categories",
            "pref_filter_updates_excluded_categories",
            "pref_filter_upcoming_included_categories",
            "pref_filter_upcoming_excluded_categories",
        )

    private val SCREEN_AND_HARDWARE_KEYS = setOf(
        "pref_high_quality_renderer_key",
        "tablet_ui_mode",
        "pref_library_columns_portrait_key",
        "pref_library_columns_landscape_key",
        "pref_default_orientation_type_key",
        "fullscreen",
        "cutout_short",
        "pref_keep_screen_on_key",
        "pref_custom_brightness_key",
        "custom_brightness_value",
        "webtoon_side_padding",
        "pref_reader_flash",
        "pref_reader_flash_duration",
        "pref_reader_flash_interval",
        "pref_reader_flash_mode",
    )

    // Background work depends on the battery and network of the device, and downloads on its storage
    private val SYSTEM_KEYS = setOf(
        "extension_installer",
        "backup_interval",
        "pref_library_update_interval_key",
        "library_update_restriction",
        "disallow_non_ascii_filenames",
        "pref_enable_chapter_name_hash",
        "pref_filter_library_downloaded_v2",
        "pref_filter_updates_downloaded",
        "default_chapter_filter_by_downloaded",
        "doh_provider",
        "default_user_agent",
        "verbose_logging",
        "redact_sensitive_headers",
    )

    // Nothing done on another device should unlock this one or change what it shares
    private val SECURITY_KEYS = setOf(
        "use_biometric_lock",
        "lock_app_after",
        "secure_screen_v2",
        "hide_notification_content",
        "crashlytics",
        "analytics",
    )

    // State kept among the settings
    private val STATE_KEYS = setOf(
        "ext_updates_count",
        "extension_repos",
        "library_random_sort_seed",
    )

    private val DEVICE_ONLY_KEYS =
        CATEGORY_KEYS + SCREEN_AND_HARDWARE_KEYS + SYSTEM_KEYS + SECURITY_KEYS + STATE_KEYS

    // What these do depends on the size of the screen and on the graphics chip
    private val DEVICE_ONLY_PREFIXES = listOf("pref_dual_page_", "webgpu_")
}
