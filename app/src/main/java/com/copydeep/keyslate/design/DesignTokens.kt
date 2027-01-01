package com.copydeep.keyslate.design

import android.graphics.Color
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import java.util.Locale

enum class CursorShape(val key: String, val shortLabel: String) {
    IOS_BAR("ios_bar", "圆角"),
    THIN_BAR("thin_bar", "细线"),
    TERMINAL_BLOCK("terminal_block", "方块"),
    TERMINAL_UNDERLINE("terminal_underline", "下划线");

    companion object {
        fun fromKey(key: String?): CursorShape =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: IOS_BAR

        fun tryParse(key: String?): CursorShape? =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}

enum class CanvasPattern(val key: String, val label: String) {
    NONE("none", "纯色"),
    RULED("ruled", "横线");

    companion object {
        fun fromKey(key: String?): CanvasPattern =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: NONE

        fun tryParse(key: String?): CanvasPattern? =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}

object ColorMath {
    fun luma(color: Int): Double =
        0.2126 * Color.red(color) +
            0.7152 * Color.green(color) +
            0.0722 * Color.blue(color)

    fun isDark(color: Int): Boolean = luma(color) < 127.5

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun toHex(color: Int): String = String.format(Locale.ROOT, "#%06X", 0xFFFFFF and color)

    fun parseHex(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val hex = raw.trim().removePrefix("#")
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return when (hex.length) {
            6 -> hex.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
            8 -> hex.toLongOrNull(16)?.toInt()
            else -> null
        }
    }
}

object RadiusTokens {
    const val SHEET = 20f
    const val MODAL = 20f
    const val CARD = 14f
    const val CHIP = 14f
    const val BUTTON = 12f
    const val TILE = 11f
    const val INPUT_WELL = 10f
    const val PILL = 9f
    const val SMALL_PILL = 8f
    const val BADGE = 6f

    /** Concentric corner formula so nested surfaces share identical visual curvature rhythm. */
    fun concentric(outerPt: Float, insetPt: Float): Float = (outerPt - insetPt).coerceAtLeast(0f)
}

object StrokeTokens {
    const val SUBTLE = 0.8f
    const val STANDARD = 1f
    const val ACTIVE = 1.3f
}

object MotionSpec {
    const val SHEET_ENTER_MS = 230L
    const val SHEET_DISMISS_MS = 185L
    const val DETENT_SETTLE_MS = 235L
    const val PAGE_ENTER_MS = 380L
    const val PAGE_EXIT_MS = 320L
    const val PRESS_FADE_MS = 120L
    const val TAB_SWITCH_MS = 190L
    const val COLOR_MODE_FADE_MS = 150L
    const val PALETTE_EXPAND_MS = 235L
    const val PALETTE_COLLAPSE_MS = 195L
    const val FEEDBACK_RESET_MS = 1400L

