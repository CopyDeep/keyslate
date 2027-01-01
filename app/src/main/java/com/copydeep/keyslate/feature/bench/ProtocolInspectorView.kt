package com.copydeep.keyslate.feature.bench

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.editor.TextPreviewFormatter
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.protocol.ImeEventRecord
import com.copydeep.keyslate.protocol.InputCatalog

/**
 * Sticky, constant-height objective `EditorInfo` & `InputConnection` Fact Inspector.
 *
 * Supports two responsive chrome layouts while preserving all stable View IDs:
 * - Portrait / narrow: 4-row stacked card with 8-line expanded event log.
 * - Landscape sidebar mode: ultra-compact 2-column split card (left: fieldId/hex + decoded spec;
 *   right: metrics + action buttons + latest event) with a full-width 5-line expanded log below.
 */
class ProtocolInspectorView(
    context: Context,
    private val onResetFocusedTelemetry: () -> Unit,
    private val onStepField: (delta: Int) -> Unit = {},
    initialMetrics: UiMetrics? = null,
    initialStrings: AppStrings = AppStrings.ZH_CN,
) : LinearLayout(context) {

    private var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
    private var tokens: DesignTokens = DesignTokens.of(false)
    private var strings: AppStrings = initialStrings
    private var expanded: Boolean = false
    private var splitMode: Boolean = false

    private val summaryContainer: LinearLayout
    private val leftPane: LinearLayout
    private val titleRow: LinearLayout
    private val splitVertDivider: View
    private val rightPane: LinearLayout
    private val metricsRow: LinearLayout
    private val expandedLogDivider: View

    private val statusDot: View
    private val titleTv: TextView
    private val stepBox: LinearLayout
    private val prevBtn: TextView
    private val stepDivLeft: View
    private val posTv: TextView
    private val stepDivRight: View
    private val nextBtn: TextView
    private val resetBtn: TextView
    private val toggleBtn: TextView
    private val metaTv: TextView
    private val metricsTv: TextView
    private val eventTv: TextView
    private val eventsLogTv: TextView

    private var lastEditor: ProtocolEditText? = null
    private var currentIndex: Int = -1
    private var totalCount: Int = 0

    init {
        id = R.id.bench_inspector_bar
        orientation = VERTICAL
        isClickable = true
        isFocusable = false
        setOnClickListener { toggleExpanded() }

        summaryContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            isBaselineAligned = false
        }

        leftPane = LinearLayout(context).apply { orientation = VERTICAL }
        titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(context).apply {
            UiPrimitives.applySquircleBg(this, metrics, tokens.textTertiary, 3f)
        }

        titleTv = TextView(context).apply {
            id = R.id.bench_inspector_title
            text = strings.inspectorIdleTitle
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        stepBox = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipToOutline = true
            isClickable = true
            isFocusable = false
        }
        prevBtn = TextView(context).apply {
            id = R.id.bench_inspector_prev_btn
            text = "‹"
            contentDescription = strings.inspectorPrevDesc
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onStepField(-1) }
        }
        stepDivLeft = View(context)
        posTv = TextView(context).apply {
            id = R.id.bench_inspector_pos_text
            text = "0/0"
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
        }
        stepDivRight = View(context)
        nextBtn = TextView(context).apply {
            id = R.id.bench_inspector_next_btn
            text = "›"
            contentDescription = strings.inspectorNextDesc
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onStepField(+1) }
        }
        stepBox.addView(prevBtn)
        stepBox.addView(stepDivLeft)
        stepBox.addView(posTv)
        stepBox.addView(stepDivRight)
        stepBox.addView(nextBtn)

        resetBtn = TextView(context).apply {
            id = R.id.bench_inspector_reset_btn
            text = strings.inspectorResetBtn
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            visibility = View.GONE
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onResetFocusedTelemetry() }
        }
        toggleBtn = TextView(context).apply {
            id = R.id.bench_inspector_toggle_btn
            text = strings.inspectorExpandBtn
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { toggleExpanded() }
        }

        titleRow.addView(statusDot)
        titleRow.addView(titleTv, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(resetBtn)
        titleRow.addView(toggleBtn)

        metaTv = TextView(context).apply {
            id = R.id.bench_inspector_meta
            text = strings.inspectorIdleMeta(InputCatalog.all.size, InputCatalog.coreSpecs().size, splitMode = false)
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        leftPane.addView(titleRow)
        leftPane.addView(metaTv)

        splitVertDivider = View(context).apply { visibility = View.GONE }

        rightPane = LinearLayout(context).apply { orientation = VERTICAL }
        metricsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metricsTv = TextView(context).apply {
            text = strings.inspectorIdleMetrics
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metricsRow.addView(metricsTv, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        metricsRow.addView(stepBox)

        eventTv = TextView(context).apply {
            id = R.id.bench_inspector_event
            text = strings.inspectorEventIdle
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        rightPane.addView(metricsRow)
        rightPane.addView(eventTv)

        summaryContainer.addView(leftPane)
        summaryContainer.addView(splitVertDivider)
        summaryContainer.addView(rightPane)

        expandedLogDivider = View(context).apply { visibility = View.GONE }
        eventsLogTv = TextView(context).apply {
            id = R.id.bench_inspector_events_log
            typeface = Typeface.MONOSPACE
            setLines(EXPANDED_LOG_LINES_PORTRAIT)
            gravity = Gravity.TOP
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }

        addView(summaryContainer, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(expandedLogDivider)
        addView(eventsLogTv)

        applyMetricsAndTokens(metrics, tokens)
    }

    fun isSplitLayout(): Boolean = splitMode

    fun isExpanded(): Boolean = expanded

    fun setExpanded(nextExpanded: Boolean) {
        if (expanded == nextExpanded) return
        expanded = nextExpanded
        toggleBtn.text = if (expanded) strings.inspectorCollapseBtn else strings.inspectorExpandBtn
        bindEditor(lastEditor, null)
    }

    fun toggleExpanded() {
        setExpanded(!expanded)
    }

    fun updateNavigationPosition(focusedIndex: Int, visibleCount: Int) {
        currentIndex = focusedIndex
        totalCount = visibleCount.coerceAtLeast(0)
        refreshStepControls()
    }

    fun applyMetricsAndTokens(
        uiMetrics: UiMetrics,
        designTokens: DesignTokens,
        appStrings: AppStrings = this.strings,
    ) {
        metrics = uiMetrics
        tokens = designTokens
        strings = appStrings
        prevBtn.contentDescription = strings.inspectorPrevDesc
        nextBtn.contentDescription = strings.inspectorNextDesc
        resetBtn.text = strings.inspectorResetBtn
        toggleBtn.text = if (expanded) strings.inspectorCollapseBtn else strings.inspectorExpandBtn
        val nextSplit = uiMetrics.useBenchLandscapeSidebar
        val modeChanged = splitMode != nextSplit
        splitMode = nextSplit

        if (modeChanged) {
            reparentActionButtons(toRightPane = splitMode)
        }

        val padH = metrics.px(if (splitMode) 10f else 11f)
        val padV = metrics.px(if (splitMode) 5.5f else 7f)
        setPadding(padH, padV, padH, padV)
        UiPrimitives.applySquircleBg(
            this,
            metrics,
            fillColor = tokens.surfaceCard,
            radiusPt = RadiusTokens.CARD,
            strokeColor = tokens.borderSubtle,
            strokePt = StrokeTokens.STANDARD,
        )

        val dotSize = metrics.px(6f)
        statusDot.layoutParams = LayoutParams(dotSize, dotSize).apply { marginEnd = metrics.px(6f) }
        UiPrimitives.applySquircleBg(
            statusDot,
            metrics,
            if (lastEditor?.isFocused == true) tokens.accent else tokens.textTertiary,
            3f,
        )

        titleTv.setScaledTextSize(metrics, if (splitMode) 11f else 11.5f)
        titleTv.setTextColor(tokens.textPrimary)

        val btnTextPt = if (splitMode) 10.5f else 11f
        val btnPadH = metrics.px(if (splitMode) 6f else 7f)
        val btnPadV = metrics.px(if (splitMode) 1.5f else 2f)

        stepBox.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = metrics.px(6f)
        }
        val stepBtnW = metrics.px(if (splitMode) 22f else 24f)
        val stepBtnH = metrics.px(if (splitMode) 20f else 22f)
        val stepDivH = metrics.px(if (splitMode) 11f else 12f)
        prevBtn.setScaledTextSize(metrics, if (splitMode) 13f else 14f)
        prevBtn.layoutParams = LayoutParams(stepBtnW, stepBtnH)
        stepDivLeft.setBackgroundColor(tokens.divider)
        stepDivLeft.layoutParams = LayoutParams(metrics.hairlinePx, stepDivH)
        nextBtn.setScaledTextSize(metrics, if (splitMode) 13f else 14f)
        nextBtn.layoutParams = LayoutParams(stepBtnW, stepBtnH)
        stepDivRight.setBackgroundColor(tokens.divider)
        stepDivRight.layoutParams = LayoutParams(metrics.hairlinePx, stepDivH)
        posTv.setScaledTextSize(metrics, if (splitMode) 9.5f else 10f)
        posTv.setPadding(metrics.px(4f), 0, metrics.px(4f), 0)
        posTv.minWidth = metrics.px(28f)
        refreshStepControls()

        resetBtn.setScaledTextSize(metrics, btnTextPt)
        resetBtn.setPadding(btnPadH, btnPadV, btnPadH, btnPadV)
        resetBtn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = metrics.px(5f)
        }
        applyResetBtnVisual(lastEditor?.hasTelemetry() == true)

        toggleBtn.setScaledTextSize(metrics, btnTextPt)
        toggleBtn.setPadding(btnPadH, btnPadV, btnPadH, btnPadV)
        toggleBtn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = metrics.px(4.5f)
        }
        toggleBtn.setTextColor(tokens.accent)
        UiPrimitives.applySquircleBg(toggleBtn, metrics, tokens.accentSoft, RadiusTokens.SMALL_PILL, pressOverlayColor = tokens.pressOverlay)

        val rowTop = metrics.px(2f)
        metaTv.setScaledTextSize(metrics, if (splitMode) 10.5f else 11f)
        metaTv.setTextColor(tokens.textSecondary)
        metaTv.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = rowTop
        }

        metricsTv.setScaledTextSize(metrics, 10.5f)
        metricsTv.setTextColor(tokens.textTertiary)
        metricsRow.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = if (splitMode) 0 else rowTop
        }

        eventTv.setScaledTextSize(metrics, 10.5f)
        eventTv.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = rowTop
        }

        if (splitMode) {
            summaryContainer.orientation = HORIZONTAL
            summaryContainer.gravity = Gravity.CENTER_VERTICAL
            leftPane.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.96f)
            splitVertDivider.visibility = View.VISIBLE
            splitVertDivider.setBackgroundColor(tokens.divider)
            splitVertDivider.layoutParams = LayoutParams(metrics.hairlinePx, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginStart = metrics.px(8f)
                marginEnd = metrics.px(8f)
                topMargin = metrics.px(1f)
                bottomMargin = metrics.px(1f)
            }
            rightPane.layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.04f)
        } else {
            summaryContainer.orientation = VERTICAL
            summaryContainer.gravity = Gravity.NO_GRAVITY
            leftPane.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            splitVertDivider.visibility = View.GONE
            rightPane.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        expandedLogDivider.setBackgroundColor(tokens.divider)
        expandedLogDivider.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.hairlinePx).apply {
            topMargin = metrics.px(4f)
        }

        eventsLogTv.setLines(expandedLogLines())
        eventsLogTv.setScaledTextSize(metrics, 10.5f)
        eventsLogTv.setTextColor(tokens.textSecondary)
        eventsLogTv.setLineSpacing(metrics.pxF(1.5f), 1f)
        eventsLogTv.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = metrics.px(4f)
        }

        bindEditor(lastEditor, null)
    }

    private fun reparentActionButtons(toRightPane: Boolean) {
        (resetBtn.parent as? ViewGroup)?.removeView(resetBtn)
        (toggleBtn.parent as? ViewGroup)?.removeView(toggleBtn)
        (stepBox.parent as? ViewGroup)?.removeView(stepBox)
        val target = if (toRightPane) metricsRow else titleRow
        target.addView(resetBtn)
        target.addView(toggleBtn)
        val stepTarget = if (toRightPane) titleRow else metricsRow
        stepTarget.addView(stepBox)
    }

    private fun refreshStepControls() {
        val hasItems = totalCount > 0
        stepBox.visibility = if (hasItems) View.VISIBLE else View.GONE
        if (!hasItems) return

        val canPrev = currentIndex < 0 || currentIndex > 0
        val canNext = currentIndex < 0 || currentIndex < totalCount - 1
        posTv.text = if (currentIndex in 0 until totalCount) "${currentIndex + 1}/$totalCount" else "-/$totalCount"
        posTv.setTextColor(if (currentIndex >= 0) tokens.textSecondary else tokens.textTertiary)

        UiPrimitives.applySquircleBg(
            stepBox,
            metrics,
            fillColor = tokens.surfaceElevated,
            radiusPt = RadiusTokens.SMALL_PILL,
            strokeColor = tokens.borderSubtle,
            strokePt = StrokeTokens.SUBTLE,
        )
        val innerStepRadius = RadiusTokens.concentric(RadiusTokens.SMALL_PILL, StrokeTokens.SUBTLE)
        prevBtn.isEnabled = canPrev
        prevBtn.isClickable = true
        prevBtn.setTextColor(if (canPrev) tokens.accent else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            prevBtn,
            metrics,
            fillColor = android.graphics.Color.TRANSPARENT,
            radiusPt = innerStepRadius,
            pressOverlayColor = if (canPrev) tokens.pressOverlay else android.graphics.Color.TRANSPARENT,
        )
        nextBtn.isEnabled = canNext
        nextBtn.isClickable = true
        nextBtn.setTextColor(if (canNext) tokens.accent else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            nextBtn,
            metrics,
            fillColor = android.graphics.Color.TRANSPARENT,
            radiusPt = innerStepRadius,
            pressOverlayColor = if (canNext) tokens.pressOverlay else android.graphics.Color.TRANSPARENT,
        )
    }

    private fun applyResetBtnVisual(hasTelemetry: Boolean) {
        resetBtn.isEnabled = hasTelemetry
        resetBtn.isClickable = true
        resetBtn.setTextColor(if (hasTelemetry) tokens.textSecondary else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            resetBtn,
            metrics,
            fillColor = if (hasTelemetry) tokens.surfacePill else tokens.surfacePillDisabled,
            radiusPt = RadiusTokens.SMALL_PILL,
            pressOverlayColor = if (hasTelemetry) tokens.pressOverlay else android.graphics.Color.TRANSPARENT,
        )
    }

    private fun expandedLogLines(): Int =
        if (splitMode) EXPANDED_LOG_LINES_COMPACT else EXPANDED_LOG_LINES_PORTRAIT

    private fun setTextIfChanged(tv: TextView, next: CharSequence) {
        if (tv.text != next) tv.text = next
    }

    fun bindEditor(editor: ProtocolEditText?, latestEvent: ImeEventRecord?) {
        lastEditor = editor
        val maxLogLines = expandedLogLines()
        if (editor == null) {
            UiPrimitives.applySquircleBg(statusDot, metrics, tokens.textTertiary, 3f)
            setTextIfChanged(titleTv, strings.inspectorIdleTitle)
            setTextIfChanged(
                metaTv,
                strings.inspectorIdleMeta(InputCatalog.all.size, InputCatalog.coreSpecs().size, splitMode),
            )
            setTextIfChanged(metricsTv, strings.inspectorIdleMetrics)
            resetBtn.visibility = View.GONE
            setTextIfChanged(eventTv, strings.inspectorEventIdle)
            eventTv.setTextColor(tokens.textTertiary)
            if (expanded) {
                eventTv.visibility = if (splitMode) View.VISIBLE else View.GONE
                expandedLogDivider.visibility = if (splitMode) View.VISIBLE else View.GONE
                setTextIfChanged(eventsLogTv, strings.inspectorEventIdle)
                eventsLogTv.visibility = View.VISIBLE
            } else {
                expandedLogDivider.visibility = View.GONE
                eventsLogTv.visibility = View.GONE
                eventTv.visibility = View.VISIBLE
            }
            return
        }

        UiPrimitives.applySquircleBg(statusDot, metrics, if (editor.isFocused) tokens.accent else tokens.textTertiary, 3f)
        val snap = editor.readInspectorSummary(maxEvents = if (expanded) maxLogLines else 1)
        val notePart = snap.callerNote?.takeIf { it.isNotBlank() }?.let { " [$it]" } ?: ""
        setTextIfChanged(
            titleTv,
            "${snap.fieldId} · ${snap.effectiveInputTypeHex(strings.notConnected)} / ${snap.effectiveImeOptionsHex(strings.notConnected)}$notePart",
        )
        resetBtn.visibility = View.VISIBLE
        applyResetBtnVisual(editor.hasTelemetry())
        setTextIfChanged(metaTv, snap.decodedEditorInfo.compactSummary())

        val compPreview = if (snap.hasComposing) TextPreviewFormatter.preview(snap.composingText, maxChars = 12) else ""
        val metricsStr = strings.inspectorMetricsLine(
            textLength = snap.textLength,
            selStart = snap.selectionStart,
            selEnd = snap.selectionEnd,
            hasComposing = snap.hasComposing,
            compStart = snap.composingStart,
            compEnd = snap.composingEnd,
            compPreview = compPreview,
            m = snap.metrics,
            detailed = expanded && !splitMode,
        )
        setTextIfChanged(metricsTv, metricsStr)

        // Always prefer live ring-buffer tail over a potentially stale posted event after reset/clear.
        val ev = snap.lastEvent
        if (ev != null) {
            setTextIfChanged(eventTv, strings.inspectorEventLatest(ev.seq, ev.type, ev.detail))
            eventTv.setTextColor(tokens.accent)
        } else {
            setTextIfChanged(eventTv, strings.inspectorEventWaiting)
            eventTv.setTextColor(tokens.textTertiary)
        }

        if (expanded) {
            eventTv.visibility = if (splitMode) View.VISIBLE else View.GONE
            expandedLogDivider.visibility = if (splitMode) View.VISIBLE else View.GONE
            val logStr = if (snap.events.isEmpty()) {
                strings.inspectorEventWaiting
            } else {
                snap.events.asReversed().joinToString("\n") { rec ->
                    val singleDetail = rec.detail.replace('\n', ' ').replace('\r', ' ')
                    "#${rec.seq} ${rec.type} · $singleDetail"
                }
            }
            setTextIfChanged(eventsLogTv, logStr)
            eventsLogTv.visibility = View.VISIBLE
        } else {
            expandedLogDivider.visibility = View.GONE
            eventsLogTv.visibility = View.GONE
            eventTv.visibility = View.VISIBLE
        }
    }

    companion object {
        private const val EXPANDED_LOG_LINES_PORTRAIT = 8
        private const val EXPANDED_LOG_LINES_COMPACT = 5
    }
}
