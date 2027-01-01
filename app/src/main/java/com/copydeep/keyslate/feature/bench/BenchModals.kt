package com.copydeep.keyslate.feature.bench

import android.app.Dialog
import android.content.Context
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.KeySlateModalShell
import com.copydeep.keyslate.design.ModalHost
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.session.CustomFieldGroup

/**
 * Modal prompting the user to enter or rename a custom field group.
 *
 * Updates theme tokens and metrics **in place** across rotation/DPI/dark-mode changes so the
 * hosted [EditText] is never destroyed or detached mid-composition.
 */
class GroupNameModal(
    private val context: Context,
    private val modalHost: ModalHost,
    private val title: String,
    private val subtitle: String,
    private val initialName: String = "",
    private val suggestedName: String? = null,
    private val existingNames: Set<String> = emptySet(),
    private val confirmLabel: String = "保存",
    private var tokens: DesignTokens,
    private var metrics: UiMetrics,
    private var strings: AppStrings = AppStrings.ZH_CN,
    private val titleProvider: ((AppStrings) -> String)? = null,
    private val subtitleProvider: ((AppStrings) -> String)? = null,
    private val confirmLabelProvider: ((AppStrings) -> String)? = null,
    private val onConfirm: (String) -> Unit,
) {
    private var submitted: Boolean = false
    private var inputFocused: Boolean = false
    private var hasInteracted: Boolean = false

    private val normalizedExistingNames: Set<String> = existingNames
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() && it != initialName.trim().lowercase() }
        .toSet()

    fun show() {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val scaffold = KeySlateModalShell.createCardScaffold(context, metrics, tokens)

        val titleTv = TextView(context).apply {
            text = title
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        val subTv = TextView(context).apply {
            text = subtitle
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        val inputBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val noNewlineFilter = InputFilter { source, start, end, _, _, _ ->
            var hasBreak = false
            for (i in start until end) {
                if (source[i] == '\n' || source[i] == '\r') {
                    hasBreak = true
                    break
                }
            }
            if (!hasBreak) return@InputFilter null
            val sb = StringBuilder(end - start)
            for (i in start until end) {
                val c = source[i]
                if (c != '\n' && c != '\r') sb.append(c)
            }
            sb.toString()
        }

        val input = EditText(context).apply {
            background = null
            hint = strings.groupNameHint(suggestedName)
            maxLines = 1
            includeFontPadding = false
            setHorizontallyScrolling(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(noNewlineFilter, InputFilter.LengthFilter(CustomFieldGroup.MAX_NAME_LENGTH))
            if (initialName.isNotEmpty()) {
                setText(initialName)
                setSelection(initialName.length)
            }
        }
        inputBox.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val hintTv = TextView(context).apply {
            includeFontPadding = false
            visibility = View.GONE
        }

        var quickFillRow: LinearLayout? = null
        var quickHintLabel: TextView? = null
        var quickChip: TextView? = null
        if (!suggestedName.isNullOrBlank() && initialName.isBlank()) {
            quickFillRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            quickHintLabel = TextView(context).apply {
                text = strings.groupNameQuickLabel
                includeFontPadding = false
            }
            quickChip = TextView(context).apply {
                text = suggestedName
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                includeFontPadding = false
                isClickable = true
                isFocusable = false
                setOnClickListener {
                    hasInteracted = true
                    input.setText(suggestedName)
                    input.setSelection(suggestedName.length)
                }
            }
            quickFillRow.addView(quickHintLabel)
            quickFillRow.addView(quickChip)
        }

        fun validationError(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return if (hasInteracted) strings.groupNameErrEmpty else null
            val lower = trimmed.lowercase()
            if (lower in RESERVED_NAMES) return strings.groupNameErrReserved(trimmed)
            if (lower in normalizedExistingNames) return strings.groupNameErrDuplicate(trimmed)
            return null
        }

        lateinit var confirmBtn: TextView

        fun trySubmit() {
            if (submitted) return
            hasInteracted = true
            val raw = input.text?.toString().orEmpty()
            val trimmed = raw.trim()
            val err = validationError(raw)
            if (trimmed.isEmpty() || err != null) {
                refreshInputAndSubmitState(input, inputBox, hintTv, confirmBtn, validationError(raw))
                return
            }
            submitted = true
            dialog.dismiss()
            onConfirm(trimmed)
        }

        val cancelBtn = KeySlateModalShell.createActionButton(
            context = context,
            label = strings.modalCancel,
            role = KeySlateModalShell.ButtonRole.NEUTRAL,
            metrics = metrics,
            tokens = tokens,
        ) { dialog.dismiss() }

        confirmBtn = KeySlateModalShell.createActionButton(
            context = context,
            label = confirmLabelProvider?.invoke(strings) ?: confirmLabel,
            role = KeySlateModalShell.ButtonRole.PRIMARY,
            metrics = metrics,
            tokens = tokens,
        ) { trySubmit() }

        val btnRow = KeySlateModalShell.buildTwoButtonRow(context, cancelBtn, confirmBtn, metrics)

        scaffold.content.addView(titleTv)
        scaffold.content.addView(subTv)
        scaffold.content.addView(inputBox)
        scaffold.content.addView(hintTv)
        if (quickFillRow != null) {
            scaffold.content.addView(quickFillRow)
        }
        scaffold.content.addView(btnRow)

        fun applyVisualsInPlace() {
            val compactH = metrics.isCompactHeight
            KeySlateModalShell.styleCardScaffold(scaffold, metrics, tokens)

            titleTv.text = titleProvider?.invoke(strings) ?: title
            titleTv.setScaledTextSize(metrics, if (compactH) 15.5f else 16.5f)
            titleTv.setTextColor(tokens.textPrimary)

            subTv.text = subtitleProvider?.invoke(strings) ?: subtitle
            subTv.setScaledTextSize(metrics, if (compactH) 12.5f else 13f)
            subTv.setTextColor(tokens.textSecondary)
            subTv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = metrics.px(6f) }

            inputBox.setPadding(
                metrics.px(12f),
                metrics.px(if (compactH) 7f else 9f),
                metrics.px(12f),
                metrics.px(if (compactH) 7f else 9f),
            )
            inputBox.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = metrics.px(if (compactH) 11f else 14f) }

            input.hint = strings.groupNameHint(suggestedName)
            input.setScaledTextSize(metrics, 15f)
            input.setTextColor(tokens.textPrimary)
            input.setHintTextColor(tokens.textTertiary)
            input.setPadding(0, metrics.px(2f), 0, metrics.px(2f))

            hintTv.setScaledTextSize(metrics, 11.5f)
            hintTv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = metrics.px(5f)
                marginStart = metrics.px(2f)
            }

            quickFillRow?.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = metrics.px(8f) }
            quickHintLabel?.text = strings.groupNameQuickLabel
            quickHintLabel?.setScaledTextSize(metrics, 12f)
            quickHintLabel?.setTextColor(tokens.textTertiary)
            quickChip?.let { chip ->
                chip.setScaledTextSize(metrics, 12f)
                chip.setTextColor(tokens.accent)
                chip.setPadding(metrics.px(9f), metrics.px(4f), metrics.px(9f), metrics.px(4f))
                chip.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = metrics.px(4f) }
                UiPrimitives.applySquircleBg(
                    chip,
                    metrics,
                    fillColor = tokens.accentSoft,
                    radiusPt = RadiusTokens.SMALL_PILL,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }

            cancelBtn.text = strings.modalCancel
            confirmBtn.text = confirmLabelProvider?.invoke(strings) ?: confirmLabel
            KeySlateModalShell.styleActionButton(
                cancelBtn,
                KeySlateModalShell.ButtonRole.NEUTRAL,
                metrics,
                tokens,
                enabled = true,
            )
            KeySlateModalShell.updateTwoButtonRowMetrics(cancelBtn, confirmBtn, metrics)
            btnRow.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = metrics.px(if (compactH) 14f else 18f) }

            val raw = input.text?.toString().orEmpty()
            refreshInputAndSubmitState(input, inputBox, hintTv, confirmBtn, validationError(raw))

            UiPrimitives.applyModalWindowMetrics(
                dialog = dialog,
                metrics = metrics,
                maxWidthPt = if (metrics.useWideSheetLayout) 400f else 356f,
                horizontalMarginPt = 24f,
            )
        }

        input.setOnFocusChangeListener { _, hasFocus ->
            inputFocused = hasFocus
            val raw = input.text?.toString().orEmpty()
            refreshInputAndSubmitState(input, inputBox, hintTv, confirmBtn, validationError(raw))
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                hasInteracted = true
                val raw = s?.toString().orEmpty()
                refreshInputAndSubmitState(input, inputBox, hintTv, confirmBtn, validationError(raw))
            }
        })
        input.setOnEditorActionListener { _, actionId, _ ->
            if ((actionId and EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_DONE) {
                trySubmit()
                true
            } else {
                false
            }
        }

        dialog.setContentView(scaffold.outer)
        applyVisualsInPlace()

        modalHost.show(dialog) { nextMetrics, nextTokens, nextStrings ->
            if (nextMetrics == metrics && nextTokens == tokens && nextStrings == strings) return@show
            metrics = nextMetrics
            tokens = nextTokens
            strings = nextStrings
            applyVisualsInPlace()
        }

        input.post {
            if (!dialog.isShowing) return@post
            input.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(input, 0)
        }
    }

    private fun refreshInputAndSubmitState(
        input: EditText,
        inputBox: LinearLayout,
        hintTv: TextView,
        confirmBtn: TextView,
        errorText: String?,
    ) {
        val raw = input.text?.toString().orEmpty()
        val hasError = errorText != null
        val canSubmit = raw.trim().isNotEmpty() && !hasError

        val wellFill = if (inputFocused) tokens.surfaceRecessedFocused else tokens.surfaceRecessed
        val strokeColor = when {
            hasError -> tokens.warning
            inputFocused -> tokens.accent
            else -> tokens.borderSubtle
        }
        val strokePt = if (hasError || inputFocused) StrokeTokens.ACTIVE else StrokeTokens.SUBTLE
        UiPrimitives.applySquircleBg(
            view = inputBox,
            metrics = metrics,
            fillColor = wellFill,
            radiusPt = RadiusTokens.INPUT_WELL,
            strokeColor = strokeColor,
            strokePt = strokePt,
        )

        if (hasError) {
            hintTv.text = errorText
            hintTv.setTextColor(tokens.warning)
            hintTv.visibility = View.VISIBLE
        } else {
            hintTv.visibility = View.GONE
        }

        KeySlateModalShell.styleActionButton(
            button = confirmBtn,
            role = KeySlateModalShell.ButtonRole.PRIMARY,
            metrics = metrics,
            tokens = tokens,
            enabled = canSubmit,
        )
    }

    companion object {
        private val RESERVED_NAMES = setOf("全部", "核心", "all", "core")
    }
}

