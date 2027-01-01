package com.copydeep.keyslate.session

import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.InputCatalog
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canonical stages across KeySlate.
 */
enum class StageId(val key: String) {
    DEMO("demo"),
    BENCH("bench"),
    ROTATION_RECREATE("rotation_recreate");

    companion object {
        fun tryParse(raw: String?): StageId? = when (raw?.trim()?.lowercase()) {
            "demo" -> DEMO
            "bench" -> BENCH
            "rotation_recreate" -> ROTATION_RECREATE
            else -> null
        }
    }
}

enum class SheetKind(val key: String) {
    APPEARANCE("appearance"),
    TOOLS("tools"),
    OPTIONS("options"),
    ABOUT("about"),
}

enum class ProfileField {
    FONT_SIZE,
    TEXT_COLOR,
    CURSOR_SHAPE,
    CURSOR_COLOR,
    BACKGROUND_COLOR,
    BACKGROUND_PATTERN;

    companion object {
        val ALL: Set<ProfileField> = entries.toSet()
    }
}

data class ThemeStyleProfile(
    val fontSizePt: Float,
    val textColor: Int,
    val cursorShape: CursorShape,
    val cursorColor: Int,
    val backgroundColor: Int,
    val backgroundPattern: CanvasPattern = CanvasPattern.NONE,
    val textPalette: List<Int>,
    val cursorPalette: List<Int>,
    val backgroundPalette: List<Int>,
) {
    fun withReplacedTextSwatch(index: Int, color: Int): ThemeStyleProfile {
        val next = textPalette.toMutableList()
        if (index in next.indices) next[index] = color
        return copy(textColor = color, textPalette = next)
    }

    fun withReplacedCursorSwatch(index: Int, color: Int): ThemeStyleProfile {
        val next = cursorPalette.toMutableList()
        if (index in next.indices) next[index] = color
        return copy(cursorColor = color, cursorPalette = next)
    }

    fun withReplacedBackgroundSwatch(index: Int, color: Int): ThemeStyleProfile {
        val next = backgroundPalette.toMutableList()
        if (index in next.indices) next[index] = color
        return copy(backgroundColor = color, backgroundPalette = next)
    }

    companion object {
        const val MIN_FONT_SIZE_PT = 16f
        const val MAX_FONT_SIZE_PT = 60f
        const val DEFAULT_FONT_SIZE_PT = 24f
        const val PALETTE_SIZE = 7

        const val DEFAULT_LIGHT_BG: Int = 0xFFFFFFFF.toInt()
        const val DEFAULT_DARK_BG: Int = 0xFF000000.toInt()
        const val DEFAULT_LIGHT_TEXT_COLOR: Int = 0xFF000000.toInt()
        const val DEFAULT_DARK_TEXT_COLOR: Int = 0xFFFFFFFF.toInt()
        const val DEFAULT_LIGHT_CURSOR_COLOR: Int = 0xFF007AFF.toInt()
        const val DEFAULT_DARK_CURSOR_COLOR: Int = 0xFF0A84FF.toInt()

        val DEFAULT_LIGHT_TEXT_PALETTE: List<Int> = listOf(
            0xFF000000.toInt(),
            0xFF48484A.toInt(),
            0xFF0062CC.toInt(),
            0xFF1E7E34.toInt(),
            0xFFC45100.toInt(),
            0xFFC82333.toInt(),
            0xFF6F42C1.toInt(),
        )

        val DEFAULT_DARK_TEXT_PALETTE: List<Int> = listOf(
            0xFFFFFFFF.toInt(),
            0xFFAEAEB2.toInt(),
            0xFF64B5FF.toInt(),
            0xFF5CE07E.toInt(),
            0xFFFFB340.toInt(),
            0xFFFF6961.toInt(),
            0xFFD18BFF.toInt(),
        )

        val DEFAULT_LIGHT_CURSOR_PALETTE: List<Int> = listOf(
            0xFF007AFF.toInt(),
            0xFF000000.toInt(),
            0xFF34C759.toInt(),
            0xFFFF9500.toInt(),
            0xFFFF3B30.toInt(),
            0xFFAF52DE.toInt(),
            0xFF00A8C6.toInt(),
        )

        val DEFAULT_DARK_CURSOR_PALETTE: List<Int> = listOf(
            0xFF0A84FF.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF30D158.toInt(),
            0xFFFF9F0A.toInt(),
            0xFFFF453A.toInt(),
            0xFFBF5AF2.toInt(),
            0xFF5AC8FA.toInt(),
        )

        val DEFAULT_LIGHT_BG_PALETTE: List<Int> = listOf(
            0xFFFFFFFF.toInt(),
            0xFFFAF8F5.toInt(),
            0xFFF2F2F7.toInt(),
            0xFFF3F6FA.toInt(),
            0xFFF1F6F1.toInt(),
            0xFFFEF9EC.toInt(),
            0xFFFDF4F5.toInt(),
        )

        val DEFAULT_DARK_BG_PALETTE: List<Int> = listOf(
            0xFF000000.toInt(),
            0xFF1C1C1E.toInt(),
            0xFF141416.toInt(),
            0xFF0E1525.toInt(),
            0xFF1A1917.toInt(),
            0xFF121A14.toInt(),
            0xFF1A1324.toInt(),
        )

        fun sanitizeFontSize(value: Float, fallback: Float = DEFAULT_FONT_SIZE_PT): Float =
            if (value.isFinite()) value.coerceIn(MIN_FONT_SIZE_PT, MAX_FONT_SIZE_PT) else fallback

        fun defaultLight(): ThemeStyleProfile = ThemeStyleProfile(
            fontSizePt = DEFAULT_FONT_SIZE_PT,
            textColor = DEFAULT_LIGHT_TEXT_COLOR,
            cursorShape = CursorShape.IOS_BAR,
            cursorColor = DEFAULT_LIGHT_CURSOR_COLOR,
            backgroundColor = DEFAULT_LIGHT_BG,
            backgroundPattern = CanvasPattern.NONE,
            textPalette = DEFAULT_LIGHT_TEXT_PALETTE,
            cursorPalette = DEFAULT_LIGHT_CURSOR_PALETTE,
            backgroundPalette = DEFAULT_LIGHT_BG_PALETTE,
        )

        fun defaultDark(): ThemeStyleProfile = ThemeStyleProfile(
            fontSizePt = DEFAULT_FONT_SIZE_PT,
            textColor = DEFAULT_DARK_TEXT_COLOR,
            cursorShape = CursorShape.IOS_BAR,
            cursorColor = DEFAULT_DARK_CURSOR_COLOR,
            backgroundColor = DEFAULT_DARK_BG,
            backgroundPattern = CanvasPattern.NONE,
            textPalette = DEFAULT_DARK_TEXT_PALETTE,
            cursorPalette = DEFAULT_DARK_CURSOR_PALETTE,
            backgroundPalette = DEFAULT_DARK_BG_PALETTE,
        )
    }
}

