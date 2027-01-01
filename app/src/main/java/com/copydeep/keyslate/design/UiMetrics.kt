package com.copydeep.keyslate.design

import android.content.Context
import android.os.Build
import android.util.TypedValue
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

enum class WindowSizeClass {
    /** Standard portrait phones or narrow split windows (< 460pt usable width). */
    COMPACT,

    /** Landscape phones or medium windows (460pt .. 719pt usable width). */
    MEDIUM,

    /** Unfolded foldables and tablets (>= 720pt usable width). */
    EXPANDED,
}

/**
 * Strong DPI- and `fontScale`-immune layout scale system.
 *
 * Design principles:
 * - Phone screens normalize to a fixed 390pt short-edge coordinate space directly from raw
 *   display pixels, making the UI 100% immune to `adb shell wm density` overrides and
 *   system `fontScale` magnification.
 * - Physically wide displays (tablets / unfolded foldables with physical short edge >= 3.6 in)
 *   lock Chrome control scale to ergonomic physical PPI rather than blowing controls up,
 *   converting extra width into wider responsive layouts ([WindowSizeClass.EXPANDED]).
 * - Narrow split-screen / freeform windows gently clamp down to a safe floor so dense rows
 *   (7 color swatches, 4 cursor tiles, 6 font presets) never clip or overflow.
 * - Every Chrome text size and whiteboard canvas font size is applied in `COMPLEX_UNIT_PX`
 *   derived from [scale], guaranteeing identical visual proportions across devices.
 */
