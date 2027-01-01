package com.copydeep.keyslate.design

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.session.SystemNightModeController

/**
 * Shared modern modal primitives anchored on the studio-grade [ColorPickerModal] baseline:
 * - `20pt` (`RadiusTokens.MODAL`) outer card with `0.8pt` (`StrokeTokens.SUBTLE`) border.
 * - `0.36f` backdrop dim via [UiPrimitives.applyModalWindowMetrics].
 * - Fixed-height `38pt` / `42pt` action buttons, `10pt` horizontal gap, `includeFontPadding = false`,
 *   `MEDIUM_BOLD` primary/destructive actions, and `surfaceElevated + borderSubtle(0.8pt)` cancel.
 */
object KeySlateModalShell {

    enum class ButtonRole {
        PRIMARY,
        NEUTRAL,
        DANGER,
        ACCENT_SOFT,
        GHOST,
    }

    data class CardScaffold(
        val outer: LinearLayout,
        val scroll: MaxHeightScrollView,
        val content: LinearLayout,
    )

    fun actionButtonHeightPx(metrics: UiMetrics): Int =
        metrics.px(if (metrics.isCompactHeight) 38f else 42f)

    fun actionButtonTextPt(metrics: UiMetrics): Float =
        if (metrics.isCompactHeight) 13.5f else 14.5f

