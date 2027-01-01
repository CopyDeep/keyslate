package com.copydeep.keyslate.feature.appearance

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.KeySlateModalShell
import com.copydeep.keyslate.design.MaxHeightScrollView
import com.copydeep.keyslate.design.ModalHost
import com.copydeep.keyslate.design.MotionSpec
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.SquircleShapePaths
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.SurfacePalette
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.i18n.AppStrings
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Studio-grade, DPI-immune color picker modal matching the floating Control Deck language:
 * - Concentric `[色谱 | RGB]` mode switcher with zero-jump fixed picker height.
 * - `色谱` mode: hardware-accelerated 2D Saturation-Value squircle canvas + 360° rainbow Hue rail
 *   with floating color-filled loupe thumbs and zero-jump HSV hue preservation across black/white.
 * - `RGB` mode: 3 live dynamic-gradient capsule sliders reflecting the real resulting color range.
 * - Compact interactive `Before | After` split comparison pill (tap left half to revert) + `#RRGGBB`.
 * - Responsive single-column portrait and two-column landscape studio layouts (zero scrolling).
 */
class ColorPickerModal(
    private val context: Context,
    private val modalHost: ModalHost,
    private val title: String,
    initialColor: Int,
    private val defaultColor: Int,
    private var tokens: DesignTokens,
    private var metrics: UiMetrics,
    private var strings: AppStrings = AppStrings.ZH_CN,
    private val titleProvider: ((AppStrings) -> String)? = null,
    private val onColorPicked: (Int) -> Unit,
) {
    private enum class PickerMode { SPECTRUM, RGB }

    private val initialRgb: Int = initialColor or OPAQUE_MASK
    private val defaultRgb: Int = defaultColor or OPAQUE_MASK

    private var r: Int = Color.red(initialRgb)
    private var g: Int = Color.green(initialRgb)
    private var b: Int = Color.blue(initialRgb)
    private var hsvH: Float = DEFAULT_ACHROMATIC_HUE
    private var hsvS: Float = 0f
    private var hsvV: Float = 0f
    private var activeMode: PickerMode = PickerMode.SPECTRUM
    private var syncingHex: Boolean = false
    private var hexFocused: Boolean = false
    private var hexIncomplete: Boolean = false
    private var hexDraftText: String? = null
    private var activeHexEdit: EditText? = null
    private val tmpHsv = FloatArray(3)
    private val tmpRStops = IntArray(2)
    private val tmpGStops = IntArray(2)
    private val tmpBStops = IntArray(2)

    init {
        val hsv = FloatArray(3)
        Color.RGBToHSV(r, g, b, hsv)
        hsvS = hsv[1]
        hsvV = hsv[2]
        if (hsvS > 0.005f && hsvV > 0.005f) {
            hsvH = hsv[0]
        } else {
            val defHsv = FloatArray(3)
            Color.colorToHSV(defaultRgb, defHsv)
            hsvH = if (defHsv[1] > 0.005f && defHsv[2] > 0.005f) defHsv[0] else DEFAULT_ACHROMATIC_HUE
        }
    }

    fun show() {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        fun applyWindowLayout() {
            val wide = metrics.useWideSheetLayout
            UiPrimitives.applyModalWindowMetrics(
                dialog = dialog,
                metrics = metrics,
                maxWidthPt = if (wide) 536f else 356f,
                horizontalMarginPt = if (wide) 22f else 18f,
            )
        }

        dialog.setContentView(buildContentView(onDismiss = { dialog.dismiss() }))
        dialog.setCanceledOnTouchOutside(true)
        applyWindowLayout()

        modalHost.show(dialog) { nextMetrics, nextTokens, nextStrings ->
            if (nextMetrics == metrics && nextTokens == tokens && nextStrings == strings) return@show
            val prevEdit = activeHexEdit
            val wasFocused = prevEdit?.isFocused == true
            val prevText = prevEdit?.text?.toString()
            val prevDraft = if (hexIncomplete || (wasFocused && prevText.isNullOrEmpty())) prevText.orEmpty() else null
            val prevSelStart = prevEdit?.selectionStart ?: -1
            val prevSelEnd = prevEdit?.selectionEnd ?: -1

            metrics = nextMetrics
            tokens = nextTokens
            strings = nextStrings
            hexDraftText = prevDraft

            dialog.setContentView(buildContentView(onDismiss = { dialog.dismiss() }))
            applyWindowLayout()

            val newEdit = activeHexEdit
            if (wasFocused && newEdit != null) {
                newEdit.requestFocus()
                val len = newEdit.text?.length ?: 0
                if (prevSelStart in 0..len && prevSelEnd in 0..len) {
                    newEdit.setSelection(prevSelStart, prevSelEnd)
                }
            }
        }
    }

    internal fun buildContentView(onDismiss: () -> Unit): View {
        hexFocused = false
        val wide = metrics.useWideSheetLayout
        val compactH = metrics.isCompactHeight

        val outerCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            isFocusable = true
            isFocusableInTouchMode = true
            background = UiPrimitives.squircleBg(
                metrics = metrics,
                fillColor = tokens.surfaceCard,
                radiusPt = RadiusTokens.MODAL,
                strokeColor = tokens.borderSubtle,
                strokePt = StrokeTokens.SUBTLE,
            )
        }

        val scroll = MaxHeightScrollView(context, metrics, maxHeightRatio = 0.86f)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padH = metrics.px(if (wide) 16f else 18f)
            val padV = metrics.px(if (compactH) 13f else 16f)
            setPadding(padH, padV, padH, padV)
        }
        scroll.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        outerCard.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ======================== 1. Header Bar (Title + [色谱 | RGB] + Reset) ========================
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleTv = TextView(context).apply {
            text = titleProvider?.invoke(strings) ?: title
            setScaledTextSize(metrics, if (compactH) 15f else 16f)
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            setTextColor(tokens.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }

        val segPad = metrics.px(2.5f)
        val modeSegmentBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(segPad, segPad, segPad, segPad)
            background = UiPrimitives.squircleBg(metrics, tokens.surfaceElevated, RadiusTokens.PILL)
        }

        fun createModeTab(label: String): TextView = TextView(context).apply {
            text = label
            setScaledTextSize(metrics, if (compactH) 11.5f else 12f)
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(metrics.px(10.5f), metrics.px(if (compactH) 3f else 4f), metrics.px(10.5f), metrics.px(if (compactH) 3f else 4f))
            minimumHeight = metrics.px(if (compactH) 23f else 26f)
            isClickable = true
            isFocusable = false
        }
        val tabSpectrumBtn = createModeTab(strings.pickerTabSpectrum)
        val tabRgbBtn = createModeTab(strings.pickerTabRgb)
        modeSegmentBox.addView(tabSpectrumBtn)
        modeSegmentBox.addView(
            tabRgbBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = metrics.px(2f)
            },
        )

        val resetBtnSize = metrics.px(if (compactH) 28f else 31f)
        val resetGlyph = ResetArrowGlyphView(context, metrics)
        val resetBtn = FrameLayout(context).apply {
            contentDescription = strings.pickerResetDefaultDesc
            background = UiPrimitives.squircleBg(
                metrics = metrics,
                fillColor = tokens.surfaceElevated,
                radiusPt = RadiusTokens.PILL,
                pressOverlayColor = tokens.pressOverlay,
            )
            isClickable = true
            isFocusable = false
            addView(resetGlyph, FrameLayout.LayoutParams(metrics.px(15.5f), metrics.px(15.5f), Gravity.CENTER))
        }

        headerRow.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = metrics.px(8f)
        })
        headerRow.addView(modeSegmentBox)
        headerRow.addView(
            resetBtn,
            LinearLayout.LayoutParams(resetBtnSize, resetBtnSize).apply {
                marginStart = metrics.px(7f)
            },
        )
        root.addView(headerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ======================== 2. Fixed-Height Dual Picker Stage ========================
        val padHeightPx = metrics.px(if (compactH) 128f else 166f)
        val hueSliderHeightPx = metrics.px(if (compactH) 28f else 32f)
        val hueTopGapPx = metrics.px(if (compactH) 8f else 10f)
        val stageHeightPx = padHeightPx + hueTopGapPx + hueSliderHeightPx

        val pickerStage = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        // --- Mode 1: Spectrum Pad + Rainbow Hue Rail ---
        val spectrumPage = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        lateinit var spectrumPad: SpectrumPadView
        lateinit var hueSlider: GradientSliderView
        lateinit var rSlider: GradientSliderView
        lateinit var gSlider: GradientSliderView
        lateinit var bSlider: GradientSliderView
        lateinit var rValTv: TextView
        lateinit var gValTv: TextView
        lateinit var bValTv: TextView
        lateinit var compareSwatch: SplitCompareSwatchView
        lateinit var hexBox: LinearLayout
        lateinit var hexEdit: EditText
        lateinit var hexHintTv: TextView

        fun updateHexBoxChrome() {
            val fillColor = if (hexFocused) tokens.surfaceRecessedFocused else tokens.surfaceRecessed
            val strokeColor = when {
                hexIncomplete -> tokens.warning
                hexFocused -> tokens.accent
                else -> tokens.borderSubtle
            }
            UiPrimitives.applySquircleBg(
                hexBox,
                metrics,
                fillColor = fillColor,
                radiusPt = RadiusTokens.INPUT_WELL,
                strokeColor = strokeColor,
                strokePt = if (hexFocused || hexIncomplete) StrokeTokens.ACTIVE else StrokeTokens.SUBTLE,
            )
            hexHintTv.visibility = if (hexIncomplete) View.VISIBLE else View.GONE
        }

        fun refreshAllViews(updateHexField: Boolean) {
            val currentRgb = Color.rgb(r, g, b)
            val normalizedHue = ((hsvH % 360f) + 360f) % 360f
            tmpHsv[0] = normalizedHue
            tmpHsv[1] = 1f
            tmpHsv[2] = 1f
            val pureHueRgb = Color.HSVToColor(tmpHsv)

            if (activeMode == PickerMode.SPECTRUM) {
                spectrumPad.setHsv(normalizedHue, hsvS, hsvV)
                hueSlider.setGradientAndValue(
                    stops = RAINBOW_STOPS,
                    fraction = (hsvH / 360f).coerceIn(0f, 1f),
                    thumbColor = pureHueRgb,
                )
            } else {
                tmpRStops[0] = Color.rgb(0, g, b)
                tmpRStops[1] = Color.rgb(255, g, b)
                rSlider.setGradientAndValue(tmpRStops, r / 255f, currentRgb)

                tmpGStops[0] = Color.rgb(r, 0, b)
                tmpGStops[1] = Color.rgb(r, 255, b)
                gSlider.setGradientAndValue(tmpGStops, g / 255f, currentRgb)

                tmpBStops[0] = Color.rgb(r, g, 0)
                tmpBStops[1] = Color.rgb(r, g, 255)
                bSlider.setGradientAndValue(tmpBStops, b / 255f, currentRgb)

                val rStr = r.toString()
                if (rValTv.text != rStr) rValTv.text = rStr
                val gStr = g.toString()
                if (gValTv.text != gStr) gValTv.text = gStr
                val bStr = b.toString()
                if (bValTv.text != bStr) bValTv.text = bStr
            }

            compareSwatch.currentColor = currentRgb

            val differsFromDefault = (currentRgb and 0xFFFFFF) != (defaultRgb and 0xFFFFFF)
            resetBtn.isEnabled = differsFromDefault
            resetBtn.isClickable = differsFromDefault
            resetBtn.alpha = if (differsFromDefault) 1f else 0.38f
            resetGlyph.iconColor = if (differsFromDefault) tokens.textPrimary else tokens.textTertiary

            if (updateHexField) {
                val rawHex = formatHex6(currentRgb)
                if (hexEdit.text?.toString() != rawHex) {
                    syncingHex = true
                    hexEdit.setText(rawHex)
                    if (hexEdit.isFocused) {
                        hexEdit.setSelection(rawHex.length)
                    }
                    syncingHex = false
                }
                if (hexIncomplete) {
                    hexIncomplete = false
                    updateHexBoxChrome()
                }
            }
        }

        fun clearHexFocusIfNeeded() {
            if (hexEdit.isFocused) {
                outerCard.requestFocus()
            }
        }

        fun applyFromHsv(nextH: Float, nextS: Float, nextV: Float) {
            clearHexFocusIfNeeded()
            // Preserve the closed [0f, 360f] interval so dragging Hue to the far right (360°)
            // stays anchored at the right end instead of wrapping back to 0° (far left).
            hsvH = nextH.coerceIn(0f, 360f)
            hsvS = nextS.coerceIn(0f, 1f)
            hsvV = nextV.coerceIn(0f, 1f)
            val normalizedHue = ((hsvH % 360f) + 360f) % 360f
            tmpHsv[0] = normalizedHue
            tmpHsv[1] = hsvS
            tmpHsv[2] = hsvV
            val rgb = Color.HSVToColor(tmpHsv)
            r = Color.red(rgb)
            g = Color.green(rgb)
            b = Color.blue(rgb)
            refreshAllViews(updateHexField = true)
        }

        fun applyFromRgb(nextR: Int, nextG: Int, nextB: Int, updateHexField: Boolean) {
            if (updateHexField) clearHexFocusIfNeeded()
            r = nextR.coerceIn(0, 255)
            g = nextG.coerceIn(0, 255)
            b = nextB.coerceIn(0, 255)
            Color.RGBToHSV(r, g, b, tmpHsv)
            hsvS = tmpHsv[1]
            hsvV = tmpHsv[2]
            if (hsvS > 0.005f && hsvV > 0.005f) {
                hsvH = if (tmpHsv[0] < 0.5f && hsvH >= 359.5f) 360f else tmpHsv[0]
            }
            refreshAllViews(updateHexField = updateHexField)
        }

        spectrumPad = SpectrumPadView(
            context = context,
            metrics = metrics,
            borderColor = tokens.borderSubtle,
            contentDesc = strings.pickerSpectrumPadDesc,
            onSvChanged = { s, v -> applyFromHsv(hsvH, s, v) },
        )
        hueSlider = GradientSliderView(
            context = context,
            metrics = metrics,
            trackHeightPt = if (compactH) 21f else 23f,
            borderColor = tokens.borderSubtle,
            onFractionChanged = { f -> applyFromHsv(f * 360f, hsvS, hsvV) },
        ).apply {
            contentDescription = strings.pickerHueDesc
        }

        spectrumPage.addView(spectrumPad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, padHeightPx))
        spectrumPage.addView(
            hueSlider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hueSliderHeightPx).apply {
                topMargin = hueTopGapPx
            },
        )

        // --- Mode 2: 3 Live-Gradient RGB Capsule Sliders ---
        val rgbPage = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
        }

        fun createRgbRow(
            channelLabel: String,
            accentDotColor: Int,
            onValueChange: (Int) -> Unit,
        ): Triple<LinearLayout, GradientSliderView, TextView> {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            val labelTv = TextView(context).apply {
                text = channelLabel
                setScaledTextSize(metrics, if (compactH) 12.5f else 13f)
                typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
                gravity = Gravity.CENTER
                setTextColor(accentDotColor)
                includeFontPadding = false
            }
            val slider = GradientSliderView(
                context = context,
                metrics = metrics,
                trackHeightPt = if (compactH) 18f else 20f,
                borderColor = tokens.borderSubtle,
                onFractionChanged = { f -> onValueChange((f * 255f).roundToInt().coerceIn(0, 255)) },
            ).apply {
                contentDescription = strings.pickerChannelDesc(channelLabel)
            }
            val valTv = TextView(context).apply {
                setScaledTextSize(metrics, if (compactH) 12f else 12.5f)
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                setTextColor(tokens.textPrimary)
                includeFontPadding = false
                background = UiPrimitives.squircleBg(
                    metrics = metrics,
                    fillColor = tokens.surfaceElevated,
                    radiusPt = RadiusTokens.SMALL_PILL,
                    strokeColor = tokens.borderSubtle,
                    strokePt = StrokeTokens.SUBTLE,
                )
            }
            val sliderH = metrics.px(if (compactH) 28f else 32f)
            val valW = metrics.px(if (compactH) 38f else 42f)
            val valH = metrics.px(if (compactH) 24f else 27f)
            row.addView(labelTv, LinearLayout.LayoutParams(metrics.px(18f), ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(
                slider,
                LinearLayout.LayoutParams(0, sliderH, 1f).apply {
                    marginStart = metrics.px(6f)
                    marginEnd = metrics.px(8f)
                },
            )
            row.addView(valTv, LinearLayout.LayoutParams(valW, valH))
            return Triple(row, slider, valTv)
        }

        val (rRow, rs, rv) = createRgbRow("R", tokens.danger) { nextR -> applyFromRgb(nextR, g, b, updateHexField = true) }
        val (gRow, gs, gv) = createRgbRow("G", tokens.success) { nextG -> applyFromRgb(r, nextG, b, updateHexField = true) }
        val (bRow, bs, bv) = createRgbRow("B", tokens.accent) { nextB -> applyFromRgb(r, g, nextB, updateHexField = true) }
        rSlider = rs; gSlider = gs; bSlider = bs
        rValTv = rv; gValTv = gv; bValTv = bv

        val rgbRowGap = metrics.px(if (compactH) 10f else 16f)
        listOf(rRow, gRow, bRow).forEachIndexed { idx, row ->
            rgbPage.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = rgbRowGap
                },
            )
        }

        pickerStage.addView(spectrumPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stageHeightPx))
        pickerStage.addView(rgbPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stageHeightPx))

        fun applyModeUi(animate: Boolean) {
            val isSpectrum = activeMode == PickerMode.SPECTRUM
            val innerTabR = RadiusTokens.concentric(RadiusTokens.PILL, 2.5f)

            fun styleTab(tv: TextView, selected: Boolean) {
                UiPrimitives.applySquircleBg(
                    tv,
                    metrics,
                    fillColor = if (selected) tokens.surfaceCard else Color.TRANSPARENT,
                    radiusPt = innerTabR,
                    strokeColor = if (selected) tokens.borderSubtle else null,
                    strokePt = StrokeTokens.SUBTLE,
                    pressOverlayColor = tokens.pressOverlay,
                )
                tv.setTextColor(if (selected) tokens.textPrimary else tokens.textSecondary)
                tv.typeface = if (selected) UiPrimitives.MEDIUM_BOLD_TYPEFACE else UiPrimitives.MEDIUM_TYPEFACE
            }
            styleTab(tabSpectrumBtn, isSpectrum)
            styleTab(tabRgbBtn, !isSpectrum)

            val showView = if (isSpectrum) spectrumPage else rgbPage
            val hideView = if (isSpectrum) rgbPage else spectrumPage
            hideView.animate().cancel()
            showView.animate().cancel()
            hideView.visibility = View.GONE
            hideView.alpha = 1f
            showView.visibility = View.VISIBLE
            if (animate) {
                showView.alpha = 0f
                showView.animate()
                    .alpha(1f)
                    .setDuration(MotionSpec.COLOR_MODE_FADE_MS)
                    .setInterpolator(MotionSpec.EASE_OUT_DECEL)
                    .start()
            } else {
                showView.alpha = 1f
            }
        }

        tabSpectrumBtn.setOnClickListener {
            if (activeMode != PickerMode.SPECTRUM) {
                activeMode = PickerMode.SPECTRUM
                applyModeUi(animate = true)
            }
        }
        tabRgbBtn.setOnClickListener {
            if (activeMode != PickerMode.RGB) {
                activeMode = PickerMode.RGB
                applyModeUi(animate = true)
            }
        }

        // ======================== 3. Interactive Split Comparison Swatch + #RRGGBB ========================
        compareSwatch = SplitCompareSwatchView(
            context = context,
            metrics = metrics,
            initialColor = initialRgb,
            borderColor = tokens.borderStrong,
            contentDesc = strings.pickerCompareDesc,
            onRevertToInitial = {
                applyFromRgb(
                    Color.red(initialRgb),
                    Color.green(initialRgb),
                    Color.blue(initialRgb),
                    updateHexField = true,
                )
            },
        )

        hexBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(metrics.px(11f), 0, metrics.px(11f), 0)
        }
        val hexPrefix = TextView(context).apply {
            text = "#"
            setScaledTextSize(metrics, 14f)
            typeface = Typeface.MONOSPACE
            setTextColor(tokens.textTertiary)
            includeFontPadding = false
        }
        val hexCharFilter = InputFilter { source, start, end, _, _, _ ->
            val sb = StringBuilder(end - start)
            var changed = false
            for (i in start until end) {
                val c = source[i]
                when {
                    c in '0'..'9' || c in 'A'..'F' -> sb.append(c)
                    c in 'a'..'f' -> {
                        sb.append(c.uppercaseChar())
                        changed = true
                    }
                    else -> changed = true
                }
            }
            if (changed) sb.toString() else null
        }
        hexEdit = EditText(context).apply {
            background = null
            setScaledTextSize(metrics, if (compactH) 14f else 14.5f)
            typeface = Typeface.MONOSPACE
            setTextColor(tokens.textPrimary)
            setHintTextColor(tokens.textTertiary)
            hint = "RRGGBB"
            maxLines = 1
            includeFontPadding = false
            setHorizontallyScrolling(true)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(hexCharFilter, InputFilter.LengthFilter(6))
            setPadding(metrics.px(4f), metrics.px(2f), metrics.px(2f), metrics.px(2f))
            setOnFocusChangeListener { _, hasFocus ->
                hexFocused = hasFocus
                updateHexBoxChrome()
            }
            setOnEditorActionListener { _, actionId, _ ->
                if ((actionId and EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_DONE) {
                    outerCard.requestFocus()
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.hideSoftInputFromWindow(windowToken, 0)
                    true
                } else {
                    false
                }
            }
        }
        activeHexEdit = hexEdit
        hexBox.addView(hexPrefix)
        hexBox.addView(hexEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        hexHintTv = TextView(context).apply {
            text = strings.pickerHexIncompleteHint
            setScaledTextSize(metrics, 10.5f)
            setTextColor(tokens.warning)
            visibility = View.GONE
            includeFontPadding = false
        }

        hexEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncingHex) return
                val text = s?.toString()?.trim().orEmpty()
                val parsed = if (text.length == 6) ColorMath.parseHex(text) else null
                if (parsed != null) {
                    hexIncomplete = false
                    updateHexBoxChrome()
                    applyFromRgb(
                        Color.red(parsed),
                        Color.green(parsed),
                        Color.blue(parsed),
                        updateHexField = false,
                    )
                } else {
                    hexIncomplete = text.isNotEmpty() && text.length < 6
                    updateHexBoxChrome()
                }
            }
        })

        resetBtn.setOnClickListener {
            applyFromRgb(
                Color.red(defaultRgb),
                Color.green(defaultRgb),
                Color.blue(defaultRgb),
                updateHexField = true,
            )
        }

        // ======================== 4. Refined Bottom Action Buttons ========================
        val cancelBtn = KeySlateModalShell.createActionButton(
            context = context,
            label = strings.modalCancel,
            role = KeySlateModalShell.ButtonRole.NEUTRAL,
            metrics = metrics,
            tokens = tokens,
        ) { onDismiss() }
        val applyBtn = KeySlateModalShell.createActionButton(
            context = context,
            label = strings.pickerApply,
            role = KeySlateModalShell.ButtonRole.PRIMARY,
            metrics = metrics,
            tokens = tokens,
        ) {
            onColorPicked(Color.rgb(r, g, b))
            onDismiss()
        }
        val btnRow = KeySlateModalShell.buildTwoButtonRow(context, cancelBtn, applyBtn, metrics)

        // ======================== 5. Responsive Assembly (Portrait vs. Landscape) ========================
        if (wide) {
            val splitBody = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                clipChildren = false
                clipToPadding = false
            }

            val rightCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = stageHeightPx
            }
            rightCol.addView(
                compareSwatch,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.px(46f)),
            )
            rightCol.addView(
                hexBox,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.px(38f)).apply {
                    topMargin = metrics.px(10f)
                },
            )
            rightCol.addView(
                hexHintTv,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(4f)
                    marginStart = metrics.px(2f)
                },
            )
            rightCol.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
            rightCol.addView(
                btnRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(8f)
                },
            )

            splitBody.addView(pickerStage, LinearLayout.LayoutParams(0, stageHeightPx, 1.32f))
            splitBody.addView(
                rightCol,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = metrics.px(14f)
                },
            )
            root.addView(
                splitBody,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(12f)
                },
            )
        } else {
            root.addView(
                pickerStage,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stageHeightPx).apply {
                    topMargin = metrics.px(13f)
                },
            )

            val compareAndHexRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val rowH = metrics.px(40f)
            compareAndHexRow.addView(compareSwatch, LinearLayout.LayoutParams(metrics.px(82f), rowH))
            compareAndHexRow.addView(
                hexBox,
                LinearLayout.LayoutParams(0, rowH, 1f).apply {
                    marginStart = metrics.px(10f)
                },
            )
            root.addView(
                compareAndHexRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(13f)
                },
            )
            root.addView(
                hexHintTv,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(4f)
                    marginStart = metrics.px(4f)
                },
            )
            root.addView(
                btnRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(14f)
                },
            )
        }

        applyModeUi(animate = false)
        val preservedDraft = hexDraftText
        hexDraftText = null
        if (preservedDraft != null) {
            refreshAllViews(updateHexField = false)
            syncingHex = true
            hexEdit.setText(preservedDraft)
            hexEdit.setSelection(preservedDraft.length)
            syncingHex = false
            hexIncomplete = preservedDraft.isNotEmpty() && preservedDraft.length < 6
            updateHexBoxChrome()
        } else {
            refreshAllViews(updateHexField = true)
        }
        return outerCard
    }

    companion object {
        private const val OPAQUE_MASK = 0xFF shl 24
        private const val DEFAULT_ACHROMATIC_HUE = 211f
        private fun formatHex6(rgb: Int): String {
            val digits = "0123456789ABCDEF"
            val chars = CharArray(6)
            var v = rgb and 0xFFFFFF
            for (i in 5 downTo 0) {
                chars[i] = digits[v and 0xF]
                v = v ushr 4
            }
            return String(chars)
        }

        private val RAINBOW_STOPS = intArrayOf(
            Color.rgb(255, 0, 0),
            Color.rgb(255, 255, 0),
            Color.rgb(0, 255, 0),
            Color.rgb(0, 255, 255),
            Color.rgb(0, 0, 255),
            Color.rgb(255, 0, 255),
            Color.rgb(255, 0, 0),
        )
    }
}