/**
 * Complete non-persistent session overlay for automated tests and capture sessions.
 * Never mutates persisted [CanvasConfig] unless explicitly requested via `persist = true`.
 */
data class SessionOverlay(
    val fontSizePt: Float? = null,
    val textColor: Int? = null,
    val cursorShape: CursorShape? = null,
    val cursorColor: Int? = null,
    val backgroundColor: Int? = null,
    val backgroundPattern: CanvasPattern? = null,
    val textPalette: List<Int>? = null,
    val cursorPalette: List<Int>? = null,
    val backgroundPalette: List<Int>? = null,
    val cursorVisible: Boolean? = null,
    val centered: Boolean? = null,
    val hideStatusBar: Boolean? = null,
    val reclaimStatusBarSpace: Boolean? = null,
    val twoFingerSwipeUpUnfocus: Boolean? = null,
    val autoFocusOnLaunch: Boolean? = null,
    val language: AppLanguage? = null,
) {
    fun applyTo(base: ThemeStyleProfile): ThemeStyleProfile = base.copy(
        fontSizePt = fontSizePt?.let { ThemeStyleProfile.sanitizeFontSize(it, base.fontSizePt) }
            ?: base.fontSizePt,
        textColor = textColor ?: base.textColor,
        cursorShape = cursorShape ?: base.cursorShape,
        cursorColor = cursorColor ?: base.cursorColor,
        backgroundColor = backgroundColor ?: base.backgroundColor,
        backgroundPattern = backgroundPattern ?: base.backgroundPattern,
        textPalette = textPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE } ?: base.textPalette,
        cursorPalette = cursorPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE } ?: base.cursorPalette,
        backgroundPalette = backgroundPalette?.takeIf { it.size == ThemeStyleProfile.PALETTE_SIZE } ?: base.backgroundPalette,
    )

    fun clearFields(fields: Set<ProfileField>): SessionOverlay {
        if (fields.isEmpty() || isEmpty) return this
        val clearAll = fields.containsAll(ProfileField.ALL)
        return copy(
            fontSizePt = if (ProfileField.FONT_SIZE in fields) null else fontSizePt,
            textColor = if (ProfileField.TEXT_COLOR in fields) null else textColor,
            cursorShape = if (ProfileField.CURSOR_SHAPE in fields) null else cursorShape,
            cursorColor = if (ProfileField.CURSOR_COLOR in fields) null else cursorColor,
            backgroundColor = if (ProfileField.BACKGROUND_COLOR in fields) null else backgroundColor,
            backgroundPattern = if (ProfileField.BACKGROUND_PATTERN in fields) null else backgroundPattern,
            textPalette = if (clearAll || ProfileField.TEXT_COLOR in fields) null else textPalette,
            cursorPalette = if (clearAll || ProfileField.CURSOR_COLOR in fields) null else cursorPalette,
            backgroundPalette = if (clearAll || ProfileField.BACKGROUND_COLOR in fields) null else backgroundPalette,
        )
    }

    val isEmpty: Boolean
        get() = fontSizePt == null &&
            textColor == null &&
            cursorShape == null &&
            cursorColor == null &&
            backgroundColor == null &&
            backgroundPattern == null &&
            textPalette == null &&
            cursorPalette == null &&
            backgroundPalette == null &&
            cursorVisible == null &&
            centered == null &&
            hideStatusBar == null &&
            reclaimStatusBarSpace == null &&
            twoFingerSwipeUpUnfocus == null &&
            autoFocusOnLaunch == null &&
            language == null
}