data class UiMetrics(
    val scale: Float,
    val displayWidthPx: Int,
    val displayHeightPx: Int,
    val usableWidthPx: Int,
    val usableHeightPx: Int,
    val systemDensityDpi: Int,
    val systemFontScale: Float,
    val isLandscape: Boolean,
    val sizeClass: WindowSizeClass,
) {
    /** Logical points -> integer pixels. */
    fun px(pt: Float): Int = (pt * scale).roundToInt()

    /** Logical points -> floating pixels. */
    fun pxF(pt: Float): Float = pt * scale

    /** Logical typography points -> pixel text size for `TypedValue.COMPLEX_UNIT_PX`. */
    fun textPx(pt: Float): Float = pt * scale

    /** Visually consistent hairline divider across all screen densities. */
    val hairlinePx: Int
        get() = (0.55f * scale).roundToInt().coerceAtLeast(1)

    /** Stroke width in pixels, guaranteed >= 1px. */
    fun strokePx(pt: Float = 1f): Float = (pt * scale).coerceAtLeast(1f)

    /** Usable logical width in normalized points. */
    val usableWidthPt: Float
        get() = usableWidthPx / scale

    /** Usable logical height in normalized points. */
    val usableHeightPt: Float
        get() = usableHeightPx / scale

    /**
     * Whether the window is wide enough for side-by-side 2-column floating sheets
     * (landscape phones, tablets, unfolded foldables; excludes narrow top/bottom phone split-screen).
     */
    val useWideSheetLayout: Boolean
        get() = usableWidthPt >= WIDE_SHEET_MIN_WIDTH_PT

    /** Whether vertical space is tight (landscape phones or top/bottom split-screen). */
    val isCompactHeight: Boolean
        get() = usableHeightPt < COMPACT_HEIGHT_MAX_PT

    /** Whether the protocol bench uses the landscape left 2-column sidebar + split inspector. */
    val useBenchLandscapeSidebar: Boolean
        get() = isLandscape && usableWidthPt >= BENCH_SIDEBAR_MIN_WIDTH_PT

    /** Logical width (pt) of the left single-column sidebar excluding left display cutout inset. */
    val benchSidebarWidthPt: Float
        get() = when {
            !useBenchLandscapeSidebar -> 0f
            usableWidthPt >= 900f -> 126f
            usableWidthPt >= 740f -> 112f
            else -> 106f
        }

    /** Effective logical width (pt) remaining for the bench card list area. */
    val benchCardAreaWidthPt: Float
        get() = (usableWidthPt - benchSidebarWidthPt).coerceAtLeast(0f)

    /**
     * Card column count in the protocol bench.
     * Reserves 2-column grid for tablets / unfolded foldables (>= 780pt card area) so landscape
     * phones stay spacious single-column and never crush long titles or spec badges.
     */
    val benchColumnCount: Int
        get() = if (benchCardAreaWidthPt >= BENCH_TWO_COL_MIN_AREA_PT) 2 else 1

    /** Estimated logical width (pt) of a single bench card column in the current layout. */
    val benchCardColumnWidthPt: Float
        get() {
            val horizontalChromePt = if (useBenchLandscapeSidebar) 20f else 28f
            val netAreaPt = (benchCardAreaWidthPt - horizontalChromePt).coerceAtLeast(0f)
            return if (benchColumnCount > 1) {
                ((netAreaPt - 8f) / benchColumnCount).coerceAtLeast(0f)
            } else {
                netAreaPt
            }
        }

    /**
     * Whether each bench card column is wide enough (>= 460pt) to render title + badges inline
     * on a single compact header row without truncating long titles or spec badges.
     */
    val useBenchCompactCardHeader: Boolean
        get() = useBenchLandscapeSidebar && benchCardColumnWidthPt >= BENCH_COMPACT_HEADER_MIN_CARD_PT

    /**
     * Elastic item width guard for dense horizontal rows (e.g. 7-swatch rows):
     * returns at most [targetItemPt] scaled to px, shrinking smoothly if [availWidthPx]
     * is unusually narrow (small split-screen / compact landscape column) while never
     * exceeding [availWidthPx] / [count].
     */
    fun fitRowItemPx(
        availWidthPx: Int,
        count: Int,
        targetItemPt: Float,
        minGapPt: Float = 2f,
        minItemPt: Float = 22f,
    ): Int {
        val targetPx = px(targetItemPt)
        if (count <= 0 || availWidthPx <= 0) return targetPx
        val hardCap = (availWidthPx / count).coerceAtLeast(1)
        val totalMinGaps = px(minGapPt) * (count - 1).coerceAtLeast(0)
        val floorPx = min(px(minItemPt), hardCap)
        val maxPerItem = ((availWidthPx - totalMinGaps) / count).coerceIn(floorPx, hardCap)
        return min(targetPx, maxPerItem)
    }

    companion object {
        const val DESIGN_SHORT_EDGE_PT = 390f
        const val WIDE_SHEET_MIN_WIDTH_PT = 520f
        const val COMPACT_HEIGHT_MAX_PT = 520f
        const val BENCH_SIDEBAR_MIN_WIDTH_PT = 600f
        const val BENCH_TWO_COL_MIN_AREA_PT = 780f
        const val BENCH_COMPACT_HEADER_MIN_CARD_PT = 460f
        private const val WIDE_DEVICE_MIN_SHORT_INCHES = 3.6f
        private const val MIN_VALID_PHYSICAL_DPI = 100f
        private const val MAX_VALID_PHYSICAL_DPI = 900f
        private const val MIN_SCALE = 1.15f
        private const val MAX_SCALE = 4.5f

        /**
         * Pure, JVM-testable calculation of strong DPI-immune [UiMetrics].
         */
        fun compute(
            displayWidthPx: Int,
            displayHeightPx: Int,
            usableWidthPx: Int = displayWidthPx,
            usableHeightPx: Int = displayHeightPx,
            xdpi: Float = 0f,
            ydpi: Float = 0f,
            systemDensityDpi: Int = 420,
            systemFontScale: Float = 1f,
        ): UiMetrics {
            val safeDispW = displayWidthPx.coerceAtLeast(320)
            val safeDispH = displayHeightPx.coerceAtLeast(320)
            val safeUseW = usableWidthPx.coerceIn(240, safeDispW.coerceAtLeast(usableWidthPx))
            val safeUseH = usableHeightPx.coerceIn(240, safeDispH.coerceAtLeast(usableHeightPx))

            val shortDisplayPx = min(safeDispW, safeDispH).toFloat()
            val shortUsablePx = min(safeUseW, safeUseH).toFloat()

            // Estimate physical DPI for the short edge when hardware xdpi/ydpi are trustworthy.
            val shortAxisDpi = if (safeDispW <= safeDispH) xdpi else ydpi
            val hasTrustedPhysicalDpi = shortAxisDpi.isFinite() &&
                shortAxisDpi in MIN_VALID_PHYSICAL_DPI..MAX_VALID_PHYSICAL_DPI

            val phoneNormalizedScale = shortDisplayPx / DESIGN_SHORT_EDGE_PT
            var effectiveScale = if (hasTrustedPhysicalDpi) {
                val physicalShortInches = shortDisplayPx / shortAxisDpi
                if (physicalShortInches >= WIDE_DEVICE_MIN_SHORT_INCHES) {
                    // Tablet or unfolded foldable: keep touch targets ergonomically sized instead
                    // of linearly magnifying them with pixel width.
                    val ergonomicScale = (shortAxisDpi / 160f) * 1.05f
                    min(phoneNormalizedScale, ergonomicScale)
                } else {
                    phoneNormalizedScale
                }
            } else {
                phoneNormalizedScale
            }

            // Gently adapt down when running inside a narrow multi-window / freeform pane.
            val windowRatio = shortUsablePx / shortDisplayPx
            if (windowRatio < 0.75f) {
                val compactFactor = (windowRatio / 0.75f).coerceIn(0.82f, 1f)
                effectiveScale *= compactFactor
            }

            effectiveScale = effectiveScale.coerceIn(MIN_SCALE, MAX_SCALE)

            val usableWidthPt = safeUseW / effectiveScale
            val sizeClass = when {
                usableWidthPt >= 720f -> WindowSizeClass.EXPANDED
                usableWidthPt >= 460f -> WindowSizeClass.MEDIUM
                else -> WindowSizeClass.COMPACT
            }

            return UiMetrics(
                scale = effectiveScale,
                displayWidthPx = safeDispW,
                displayHeightPx = safeDispH,
                usableWidthPx = safeUseW,
                usableHeightPx = safeUseH,
                systemDensityDpi = systemDensityDpi,
                systemFontScale = if (systemFontScale.isFinite()) systemFontScale else 1f,
                isLandscape = safeUseW > safeUseH,
                sizeClass = sizeClass,
            )
        }

        fun fromContext(
            context: Context,
            reclaimTopInset: Boolean = false,
        ): UiMetrics {
            val dm = context.resources.displayMetrics
            val cfg = context.resources.configuration
            var dispW = dm.widthPixels
            var dispH = dm.heightPixels
            var useW = dm.widthPixels
            var useH = dm.heightPixels

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = context.getSystemService(WindowManager::class.java)
                val maxMetrics = runCatching { wm?.maximumWindowMetrics }.getOrNull()
                if (maxMetrics != null && maxMetrics.bounds.width() > 0 && maxMetrics.bounds.height() > 0) {
                    dispW = maxMetrics.bounds.width()
                    dispH = maxMetrics.bounds.height()
                }
                val curMetrics = runCatching { wm?.currentWindowMetrics }.getOrNull()
                if (curMetrics != null && curMetrics.bounds.width() > 0 && curMetrics.bounds.height() > 0) {
                    val insets = curMetrics.windowInsets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                    )
                    val topDeduct = if (reclaimTopInset) 0 else insets.top
                    val w = curMetrics.bounds.width() - insets.left - insets.right
                    val h = curMetrics.bounds.height() - topDeduct - insets.bottom
                    if (w > 0 && h > 0) {
                        useW = w
                        useH = h
                    }
                }
            } else {
                // API 28-29 fallback: read true physical display bounds via Display.getRealMetrics()
                // so multi-window / soft navigation bars never shrink physical short-edge normalization.
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                val realDm = android.util.DisplayMetrics()
                val gotReal = runCatching {
                    @Suppress("DEPRECATION")
                    wm?.defaultDisplay?.getRealMetrics(realDm)
                    realDm.widthPixels > 0 && realDm.heightPixels > 0
                }.getOrDefault(false)
                if (gotReal) {
                    dispW = realDm.widthPixels
                    dispH = realDm.heightPixels
                }
            }

            return compute(
                displayWidthPx = dispW,
                displayHeightPx = dispH,
                usableWidthPx = useW,
                usableHeightPx = useH,
                xdpi = dm.xdpi,
                ydpi = dm.ydpi,
                systemDensityDpi = dm.densityDpi,
                systemFontScale = cfg.fontScale,
            )
        }
    }
}

fun TextView.setScaledTextSize(metrics: UiMetrics, pt: Float) {
    setTextSize(TypedValue.COMPLEX_UNIT_PX, metrics.textPx(pt))
}
