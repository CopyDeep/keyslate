package com.copydeep.keyslate.feature.stage

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.SurfacePalette
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.session.ThemeStyleProfile

/**
 * Pure, distraction-free full-screen whiteboard & isolated single/dual-slot test stage.
 *
 * By default only [editor] (`primary`) is visible and fills 100% of the canvas.
 * Automated tests can activate [secondaryEditor] (`secondary`) on demand to verify authentic
 * cross-View focus transitions (`onFinishInputView -> onStartInput(restarting=false)`).
 */
class DemoStageView(
    context: Context,
    private val onStateChanged: () -> Unit,
    private val onTelemetryChanged: () -> Unit = onStateChanged,
    initialMetrics: UiMetrics? = null,
) : FrameLayout(context) {

    private val focusSink: View
    private val editorsContainer: LinearLayout
    private val slotDivider: View
    val editor: ProtocolEditText
    val secondaryEditor: ProtocolEditText

    private var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
    private var lastProfile: ThemeStyleProfile? = null
    private var lastCursorHidden: Boolean? = null
    private var leftInsetPx: Int = 0
    private var topInsetPx: Int = 0
    private var rightInsetPx: Int = 0
    private var bottomInsetPx: Int = 0
    private var centered: Boolean = false
    private var dualSlotActive: Boolean = false
    private var lastActiveSlot: String = SLOT_PRIMARY

    init {
        id = R.id.demo_stage_root
        isClickable = true
        setOnClickListener { focusEditor(showKeyboard = true) }

        focusSink = View(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        addView(focusSink, LayoutParams(1, 1))

        editorsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        editor = createStageEditor(
            viewId = R.id.demo_editor,
            slot = SLOT_PRIMARY,
            onNextOrPrev = { actionMasked ->
                if (dualSlotActive && actionMasked == EditorInfo.IME_ACTION_NEXT) {
                    focusSlot(SLOT_SECONDARY, showKeyboard = false)
                    true
                } else {
                    false
                }
            },
        )
        slotDivider = View(context).apply {
            visibility = View.GONE
        }
        secondaryEditor = createStageEditor(
            viewId = R.id.demo_editor_secondary,
            slot = SLOT_SECONDARY,
            onNextOrPrev = { actionMasked ->
                if (dualSlotActive && actionMasked == EditorInfo.IME_ACTION_PREVIOUS) {
                    focusSlot(SLOT_PRIMARY, showKeyboard = false)
                    true
                } else {
                    false
                }
            },
        ).apply {
            visibility = View.GONE
        }

        editorsContainer.addView(
            editor,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        editorsContainer.addView(
            slotDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.hairlinePx),
        )
        editorsContainer.addView(
            secondaryEditor,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        addView(
            editorsContainer,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        focusSink.requestFocus()
    }

    private fun createStageEditor(
        viewId: Int,
        slot: String,
        onNextOrPrev: (actionMasked: Int) -> Boolean,
    ): ProtocolEditText = ProtocolEditText(context, initialMetrics = metrics).apply {
        id = viewId
        slotName = slot
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
        enableScrollFadingEdge = true
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        applyFieldSpec(
            spec = InputCatalog.defaultSpec(),
            gravityOverride = Gravity.TOP or Gravity.START,
            restartInput = false,
        )
        hint = null
        setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                lastActiveSlot = slot
                onStateChanged()
            }
        }
        setOnEditorActionListener { _, actionId, _ ->
            val masked = actionId and EditorInfo.IME_MASK_ACTION
            if (onNextOrPrev(masked)) return@setOnEditorActionListener true
            when {
                masked == EditorInfo.IME_ACTION_SEARCH ||
                    masked == EditorInfo.IME_ACTION_SEND ||
                    masked == EditorInfo.IME_ACTION_GO ||
                    masked == EditorInfo.IME_ACTION_DONE ||
                    masked == EditorInfo.IME_ACTION_NEXT ||
                    masked == EditorInfo.IME_ACTION_PREVIOUS ||
                    (actionId != EditorInfo.IME_ACTION_UNSPECIFIED && actionId != EditorInfo.IME_ACTION_NONE) -> true
                else -> false
            }
        }
        onFocusOtherSlotRequested = { from ->
            val targetSlot = if (from === editor) SLOT_SECONDARY else SLOT_PRIMARY
            focusSlot(targetSlot, showKeyboard = true)
        }
        onUnfocusRequested = { unfocusAndHideKeyboard() }
        onTelemetryUpdated = { _, _ -> onTelemetryChanged() }
    }

    fun isDualSlotActive(): Boolean = dualSlotActive

    fun activeSlotName(): String =
        if (dualSlotActive && (secondaryEditor.isFocused || (!editor.isFocused && lastActiveSlot == SLOT_SECONDARY))) {
            SLOT_SECONDARY
        } else {
            SLOT_PRIMARY
        }

    fun activeEditor(): ProtocolEditText =
        if (activeSlotName() == SLOT_SECONDARY) secondaryEditor else editor

    fun editorForSlot(slot: String?): ProtocolEditText = when (slot?.trim()?.lowercase()) {
        SLOT_SECONDARY -> secondaryEditor
        SLOT_PRIMARY -> editor
        else -> activeEditor()
    }

    fun setDualSlotEnabled(enabled: Boolean) {
        if (dualSlotActive == enabled) return
        dualSlotActive = enabled
        slotDivider.visibility = if (enabled) View.VISIBLE else View.GONE
        secondaryEditor.visibility = if (enabled) View.VISIBLE else View.GONE
        if (enabled) {
            lastProfile?.let { prof ->
                applyVisualStyleToEditor(secondaryEditor, prof, metrics, lastCursorHidden == true)
            }
        } else {
            secondaryEditor.clearFocus()
            secondaryEditor.clearSimulationConfig()
            lastActiveSlot = SLOT_PRIMARY
        }
        onStateChanged()
    }

    fun computeVisibleCanvasRect(): Rect {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return Rect(
            loc[0] + paddingLeft,
            loc[1] + paddingTop,
            (loc[0] + width - paddingRight).coerceAtLeast(loc[0] + paddingLeft),
            (loc[1] + height - paddingBottom).coerceAtLeast(loc[1] + paddingTop),
        )
    }

    fun applyFieldSpec(
        spec: FieldSpec,
        slot: String = SLOT_PRIMARY,
        clearText: Boolean = false,
        resetEvents: Boolean = false,
        restartInput: Boolean = true,
        note: String? = null,
        useSample: Boolean = false,
        icPolicy: InputConnectionPolicy = InputConnectionPolicy.NONE,
        triggers: List<HostTriggerRule> = emptyList(),
    ) {
        if (slot == SLOT_SECONDARY && !dualSlotActive) {
            setDualSlotEnabled(true)
        }
        val target = editorForSlot(slot)
        val gravityOverride = if (centered) Gravity.CENTER else (Gravity.TOP or Gravity.START)
        target.applyFieldSpec(
            spec = spec,
            gravityOverride = gravityOverride,
            restartInput = false,
            note = note,
        )
        if (spec.id == InputCatalog.DEFAULT_FIELD_ID) {
            target.hint = null
        }
        if (clearText) {
            target.clearInput(resetEvents = resetEvents, restartIme = false)
        } else if (resetEvents) {
            target.resetTelemetry()
        }
        target.applySimulationConfig(icPolicy, triggers)
        if (useSample) {
            target.fillSampleText(resetEvents = false)
        }
        if (restartInput && target.isAttachedToWindow) {
            target.restartImeSession(recordEvent = false)
        }
        onStateChanged()
    }

    fun resetToDefaultField(clearText: Boolean = false, resetEvents: Boolean = false) {
        setDualSlotEnabled(false)
        applyFieldSpec(
            spec = InputCatalog.defaultSpec(),
            slot = SLOT_PRIMARY,
            clearText = clearText,
            resetEvents = resetEvents,
            restartInput = true,
        )
        secondaryEditor.applyFieldSpec(
            spec = InputCatalog.defaultSpec(),
            gravityOverride = if (centered) Gravity.CENTER else (Gravity.TOP or Gravity.START),
            restartInput = false,
        )
        secondaryEditor.hint = null
        secondaryEditor.clearInput(resetEvents = true, restartIme = false, recordClearedEvent = false)
        secondaryEditor.clearSimulationConfig()
    }

    fun isEditorFocused(): Boolean = editor.isFocused || (dualSlotActive && secondaryEditor.isFocused)

    /**
     * Computes the exact vertical translation needed to keep the active text/caret cleanly visible
     * below the top-anchored Control Deck while never pushing it behind the bottom IME/nav bar.
     */
    fun computeClearanceShiftPx(deckVisibleBottomPx: Float, bottomInsetPx: Int): Float {
        if (deckVisibleBottomPx <= 0.5f || height <= 0) return 0f
        val gap = metrics.pxF(10f)
        val lowerBound = (height - bottomInsetPx - gap).coerceAtLeast(deckVisibleBottomPx + gap)
        val availBetween = (lowerBound - (deckVisibleBottomPx + gap)).coerceAtLeast(0f)

        val target = activeEditor()
        val editorTopInStage = (editorsContainer.top + target.top).toFloat()
        val textLayout = target.layout
        val contentTop: Float
        val contentBottom: Float
        val caretTop: Float
        val caretBottom: Float

        if (textLayout != null) {
            val contentH = textLayout.height.toFloat()
            val vOff = target.extendedPaddingTop + computeEditorVerticalGravityOffset(target, contentH)
            val pos = target.selectionStart.coerceIn(0, textLayout.text.length)
            val line = textLayout.getLineForOffset(pos)
            contentTop = editorTopInStage + vOff - target.scrollY
            contentBottom = contentTop + contentH
            caretTop = editorTopInStage + vOff + textLayout.getLineTop(line) - target.scrollY
            caretBottom = editorTopInStage + vOff + textLayout.getLineBottom(line) - target.scrollY
        } else {
            val lineH = target.paint.fontSpacing.coerceAtLeast(metrics.pxF(20f))
            val vOff = target.extendedPaddingTop + computeEditorVerticalGravityOffset(target, lineH)
            contentTop = editorTopInStage + vOff
            contentBottom = contentTop + lineH
            caretTop = contentTop
            caretBottom = contentBottom
        }

        val contentSpan = (contentBottom - contentTop).coerceAtLeast(caretBottom - caretTop)
        return if (contentSpan <= availBetween) {
            val desired = (deckVisibleBottomPx + gap - contentTop).coerceAtLeast(0f)
            val maxSafe = (lowerBound - contentBottom).coerceAtLeast(0f)
            desired.coerceAtMost(maxSafe)
        } else {
            val desired = (deckVisibleBottomPx + gap - caretTop).coerceAtLeast(0f)
            val maxSafe = (lowerBound - caretBottom).coerceAtLeast(0f)
            desired.coerceAtMost(maxSafe)
        }
    }

    private fun computeEditorVerticalGravityOffset(target: ProtocolEditText, contentHeight: Float): Float {
        val availH = (target.height - target.extendedPaddingTop - target.extendedPaddingBottom).toFloat()
        if (availH <= contentHeight) return 0f
        return when (target.gravity and Gravity.VERTICAL_GRAVITY_MASK) {
            Gravity.CENTER_VERTICAL -> (availH - contentHeight) / 2f
            Gravity.BOTTOM -> availH - contentHeight
            else -> 0f
        }
    }

    fun focusEditor(showKeyboard: Boolean) = focusSlot(activeSlotName(), showKeyboard)

    fun focusSlot(slot: String, showKeyboard: Boolean) {
        val normalized = if (slot.equals(SLOT_SECONDARY, ignoreCase = true)) SLOT_SECONDARY else SLOT_PRIMARY
        if (normalized == SLOT_SECONDARY && !dualSlotActive) {
            setDualSlotEnabled(true)
        }
        lastActiveSlot = normalized
        val target = editorForSlot(normalized)
        target.requestFocus()
        if (showKeyboard) {
            target.post {
                if (!target.isFocused || !target.isAttachedToWindow) return@post
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(target, 0)
            }
        }
        onStateChanged()
    }

    fun unfocusAndHideKeyboard() {
        focusSink.requestFocus()
        editor.clearFocus()
        secondaryEditor.clearFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken ?: editor.windowToken, 0)
        onStateChanged()
    }

    fun render(
        profile: ThemeStyleProfile,
        uiMetrics: UiMetrics,
        leftInsetPx: Int,
        topInsetPx: Int,
        rightInsetPx: Int,
        bottomInsetPx: Int,
        centered: Boolean,
        cursorHidden: Boolean,
    ) {
        val insetsOrMetricsChanged = metrics != uiMetrics ||
            this.leftInsetPx != leftInsetPx ||
            this.topInsetPx != topInsetPx ||
            this.rightInsetPx != rightInsetPx ||
            this.bottomInsetPx != bottomInsetPx
        metrics = uiMetrics
        this.leftInsetPx = leftInsetPx
        this.topInsetPx = topInsetPx
        this.rightInsetPx = rightInsetPx
        this.bottomInsetPx = bottomInsetPx
        lastProfile = profile
        lastCursorHidden = cursorHidden

        if (this.centered != centered) {
            this.centered = centered
            val grav = if (centered) Gravity.CENTER else (Gravity.TOP or Gravity.START)
            val tf = if (centered) com.copydeep.keyslate.design.UiPrimitives.MEDIUM_TYPEFACE else Typeface.DEFAULT
            editor.gravity = grav
            editor.typeface = tf
            secondaryEditor.gravity = grav
            secondaryEditor.typeface = tf
        }

        setBackgroundColor(profile.backgroundColor)
        slotDivider.setBackgroundColor(
            if (ColorMath.isDark(profile.backgroundColor)) SurfacePalette.DIVIDER_ON_DARK else SurfacePalette.DIVIDER_ON_LIGHT,
        )
        val dividerLp = slotDivider.layoutParams
        if (dividerLp == null || dividerLp.height != uiMetrics.hairlinePx) {
            slotDivider.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, uiMetrics.hairlinePx)
        }
        applyVisualStyleToEditor(editor, profile, uiMetrics, cursorHidden)
        if (dualSlotActive) {
            applyVisualStyleToEditor(secondaryEditor, profile, uiMetrics, cursorHidden)
        }
        if (insetsOrMetricsChanged) {
            applyPadding()
        }
    }

    private fun applyVisualStyleToEditor(
        ed: ProtocolEditText,
        profile: ThemeStyleProfile,
        uiMetrics: UiMetrics,
        cursorHidden: Boolean,
    ) {
        ed.applyVisualStyle(
            fontSizePt = profile.fontSizePt,
            textColor = profile.textColor,
            hintColor = ColorMath.withAlpha(profile.textColor, 95),
            shape = profile.cursorShape,
            cursorColor = profile.cursorColor,
            uiMetrics = uiMetrics,
        )
        if (ed.isCursorHidden() != cursorHidden) {
            ed.setCursorHidden(cursorHidden)
        }
        ed.setFadingEdgeSolidColor(profile.backgroundColor)
        ed.applyAdaptiveScrollbar(profile.backgroundColor)
        ed.applyCanvasPattern(profile.backgroundPattern, profile.backgroundColor)
    }

    fun updateInsets(
        uiMetrics: UiMetrics,
        leftInsetPx: Int,
        topInsetPx: Int,
        rightInsetPx: Int,
        bottomInsetPx: Int,
    ) {
        val changed = metrics != uiMetrics ||
            this.leftInsetPx != leftInsetPx ||
            this.topInsetPx != topInsetPx ||
            this.rightInsetPx != rightInsetPx ||
            this.bottomInsetPx != bottomInsetPx
        metrics = uiMetrics
        editor.metrics = uiMetrics
        secondaryEditor.metrics = uiMetrics
        this.leftInsetPx = leftInsetPx
        this.topInsetPx = topInsetPx
        this.rightInsetPx = rightInsetPx
        this.bottomInsetPx = bottomInsetPx
        if (changed) {
            applyPadding()
        }
    }

    private fun applyPadding() {
        val outerH = metrics.px(OUTER_HORIZONTAL_BREATHING_PT)
        val outerV = metrics.px(OUTER_VERTICAL_BREATHING_PT)
        setPadding(
            leftInsetPx + outerH,
            topInsetPx + outerV,
            rightInsetPx + outerH,
            bottomInsetPx + outerV,
        )

        val innerH = metrics.px(INNER_HORIZONTAL_PADDING_PT)
        val innerV = metrics.px(INNER_VERTICAL_PADDING_PT)
        editor.setPadding(innerH, innerV, innerH, innerV)
        secondaryEditor.setPadding(innerH, innerV, innerH, innerV)
    }

    companion object {
        const val SLOT_PRIMARY = "primary"
        const val SLOT_SECONDARY = "secondary"
        private const val OUTER_HORIZONTAL_BREATHING_PT = 6f
        private const val INNER_HORIZONTAL_PADDING_PT = 18f
        private const val OUTER_VERTICAL_BREATHING_PT = 12f
        private const val INNER_VERTICAL_PADDING_PT = 12f
    }
}