data class CanvasConfig(
    val lightProfile: ThemeStyleProfile = ThemeStyleProfile.defaultLight(),
    val darkProfile: ThemeStyleProfile = ThemeStyleProfile.defaultDark(),
    val twoFingerSwipeUpUnfocus: Boolean = true,
    val autoFocusOnLaunch: Boolean = true,
    val hideStatusBar: Boolean = false,
    val reclaimStatusBarSpace: Boolean = false,
    val language: AppLanguage = AppLanguage.SYSTEM,
) {
    fun profileFor(isDark: Boolean): ThemeStyleProfile =
        if (isDark) darkProfile else lightProfile

    fun withProfile(isDark: Boolean, profile: ThemeStyleProfile): CanvasConfig =
        if (isDark) copy(darkProfile = profile) else copy(lightProfile = profile)
}

/**
 * User-curated test field group displayed in the exact tap order selected by the user.
 */
data class CustomFieldGroup(
    val id: String,
    val name: String,
    val fieldIds: List<String>,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("fieldIds", JSONArray(fieldIds))
    }

    companion object {
        const val MAX_NAME_LENGTH = 16

        fun fromJson(obj: JSONObject): CustomFieldGroup? {
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) return null
            val rawIds = obj.optJSONArray("fieldIds") ?: return null
            val validIds = LinkedHashSet<String>()
            for (i in 0 until rawIds.length()) {
                val fid = rawIds.optString(i).trim()
                if (fid.isNotEmpty() && InputCatalog.byId(fid) != null) {
                    validIds += fid
                }
            }
            if (validIds.isEmpty()) return null
            return CustomFieldGroup(
                id = id,
                name = name.take(MAX_NAME_LENGTH),
                fieldIds = validIds.toList(),
            )
        }

        fun serializeList(groups: List<CustomFieldGroup>): String {
            val arr = JSONArray()
            groups.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun parseList(raw: String?): List<CustomFieldGroup> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val out = mutableListOf<CustomFieldGroup>()
                val seenIds = HashSet<String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val parsed = fromJson(obj) ?: continue
                    if (seenIds.add(parsed.id)) out += parsed
                }
                out
            }.getOrDefault(emptyList())
        }

        fun suggestDefaultName(existing: List<CustomFieldGroup>): String {
            val names = existing.map { it.name }.toHashSet()
            var n = 1
            while ("#$n" in names) n++
            return "#$n"
        }
    }
}

