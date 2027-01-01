package com.copydeep.keyslate.session

import android.content.Context
import android.content.SharedPreferences
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.i18n.AppLanguage

/**
 * Clean, schema-versioned configuration persistence with defensive validation
 * against corrupted preferences or out-of-range numeric values.
 */
class ConfigRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): CanvasConfig {
        val schema = safeGetInt(KEY_SCHEMA_VERSION, 0)
        if (schema <= 0) {
            return CanvasConfig()
        }
        val loaded = CanvasConfig(
            lightProfile = loadProfile("light_", ThemeStyleProfile.defaultLight()),
            darkProfile = loadProfile("dark_", ThemeStyleProfile.defaultDark()),
            twoFingerSwipeUpUnfocus = safeGetBoolean(KEY_TWO_FINGER_SWIPE_UP_UNFOCUS, true),
            autoFocusOnLaunch = safeGetBoolean(KEY_AUTO_FOCUS_ON_LAUNCH, true),
            hideStatusBar = safeGetBoolean(KEY_HIDE_STATUS_BAR, false),
            reclaimStatusBarSpace = safeGetBoolean(KEY_RECLAIM_STATUS_BAR_SPACE, false),
            language = AppLanguage.fromKey(safeGetString(KEY_APP_LANGUAGE, AppLanguage.SYSTEM.key)),
        )
        if (schema != CURRENT_SCHEMA_VERSION) {
            saveConfig(loaded)
        }
        return loaded
    }

    fun saveConfig(config: CanvasConfig) {
        prefs.edit().apply {
            putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION)
            saveProfile(this, "light_", config.lightProfile)
            saveProfile(this, "dark_", config.darkProfile)
            putBoolean(KEY_TWO_FINGER_SWIPE_UP_UNFOCUS, config.twoFingerSwipeUpUnfocus)
            putBoolean(KEY_AUTO_FOCUS_ON_LAUNCH, config.autoFocusOnLaunch)
            putBoolean(KEY_HIDE_STATUS_BAR, config.hideStatusBar)
            putBoolean(KEY_RECLAIM_STATUS_BAR_SPACE, config.reclaimStatusBarSpace)
            putString(KEY_APP_LANGUAGE, config.language.key)
            apply()
        }
    }

    fun loadCustomGroups(): List<CustomFieldGroup> =
        CustomFieldGroup.parseList(safeGetString(KEY_CUSTOM_GROUPS, null))

    fun saveCustomGroups(groups: List<CustomFieldGroup>) {
        prefs.edit()
            .putString(KEY_CUSTOM_GROUPS, CustomFieldGroup.serializeList(groups))
            .apply()
    }

    private fun loadProfile(prefix: String, fallback: ThemeStyleProfile): ThemeStyleProfile {
        val rawSize = safeGetFloat("${prefix}font_size_pt", fallback.fontSizePt)
        return ThemeStyleProfile(
            fontSizePt = ThemeStyleProfile.sanitizeFontSize(rawSize, fallback.fontSizePt),
            textColor = ensureOpaqueColor(safeGetInt("${prefix}text_color", fallback.textColor)),
            cursorShape = CursorShape.fromKey(safeGetString("${prefix}cursor_shape", fallback.cursorShape.key)),
            cursorColor = ensureOpaqueColor(safeGetInt("${prefix}cursor_color", fallback.cursorColor)),
            backgroundColor = ensureOpaqueColor(safeGetInt("${prefix}bg_color", fallback.backgroundColor)),
            backgroundPattern = CanvasPattern.fromKey(safeGetString("${prefix}bg_pattern", fallback.backgroundPattern.key)),
            textPalette = loadPalette("${prefix}text_palette", fallback.textPalette),
            cursorPalette = loadPalette("${prefix}cursor_palette", fallback.cursorPalette),
            backgroundPalette = loadPalette("${prefix}bg_palette", fallback.backgroundPalette),
        )
    }

    private fun saveProfile(
        editor: SharedPreferences.Editor,
        prefix: String,
        profile: ThemeStyleProfile,
    ) {
        editor
            .putFloat("${prefix}font_size_pt", ThemeStyleProfile.sanitizeFontSize(profile.fontSizePt))
            .putInt("${prefix}text_color", ensureOpaqueColor(profile.textColor))
            .putString("${prefix}cursor_shape", profile.cursorShape.key)
            .putInt("${prefix}cursor_color", ensureOpaqueColor(profile.cursorColor))
            .putInt("${prefix}bg_color", ensureOpaqueColor(profile.backgroundColor))
            .putString("${prefix}bg_pattern", profile.backgroundPattern.key)
            .putString("${prefix}text_palette", profile.textPalette.joinToString(",") { ensureOpaqueColor(it).toString() })
            .putString("${prefix}cursor_palette", profile.cursorPalette.joinToString(",") { ensureOpaqueColor(it).toString() })
            .putString("${prefix}bg_palette", profile.backgroundPalette.joinToString(",") { ensureOpaqueColor(it).toString() })
    }

    private fun loadPalette(key: String, fallback: List<Int>): List<Int> {
        val raw = safeGetString(key, null) ?: return fallback
        val parsed = raw.split(",").mapNotNull { it.trim().toIntOrNull()?.let(::ensureOpaqueColor) }
        return if (parsed.size == ThemeStyleProfile.PALETTE_SIZE) parsed else fallback
    }

    private fun safeGetInt(key: String, fallback: Int): Int =
        runCatching { prefs.getInt(key, fallback) }.getOrDefault(fallback)

    private fun safeGetFloat(key: String, fallback: Float): Float =
        runCatching { prefs.getFloat(key, fallback) }.getOrDefault(fallback)

    private fun safeGetBoolean(key: String, fallback: Boolean): Boolean =
        runCatching { prefs.getBoolean(key, fallback) }.getOrDefault(fallback)

    private fun safeGetString(key: String, fallback: String?): String? =
        runCatching { prefs.getString(key, fallback) }.getOrDefault(fallback)

    private fun ensureOpaqueColor(color: Int): Int = color or (0xFF shl 24)

    companion object {
        private const val PREFS_NAME = "keyslate_config"
        private const val KEY_SCHEMA_VERSION = "schema_version"
        private const val CURRENT_SCHEMA_VERSION = 1
        private const val KEY_TWO_FINGER_SWIPE_UP_UNFOCUS = "two_finger_swipe_up_unfocus"
        private const val KEY_AUTO_FOCUS_ON_LAUNCH = "auto_focus_on_launch"
        private const val KEY_HIDE_STATUS_BAR = "hide_status_bar"
        private const val KEY_RECLAIM_STATUS_BAR_SPACE = "reclaim_status_bar_space"
        private const val KEY_APP_LANGUAGE = "app_language"
        private const val KEY_CUSTOM_GROUPS = "custom_field_groups"
    }
}
