package com.copydeep.keyslate.feature.bench

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.SquircleDrawable
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.FieldSpec

/**
 * Self-contained, DPI-immune test field card hosting one [ProtocolEditText] inside a
 * concentric recessed squircle input well.
 */
class FieldCardView(
    context: Context,
    val spec: FieldSpec,
    initialMetrics: UiMetrics,
    initialTokens: DesignTokens,
    initialCursorShape: CursorShape = CursorShape.IOS_BAR,
    initialCursorColor: Int = initialTokens.accent,
    initialStrings: AppStrings = AppStrings.ZH_CN,
) : LinearLayout(context) {

    val editor: ProtocolEditText

    /** Invoked after user taps the card clear/reset-events pill; [clearedText] is true when text was cleared. */
    var onCardCleared: ((clearedText: Boolean) -> Unit)? = null

    /** Monotonic style version tracked by [TypeBenchView] to skip redundant off-screen restyling. */
    var appliedStyleVersion: Long = 0L

    private val cardBgDrawable: SquircleDrawable
    private val inputWellBgDrawable: SquircleDrawable
    private val portraitHeaderRow: LinearLayout
    private val portraitLeftCol: LinearLayout
    private val portraitTitleRow: LinearLayout
    private val compactTitleBadgeRow: TitleBadgeRowLayout
    private val badgesRow: ClampedBadgesRow
    private val actionsRow: LinearLayout
    private val descRow: LinearLayout
    private val orderBadgeView: TextView
    private val titleView: TextView
    private val specBadgeView: TextView
    private val quirkBadgeViews: List<Pair<EditorQuirk, TextView>>
    private val counterView: TextView?
    private val sampleBtn: TextView?
    private val togglePasswordBtn: TextView?
    private val clearBtn: TextView
    private val descView: TextView
    private val inputWell: FrameLayout
    private val feedbackView: TextView

    private var metrics: UiMetrics = initialMetrics
    private var tokens: DesignTokens = initialTokens
    private var strings: AppStrings = initialStrings
    private var focusedVisual: Boolean = false
    private var compactHeaderMode: Boolean = false

    init {
        orientation = VERTICAL
        contentDescription = "field_card:${spec.id}"

        cardBgDrawable = UiPrimitives.squircleBg(
            metrics,
            fillColor = tokens.surfaceCard,
            radiusPt = RadiusTokens.CARD,
            strokeColor = tokens.borderSubtle,
            strokePt = 1f,
        )
        background = cardBgDrawable

        portraitHeaderRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        portraitLeftCol = LinearLayout(context).apply { orientation = VERTICAL }

        portraitTitleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        orderBadgeView = TextView(context).apply {
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            visibility = View.GONE
        }

        titleView = TextView(context).apply {
            text = strings.fieldTitle(spec)
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        badgesRow = ClampedBadgesRow(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val builtQuirks = mutableListOf<Pair<EditorQuirk, TextView>>()
        spec.displayQuirks().forEach { quirk ->
            val tv = TextView(context).apply {
                text = strings.quirkBadge(quirk)
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                includeFontPadding = false
                maxLines = 1
            }
            builtQuirks += quirk to tv
            badgesRow.addView(tv)
        }
        quirkBadgeViews = builtQuirks

        counterView = if (spec.maxLength != null) {
            TextView(context).apply {
                typeface = Typeface.MONOSPACE
                includeFontPadding = false
                maxLines = 1
            }.also { badgesRow.addView(it) }
        } else {
            null
        }

        specBadgeView = TextView(context).apply {
            text = strings.fieldSpecLabel(spec)
            typeface = Typeface.MONOSPACE
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        badgesRow.addView(specBadgeView)

        actionsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        fun makePill(label: String): TextView = TextView(context).apply {
            text = label
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
        }

        sampleBtn = if (spec.sampleText != null) makePill(strings.cardSample).also { actionsRow.addView(it) } else null
        togglePasswordBtn = if (spec.isPassword) makePill(strings.cardShowPlain).also { actionsRow.addView(it) } else null
        clearBtn = makePill(strings.cardClear).also { actionsRow.addView(it) }

        portraitLeftCol.addView(portraitTitleRow)
        portraitHeaderRow.addView(portraitLeftCol, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        compactTitleBadgeRow = TitleBadgeRowLayout(context).apply { visibility = View.GONE }

        descRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        descView = TextView(context).apply {
            text = strings.fieldDescription(spec)
        }
        descRow.addView(descView, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        inputWellBgDrawable = UiPrimitives.squircleBg(
            metrics,
            fillColor = tokens.surfaceRecessed,
            radiusPt = RadiusTokens.INPUT_WELL,
            strokeColor = tokens.borderSubtle,
            strokePt = 1f,
        )
        inputWell = FrameLayout(context).apply {
            background = inputWellBgDrawable
            isClickable = true
            isFocusable = false
        }

        editor = ProtocolEditText(context, initialMetrics = initialMetrics).apply {
            id = View.generateViewId()
            contentDescription = "field_editor:${spec.id}"
            enableNestedVerticalScroll = spec.multiLine
            enableScrollFadingEdge = true
            applyFieldSpec(
                spec = spec,
                multiLineMinLines = if (spec.multiLine) 2 else null,
                multiLineMaxLines = if (spec.multiLine) 4 else null,
                restartInput = false,
            )
            updateLocalizedHint(strings.fieldHint(spec))
        }
        inputWell.addView(editor, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        inputWell.setOnClickListener {
            editor.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(editor, 0)
        }

        feedbackView = TextView(context).apply {
            typeface = Typeface.MONOSPACE
            visibility = View.GONE
        }

        sampleBtn?.setOnClickListener {
            editor.requestFocus()
            editor.fillSampleText(resetEvents = false)
        }
        clearBtn.setOnClickListener {
            val hasText = !editor.text.isNullOrEmpty()
            val hasEvents = editor.hasTelemetry()
            if (!hasText && !hasEvents) return@setOnClickListener
            if (hasText) {
                editor.clearInput(
                    resetEvents = true,
                    restartIme = editor.isFocused,
                    recordClearedEvent = false,
                )
            } else {
                editor.resetTelemetry()
            }
            refreshDynamicStatus()
            val cb = onCardCleared
            if (cb != null) {
                cb(hasText)
            } else {
                showFeedback(if (hasText) strings.benchFeedbackCleared else strings.benchFeedbackEventsCleared)
            }
        }
        togglePasswordBtn?.setOnClickListener {
            val next = !editor.isPasswordPlainVisible()
            editor.setPasswordPlainVisible(next, rebindEditorInfo = editor.isFocused)
            togglePasswordBtn.text = if (next) strings.cardHideMask else strings.cardShowPlain
        }

        addView(portraitHeaderRow)
        addView(compactTitleBadgeRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(descRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(inputWell)
        addView(feedbackView)

        compactHeaderMode = initialMetrics.useBenchCompactCardHeader
        attachHeaderViewsForMode()
        applyStyle(metrics, tokens, initialCursorShape, initialCursorColor)
    }

    fun isCompactHeaderLayout(): Boolean = compactHeaderMode

    private fun attachHeaderViewsForMode() {
        (orderBadgeView.parent as? ViewGroup)?.removeView(orderBadgeView)
        (titleView.parent as? ViewGroup)?.removeView(titleView)
        (badgesRow.parent as? ViewGroup)?.removeView(badgesRow)
        (actionsRow.parent as? ViewGroup)?.removeView(actionsRow)

        if (compactHeaderMode) {
            portraitHeaderRow.visibility = View.GONE
            compactTitleBadgeRow.visibility = View.VISIBLE
            compactTitleBadgeRow.addView(orderBadgeView)
            compactTitleBadgeRow.addView(titleView)
            compactTitleBadgeRow.addView(badgesRow)
            descRow.addView(actionsRow)
        } else {
            compactTitleBadgeRow.visibility = View.GONE
            portraitHeaderRow.visibility = View.VISIBLE
            portraitTitleRow.addView(orderBadgeView)
            portraitTitleRow.addView(titleView, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            portraitLeftCol.addView(badgesRow)
            portraitHeaderRow.addView(actionsRow)
        }
    }

    fun setOrderBadge(orderNumber: Int?) {
        if (orderNumber != null) {
            orderBadgeView.text = orderNumber.toString()
            orderBadgeView.visibility = View.VISIBLE
        } else {
            orderBadgeView.visibility = View.GONE
        }
    }

    fun showFeedback(message: String) {
        feedbackView.text = "✓ $message"
        feedbackView.visibility = View.VISIBLE
    }

    fun hideFeedback() {
        feedbackView.visibility = View.GONE
    }

    fun setFocusedVisual(focused: Boolean) {
        focusedVisual = focused
        val wellBg = if (focused) tokens.surfaceRecessedFocused else tokens.surfaceRecessed

        cardBgDrawable.updateStyle(
            fillColor = tokens.surfaceCard,
            cornerRadiusPx = metrics.pxF(RadiusTokens.CARD),
            strokeColor = if (focused) tokens.accent else tokens.borderSubtle,
            strokeWidthPx = metrics.strokePx(if (focused) 1.5f else 1f),
        )
        inputWellBgDrawable.updateStyle(
            fillColor = wellBg,
            cornerRadiusPx = metrics.pxF(RadiusTokens.INPUT_WELL),
            strokeColor = if (focused) ColorMath.withAlpha(tokens.accent, if (tokens.isDark) 190 else 160) else tokens.borderSubtle,
            strokeWidthPx = metrics.strokePx(if (focused) 1.3f else 1f),
        )
        titleView.setTextColor(if (focused) tokens.accent else tokens.textPrimary)
        editor.setFadingEdgeSolidColor(wellBg)
        editor.applyAdaptiveScrollbar(wellBg)
    }

    fun refreshDynamicStatus() {
        val len = editor.text?.length ?: 0
        val maxLen = editor.currentSpec.maxLength
        if (counterView != null) {
            if (maxLen != null) {
                counterView.visibility = View.VISIBLE
                counterView.text = "$len/$maxLen"
                counterView.setTextColor(if (len >= maxLen) tokens.danger else tokens.textSecondary)
            } else {
                counterView.visibility = View.GONE
            }
        }
        applyClearBtnVisual()
        togglePasswordBtn?.text = if (editor.isPasswordPlainVisible()) strings.cardHideMask else strings.cardShowPlain
    }

    private fun applyClearBtnVisual() {
        val hasText = !editor.text.isNullOrEmpty()
        val hasEvents = editor.hasTelemetry()
        val canClear = hasText || hasEvents
        clearBtn.text = if (!hasText && hasEvents) strings.cardResetEvents else strings.cardClear
        clearBtn.isEnabled = canClear
        clearBtn.isClickable = canClear
        clearBtn.setTextColor(if (canClear) tokens.textSecondary else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            clearBtn,
            metrics,
            fillColor = if (canClear) tokens.surfacePill else tokens.surfacePillDisabled,
            radiusPt = RadiusTokens.PILL,
            pressOverlayColor = if (canClear) tokens.pressOverlay else android.graphics.Color.TRANSPARENT,
        )
    }

    internal fun clearButtonView(): TextView = clearBtn

    fun applyStyle(
        uiMetrics: UiMetrics,
        designTokens: DesignTokens,
        cursorShape: CursorShape,
        cursorColor: Int,
        appStrings: AppStrings = this.strings,
    ) {
        metrics = uiMetrics
        tokens = designTokens
        strings = appStrings

        titleView.text = strings.fieldTitle(spec)
        quirkBadgeViews.forEach { (quirk, tv) -> tv.text = strings.quirkBadge(quirk) }
        specBadgeView.text = strings.fieldSpecLabel(spec)
        descView.text = strings.fieldDescription(spec)
        sampleBtn?.text = strings.cardSample
        editor.updateLocalizedHint(strings.fieldHint(editor.currentSpec))

        val nextCompact = uiMetrics.useBenchCompactCardHeader
        if (nextCompact != compactHeaderMode) {
            compactHeaderMode = nextCompact
            attachHeaderViewsForMode()
        }

        val padH = metrics.px(if (compactHeaderMode) 12f else 13f)
        val padTop = metrics.px(if (compactHeaderMode) 9.5f else 11f)
        val padBottom = metrics.px(if (compactHeaderMode) 10f else 12f)
        setPadding(padH, padTop, padH, padBottom)

        val orderSize = metrics.px(if (compactHeaderMode) 19f else 20f)
        orderBadgeView.layoutParams = if (compactHeaderMode) {
            ViewGroup.LayoutParams(orderSize, orderSize)
        } else {
            LayoutParams(orderSize, orderSize).apply { marginEnd = metrics.px(7f) }
        }
        orderBadgeView.setScaledTextSize(metrics, if (compactHeaderMode) 10.5f else 11f)
        orderBadgeView.setTextColor(tokens.textOnAccent)
        UiPrimitives.applySquircleBg(orderBadgeView, metrics, tokens.accent, 10f)

        titleView.setScaledTextSize(metrics, if (compactHeaderMode) 14f else 14.5f)
        if (compactHeaderMode) {
            compactTitleBadgeRow.orderGapPx = metrics.px(6f)
            compactTitleBadgeRow.titleBadgeGapPx = metrics.px(7f)
            titleView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            badgesRow.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        } else {
            titleView.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            badgesRow.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = metrics.px(4f)
            }
        }

        val badgePadH = metrics.px(if (compactHeaderMode) 5.5f else 6f)
        val badgePadV = metrics.px(2f)
        val badgeGap = metrics.px(if (compactHeaderMode) 4f else 5f)

        quirkBadgeViews.forEach { (quirk, tv) ->
            tv.setScaledTextSize(metrics, 10f)
            tv.setPadding(badgePadH, badgePadV, badgePadH, badgePadV)
            tv.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = badgeGap
            }
            tv.setTextColor(if (quirk.isRawTerminalLike) tokens.warning else tokens.accent)
            UiPrimitives.applySquircleBg(
                tv,
                metrics,
                if (quirk.isRawTerminalLike) tokens.warningSoft else tokens.accentSoft,
                RadiusTokens.BADGE,
            )
        }

        counterView?.let { cv ->
            cv.setScaledTextSize(metrics, 10.5f)
            cv.setPadding(badgePadH, badgePadV, badgePadH, badgePadV)
            cv.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = badgeGap
            }
            UiPrimitives.applySquircleBg(cv, metrics, tokens.badgeBg, RadiusTokens.BADGE)
        }

        specBadgeView.setScaledTextSize(metrics, if (compactHeaderMode) 10f else 10.5f)
        specBadgeView.setPadding(badgePadH, badgePadV, badgePadH, badgePadV)
        specBadgeView.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        specBadgeView.setTextColor(tokens.textSecondary)
        UiPrimitives.applySquircleBg(specBadgeView, metrics, tokens.badgeBg, RadiusTokens.BADGE)

        val pillPadH = metrics.px(if (compactHeaderMode) 8.5f else 9f)
        val pillPadV = metrics.px(if (compactHeaderMode) 4.5f else 5.5f)
        val pills = listOfNotNull(sampleBtn, togglePasswordBtn, clearBtn)
        pills.forEachIndexed { idx, btn ->
            btn.setScaledTextSize(metrics, if (compactHeaderMode) 11f else 11.5f)
            btn.setPadding(pillPadH, pillPadV, pillPadH, pillPadV)
            btn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) marginStart = metrics.px(5f)
            }
            if (btn !== clearBtn) {
                btn.setTextColor(tokens.accent)
                UiPrimitives.applySquircleBg(
                    btn,
                    metrics,
                    fillColor = tokens.accentSoft,
                    radiusPt = RadiusTokens.PILL,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
        }

        descRow.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = metrics.px(if (compactHeaderMode) 4f else 5f)
        }
        descView.setScaledTextSize(metrics, if (compactHeaderMode) 11f else 11.5f)
        descView.setLineSpacing(metrics.pxF(1.5f), 1f)
        descView.maxLines = Int.MAX_VALUE
        descView.setPadding(0, 0, 0, 0)
        descView.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = if (compactHeaderMode) metrics.px(8f) else 0
        }
        descView.setTextColor(tokens.textTertiary)
        actionsRow.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (!compactHeaderMode) marginStart = metrics.px(6f)
        }

        inputWell.setPadding(metrics.px(11f), metrics.px(if (compactHeaderMode) 7f else 8f), metrics.px(11f), metrics.px(if (compactHeaderMode) 7f else 8f))
        inputWell.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = metrics.px(if (compactHeaderMode) 6f else 8f)
        }
        editor.setPadding(0, metrics.px(1f), 0, metrics.px(1f))
        editor.applyVisualStyle(
            fontSizePt = CARD_EDITOR_FONT_PT,
            textColor = tokens.textPrimary,
            hintColor = ColorMath.withAlpha(tokens.textPrimary, 92),
            shape = cursorShape,
            cursorColor = cursorColor,
            uiMetrics = metrics,
        )

        feedbackView.setScaledTextSize(metrics, 11f)
        feedbackView.setTextColor(tokens.accent)
        feedbackView.setPadding(metrics.px(2f), metrics.px(5f), 0, 0)

        setFocusedVisual(focusedVisual)
        refreshDynamicStatus()
    }

    /**
     * Single-line horizontal row placing [orderBadge], [title], and [badges] side-by-side:
     * when both fit naturally, badges sit right beside the title; on overflow, both share
     * width proportionally so badges never get squeezed to zero.
     */
    private class TitleBadgeRowLayout(context: Context) : ViewGroup(context) {
        var orderGapPx: Int = 0
        var titleBadgeGapPx: Int = 0

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val totalW = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            if (childCount < 3) {
                setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 0)
                return
            }
            val orderView = getChildAt(0)
            val titleView = getChildAt(1)
            val badgesView = getChildAt(2)
            val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

            var orderW = 0
            var orderH = 0
            if (orderView.visibility != View.GONE) {
                val lp = orderView.layoutParams
                val wSpec = if (lp != null && lp.width > 0) MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY) else unspec
                val hSpec = if (lp != null && lp.height > 0) MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) else unspec
                orderView.measure(wSpec, hSpec)
                orderW = orderView.measuredWidth + orderGapPx
                orderH = orderView.measuredHeight
            }

            val availForPair = (totalW - orderW).coerceAtLeast(0)
            val hasBadges = badgesView.visibility != View.GONE
            val gap = if (hasBadges) titleBadgeGapPx else 0
            val pairBudget = (availForPair - gap).coerceAtLeast(0)

            titleView.measure(MeasureSpec.makeMeasureSpec(pairBudget, MeasureSpec.AT_MOST), unspec)
            if (hasBadges) {
                badgesView.measure(MeasureSpec.makeMeasureSpec(pairBudget, MeasureSpec.AT_MOST), unspec)
            }

            val wantTitle = titleView.measuredWidth
            val wantBadges = if (hasBadges) badgesView.measuredWidth else 0

            if (hasBadges && wantTitle + wantBadges > pairBudget) {
                val minBadges = minOf(wantBadges, (pairBudget * 0.42f).toInt())
                val titleCap = (pairBudget - minBadges).coerceAtLeast((pairBudget * 0.50f).toInt())
                val finalTitleW = minOf(wantTitle, titleCap)
                val finalBadgesW = (pairBudget - finalTitleW).coerceAtLeast(0)
                titleView.measure(MeasureSpec.makeMeasureSpec(finalTitleW, MeasureSpec.AT_MOST), unspec)
                badgesView.measure(MeasureSpec.makeMeasureSpec(finalBadgesW, MeasureSpec.AT_MOST), unspec)
            }

            val badgeH = if (hasBadges) badgesView.measuredHeight else 0
            val contentH = maxOf(orderH, titleView.measuredHeight, badgeH)
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                contentH + paddingTop + paddingBottom,
            )
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            if (childCount < 3) return
            val orderView = getChildAt(0)
            val titleView = getChildAt(1)
            val badgesView = getChildAt(2)
            val contentTop = paddingTop
            val contentH = (b - t) - paddingTop - paddingBottom
            var x = paddingLeft

            if (orderView.visibility != View.GONE) {
                val y = contentTop + (contentH - orderView.measuredHeight) / 2
                orderView.layout(x, y, x + orderView.measuredWidth, y + orderView.measuredHeight)
                x += orderView.measuredWidth + orderGapPx
            }

            val titleY = contentTop + (contentH - titleView.measuredHeight) / 2
            titleView.layout(x, titleY, x + titleView.measuredWidth, titleY + titleView.measuredHeight)
            x += titleView.measuredWidth + titleBadgeGapPx

            if (badgesView.visibility != View.GONE) {
                val badgeY = contentTop + (contentH - badgesView.measuredHeight) / 2
                val rightBound = (r - l) - paddingRight
                val badgeRight = (x + badgesView.measuredWidth).coerceAtMost(rightBound)
                badgesView.layout(x, badgeY, badgeRight, badgeY + badgesView.measuredHeight)
            }
        }
    }

    /**
     * Horizontal badge row that clamps the trailing `specBadgeView` width to remaining room
     * so long `specLabel` pills ellipsize cleanly without overflowing the card.
     */
    private class ClampedBadgesRow(context: Context) : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(widthMeasureSpec)
            val last = if (childCount > 0) getChildAt(childCount - 1) as? TextView else null
            if (last != null) {
                if (mode != MeasureSpec.UNSPECIFIED) {
                    val avail = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                    var used = 0
                    val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                    for (i in 0 until childCount - 1) {
                        val c = getChildAt(i)
                        if (c.visibility == View.GONE) continue
                        c.measure(unspec, unspec)
                        val lp = c.layoutParams as? MarginLayoutParams
                        used += c.measuredWidth + (lp?.marginStart ?: 0) + (lp?.marginEnd ?: 0)
                    }
                    val lastLp = last.layoutParams as? MarginLayoutParams
                    val remaining = (avail - used - (lastLp?.marginStart ?: 0) - (lastLp?.marginEnd ?: 0)).coerceAtLeast(0)
                    if (last.maxWidth != remaining) {
                        last.maxWidth = remaining
                    }
                } else {
                    if (last.maxWidth != Int.MAX_VALUE) {
                        last.maxWidth = Int.MAX_VALUE
                    }
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    companion object {
        private const val CARD_EDITOR_FONT_PT = 16f
    }
}