    val EASE_OUT_EXPO: PathInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    val PAGE_EASE: PathInterpolator = PathInterpolator(0.20f, 0.86f, 0.24f, 1f)
    val EASE_OUT_DECEL: DecelerateInterpolator = DecelerateInterpolator(1.75f)
    val PALETTE_EXPAND_EASE: PathInterpolator = PathInterpolator(0.25f, 0.85f, 0.30f, 1f)
    val PALETTE_COLLAPSE_EASE: PathInterpolator = PathInterpolator(0.30f, 0.78f, 0.25f, 1f)
}

/** Shared non-theme-specific surface & glyph utility colors. */
object SurfacePalette {
    val LIGHT_BLOCK_INVERSE_TEXT: Int = Color.parseColor("#111111")
    val SCROLLBAR_ON_DARK: Int = Color.argb(92, 255, 255, 255)
    val SCROLLBAR_ON_LIGHT: Int = Color.argb(72, 0, 0, 0)
    val RULED_LINE_ON_DARK: Int = Color.argb(30, 255, 255, 255)
    val RULED_LINE_ON_LIGHT: Int = Color.argb(24, 0, 0, 0)
    val DIVIDER_ON_DARK: Int = Color.argb(46, 255, 255, 255)
    val DIVIDER_ON_LIGHT: Int = Color.argb(34, 0, 0, 0)
    val THUMB_SHADOW_OUTER: Int = Color.argb(36, 0, 0, 0)
    val THUMB_SHADOW_INNER: Int = Color.argb(50, 0, 0, 0)
    val THUMB_OUTLINE: Int = Color.argb(46, 0, 0, 0)
    val COMPARE_SEAM_ON_DARK: Int = Color.argb(42, 255, 255, 255)
    val COMPARE_SEAM_ON_LIGHT: Int = Color.argb(26, 0, 0, 0)
}

data class FloatingSurfaceTokens(
    val fill: Int,
    val pressOverlay: Int,
    val stroke: Int,
    val contentPrimary: Int,
    val contentSecondary: Int,
    val darkBackground: Boolean,
)

/**
 * Single unified semantic Design Token system across all chrome, sheets, modals, and test cards.
 * Eliminates ad-hoc hardcoded hex values scattered across views.
 */
data class DesignTokens(
    val isDark: Boolean,
    val surfacePage: Int,
    val surfaceCard: Int,
    val surfaceElevated: Int,
    val surfacePill: Int,
    val surfacePillDisabled: Int,
    val surfaceRecessed: Int,
    val surfaceRecessedFocused: Int,
    val surfaceCustomChip: Int,
    val pressOverlay: Int,
    val divider: Int,
    val borderSubtle: Int,
    val borderStrong: Int,
    val grabber: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textTertiary: Int,
    val textOnAccent: Int,
    val textDisabled: Int,
    val accent: Int,
    val accentPressed: Int,
    val accentSoft: Int,
    val badgeBg: Int,
    val danger: Int,
    val dangerSoft: Int,
    val success: Int,
    val successSoft: Int,
    val warning: Int,
    val warningSoft: Int,
) {
    /**
     * Derives contrast-safe floating card/sheet fill & stroke over an arbitrary whiteboard canvas color.
     */
    fun floatingSheetSurface(underlyingBg: Int): FloatingSurfaceTokens {
        val bgLuma = ColorMath.luma(underlyingBg)
        val fill = if (isDark) {
            if (bgLuma in 14.0..42.0) Color.parseColor("#2A2A2F") else Color.parseColor("#1C1C1F")
        } else {
            Color.parseColor("#FFFFFF")
        }
        val stroke = if (isDark) Color.argb(46, 255, 255, 255) else Color.argb(28, 0, 0, 0)
        return FloatingSurfaceTokens(
            fill = fill,
            pressOverlay = pressOverlay,
            stroke = stroke,
            contentPrimary = textPrimary,
            contentSecondary = textSecondary,
            darkBackground = ColorMath.isDark(underlyingBg),
        )
    }

    companion object {
        private val LIGHT = DesignTokens(
            isDark = false,
            surfacePage = Color.parseColor("#F2F2F7"),
            surfaceCard = Color.parseColor("#FFFFFF"),
            surfaceElevated = Color.parseColor("#F2F2F7"),
            surfacePill = Color.parseColor("#E3E3E8"),
            surfacePillDisabled = Color.parseColor("#F0F0F5"),
            surfaceRecessed = Color.parseColor("#F4F5F8"),
            surfaceRecessedFocused = Color.parseColor("#F9FBFF"),
            surfaceCustomChip = Color.parseColor("#EDF4FF"),
            pressOverlay = Color.argb(20, 0, 0, 0),
            divider = Color.parseColor("#E5E5EA"),
            borderSubtle = Color.argb(20, 0, 0, 0),
            borderStrong = Color.parseColor("#D1D1D6"),
            grabber = Color.argb(48, 0, 0, 0),
            textPrimary = Color.parseColor("#000000"),
            textSecondary = Color.parseColor("#6C6C70"),
            textTertiary = Color.parseColor("#8E8E93"),
            textOnAccent = Color.WHITE,
            textDisabled = Color.parseColor("#C7C7CC"),
            accent = Color.parseColor("#007AFF"),
            accentPressed = Color.argb(40, 0, 0, 0),
            accentSoft = Color.parseColor("#1A007AFF"),
            badgeBg = Color.parseColor("#E5E5EA"),
            danger = Color.parseColor("#FF3B30"),
            dangerSoft = Color.parseColor("#1AFF3B30"),
            success = Color.parseColor("#34C759"),
            successSoft = Color.parseColor("#2234C759"),
            warning = Color.parseColor("#FF9500"),
            warningSoft = Color.parseColor("#1FFF9500"),
        )

        private val DARK = DesignTokens(
            isDark = true,
            surfacePage = Color.parseColor("#000000"),
            surfaceCard = Color.parseColor("#1C1C1E"),
            surfaceElevated = Color.parseColor("#2C2C2E"),
            surfacePill = Color.parseColor("#323236"),
            surfacePillDisabled = Color.parseColor("#222225"),
            surfaceRecessed = Color.parseColor("#131316"),
            surfaceRecessedFocused = Color.parseColor("#181B22"),
            surfaceCustomChip = Color.parseColor("#18253A"),
            pressOverlay = Color.argb(28, 255, 255, 255),
            divider = Color.parseColor("#38383A"),
            borderSubtle = Color.argb(34, 255, 255, 255),
            borderStrong = Color.parseColor("#3A3A3C"),
            grabber = Color.argb(78, 255, 255, 255),
            textPrimary = Color.parseColor("#FFFFFF"),
            textSecondary = Color.parseColor("#AEAEB2"),
            textTertiary = Color.parseColor("#8E8E93"),
            textOnAccent = Color.WHITE,
            textDisabled = Color.parseColor("#545458"),
            accent = Color.parseColor("#0A84FF"),
            accentPressed = Color.argb(38, 255, 255, 255),
            accentSoft = Color.parseColor("#260A84FF"),
            badgeBg = Color.parseColor("#2C2C2E"),
            danger = Color.parseColor("#FF453A"),
            dangerSoft = Color.parseColor("#26FF453A"),
            success = Color.parseColor("#30D158"),
            successSoft = Color.parseColor("#2630D158"),
            warning = Color.parseColor("#FF9F0A"),
            warningSoft = Color.parseColor("#26FF9F0A"),
        )

        fun of(isDark: Boolean): DesignTokens = if (isDark) DARK else LIGHT
    }
}