    fun createCardScaffold(
        context: Context,
        metrics: UiMetrics,
        tokens: DesignTokens,
        maxHeightRatio: Float = 0.84f,
        padHorizontalPt: Float = 20f,
        padVerticalRegularPt: Float = 18f,
        padVerticalCompactPt: Float = 14f,
    ): CardScaffold {
        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
        }
        val scroll = MaxHeightScrollView(context, metrics, maxHeightRatio = maxHeightRatio)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        outer.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        styleCardScaffold(
            scaffold = CardScaffold(outer, scroll, content),
            metrics = metrics,
            tokens = tokens,
            padHorizontalPt = padHorizontalPt,
            padVerticalRegularPt = padVerticalRegularPt,
            padVerticalCompactPt = padVerticalCompactPt,
        )
        return CardScaffold(outer, scroll, content)
    }

    fun styleCardScaffold(
        scaffold: CardScaffold,
        metrics: UiMetrics,
        tokens: DesignTokens,
        padHorizontalPt: Float = 20f,
        padVerticalRegularPt: Float = 18f,
        padVerticalCompactPt: Float = 14f,
    ) {
        scaffold.scroll.metrics = metrics
        UiPrimitives.applySquircleBg(
            view = scaffold.outer,
            metrics = metrics,
            fillColor = tokens.surfaceCard,
            radiusPt = RadiusTokens.MODAL,
            strokeColor = tokens.borderSubtle,
            strokePt = StrokeTokens.SUBTLE,
        )
        val padH = metrics.px(padHorizontalPt)
        val padV = metrics.px(if (metrics.isCompactHeight) padVerticalCompactPt else padVerticalRegularPt)
        scaffold.content.setPadding(padH, padV, padH, padV)
    }

    fun createActionButton(
        context: Context,
        label: String,
        role: ButtonRole,
        metrics: UiMetrics,
        tokens: DesignTokens,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        includeFontPadding = false
        maxLines = 1
        isClickable = enabled
        isEnabled = enabled
        isFocusable = false
        styleActionButton(this, role, metrics, tokens, enabled)
        setOnClickListener { onClick() }
    }

    fun styleActionButton(
        button: TextView,
        role: ButtonRole,
        metrics: UiMetrics,
        tokens: DesignTokens,
        enabled: Boolean = true,
    ) {
        button.setScaledTextSize(metrics, actionButtonTextPt(metrics))
        button.setPadding(metrics.px(10f), 0, metrics.px(10f), 0)
        button.isEnabled = enabled
        button.isClickable = enabled
        val isPrimaryEmphasis = role == ButtonRole.PRIMARY || role == ButtonRole.DANGER
        button.typeface = if (isPrimaryEmphasis) {
            UiPrimitives.MEDIUM_BOLD_TYPEFACE
        } else {
            UiPrimitives.MEDIUM_TYPEFACE
        }

        if (!enabled) {
            button.setTextColor(tokens.textDisabled)
            UiPrimitives.applySquircleBg(
                view = button,
                metrics = metrics,
                fillColor = tokens.surfacePillDisabled,
                radiusPt = RadiusTokens.BUTTON,
                pressOverlayColor = Color.TRANSPARENT,
            )
            return
        }

        when (role) {
            ButtonRole.PRIMARY -> {
                button.setTextColor(tokens.textOnAccent)
                UiPrimitives.applySquircleBg(
                    view = button,
                    metrics = metrics,
                    fillColor = tokens.accent,
                    radiusPt = RadiusTokens.BUTTON,
                    pressOverlayColor = tokens.accentPressed,
                )
            }
            ButtonRole.NEUTRAL -> {
                button.setTextColor(tokens.textPrimary)
                UiPrimitives.applySquircleBg(
                    view = button,
                    metrics = metrics,
                    fillColor = tokens.surfaceElevated,
                    radiusPt = RadiusTokens.BUTTON,
                    strokeColor = tokens.borderSubtle,
                    strokePt = StrokeTokens.SUBTLE,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
            ButtonRole.DANGER -> {
                button.setTextColor(tokens.danger)
                UiPrimitives.applySquircleBg(
                    view = button,
                    metrics = metrics,
                    fillColor = tokens.dangerSoft,
                    radiusPt = RadiusTokens.BUTTON,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
            ButtonRole.ACCENT_SOFT -> {
                button.setTextColor(tokens.accent)
                UiPrimitives.applySquircleBg(
                    view = button,
                    metrics = metrics,
                    fillColor = tokens.accentSoft,
                    radiusPt = RadiusTokens.BUTTON,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
            ButtonRole.GHOST -> {
                button.setTextColor(tokens.textSecondary)
                UiPrimitives.applySquircleBg(
                    view = button,
                    metrics = metrics,
                    fillColor = Color.TRANSPARENT,
                    radiusPt = RadiusTokens.BUTTON,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
        }
    }

    fun buildTwoButtonRow(
        context: Context,
        leftButton: TextView,
        rightButton: TextView,
        metrics: UiMetrics,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val btnH = actionButtonHeightPx(metrics)
        val halfGap = metrics.px(5f)
        addView(leftButton, LinearLayout.LayoutParams(0, btnH, 1f).apply { marginEnd = halfGap })
        addView(rightButton, LinearLayout.LayoutParams(0, btnH, 1f).apply { marginStart = halfGap })
    }

    fun updateTwoButtonRowMetrics(
        leftButton: TextView,
        rightButton: TextView,
        metrics: UiMetrics,
    ) {
        val btnH = actionButtonHeightPx(metrics)
        val halfGap = metrics.px(5f)
        leftButton.layoutParams = LinearLayout.LayoutParams(0, btnH, 1f).apply { marginEnd = halfGap }
        rightButton.layoutParams = LinearLayout.LayoutParams(0, btnH, 1f).apply { marginStart = halfGap }
    }
}

/**
 * Reusable app-wide confirmation modal (reset appearance, delete group, etc.), aligned to the
 * unified [KeySlateModalShell] visual baseline and dynamically adapting to configuration changes.
 */
class ConfirmModal(
    private val context: Context,
    private val modalHost: ModalHost,
    private val title: String,
    private val message: String,
    private val positiveLabel: String = "确认",
    private var tokens: DesignTokens,
    private var metrics: UiMetrics,
    private var strings: AppStrings = AppStrings.ZH_CN,
    private val titleProvider: ((AppStrings) -> String)? = null,
    private val messageProvider: ((AppStrings) -> String)? = null,
    private val positiveLabelProvider: ((AppStrings) -> String)? = null,
    private val onConfirm: () -> Unit,
) {
    private var confirmed: Boolean = false

    fun show() {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        fun applyContentAndWindow() {
            dialog.setContentView(buildContent(dialog))
            UiPrimitives.applyModalWindowMetrics(
                dialog = dialog,
                metrics = metrics,
                maxWidthPt = if (metrics.useWideSheetLayout) 390f else 356f,
                horizontalMarginPt = 24f,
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
        val scaffold = KeySlateModalShell.createCardScaffold(context, metrics, tokens)

        val titleTv = TextView(context).apply {
            text = titleProvider?.invoke(strings) ?: title
            setScaledTextSize(metrics, if (compactH) 15.5f else 16.5f)
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            setTextColor(tokens.textPrimary)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        val msgTv = TextView(context).apply {
            text = messageProvider?.invoke(strings) ?: message
            setScaledTextSize(metrics, if (compactH) 13.5f else 14f)
            setTextColor(tokens.textSecondary)
            setLineSpacing(metrics.pxF(4f), 1f)
            gravity = Gravity.CENTER
        }

        val cancelBtn = KeySlateModalShell.createActionButton(
            context = context,
            label = strings.modalCancel,
            role = KeySlateModalShell.ButtonRole.NEUTRAL,
            metrics = metrics,
            tokens = tokens,
        ) { dialog.dismiss() }

        val confirmBtn = KeySlateModalShell.createActionButton(
            context = context,
            label = positiveLabelProvider?.invoke(strings) ?: positiveLabel,
            role = KeySlateModalShell.ButtonRole.DANGER,
            metrics = metrics,
            tokens = tokens,
        ) {
            if (confirmed) return@createActionButton
            confirmed = true
            dialog.dismiss()
            onConfirm()
        }

        val btnRow = KeySlateModalShell.buildTwoButtonRow(context, cancelBtn, confirmBtn, metrics)

        scaffold.content.addView(titleTv)
        scaffold.content.addView(
            msgTv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = metrics.px(10f)
            },
        )
        scaffold.content.addView(
            btnRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = metrics.px(if (compactH) 15f else 18f)
            },
        )
        return scaffold.outer
    }
}

/**
 * Clean ADB authorization guidance modal shown when switching system dark/light mode
 * on a non-rooted device (or OEM ROM requiring direct `cmd uimode`). Uses modern inline
 * copy feedback capsules instead of system Toasts.
 */
class AdbNightModeGuideModal(
    private val context: Context,
    private val modalHost: ModalHost,
    private val guidance: SystemNightModeController.NightModeResult.NeedsAdbGuidance,
    private var tokens: DesignTokens,
    private var metrics: UiMetrics,
    private var strings: AppStrings = AppStrings.ZH_CN,
) {
    private val uiHandler = Handler(Looper.getMainLooper())
    private val copiedStates = HashMap<String, Boolean?>()
    private val copyButtons = LinkedHashMap<String, TextView>()

    fun show() {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        fun applyContentAndWindow() {
            copyButtons.clear()
            dialog.setContentView(buildContent(dialog))
            UiPrimitives.applyModalWindowMetrics(
                dialog = dialog,
                metrics = metrics,
                maxWidthPt = if (metrics.useWideSheetLayout) 460f else 372f,
                horizontalMarginPt = 20f,
            )
        }

        dialog.setCanceledOnTouchOutside(true)
        applyContentAndWindow()
        modalHost.show(
            dialog = dialog,
            onDismiss = {
                uiHandler.removeCallbacksAndMessages(null)
                copyButtons.clear()
            },
        ) { nextMetrics, nextTokens, nextStrings ->
            if (nextMetrics == metrics && nextTokens == tokens && nextStrings == strings) return@show
            metrics = nextMetrics
            tokens = nextTokens
            strings = nextStrings
            applyContentAndWindow()
        }
    }

    private fun styleCopyPill(btn: TextView, state: Boolean?) {
        when (state) {
            true -> {
                btn.text = strings.copiedCheck
                btn.setTextColor(tokens.success)
                UiPrimitives.applySquircleBg(
                    btn,
                    metrics,
                    fillColor = tokens.successSoft,
                    radiusPt = RadiusTokens.SMALL_PILL,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
            false -> {
                btn.text = strings.adbCopyFailed
                btn.setTextColor(tokens.danger)
                UiPrimitives.applySquircleBg(
                    btn,
                    metrics,
                    fillColor = tokens.dangerSoft,
                    radiusPt = RadiusTokens.SMALL_PILL,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
            null -> {
                btn.text = strings.adbCopyCmd
                btn.setTextColor(tokens.accent)
                UiPrimitives.applySquircleBg(
                    btn,
                    metrics,
                    fillColor = tokens.accentSoft,
                    radiusPt = RadiusTokens.SMALL_PILL,
                    pressOverlayColor = tokens.pressOverlay,
                )
            }
        }
    }

    private fun buildContent(dialog: Dialog): View {
        val compactH = metrics.isCompactHeight
        val scaffold = KeySlateModalShell.createCardScaffold(
            context = context,
            metrics = metrics,
            tokens = tokens,
            maxHeightRatio = 0.84f,
            padVerticalRegularPt = 18f,
            padVerticalCompactPt = 14f,
        )

        val titleTv = TextView(context).apply {
            text = strings.adbGuideTitle
            setScaledTextSize(metrics, if (compactH) 15.5f else 16.5f)
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            setTextColor(tokens.textPrimary)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        val reasonTv = TextView(context).apply {
            text = strings.nightModeGuidanceReason(guidance)
            setScaledTextSize(metrics, 13f)
            setTextColor(tokens.textSecondary)
            setLineSpacing(metrics.pxF(3.5f), 1f)
            gravity = Gravity.CENTER
        }

        fun commandCard(key: String, label: String, command: String): LinearLayout {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = UiPrimitives.squircleBg(
                    metrics = metrics,
                    fillColor = tokens.surfaceRecessed,
                    radiusPt = RadiusTokens.INPUT_WELL,
                    strokeColor = tokens.borderSubtle,
                    strokePt = StrokeTokens.SUBTLE,
                )
                setPadding(metrics.px(12f), metrics.px(10f), metrics.px(12f), metrics.px(10f))
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val lblTv = TextView(context).apply {
                text = label
                setScaledTextSize(metrics, 12f)
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                setTextColor(tokens.textSecondary)
                includeFontPadding = false
            }
            val copyBtn = TextView(context).apply {
                setScaledTextSize(metrics, 11.5f)
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                includeFontPadding = false
                setPadding(metrics.px(9f), metrics.px(4f), metrics.px(9f), metrics.px(4f))
                isClickable = true
                isFocusable = false
                setOnClickListener {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val ok = cm != null && runCatching {
                        cm.setPrimaryClip(ClipData.newPlainText("adb_cmd", command))
                    }.isSuccess
                    copiedStates[key] = ok
                    styleCopyPill(this, ok)
                    uiHandler.removeCallbacksAndMessages(key)
                    uiHandler.postAtTime(
                        {
                            copiedStates.remove(key)
                            copyButtons[key]?.let { currentBtn -> styleCopyPill(currentBtn, null) }
                        },
                        key,
                        android.os.SystemClock.uptimeMillis() + MotionSpec.FEEDBACK_RESET_MS,
                    )
                }
            }
            copyButtons[key] = copyBtn
            styleCopyPill(copyBtn, copiedStates[key])
            top.addView(lblTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = metrics.px(8f)
            })
            top.addView(copyBtn)

            val cmdTv = TextView(context).apply {
                text = command
                setScaledTextSize(metrics, 11.5f)
                typeface = Typeface.MONOSPACE
                setTextColor(tokens.textPrimary)
                setLineSpacing(metrics.pxF(2f), 1f)
            }
            box.addView(top)
            box.addView(
                cmdTv,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(6f)
                },
            )
            return box
        }

        val closeBtn = KeySlateModalShell.createActionButton(
            context = context,
            label = strings.modalGotIt,
            role = KeySlateModalShell.ButtonRole.PRIMARY,
            metrics = metrics,
            tokens = tokens,
        ) { dialog.dismiss() }

        scaffold.content.addView(titleTv)
        scaffold.content.addView(
            reasonTv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = metrics.px(8f)
            },
        )
        if (!guidance.hasSecureSettings) {
            scaffold.content.addView(
                commandCard("grant", strings.adbGrantCardLabel, guidance.grantCommand),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = metrics.px(12f)
                },
            )
        }
        scaffold.content.addView(
            commandCard(
                "direct",
                if (guidance.hasSecureSettings) strings.adbDirectCardLabelWithPerm else strings.adbDirectCardLabelFallback,
                guidance.directSwitchCommand,
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = metrics.px(10f)
            },
        )
        scaffold.content.addView(
            closeBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                KeySlateModalShell.actionButtonHeightPx(metrics),
            ).apply {
                topMargin = metrics.px(if (compactH) 13f else 16f)
            },
        )
        return scaffold.outer
    }
}