/**
 * Hardware-accelerated 2D Saturation-Value continuous squircle canvas with a floating,
 * color-filled Apple-style loupe thumb that remains fully intact and concentric at all 4 corners.
 */
private class SpectrumPadView(
    context: Context,
    private val metrics: UiMetrics,
    private val borderColor: Int,
    contentDesc: String,
    private val onSvChanged: (saturation: Float, value: Float) -> Unit,
) : View(context) {

    private var hue: Float = 211f
    private var sat: Float = 0f
    private var value: Float = 1f
    private var pressScale: Float = 0f
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var pressAnimator: ValueAnimator? = null

    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val clipPath = Path()
    private val strokePath = Path()
    private val tmpHsv = FloatArray(3)
    private var cachedWidth: Int = 0
    private var cachedHeight: Int = 0
    private var cachedHue: Float = -1f

    init {
        contentDescription = contentDesc
        isClickable = true
        isFocusable = false
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        pressAnimator = null
        super.onDetachedFromWindow()
    }

    fun setHsv(h: Float, s: Float, v: Float) {
        val hueChanged = abs(hue - h) > 0.05f
        val svChanged = abs(sat - s) > 0.0005f || abs(value - v) > 0.0005f
        if (!hueChanged && !svChanged) return
        hue = h
        sat = s.coerceIn(0f, 1f)
        value = v.coerceIn(0f, 1f)
        if (hueChanged) cachedHue = -1f
        invalidate()
    }

    private fun edgeInsetPx(): Float = metrics.pxF(13.5f)

    private fun ensureShaders() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val inset = edgeInsetPx().coerceAtMost(minOf(w, h) * 0.25f)
        val sizeChanged = cachedWidth != w || cachedHeight != h
        if (sizeChanged) {
            cachedWidth = w
            cachedHeight = h
            val r = metrics.pxF(RadiusTokens.CARD)
            SquircleShapePaths.buildSquircleForRadius(clipPath, 0f, 0f, w.toFloat(), h.toFloat(), r)
            val half = metrics.strokePx(StrokeTokens.SUBTLE) * 0.5f
            SquircleShapePaths.buildSquircleForRadius(
                strokePath,
                half,
                half,
                w - half,
                h - half,
                (r - half).coerceAtLeast(0f),
            )
            valPaint.shader = LinearGradient(
                0f,
                inset,
                0f,
                h - inset,
                Color.TRANSPARENT,
                Color.BLACK,
                Shader.TileMode.CLAMP,
            )
        }
        if (sizeChanged || cachedHue != hue) {
            cachedHue = hue
            tmpHsv[0] = hue
            tmpHsv[1] = 1f
            tmpHsv[2] = 1f
            val pureHue = Color.HSVToColor(tmpHsv)
            satPaint.shader = LinearGradient(
                inset,
                0f,
                w - inset,
                0f,
                Color.WHITE,
                pureHue,
                Shader.TileMode.CLAMP,
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return
        ensureShaders()

        val saveCount = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(0f, 0f, w, h, satPaint)
        canvas.drawRect(0f, 0f, w, h, valPaint)
        canvas.restoreToCount(saveCount)

        borderPaint.color = borderColor
        borderPaint.strokeWidth = metrics.strokePx(StrokeTokens.SUBTLE)
        canvas.drawPath(strokePath, borderPaint)

        val inset = edgeInsetPx().coerceAtMost(minOf(w, h) * 0.25f)
        val cx = inset + sat * (w - inset * 2f)
        val cy = inset + (1f - value) * (h - inset * 2f)
        val outerR = metrics.pxF(9.2f + pressScale * 1.4f)
        val ringThickness = metrics.pxF(2.4f)
        tmpHsv[0] = hue
        tmpHsv[1] = sat
        tmpHsv[2] = value
        val liveColor = Color.HSVToColor(tmpHsv)

        // Soft ambient drop halo (strictly contained inside [0..w, 0..h] even at corners while pressed)
        thumbShadowPaint.color = SurfacePalette.THUMB_SHADOW_OUTER
        canvas.drawCircle(cx, cy + metrics.pxF(1.0f), outerR + metrics.pxF(1.5f), thumbShadowPaint)
        thumbShadowPaint.color = SurfacePalette.THUMB_SHADOW_INNER
        canvas.drawCircle(cx, cy + metrics.pxF(0.5f), outerR + metrics.pxF(0.7f), thumbShadowPaint)

        // Crisp white ring + inner live-color fill + subtle outer hairline for white-on-white clarity
        thumbRingPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, outerR, thumbRingPaint)

        thumbFillPaint.color = liveColor
        canvas.drawCircle(cx, cy, (outerR - ringThickness).coerceAtLeast(2f), thumbFillPaint)

        thumbOutlinePaint.color = SurfacePalette.THUMB_OUTLINE
        thumbOutlinePaint.strokeWidth = metrics.strokePx(StrokeTokens.SUBTLE)
        canvas.drawCircle(cx, cy, outerR, thumbOutlinePaint)
    }

    private fun animatePress(pressed: Boolean) {
        val target = if (pressed) 1f else 0f
        if (abs(pressScale - target) < 0.01f && pressAnimator?.isRunning != true) return
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(pressScale, target).apply {
            duration = MotionSpec.PRESS_FADE_MS
            interpolator = MotionSpec.EASE_OUT_DECEL
            addUpdateListener {
                pressScale = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (pressAnimator === animation) pressAnimator = null
                }
            })
            start()
        }
    }

    private fun handleTouchAt(x: Float, y: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return
        val inset = edgeInsetPx().coerceAtMost(minOf(w, h) * 0.25f)
        val spanW = (w - inset * 2f).coerceAtLeast(1f)
        val spanH = (h - inset * 2f).coerceAtLeast(1f)
        val nextS = ((x - inset) / spanW).coerceIn(0f, 1f)
        val nextV = (1f - (y - inset) / spanH).coerceIn(0f, 1f)
        onSvChanged(nextS, nextV)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                animatePress(true)
                handleTouchAt(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == activePointerId) {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    parent?.requestDisallowInterceptTouchEvent(false)
                    animatePress(false)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) event.findPointerIndex(activePointerId) else -1
                if (pIdx >= 0) {
                    handleTouchAt(event.getX(pIdx), event.getY(pIdx))
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                parent?.requestDisallowInterceptTouchEvent(false)
                animatePress(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/**
 * Thick stadium capsule slider rendering a live linear color gradient (360° rainbow for Hue,
 * or dynamic 2-stop color preview for R / G / B channels) with a concentric color-filled thumb.
 */
private class GradientSliderView(
    context: Context,
    private val metrics: UiMetrics,
    private val trackHeightPt: Float,
    private val borderColor: Int,
    private val onFractionChanged: (Float) -> Unit,
) : View(context) {

    private var stops: IntArray = intArrayOf(Color.BLACK, Color.WHITE)
    private var fraction: Float = 0f
    private var thumbColor: Int = Color.WHITE
    private var pressScale: Float = 0f
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var pressAnimator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackRect = RectF()
    private val strokeRect = RectF()

    private var cachedWidth: Int = 0
    private var shaderDirty: Boolean = true

    init {
        isClickable = true
        isFocusable = false
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        pressAnimator = null
        super.onDetachedFromWindow()
    }

    fun setGradientAndValue(stops: IntArray, fraction: Float, thumbColor: Int) {
        val stopsChanged = !this.stops.contentEquals(stops)
        val clamped = fraction.coerceIn(0f, 1f)
        if (!stopsChanged && abs(this.fraction - clamped) < 0.0005f && this.thumbColor == thumbColor) {
            return
        }
        if (stopsChanged) {
            this.stops = stops.copyOf()
            shaderDirty = true
        }
        this.fraction = clamped
        this.thumbColor = thumbColor
        invalidate()
    }

    private fun trackHeightPx(): Float = metrics.pxF(trackHeightPt).coerceAtMost(height.toFloat().coerceAtLeast(1f))

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val trackH = trackHeightPx()
        val r = trackH * 0.5f
        val top = (h - trackH) * 0.5f
        val bottom = top + trackH
        val travelLeft = r
        val travelRight = (w - r).coerceAtLeast(travelLeft + 1f)

        if (shaderDirty || cachedWidth != width) {
            cachedWidth = width
            shaderDirty = false
            trackPaint.shader = LinearGradient(
                travelLeft,
                0f,
                travelRight,
                0f,
                stops,
                null,
                Shader.TileMode.CLAMP,
            )
        }

        trackRect.set(0f, top, w, bottom)
        canvas.drawRoundRect(trackRect, r, r, trackPaint)

        val halfStroke = metrics.strokePx(StrokeTokens.SUBTLE) * 0.5f
        strokeRect.set(halfStroke, top + halfStroke, w - halfStroke, bottom - halfStroke)
        borderPaint.color = borderColor
        borderPaint.strokeWidth = metrics.strokePx(StrokeTokens.SUBTLE)
        canvas.drawRoundRect(strokeRect, (r - halfStroke).coerceAtLeast(0f), (r - halfStroke).coerceAtLeast(0f), borderPaint)

        val cx = travelLeft + fraction * (travelRight - travelLeft)
        val cy = h * 0.5f
        // Keep thumb + outer drop shadow strictly inside the semicircular stadium endcaps at
        // both 0% and 100% (even while pressed) so neither the ring nor its halo clips flat.
        val shadowBleed = metrics.pxF(1.4f)
        val maxSafeR = (r - shadowBleed - metrics.pxF(0.4f)).coerceAtLeast(metrics.pxF(6.5f))
        val baseThumbR = (maxSafeR - metrics.pxF(1.0f)).coerceAtLeast(metrics.pxF(6f))
        val outerR = baseThumbR + metrics.pxF(pressScale * 1.0f)
        val ringThickness = metrics.pxF(2.35f)

        thumbShadowPaint.color = SurfacePalette.THUMB_SHADOW_OUTER
        canvas.drawCircle(cx, cy + metrics.pxF(0.8f), outerR + shadowBleed, thumbShadowPaint)
        thumbShadowPaint.color = SurfacePalette.THUMB_SHADOW_INNER
        canvas.drawCircle(cx, cy + metrics.pxF(0.4f), outerR + metrics.pxF(0.65f), thumbShadowPaint)

        thumbRingPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, outerR, thumbRingPaint)

        thumbFillPaint.color = thumbColor
        canvas.drawCircle(cx, cy, (outerR - ringThickness).coerceAtLeast(2f), thumbFillPaint)

        thumbOutlinePaint.color = SurfacePalette.THUMB_OUTLINE
        thumbOutlinePaint.strokeWidth = metrics.strokePx(StrokeTokens.SUBTLE)
        canvas.drawCircle(cx, cy, outerR, thumbOutlinePaint)
    }

    private fun animatePress(pressed: Boolean) {
        val target = if (pressed) 1f else 0f
        if (abs(pressScale - target) < 0.01f && pressAnimator?.isRunning != true) return
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(pressScale, target).apply {
            duration = MotionSpec.PRESS_FADE_MS
            interpolator = MotionSpec.EASE_OUT_DECEL
            addUpdateListener {
                pressScale = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (pressAnimator === animation) pressAnimator = null
                }
            })
            start()
        }
    }

    private fun handleTouchX(x: Float) {
        val w = width.toFloat()
        if (w <= 1f) return
        val r = trackHeightPx() * 0.5f
        val span = (w - r * 2f).coerceAtLeast(1f)
        val nextF = ((x - r) / span).coerceIn(0f, 1f)
        onFractionChanged(nextF)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                animatePress(true)
                handleTouchX(event.x)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == activePointerId) {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    parent?.requestDisallowInterceptTouchEvent(false)
                    animatePress(false)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) event.findPointerIndex(activePointerId) else -1
                if (pIdx >= 0) {
                    handleTouchX(event.getX(pIdx))
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                parent?.requestDisallowInterceptTouchEvent(false)
                animatePress(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/**
 * Side-by-side `Before | After` split squircle swatch. Tapping the left (`Before`) half
 * cleanly reverts the active selection back to the color before editing began.
 */
private class SplitCompareSwatchView(
    context: Context,
    private val metrics: UiMetrics,
    private val initialColor: Int,
    private val borderColor: Int,
    contentDesc: String,
    private val onRevertToInitial: () -> Unit,
) : View(context) {

    var currentColor: Int = initialColor
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val seamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clipPath = Path()
    private val strokePath = Path()
    private var cachedW: Int = 0
    private var cachedH: Int = 0
    private var lastTouchX: Float = 0f

    init {
        contentDescription = contentDesc
        isClickable = true
        isFocusable = false
        setOnClickListener {
            if (width > 0 && lastTouchX <= width * 0.5f && (currentColor and 0xFFFFFF) != (initialColor and 0xFFFFFF)) {
                onRevertToInitial()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) {
            lastTouchX = event.x
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val r = metrics.pxF(RadiusTokens.BUTTON)
        val strokeW = metrics.strokePx(StrokeTokens.STANDARD)
        if (cachedW != width || cachedH != height) {
            cachedW = width
            cachedH = height
            SquircleShapePaths.buildSquircleForRadius(clipPath, 0f, 0f, w, h, r)
            val halfStroke = strokeW * 0.5f
            SquircleShapePaths.buildSquircleForRadius(
                strokePath,
                halfStroke,
                halfStroke,
                w - halfStroke,
                h - halfStroke,
                (r - halfStroke).coerceAtLeast(0f),
            )
        }

        val saveCount = canvas.save()
        canvas.clipPath(clipPath)
        val midX = w * 0.5f
        fillPaint.color = initialColor
        canvas.drawRect(0f, 0f, midX, h, fillPaint)
        fillPaint.color = currentColor
        canvas.drawRect(midX, 0f, w, h, fillPaint)

        // Subtle contrast seam only when both halves are identical so the split remains legible.
        if ((initialColor and 0xFFFFFF) == (currentColor and 0xFFFFFF)) {
            seamPaint.strokeWidth = metrics.strokePx(StrokeTokens.SUBTLE)
            seamPaint.color = if (ColorMath.isDark(currentColor)) {
                SurfacePalette.COMPARE_SEAM_ON_DARK
            } else {
                SurfacePalette.COMPARE_SEAM_ON_LIGHT
            }
            canvas.drawLine(midX, metrics.pxF(6f), midX, h - metrics.pxF(6f), seamPaint)
        }
        canvas.restoreToCount(saveCount)

        borderPaint.color = borderColor
        borderPaint.strokeWidth = strokeW
        canvas.drawPath(strokePath, borderPaint)
    }
}

private class ResetArrowGlyphView(
    context: Context,
    private val metrics: UiMetrics,
) : View(context) {
    var iconColor: Int = DesignTokens.of(false).textPrimary
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arcRect = RectF()
    private val arrowPath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 2f) return
        strokePaint.color = iconColor
        strokePaint.strokeWidth = metrics.pxF(1.65f)

        val pad = metrics.pxF(2.4f).coerceAtMost(size * 0.3f)
        val left = (width - size) * 0.5f + pad
        val top = (height - size) * 0.5f + pad
        val right = (width + size) * 0.5f - pad
        val bottom = (height + size) * 0.5f - pad
        if (right <= left || bottom <= top) return
        arcRect.set(left, top, right, bottom)
        canvas.drawArc(arcRect, -135f, 290f, false, strokePaint)

        val cx = width / 2f
        val cy = height / 2f
        val r = (size - pad * 2f) / 2f
        val rad = Math.toRadians(-135.0)
        val tipX = cx + (r * cos(rad)).toFloat()
        val tipY = cy + (r * sin(rad)).toFloat()
        val head = metrics.pxF(3.2f)
        arrowPath.reset()
        arrowPath.moveTo(tipX + head, tipY - head * 0.15f)
        arrowPath.lineTo(tipX, tipY)
        arrowPath.lineTo(tipX + head * 0.2f, tipY + head)
        canvas.drawPath(arrowPath, strokePaint)
    }
}