/**
 * Single source of truth for KeySlate UI & session state.
 */
data class SessionState(
    val persistedConfig: CanvasConfig = CanvasConfig(),
    val overlay: SessionOverlay = SessionOverlay(),
    val customGroups: List<CustomFieldGroup> = emptyList(),
    val activeStage: StageId = StageId.DEMO,
    val userCursorHidden: Boolean = false,
) {
    fun effectiveDemoProfile(systemIsDark: Boolean): ThemeStyleProfile =
        overlay.applyTo(persistedConfig.profileFor(systemIsDark))

    fun effectiveCursorHidden(): Boolean =
        overlay.cursorVisible?.let { !it } ?: userCursorHidden

    fun effectiveCentered(): Boolean = overlay.centered ?: false

    fun effectiveStatusBarHidden(): Boolean =
        overlay.hideStatusBar ?: persistedConfig.hideStatusBar

    fun effectiveReclaimStatusBarSpace(): Boolean =
        overlay.reclaimStatusBarSpace ?: persistedConfig.reclaimStatusBarSpace

    /** True only when status bar is hidden AND space reclamation is enabled. */
    fun isStatusBarSpaceReclaimed(): Boolean =
        effectiveStatusBarHidden() && effectiveReclaimStatusBarSpace()

    fun effectiveTwoFingerSwipeUpUnfocus(): Boolean =
        overlay.twoFingerSwipeUpUnfocus ?: persistedConfig.twoFingerSwipeUpUnfocus

    fun effectiveAutoFocusOnLaunch(): Boolean =
        overlay.autoFocusOnLaunch ?: persistedConfig.autoFocusOnLaunch

    fun effectiveLanguage(): AppLanguage =
        overlay.language ?: persistedConfig.language

    fun appearanceToJson(
        systemIsDark: Boolean,
        resolvedLanguage: ResolvedLanguage? = null,
    ): JSONObject {
        val prof = effectiveDemoProfile(systemIsDark)
        return JSONObject().apply {
            put("isSystemDark", systemIsDark)
            put("backgroundHex", ColorMath.toHex(prof.backgroundColor))
            put("backgroundPattern", prof.backgroundPattern.key)
            put("textColorHex", ColorMath.toHex(prof.textColor))
            put("fontSize", prof.fontSizePt.toDouble())
            put("cursorShape", prof.cursorShape.key)
            put("cursorColorHex", ColorMath.toHex(prof.cursorColor))
            put("cursorVisible", !effectiveCursorHidden())
            put("centered", effectiveCentered())
            put("statusBarHidden", effectiveStatusBarHidden())
            put("reclaimStatusBarSpace", effectiveReclaimStatusBarSpace())
            put("statusBarSpaceReclaimed", isStatusBarSpaceReclaimed())
            put("twoFingerSwipeUpUnfocus", effectiveTwoFingerSwipeUpUnfocus())
            put("autoFocusOnLaunch", effectiveAutoFocusOnLaunch())
            put("language", effectiveLanguage().key)
            if (resolvedLanguage != null) {
                put("resolvedLanguage", resolvedLanguage.key)
            }
            put("hasSessionOverlay", !overlay.isEmpty)
            put("textPalette", JSONArray(prof.textPalette.map { ColorMath.toHex(it) }))
            put("cursorPalette", JSONArray(prof.cursorPalette.map { ColorMath.toHex(it) }))
            put("backgroundPalette", JSONArray(prof.backgroundPalette.map { ColorMath.toHex(it) }))
        }
    }
}
