package com.copydeep.keyslate.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.text.method.SingleLineTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.i18n.CatalogL10n
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.ActualEditorInfoSnapshot
import com.copydeep.keyslate.protocol.EditorInfoCodec
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.EditorStateSnapshot
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.ImeEventRecord
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.protocol.TelemetryStore

/**
 * Clean, thin native `EditText` shell uniting:
 * - Authentic Android `EditorInfo` emission (including raw bitmask passthrough & `NO_ENTER_ACTION` stripping)
 * - Composable [EditorQuirk] behaviors via [InputConnectionPipeline]
 * - Objective, event-driven [TelemetryStore] (including `text_changed` Editable diff tracking)
 * - Decoupled, DPI-immune [CursorRenderer] & [PaperPatternRenderer]
 */
class ProtocolEditText(
    context: Context,
    initialMetrics: UiMetrics? = null,
) : EditText(context) {

    var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
        set(value) {
            if (field != value) {
                field = value
                cursorRenderer.metrics = value
                paperRenderer.metrics = value
                updateFadingEdgeConfig()
                invalidate()
            }
        }

    var enableNestedVerticalScroll: Boolean = false

    var enableScrollFadingEdge: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                updateFadingEdgeConfig()
                invalidate()
            }
        }

    val cursorShape: CursorShape get() = cursorRenderer.cursorShape
    val cursorColor: Int get() = cursorRenderer.cursorColor
    var currentSpec: FieldSpec = InputCatalog.defaultSpec()
        private set

    var icPolicy: InputConnectionPolicy = InputConnectionPolicy.NONE
        private set

    var slotName: String? = null

    var callerNote: String? = null

    @Volatile
    var actualEditorInfo: ActualEditorInfoSnapshot? = null
        private set

    @Volatile
    var inputConnectionCount: Int = 0
        private set

    val telemetry: TelemetryStore = TelemetryStore()

    var onTelemetryUpdated: ((ProtocolEditText, ImeEventRecord?) -> Unit)? = null
    var onFocusOtherSlotRequested: ((ProtocolEditText) -> Unit)? = null
    var onUnfocusRequested: ((ProtocolEditText) -> Unit)? = null

    private var passwordPlainVisible: Boolean = false
    private var activeInputTypeOverride: Int? = null
    private var fadingEdgeSolidColor: Int = Color.TRANSPARENT
    private var suppressTextChangedTelemetry: Boolean = false
    private var suppressSelectionChangedTelemetry: Boolean = false
    private var lastRecordedSelStart: Int = 0
    private var lastRecordedSelEnd: Int = 0
    private var lastRecordedCompStart: Int = -1
    private var lastRecordedCompEnd: Int = -1
    @Volatile
    private var executingTrigger: Boolean = false
    private var initialized: Boolean = false

    private class TriggerRuntimeState(
        val rule: HostTriggerRule,
        var matchedCount: Int = 0,
        var fired: Boolean = false,
    )

    private val triggerLock = Any()
    private var triggerGeneration: Long = 0L
    private val triggerStates = mutableListOf<TriggerRuntimeState>()
    private val pendingTriggerRunnables = mutableListOf<Runnable>()

    private val cursorRenderer = CursorRenderer(
        host = this,
        setSuperCursorVisible = { visible -> super.setCursorVisible(visible) },
        initialMetrics = metrics,
    )
    private val paperRenderer = PaperPatternRenderer(this, initialMetrics = metrics)

    private var cachedDecodedKeySpec: FieldSpec? = null
    private var cachedDecodedKeyActual: ActualEditorInfoSnapshot? = null
    private var cachedDecodedKeyOverride: Int? = null
    private var cachedDecodedInfo: com.copydeep.keyslate.protocol.DecodedEditorInfo? = null

    private val telemetryNotifyLock = Any()
    private var telemetryNotifyScheduled: Boolean = false
    private var telemetryNotifyPendingEvent: ImeEventRecord? = null
    private var telemetryNotifyGeneration: Long = 0L
    private val telemetryNotifyRunnable = Runnable {
        val latest: ImeEventRecord?
        val scheduledGen: Long
        synchronized(telemetryNotifyLock) {
            telemetryNotifyScheduled = false
            latest = telemetryNotifyPendingEvent
            telemetryNotifyPendingEvent = null
            scheduledGen = telemetryNotifyGeneration
        }
        val currentGen = telemetry.resetGeneration()
        val deliverable = if (scheduledGen == currentGen) latest else null
        onTelemetryUpdated?.invoke(this, deliverable)
    }

    private val telemetryListener = TelemetryStore.Listener { event ->
        if (initialized) {
            if (event != null) {
                evaluateTriggersForEvent(event)
            }
            val currentGen = telemetry.resetGeneration()
            if (!isAttachedToWindow && Looper.myLooper() == Looper.getMainLooper()) {
                val latest: ImeEventRecord?
                synchronized(telemetryNotifyLock) {
                    telemetryNotifyScheduled = false
                    latest = if (event != null) event else telemetryNotifyPendingEvent
                    telemetryNotifyPendingEvent = null
                    telemetryNotifyGeneration = currentGen
                }
                if (currentGen == telemetry.resetGeneration()) {
                    onTelemetryUpdated?.invoke(this, latest)
                }
                return@Listener
            }
            val shouldPost = synchronized(telemetryNotifyLock) {
                if (event != null) {
                    telemetryNotifyPendingEvent = event
                } else if (telemetryNotifyGeneration != currentGen) {
                    telemetryNotifyPendingEvent = null
                }
                telemetryNotifyGeneration = currentGen
                if (!telemetryNotifyScheduled) {
                    telemetryNotifyScheduled = true
                    true
                } else {
                    false
                }
            }
            if (shouldPost) {
                post(telemetryNotifyRunnable)
            }
        }
    }

    init {
        initialized = true
        background = null
        setPadding(0, 0, 0, 0)
        includeFontPadding = false
        setLineSpacing(0f, 1.32f)
        cursorRenderer.attachToHost()
        telemetry.addListener(telemetryListener)

        addTextChangedListener(object : TextWatcher {
            private var beforeLen: Int = 0
            private var hadMutation: Boolean = false

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                if (!suppressTextChangedTelemetry) {
                    beforeLen = s?.length ?: 0
                    hadMutation = count > 0 || after > 0
                }
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!suppressTextChangedTelemetry && (before > 0 || count > 0)) {
                    hadMutation = true
                }
            }

            override fun afterTextChanged(s: Editable?) {
                if (!initialized || suppressTextChangedTelemetry) {
                    hadMutation = false
                    return
                }
                val afterLen = s?.length ?: 0
                if (hadMutation || afterLen != beforeLen) {
                    val cap = (ImeEventRecord.MAX_STORED_EVENT_TEXT_CHARS + 1).coerceAtMost(afterLen)
                    val boundedText = if (s != null && cap > 0) s.subSequence(0, cap).toString() else ""
                    telemetry.recordAndInc(
                        counter = TelemetryStore.Counter.TEXT_CHANGED,
                        type = TelemetryEventType.TEXT_CHANGED,
                        detail = "len $beforeLen->$afterLen",
                        intArg = beforeLen,
                        intArg2 = afterLen,
                        textArg = boundedText,
                        textArgOriginalLength = afterLen,
                    )
                }
                hadMutation = false
            }
        })
    }

    fun applyFieldSpec(
        spec: FieldSpec,
        multiLineMinLines: Int? = null,
        multiLineMaxLines: Int? = null,
        gravityOverride: Int? = null,
        restartInput: Boolean = false,
        note: String? = null,
    ) {
        val prevMultiLine = currentSpec.multiLine
        currentSpec = spec
        callerNote = note
        actualEditorInfo = null
        passwordPlainVisible = false
        activeInputTypeOverride = null
        hint = spec.hint
        icPolicy = InputConnectionPolicy.NONE
        clearTriggers()
        rebuildFilters()

        val internalInputType = if (spec.exactRawEditorInfo) {
            if (spec.multiLine) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
        } else {
            spec.inputType
        }
        inputType = internalInputType
        imeOptions = spec.imeOptions

        if (spec.customActionLabel != null) {
            setImeActionLabel(spec.customActionLabel, spec.customActionId)
        } else {
            setImeActionLabel(null, EditorInfo.IME_ACTION_UNSPECIFIED)
        }
        privateImeOptions = spec.privateImeOptions

        if (spec.multiLine) {
            setHorizontallyScrolling(false)
            minLines = multiLineMinLines ?: 1
            maxLines = multiLineMaxLines ?: Int.MAX_VALUE
            gravity = gravityOverride ?: (Gravity.TOP or Gravity.START)
            isVerticalScrollBarEnabled = true
        } else {
            setHorizontallyScrolling(true)
            minLines = 1
            maxLines = 1
            gravity = gravityOverride ?: (Gravity.CENTER_VERTICAL or Gravity.START)
            isVerticalScrollBarEnabled = false
        }

        transformationMethod = when {
            spec.isPassword -> PasswordTransformationMethod.getInstance()
            !spec.multiLine -> SingleLineTransformationMethod.getInstance()
            else -> null
        }

        if (prevMultiLine != spec.multiLine) {
            scrollTo(0, 0)
        }

        if (restartInput && isAttachedToWindow) {
            restartImeSession(recordEvent = false)
        }
        updateFadingEdgeConfig()
        telemetry.notifyStateChanged()
    }

    fun applySimulationConfig(
        policy: InputConnectionPolicy = InputConnectionPolicy.NONE,
        triggers: List<HostTriggerRule> = emptyList(),
    ) {
        icPolicy = policy
        synchronized(triggerLock) {
            clearTriggersLocked()
            triggers.forEach { triggerStates += TriggerRuntimeState(it) }
        }
        rebuildFilters()
        telemetry.notifyStateChanged()
    }

    fun clearSimulationConfig() {
        applySimulationConfig(InputConnectionPolicy.NONE, emptyList())
    }

    private fun clearTriggers() {
        synchronized(triggerLock) {
            clearTriggersLocked()
        }
    }

    private fun clearTriggersLocked() {
        triggerGeneration++
        pendingTriggerRunnables.forEach { removeCallbacks(it) }
        pendingTriggerRunnables.clear()
        triggerStates.clear()
    }

    private fun cancelPendingTriggerCallbacks() {
        synchronized(triggerLock) {
            triggerGeneration++
            pendingTriggerRunnables.forEach { removeCallbacks(it) }
            pendingTriggerRunnables.clear()
        }
    }

    private fun rebuildFilters() {
        val spec = currentSpec
        val filterList = mutableListOf<InputFilter>()
        if (spec.hasQuirk(EditorQuirk.UPPERCASE_STRIP_SPACE)) {
            filterList += UppercaseStripSpaceFilter { original, rewritten ->
                telemetry.record(
                    type = TelemetryEventType.QUIRK_TRIGGERED,
                    detail = "uppercase_filter \"${TextPreviewFormatter.preview(original)}\"->\"${TextPreviewFormatter.preview(rewritten)}\"",
                    textArg = rewritten,
                )
            }
        }
        val allowRe = icPolicy.allowRegex?.let { runCatching { Regex(it) }.getOrNull() }
        val rejectRe = icPolicy.rejectRegex?.let { runCatching { Regex(it) }.getOrNull() }
        if (allowRe != null || rejectRe != null) {
            filterList += RegexInputFilter(allowRegex = allowRe, rejectRegex = rejectRe) { reason, original, rewritten ->
                telemetry.record(
                    type = TelemetryEventType.QUIRK_TRIGGERED,
                    detail = "$reason \"${TextPreviewFormatter.preview(original)}\"->\"${TextPreviewFormatter.preview(rewritten)}\"",
                    textArg = rewritten,
                )
            }
        }
        if (spec.maxLength != null) {
            filterList += InputFilter.LengthFilter(spec.maxLength)
        }
        filters = filterList.toTypedArray()
    }

    private fun evaluateTriggersForEvent(event: ImeEventRecord) {
        if (executingTrigger) return
        if (event.type == TelemetryEventType.TRIGGER_FIRED || event.type == TelemetryEventType.QUIRK_TRIGGERED) return

        val toFire = mutableListOf<HostTriggerRule>()
        val capturedGen: Long
        synchronized(triggerLock) {
            if (triggerStates.isEmpty()) return
            capturedGen = triggerGeneration
            for (state in triggerStates) {
                if (state.rule.onEvent != event.type) continue
                if (state.fired && !state.rule.repeat) continue
                state.matchedCount++
                val shouldFire = if (!state.fired) {
                    state.matchedCount >= state.rule.afterCount.coerceAtLeast(1)
                } else {
                    state.rule.repeat
                }
                if (shouldFire) {
                    state.fired = true
                    toFire += state.rule
                }
            }
        }
        for (rule in toFire) {
            if (rule.delayMs <= 0L && Looper.myLooper() == Looper.getMainLooper()) {
                executeTrigger(rule)
            } else {
                lateinit var runnable: Runnable
                runnable = Runnable {
                    val stillValid = synchronized(triggerLock) {
                        pendingTriggerRunnables.remove(runnable)
                        triggerGeneration == capturedGen && isAttachedToWindow
                    }
                    if (stillValid) {
                        executeTrigger(rule)
                    }
                }
                val scheduled = synchronized(triggerLock) {
                    if (triggerGeneration != capturedGen) {
                        false
                    } else {
                        pendingTriggerRunnables += runnable
                        true
                    }
                }
                if (scheduled) {
                    if (rule.delayMs > 0L) {
                        postDelayed(runnable, rule.delayMs)
                    } else {
                        post(runnable)
                    }
                }
            }
        }
    }

    private fun executeTrigger(rule: HostTriggerRule) {
        if (executingTrigger) return
        executingTrigger = true
        try {
            when (rule.action) {
                HostTriggerRule.ACTION_CANCEL_COMPOSING -> cancelComposingExternal(recordEvent = false)
                HostTriggerRule.ACTION_FINISH_COMPOSING -> finishComposingExternal(recordEvent = false)
                HostTriggerRule.ACTION_CLEAR -> clearInput(resetEvents = false, restartIme = false, recordClearedEvent = false)
                HostTriggerRule.ACTION_CLEAR_AND_RESTART -> clearInput(resetEvents = false, restartIme = true, recordClearedEvent = false)
                HostTriggerRule.ACTION_REPLACE_TEXT -> replaceTextExternal(rule.start, rule.end, rule.text.orEmpty(), recordTextChange = true)
                HostTriggerRule.ACTION_INSERT_TEXT -> insertTextExternal(rule.start, rule.text.orEmpty(), recordTextChange = true)
                HostTriggerRule.ACTION_DELETE_RANGE -> deleteRangeExternal(rule.start ?: 0, rule.end ?: length(), recordTextChange = true)
                HostTriggerRule.ACTION_SET_SELECTION -> {
                    val s = rule.start ?: length()
                    val e = rule.end ?: s
                    setSelectionSafe(s, e)
                }
                HostTriggerRule.ACTION_RESTART_INPUT -> restartImeSession(recordEvent = false)
                HostTriggerRule.ACTION_TOGGLE_PASSWORD -> setPasswordPlainVisible(!isPasswordPlainVisible(), rebindEditorInfo = true, recordEvent = false)
                HostTriggerRule.ACTION_UNFOCUS -> {
                    val customUnfocus = onUnfocusRequested
                    if (customUnfocus != null) {
                        customUnfocus(this)
                    } else {
                        clearFocus()
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.hideSoftInputFromWindow(windowToken, 0)
                    }
                }
                HostTriggerRule.ACTION_FOCUS_OTHER_SLOT -> onFocusOtherSlotRequested?.invoke(this)
            }
            telemetry.incTriggerFired()
            telemetry.record(
                type = TelemetryEventType.TRIGGER_FIRED,
                detail = "trigger(${rule.id.ifEmpty { rule.onEvent }}->${rule.action})",
                textArg = rule.text,
            )
        } finally {
            executingTrigger = false
        }
    }

    fun applyVisualStyle(
        fontSizePt: Float,
        textColor: Int,
        hintColor: Int,
        shape: CursorShape,
        cursorColor: Int,
        uiMetrics: UiMetrics = metrics,
    ) {
        metrics = uiMetrics
        val safePt = if (fontSizePt.isFinite()) fontSizePt.coerceIn(10f, 96f) else 24f
        setTextSize(TypedValue.COMPLEX_UNIT_PX, uiMetrics.textPx(safePt))
        setTextColor(textColor)
        setHintTextColor(hintColor)
        highlightColor = ColorMath.withAlpha(cursorColor, 64)
        cursorRenderer.applyStyle(shape, cursorColor)
    }

    fun applyCanvasPattern(pattern: CanvasPattern, backgroundColor: Int) {
        paperRenderer.applyPattern(pattern, backgroundColor)
    }

    fun applyAdaptiveScrollbar(canvasBackgroundColor: Int) {
        paperRenderer.applyAdaptiveScrollbar(canvasBackgroundColor)
    }

    fun setFadingEdgeSolidColor(color: Int) {
        val next = if (Color.alpha(color) == 0xFF) color else Color.TRANSPARENT
        if (fadingEdgeSolidColor != next) {
            fadingEdgeSolidColor = next
            invalidate()
        }
    }

    fun setCursorHidden(hidden: Boolean) {
        cursorRenderer.setCursorHidden(hidden)
        telemetry.notifyStateChanged()
    }

    fun isCursorHidden(): Boolean = cursorRenderer.cursorHiddenByUser

    fun isPasswordPlainVisible(): Boolean = passwordPlainVisible

    fun setPasswordPlainVisible(
        visible: Boolean,
        rebindEditorInfo: Boolean = currentSpec.hasQuirk(EditorQuirk.PASSWORD_REBIND),
        recordEvent: Boolean = true,
    ) {
        if (!currentSpec.isPassword) return
        passwordPlainVisible = visible
        val selStart = selectionStart
        val selEnd = selectionEnd

        if (rebindEditorInfo) {
            val nextType = EditorInfoCodec.computeToggledPasswordInputType(currentSpec.inputType, visible)
            activeInputTypeOverride = if (visible) nextType else null
            if (!currentSpec.exactRawEditorInfo) {
                inputType = nextType
            }
        }

        transformationMethod = when {
            !visible -> PasswordTransformationMethod.getInstance()
            !currentSpec.multiLine -> SingleLineTransformationMethod.getInstance()
            else -> null
        }
        if (selStart >= 0 && selEnd >= 0) {
            setSelectionSafe(selStart, selEnd)
        }

        if (rebindEditorInfo) {
            if (recordEvent) {
                telemetry.record(
                    type = TelemetryEventType.QUIRK_TRIGGERED,
                    detail = "password_rebind visible=$visible type=${EditorInfoCodec.formatHex(effectiveSpecInputType())}",
                    intArg = effectiveSpecInputType(),
                )
            }
            if (isAttachedToWindow) {
                restartImeSession(recordEvent = recordEvent)
            }
        }
    }

    fun hasTelemetry(): Boolean = telemetry.hasAny()

    fun resetTelemetry() {
        telemetry.reset()
        syncSelectionBaseline()
    }

    fun setTextProgrammatic(
        newText: String,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        resetEvents: Boolean = false,
        recordTextChange: Boolean = false,
    ) {
        if (resetEvents) {
            telemetry.reset()
        }
        val prevSuppress = suppressTextChangedTelemetry
        val prevSelSuppress = suppressSelectionChangedTelemetry
        suppressTextChangedTelemetry = !recordTextChange
        suppressSelectionChangedTelemetry = !recordTextChange
        try {
            setText(newText)
            val len = length()
            val start = (selectionStart ?: len).coerceIn(0, len)
            val end = (selectionEnd ?: start).coerceIn(start, len)
            setSelectionSafe(start, end)
        } finally {
            suppressTextChangedTelemetry = prevSuppress
            suppressSelectionChangedTelemetry = prevSelSuppress
            if (!recordTextChange) syncSelectionBaseline()
        }
        telemetry.notifyStateChanged()
    }

    fun cancelComposingExternal(recordEvent: Boolean = true) {
        val editable = text
        if (editable != null) {
            BaseInputConnection.removeComposingSpans(editable)
        }
        if (isAttachedToWindow) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.updateSelection(this, selectionStart, selectionEnd, -1, -1)
        }
        if (recordEvent) {
            telemetry.record(
                type = TelemetryEventType.QUIRK_TRIGGERED,
                detail = "cancel_composing sel=[$selectionStart,$selectionEnd]",
                intArg = selectionStart,
                intArg2 = selectionEnd,
            )
        } else {
            telemetry.notifyStateChanged()
        }
    }

    fun finishComposingExternal(recordEvent: Boolean = true) {
        val editable = text
        if (editable != null) {
            BaseInputConnection.removeComposingSpans(editable)
        }
        if (isAttachedToWindow) {
            restartImeSession(recordEvent = false)
        }
        if (recordEvent) {
            telemetry.record(
                type = TelemetryEventType.QUIRK_TRIGGERED,
                detail = "finish_composing sel=[$selectionStart,$selectionEnd]",
                intArg = selectionStart,
                intArg2 = selectionEnd,
            )
        } else {
            telemetry.notifyStateChanged()
        }
    }

    fun replaceTextExternal(
        start: Int?,
        end: Int?,
        replacement: String,
        recordTextChange: Boolean = true,
    ) {
        val editable = text ?: return
        val content = editable.toString()
        val len = content.length
        val safeStart = snapOutOfSurrogatePair(content, (start ?: 0).coerceIn(0, len))
        val safeEnd = snapOutOfSurrogatePair(content, (end ?: len).coerceIn(safeStart, len)).coerceAtLeast(safeStart)
        val prevSuppress = suppressTextChangedTelemetry
        suppressTextChangedTelemetry = !recordTextChange
        try {
            editable.replace(safeStart, safeEnd, replacement)
        } finally {
            suppressTextChangedTelemetry = prevSuppress
        }
    }

    fun insertTextExternal(
        offset: Int?,
        insertion: String,
        recordTextChange: Boolean = true,
    ) {
        val editable = text ?: return
        val content = editable.toString()
        val len = content.length
        val safePos = snapOutOfSurrogatePair(content, (offset ?: selectionStart.coerceAtLeast(0)).coerceIn(0, len))
        val prevSuppress = suppressTextChangedTelemetry
        suppressTextChangedTelemetry = !recordTextChange
        try {
            editable.insert(safePos, insertion)
        } finally {
            suppressTextChangedTelemetry = prevSuppress
        }
    }

    fun deleteRangeExternal(
        start: Int,
        end: Int,
        recordTextChange: Boolean = true,
    ) {
        val editable = text ?: return
        val content = editable.toString()
        val len = content.length
        val safeStart = snapOutOfSurrogatePair(content, start.coerceIn(0, len))
        val safeEnd = snapOutOfSurrogatePair(content, end.coerceIn(safeStart, len)).coerceAtLeast(safeStart)
        if (safeEnd <= safeStart) return
        val prevSuppress = suppressTextChangedTelemetry
        suppressTextChangedTelemetry = !recordTextChange
        try {
            editable.delete(safeStart, safeEnd)
        } finally {
            suppressTextChangedTelemetry = prevSuppress
        }
    }

    private fun syncSelectionBaseline() {
        val editable = text
        lastRecordedSelStart = selectionStart
        lastRecordedSelEnd = selectionEnd
        lastRecordedCompStart = if (editable != null) BaseInputConnection.getComposingSpanStart(editable) else -1
        lastRecordedCompEnd = if (editable != null) BaseInputConnection.getComposingSpanEnd(editable) else -1
    }

    /**
     * Clamps selection to valid UTF-16 bounds, preserves reverse-selection direction if requested,
     * and avoids splitting UTF-16 surrogate pairs.
     */
    fun setSelectionSafe(rawStart: Int, rawEnd: Int) {
        val content = text?.toString().orEmpty()
        val len = content.length
        val start = snapOutOfSurrogatePair(content, rawStart.coerceIn(0, len))
        val end = snapOutOfSurrogatePair(content, rawEnd.coerceIn(0, len))
        setSelection(start, end)
    }

    fun fillSampleText(resetEvents: Boolean = false): Boolean {
        val sample = currentSpec.sampleText ?: return false
        setTextProgrammatic(sample, resetEvents = resetEvents, recordTextChange = false)
        telemetry.record(
            type = TelemetryEventType.QUIRK_TRIGGERED,
            detail = "fill_sample len=${sample.length}",
            intArg = sample.length,
        )
        return true
    }

    fun restartImeSession(recordEvent: Boolean = true) {
        if (!isAttachedToWindow) return
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.restartInput(this)
        if (recordEvent) {
            telemetry.record(
                type = TelemetryEventType.RESTART_INPUT,
                detail = "imm.restartInput()",
            )
        }
    }

    fun clearInput(
        resetEvents: Boolean = false,
        restartIme: Boolean = true,
        recordClearedEvent: Boolean = true,
    ) {
        val prevSuppress = suppressTextChangedTelemetry
        val prevSelSuppress = suppressSelectionChangedTelemetry
        suppressTextChangedTelemetry = true
        suppressSelectionChangedTelemetry = true
        try {
            val editable = text
            if (editable != null) {
                BaseInputConnection.removeComposingSpans(editable)
                if (editable.isNotEmpty()) {
                    editable.clear()
                }
            } else {
                setText("")
            }
            setSelection(0)
        } finally {
            suppressTextChangedTelemetry = prevSuppress
            suppressSelectionChangedTelemetry = prevSelSuppress
            syncSelectionBaseline()
        }
        if (restartIme && isAttachedToWindow) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.restartInput(this)
        }
        if (resetEvents) {
            telemetry.reset()
        }
        if (recordClearedEvent) {
            telemetry.record(TelemetryEventType.CLEARED, "Cleared input and reset cursor [0,0]")
        } else {
            telemetry.notifyStateChanged()
        }
    }

    fun updateLocalizedHint(hintText: CharSequence?) {
        if (hint != hintText) {
            hint = hintText
        }
    }

    fun computeScreenBounds(): Rect {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + width, loc[1] + height)
    }

    fun computeCursorScreenRect(): Rect? = cursorRenderer.computeCursorScreenRect()

    data class InspectorSummary(
        val fieldId: String,
        val callerNote: String?,
        val viewId: Int,
        val textLength: Int,
        val selectionStart: Int,
        val selectionEnd: Int,
        val composingStart: Int,
        val composingEnd: Int,
        val composingText: String,
        val hasComposing: Boolean,
        val isFocused: Boolean,
        val inputConnectionCount: Int,
        val actualEditorInfo: ActualEditorInfoSnapshot?,
        val decodedEditorInfo: com.copydeep.keyslate.protocol.DecodedEditorInfo,
        val metrics: com.copydeep.keyslate.protocol.InputConnectionMetricsSnapshot,
        val events: List<ImeEventRecord>,
        val resetGeneration: Long,
    ) {
        fun effectiveInputTypeHex(notConnectedLabel: String = "No IC"): String =
            actualEditorInfo?.inputTypeHex ?: notConnectedLabel
        fun effectiveImeOptionsHex(notConnectedLabel: String = "No IC"): String =
            actualEditorInfo?.imeOptionsHex ?: notConnectedLabel
        val lastEvent: ImeEventRecord? get() = events.lastOrNull()
    }

    private fun resolveDecodedEditorInfo(effectiveInfo: ActualEditorInfoSnapshot?): com.copydeep.keyslate.protocol.DecodedEditorInfo {
        val cached = cachedDecodedInfo
        if (cached != null &&
            cachedDecodedKeySpec === currentSpec &&
            cachedDecodedKeyActual === effectiveInfo &&
            cachedDecodedKeyOverride == activeInputTypeOverride
        ) {
            return cached
        }
        val decoded = if (effectiveInfo != null) {
            EditorInfoCodec.decode(
                inputType = effectiveInfo.inputType,
                imeOptions = effectiveInfo.imeOptions,
                actionLabel = effectiveInfo.actionLabel,
                actionId = effectiveInfo.actionId,
            )
        } else {
            EditorInfoCodec.decode(
                inputType = effectiveSpecInputType(),
                imeOptions = currentSpec.effectiveImeOptions(),
                actionLabel = currentSpec.customActionLabel,
                actionId = currentSpec.customActionId,
            )
        }
        cachedDecodedKeySpec = currentSpec
        cachedDecodedKeyActual = effectiveInfo
        cachedDecodedKeyOverride = activeInputTypeOverride
        cachedDecodedInfo = decoded
        return decoded
    }

    /**
     * Lightweight summary for live inspector UIs without copying multi-KB editor text.
     */
    fun readInspectorSummary(maxEvents: Int): InspectorSummary {
        val editable = text
        val textLen = editable?.length ?: 0
        val compStart = if (editable != null) BaseInputConnection.getComposingSpanStart(editable) else -1
        val compEnd = if (editable != null) BaseInputConnection.getComposingSpanEnd(editable) else -1
        val hasComp = compStart in 0..textLen && compEnd in compStart..textLen
        val compText = if (hasComp && editable != null) {
            val endCap = (compStart + 48).coerceAtMost(compEnd)
            editable.subSequence(compStart, endCap).toString()
        } else {
            ""
        }
        val effectiveInfo = actualEditorInfo
        val decoded = resolveDecodedEditorInfo(effectiveInfo)
        val telSnap = telemetry.readSnapshot(sinceSeq = 0L, maxEvents = maxEvents)
        return InspectorSummary(
            fieldId = currentSpec.id,
            callerNote = callerNote,
            viewId = id,
            textLength = textLen,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            composingStart = compStart,
            composingEnd = compEnd,
            composingText = compText,
            hasComposing = hasComp,
            isFocused = isFocused,
            inputConnectionCount = inputConnectionCount,
            actualEditorInfo = effectiveInfo,
            decodedEditorInfo = decoded,
            metrics = telSnap.metrics,
            events = telSnap.events,
            resetGeneration = telemetry.resetGeneration(),
        )
    }

    fun snapshotState(
        sinceSeq: Long = 0L,
        maxEvents: Int = TelemetryStore.DEFAULT_MAX_RETURNED_EVENTS,
        resolvedLanguage: ResolvedLanguage? = null,
    ): EditorStateSnapshot {
        val editable = text
        val content = editable?.toString().orEmpty()
        val compStart = if (editable != null) BaseInputConnection.getComposingSpanStart(editable) else -1
        val compEnd = if (editable != null) BaseInputConnection.getComposingSpanEnd(editable) else -1
        val compText = if (compStart in 0..content.length && compEnd in compStart..content.length) {
            content.substring(compStart, compEnd)
        } else {
            ""
        }
        val effectiveInfo = actualEditorInfo
        val decoded = resolveDecodedEditorInfo(effectiveInfo)
        val telSnap = telemetry.readSnapshot(sinceSeq = sinceSeq, maxEvents = maxEvents)
        return EditorStateSnapshot(
            fieldId = currentSpec.id,
            fieldTitle = resolvedLanguage?.let { CatalogL10n.fieldTitle(currentSpec, it) } ?: currentSpec.title,
            specLabel = resolvedLanguage?.let { CatalogL10n.fieldSpecLabel(currentSpec, it) } ?: currentSpec.specLabel,
            quirks = currentSpec.quirks,
            icPolicy = icPolicy,
            activeTriggerCount = synchronized(triggerLock) { triggerStates.size },
            slot = slotName,
            viewId = id,
            callerNote = callerNote,
            text = content,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            composingStart = compStart,
            composingEnd = compEnd,
            composingText = compText,
            isFocused = isFocused,
            isCursorVisible = cursorRenderer.isEffectivelyVisible(),
            inputConnectionCount = inputConnectionCount,
            actualEditorInfo = effectiveInfo,
            decodedEditorInfo = decoded,
            metrics = telSnap.metrics,
            latestSeq = telSnap.latestSeq,
            totalBufferedEvents = telSnap.totalBufferedEvents,
            events = telSnap.events,
            eventsTruncated = telSnap.eventsTruncated,
        )
    }

    private fun effectiveSpecInputType(): Int = activeInputTypeOverride ?: currentSpec.inputType

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        val spec = currentSpec

        if (spec.exactRawEditorInfo) {
            outAttrs.inputType = effectiveSpecInputType()
            outAttrs.imeOptions = spec.imeOptions
            outAttrs.actionLabel = spec.customActionLabel
            outAttrs.actionId = spec.customActionId
            outAttrs.privateImeOptions = spec.privateImeOptions
        } else if (activeInputTypeOverride != null) {
            outAttrs.inputType = activeInputTypeOverride!!
        }
        if (spec.clearNoEnterAction) {
            outAttrs.imeOptions = outAttrs.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION.inv()
        }

        val q = spec.quirks
        val isRawStrict = EditorQuirk.RAW_STRICT in q
        val isEmptyEcho = EditorQuirk.EMPTY_ECHO_RAW in q
        val policyHidesSurrounding = icPolicy.isNullContext(InputConnectionPolicy.METHOD_GET_SURROUNDING_TEXT) ||
            icPolicy.isEmptyContext(InputConnectionPolicy.METHOD_GET_SURROUNDING_TEXT)

        when {
            isRawStrict -> {
                outAttrs.initialSelStart = -1
                outAttrs.initialSelEnd = -1
                outAttrs.initialCapsMode = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    outAttrs.setInitialSurroundingSubText("", 0)
                }
            }
            isEmptyEcho -> {
                outAttrs.initialSelStart = 0
                outAttrs.initialSelEnd = 0
                outAttrs.initialCapsMode = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    outAttrs.setInitialSurroundingSubText("", 0)
                }
            }
            else -> {
                if (policyHidesSurrounding && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    outAttrs.setInitialSurroundingSubText("", 0)
                }
                if (spec.exactRawEditorInfo || activeInputTypeOverride != null) {
                    val capsMask = outAttrs.inputType and (
                        InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                            InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        )
                    val cls = outAttrs.inputType and InputType.TYPE_MASK_CLASS
                    outAttrs.initialCapsMode = if (capsMask != 0 &&
                        (cls == InputType.TYPE_CLASS_TEXT || cls == InputType.TYPE_NULL)
                    ) {
                        val sel = outAttrs.initialSelStart.coerceIn(0, length())
                        android.text.TextUtils.getCapsMode(text ?: "", sel, capsMask)
                    } else {
                        0
                    }
                }
            }
        }

        val snapshot = ActualEditorInfoSnapshot(
            inputType = outAttrs.inputType,
            imeOptions = outAttrs.imeOptions,
            actionLabel = outAttrs.actionLabel?.toString(),
            actionId = outAttrs.actionId,
            privateImeOptions = outAttrs.privateImeOptions,
            initialSelStart = outAttrs.initialSelStart,
            initialSelEnd = outAttrs.initialSelEnd,
            createdAtMs = System.currentTimeMillis(),
            fieldId = if (outAttrs.fieldId != 0) outAttrs.fieldId else if (id != NO_ID) id else 0,
            fieldName = outAttrs.fieldName,
            hintText = outAttrs.hintText?.toString() ?: hint?.toString(),
            packageName = outAttrs.packageName ?: context.packageName,
            initialCapsMode = outAttrs.initialCapsMode,
            contentMimeTypes = outAttrs.contentMimeTypes?.toList().orEmpty(),
        )
        actualEditorInfo = snapshot
        inputConnectionCount++

        telemetry.record(
            type = TelemetryEventType.INPUT_CONNECTION_CREATED,
            detail = "type=${snapshot.inputTypeHex} ime=${snapshot.imeOptionsHex}",
            intArg = snapshot.inputType,
            intArg2 = snapshot.imeOptions,
        )

        return InputConnectionPipeline(
            target = base,
            store = telemetry,
            activeQuirksProvider = { currentSpec.quirks },
            policyProvider = { icPolicy },
            selectionProvider = { selectionStart },
            lengthProvider = { length() },
            onChatClearRestart = { actionId ->
                clearInput(resetEvents = false, restartIme = true, recordClearedEvent = true)
                telemetry.record(
                    type = TelemetryEventType.QUIRK_TRIGGERED,
                    detail = "chat_clear_restart action=$actionId",
                    intArg = actionId,
                )
            },
            runOnMain = { r -> post(r) },
        )
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isRawSim = currentSpec.hasQuirk(EditorQuirk.RAW_STRICT) ||
            currentSpec.hasQuirk(EditorQuirk.EMPTY_ECHO_RAW)
        if (isRawSim &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val content = text?.toString().orEmpty()
                val cur = selectionStart.coerceIn(0, content.length)
                val next = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    stepBackwardGrapheme(content, cur)
                } else {
                    stepForwardGrapheme(content, cur)
                }
                setSelectionSafe(next, next)
            }
            recordKeyEventIfMissing(event)
            return true
        }

        val handled = super.dispatchKeyEvent(event)
        if ((event.flags and KeyEvent.FLAG_SOFT_KEYBOARD) != 0 &&
            (event.keyCode == KeyEvent.KEYCODE_ENTER ||
                event.keyCode == KeyEvent.KEYCODE_DEL ||
                event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            recordKeyEventIfMissing(event)
        }
        return handled
    }

    private fun recordKeyEventIfMissing(event: KeyEvent) {
        if (!telemetry.hasRecordedKeyEventSignature(event.downTime, event.eventTime, event.keyCode, event.action, event.repeatCount)) {
            telemetry.markKeyEventSignature(event.downTime, event.eventTime, event.keyCode, event.action, event.repeatCount)
            telemetry.recordAndInc(
                counter = TelemetryStore.Counter.KEY_EVENT,
                type = TelemetryEventType.KEY_EVENT,
                detail = TelemetryEventType.formatKeyEventDetail(event),
                intArg = event.keyCode,
                intArg2 = event.action,
            )
        }
    }

    override fun getSolidColor(): Int = fadingEdgeSolidColor

    override fun setCursorVisible(visible: Boolean) {
        if (!initialized) {
            super.setCursorVisible(visible)
            return
        }
        cursorRenderer.setLogicalCursorVisible(visible)
    }

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        super.setPadding(left, top, right, bottom)
        if (initialized) updateFadingEdgeConfig()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (initialized) updateFadingEdgeConfig()
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        cursorRenderer.onHostStateInvalidated()
        if (initialized) telemetry.notifyStateChanged()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        cursorRenderer.onWindowFocusChanged()
    }

    override fun onVisibilityChanged(changedView: android.view.View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (initialized) cursorRenderer.onWindowFocusChanged()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (initialized) cursorRenderer.onWindowFocusChanged()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        cursorRenderer.onHostAttached()
    }

    override fun onDetachedFromWindow() {
        // Cancel pending delayed trigger callbacks and UI notify posts without wiping configured
        // trigger definitions so transient reparenting (e.g. bench grid relayout) preserves them.
        cancelPendingTriggerCallbacks()
        removeCallbacks(telemetryNotifyRunnable)
        synchronized(telemetryNotifyLock) {
            telemetryNotifyScheduled = false
            telemetryNotifyPendingEvent = null
        }
        cursorRenderer.onHostDetached()
        super.onDetachedFromWindow()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (initialized) {
            cursorRenderer.onHostStateInvalidated()
            if (!suppressSelectionChangedTelemetry) {
                val editable = text
                val compStart = if (editable != null) BaseInputConnection.getComposingSpanStart(editable) else -1
                val compEnd = if (editable != null) BaseInputConnection.getComposingSpanEnd(editable) else -1
                if (selStart != lastRecordedSelStart ||
                    selEnd != lastRecordedSelEnd ||
                    compStart != lastRecordedCompStart ||
                    compEnd != lastRecordedCompEnd
                ) {
                    lastRecordedSelStart = selStart
                    lastRecordedSelEnd = selEnd
                    lastRecordedCompStart = compStart
                    lastRecordedCompEnd = compEnd
                    telemetry.recordAndInc(
                        counter = TelemetryStore.Counter.SELECTION_CHANGED,
                        type = TelemetryEventType.SELECTION_CHANGED,
                        detail = "sel=[$selStart,$selEnd] comp=[$compStart,$compEnd]",
                        intArg = selStart,
                        intArg2 = selEnd,
                    )
                }
            }
        }
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        if (initialized) {
            cursorRenderer.onHostStateInvalidated()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (enableNestedVerticalScroll && (canScrollVertically(1) || canScrollVertically(-1))) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        paperRenderer.drawUnderText(canvas)
        super.onDraw(canvas)
        cursorRenderer.drawOverlayCursor(canvas)
    }

    private fun updateFadingEdgeConfig() {
        if (!initialized) return
        if (!enableScrollFadingEdge) {
            isVerticalFadingEdgeEnabled = false
            isHorizontalFadingEdgeEnabled = false
            return
        }
        val multiLine = currentSpec.multiLine
        isVerticalFadingEdgeEnabled = multiLine
        isHorizontalFadingEdgeEnabled = !multiLine

        val maxLen = metrics.px(24f)
        val dynamicLen = if (width <= 0 || height <= 0) {
            metrics.px(16f)
        } else if (multiLine) {
            val contentH = (height - compoundPaddingTop - compoundPaddingBottom).coerceAtLeast(0)
            (contentH * 0.16f).toInt().coerceIn(0, maxLen)
        } else {
            val contentW = (width - compoundPaddingLeft - compoundPaddingRight).coerceAtLeast(0)
            (contentW * 0.10f).toInt().coerceIn(0, maxLen)
        }
        setFadingEdgeLength(dynamicLen)
    }

    companion object {
        internal fun snapOutOfSurrogatePair(text: String, index: Int): Int {
            if (index <= 0 || index >= text.length) return index.coerceIn(0, text.length)
            return if (Character.isLowSurrogate(text[index]) && Character.isHighSurrogate(text[index - 1])) {
                index - 1
            } else {
                index
            }
        }

        internal fun stepForwardGrapheme(text: String, index: Int): Int {
            val cur = index.coerceIn(0, text.length)
            if (cur >= text.length) return text.length
            val bi = java.text.BreakIterator.getCharacterInstance()
            bi.setText(text)
            val next = bi.following(cur)
            return if (next == java.text.BreakIterator.DONE) text.length else next.coerceIn(cur + 1, text.length)
        }

        internal fun stepBackwardGrapheme(text: String, index: Int): Int {
            val cur = index.coerceIn(0, text.length)
            if (cur <= 0) return 0
            val bi = java.text.BreakIterator.getCharacterInstance()
            bi.setText(text)
            val prev = bi.preceding(cur)
            return if (prev == java.text.BreakIterator.DONE) 0 else prev.coerceIn(0, cur - 1)
        }
    }
}