/**
 * Long-press action menu for a custom group chip, aligned to [KeySlateModalShell]
 * with double-tap protection across orientation/theme changes.
 */
class GroupActionsModal(
    private val context: Context,
    private val modalHost: ModalHost,
    private val group: CustomFieldGroup,
    private var tokens: DesignTokens,
    private var metrics: UiMetrics,
    private var strings: AppStrings = AppStrings.ZH_CN,
    private val onEditMembers: () -> Unit,
    private val onRename: () -> Unit,
    private val onDelete: () -> Unit,
) {
    private var acted: Boolean = false

    fun show() {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        fun applyContentAndWindow() {
            dialog.setContentView(buildContent(dialog))
            UiPrimitives.applyModalWindowMetrics(
                dialog = dialog,
                metrics = metrics,
                maxWidthPt = if (metrics.useWideSheetLayout) 380f else 340f,
                horizontalMarginPt = 28f,
            )
        }

        dialog.setCanceledOnTouchOutside(true)
        applyContentAndWindow()
        modalHost.show(dialog) { nextMetrics, nextTokens, nextStrings ->
            if (nextMetrics == metrics && nextTokens == tokens && nextStrings == strings) return@show
            metrics = nextMetrics
            tokens = nextTokens
            strings = nextStrings
            applyContentAndWindow()
        }
    }

    private fun buildContent(dialog: Dialog): View {
        val compactH = metrics.isCompactHeight
        val scaffold = KeySlateModalShell.createCardScaffold(
            context = context,
            metrics = metrics,
            tokens = tokens,
            padHorizontalPt = 18f,
            padVerticalRegularPt = 18f,
            padVerticalCompactPt = 14f,
        )

        val titleTv = TextView(context).apply {
            text = group.name
            setScaledTextSize(metrics, if (compactH) 15.5f else 16.5f)
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            setTextColor(tokens.textPrimary)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        val subTv = TextView(context).apply {
            text = strings.groupActionsSub(group.fieldIds.size)
            setScaledTextSize(metrics, 12.5f)
            setTextColor(tokens.textSecondary)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        fun runOnce(action: () -> Unit) {
            if (acted) return
            acted = true
            dialog.dismiss()
            action()
        }

        val btnH = KeySlateModalShell.actionButtonHeightPx(metrics)
        val actions = listOf(
            KeySlateModalShell.createActionButton(
                context, strings.groupActionEditMembers, KeySlateModalShell.ButtonRole.ACCENT_SOFT, metrics, tokens,
            ) { runOnce(onEditMembers) } to (if (compactH) 12f else 16f),
            KeySlateModalShell.createActionButton(
                context, strings.groupActionRename, KeySlateModalShell.ButtonRole.NEUTRAL, metrics, tokens,
            ) { runOnce(onRename) } to 8f,
            KeySlateModalShell.createActionButton(
                context, strings.groupActionDelete, KeySlateModalShell.ButtonRole.DANGER, metrics, tokens,
            ) { runOnce(onDelete) } to 8f,
            KeySlateModalShell.createActionButton(
                context, strings.modalCancel, KeySlateModalShell.ButtonRole.GHOST, metrics, tokens,
            ) { dialog.dismiss() } to 4f,
        )

        scaffold.content.addView(titleTv)
        scaffold.content.addView(
            subTv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = metrics.px(5f)
            },
        )
        actions.forEach { (btn, topPt) ->
            scaffold.content.addView(
                btn,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, btnH).apply {
                    topMargin = metrics.px(topPt)
                },
            )
        }
        return scaffold.outer
    }
}
