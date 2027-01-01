package com.copydeep.keyslate.feature.appearance

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.keyslate.AppAboutInfo
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CanvasPatternGlyphView
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.design.CursorShapeGlyphView
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.MotionSpec
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.session.AppAction
import com.copydeep.keyslate.session.ProfileField
import com.copydeep.keyslate.session.SessionState
import com.copydeep.keyslate.session.SheetKind
import com.copydeep.keyslate.session.StageId
import com.copydeep.keyslate.session.ThemeStyleProfile
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Ultra-compact, top-anchored floating Control Deck.
 *
 * - On DEMO stage: top quick action bar (`[外观|高级|关于]` + `[测试]` `[浅色|深色]`) over a
 *   single-glance compact Appearance panel (`字符` / `光标` / `背景` in portrait; 2 ultra-slim rows
 *   in wide/landscape so the entire panel sits comfortably above the keyboard without scrolling),
 *   global Options, and a concise About card (version, author, and GitHub / Bilibili links).
 * - On BENCH stage: identical three-tab Control Deck (`[工具|高级|关于]` + `[白板]` `[浅色|深色]`) with
 *   non-focusable inline clipboard triggers (plain / sensitive) and recreating rotation launcher
 *   directly in 「工具」, shared global toggles in 「高级」, and the shared About card in 「关于」 —
 *   zero modal nesting, zero focus steal.
 * - Color presets stay collapsed into a single live color dot per row; tapping any dot smoothly
 *   expands a rounded 7-swatch capsule rightward over that row's controls while the stationary
 *   controls fade out in place (zero card height change).
 * - Every interactive control is strictly non-focusable so tapping controls never steals focus
 *   or dismisses the soft keyboard.
 */
class AppearanceSheetView(
    context: Context,
    private val onDispatch: (AppAction) -> Unit,
    private val onResetDemoField: () -> Unit,
    private val onRequestColorPicker: (
        title: String,
        initialColor: Int,
        defaultColor: Int,
        onPicked: (Int) -> Unit,
    ) -> Unit,
    private val onRequestConfirmReset: (
        modeName: String,
        onConfirm: () -> Unit,
    ) -> Unit,
    private val onSelectStage: (StageId) -> Unit = {},
    private val onToggleSystemColorMode: () -> Unit = {},
    private val onCopyTestClip: (sensitive: Boolean) -> Unit = {},
    private val onOpenRotationActivity: () -> Unit = {},
    private val onCopyExternalUrl: (label: String, url: String) -> Unit = { _, _ -> },
    private val onActiveKindChanged: (SheetKind?) -> Unit = {},
    private val onVisibleBottomChanged: (Float) -> Unit = {},
    private val onDismissed: () -> Unit,
    initialMetrics: UiMetrics? = null,
    initialStrings: AppStrings = AppStrings.ZH_CN,
) : FrameLayout(context) {

    enum class ColorRowKey { TEXT, CURSOR, BACKGROUND }

    private var activeKind: SheetKind? = null
    private var activeDeckStage: StageId = StageId.DEMO
    private var expandedColorRow: ColorRowKey? = null
    private var sessionState: SessionState = SessionState()
    private var systemIsDark: Boolean = false
    private var underlyingBg: Int = ThemeStyleProfile.DEFAULT_LIGHT_BG
    private var demoFieldId: String = InputCatalog.DEFAULT_FIELD_ID
    private var benchFocusedFieldId: String? = null
    private var switchingSystemMode: Boolean = false
    private var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
    private var strings: AppStrings = initialStrings
    private var lastAppliedMetrics: UiMetrics? = null
    private var wideAttachedMode: Boolean? = null

    private fun touchSlopPx(): Float = metrics.pxF(8f)
    private val uiHandler = Handler(Looper.getMainLooper())
    private var activeStepRunnable: Runnable? = null
    private var clipFeedbackKind: Boolean? = null
    private var clipFeedbackRunnable: Runnable? = null
    private var aboutCopiedLinkKey: String? = null
    private var aboutCopiedFeedbackRunnable: Runnable? = null
    private var tabTransitionAnimator: ValueAnimator? = null

    private val sheet: DetentSheetLayout

    // Unified top quick bar & multi-tab stage (Demo: 外观|高级|关于; Bench: 工具|高级|关于)
    private lateinit var deckRoot: SwipeTabDeckLayout
    private lateinit var deckTopBar: LinearLayout
    private lateinit var tabContentStage: FrameLayout
    private lateinit var tabSegmentBox: LinearLayout
    private lateinit var tabPrimaryBtn: TabPillHolder
    private lateinit var tabOptionsBtn: TabPillHolder
    private lateinit var tabAboutBtn: TabPillHolder
    private lateinit var stageSwitchBtn: QuickPillHolder
    private lateinit var colorModeBtn: QuickPillHolder
    private lateinit var topBarDivider: View

    // Shared About tab body (compact identity + MIT license badge + GitHub / Bilibili copy pills)
    private lateinit var aboutBody: LinearLayout
    private lateinit var aboutIdentityRow: LinearLayout
    private lateinit var aboutBrandIcon: AboutBrandIconView
    private lateinit var aboutAppNameTv: TextView
    private lateinit var aboutVersionBadgeTv: TextView
    private lateinit var aboutAuthorTv: TextView
    private lateinit var aboutLicenseBadgeTv: TextView
    private lateinit var aboutRowDivider: View
    private lateinit var aboutLinksRow: LinearLayout
    private lateinit var aboutGithubBtn: QuickPillHolder
    private lateinit var aboutBilibiliBtn: QuickPillHolder

    // Bench Tools tab body (non-focusable clipboard + rotation recreate launcher)
    private lateinit var benchToolsBody: LinearLayout
    private lateinit var toolClipRow: LinearLayout
    private lateinit var toolClipLabelTv: TextView
    private lateinit var toolClipNormalBtn: TextView
    private lateinit var toolClipSensitiveBtn: TextView
    private lateinit var toolRowDivider: View
    private lateinit var toolRotationRow: LinearLayout
    private lateinit var toolRotationTitleTv: TextView
    private lateinit var toolRotationSubTv: TextView
    private lateinit var toolRotationBadgeTv: TextView

    // Ultra-compact Appearance rows
    private lateinit var appearanceBody: LinearLayout
    private lateinit var upperRowSlot: LinearLayout
    private lateinit var upperVertDivider: View
    private lateinit var divBetweenRows1: View
    private lateinit var divBetweenRows2: View
    private lateinit var lowerRowSlot: LinearLayout
    private lateinit var bottomRowSlot: LinearLayout

    private lateinit var charRow: InlineColorControlRow
    private lateinit var cursorRow: InlineColorControlRow
    private lateinit var bgRow: InlineColorControlRow

    // Row 1 (字符) controls
    private lateinit var fontResetTv: TextView
    private lateinit var fontStepperBox: LinearLayout
    private lateinit var fontMinusBtn: TextView
    private lateinit var fontStepperDiv1: View
    private lateinit var fontValueTv: TextView
    private lateinit var fontStepperDiv2: View
    private lateinit var fontPlusBtn: TextView

    // Row 2 (光标) controls: 4 visible shapes + peer 5th "隐藏" tile
    private lateinit var shapesRow: LinearLayout
    private val shapeTiles = mutableListOf<ShapeTileHolder>()

    // Row 3 (背景) controls + shared compact reset pill
    private lateinit var patternRow: LinearLayout
    private val patternTiles = mutableListOf<PatternTileHolder>()
    private lateinit var resetBtn: TextView

    // Advanced options controls
    private lateinit var optionsBody: LinearLayout
    private lateinit var optionsRow1: LinearLayout
    private lateinit var twoFingerUnfocusRow: LinearLayout
    private lateinit var twoFingerUnfocusTitleTv: TextView
    private lateinit var twoFingerUnfocusSubTv: TextView
    private lateinit var twoFingerUnfocusCheckTv: TextView
    private lateinit var optionsDiv1: View
    private lateinit var autoFocusRow: LinearLayout
    private lateinit var autoFocusTitleTv: TextView
    private lateinit var autoFocusSubTv: TextView
    private lateinit var autoFocusCheckTv: TextView
    private lateinit var optionsRowSplitDivider: View
    private lateinit var optionsRow2: LinearLayout
    private lateinit var hideStatusBarRow: LinearLayout
    private lateinit var hideStatusBarTitleTv: TextView
    private lateinit var hideStatusBarSubTv: TextView
    private lateinit var hideStatusBarCheckTv: TextView
    private lateinit var optionsDiv2: View
    private lateinit var reclaimStatusBarRow: LinearLayout
    private lateinit var reclaimStatusBarTitleTv: TextView
    private lateinit var reclaimStatusBarSubTv: TextView
    private lateinit var reclaimStatusBarCheckTv: TextView
    private lateinit var optionsDivLanguage: View
    private lateinit var languageRow: LinearLayout
    private lateinit var languageTitleTv: TextView
    private lateinit var languageSegmentBox: LinearLayout
    private lateinit var langSystemBtn: TextView
    private lateinit var langZhBtn: TextView
    private lateinit var langEnBtn: TextView
    private lateinit var optionsDivResetField: View
    private lateinit var resetFieldRow: LinearLayout
    private lateinit var resetFieldTitleTv: TextView
    private lateinit var resetFieldSubTv: TextView

    private data class TabPillHolder(
        val root: LinearLayout,
        val labelTv: TextView,
        val dotView: View,
    )

    private data class QuickPillHolder(
        val root: LinearLayout,
        val glyph: DeckGlyphView,
        val labelTv: TextView,
    )

    private data class ShapeTileHolder(
        val shape: CursorShape?,
        val tile: LinearLayout,
        val glyph: CursorShapeGlyphView,
        val labelTv: TextView,
    )

    private data class PatternTileHolder(
        val pattern: CanvasPattern,
        val tile: LinearLayout,
        val glyph: CanvasPatternGlyphView,
        val labelTv: TextView,
    )

    init {
        id = R.id.appearance_sheet_root
        clipChildren = false
        clipToPadding = false
        isClickable = false
        isFocusable = false

        sheet = DetentSheetLayout(
            context = context,
            onRequestDetents = { cardW, maxViewportH -> measureDetents(cardW, maxViewportH) },
            onVisibleBottomChanged = { bottomPx -> onVisibleBottomChanged(bottomPx) },
            onCanHorizontalSwipeFromChrome = { isOpen() },
            onChromeHorizontalSwipeStart = { deckRoot.beginExternalHorizontalSwipe() },
            onChromeHorizontalSwipeUpdate = { dxPx -> deckRoot.updateExternalHorizontalSwipe(dxPx) },
            onChromeHorizontalSwipeFinish = { dxPx, vx, cancelled ->
                deckRoot.finishExternalHorizontalSwipe(dxPx, vx, cancelled)
            },
            onDismissed = {
                activeKind = null
                collapseAllColorStrips(animate = false)
                cancelFontStepRepeat()
                cancelClipFeedback()
                cancelAboutLinkFeedback()
                onActiveKindChanged(null)
                onDismissed()
            },
            initialMetrics = metrics,
        )
        addView(sheet, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        buildDeckTopBar()
        buildAppearanceBody()
        buildBenchToolsBody()
        buildOptionsBody()
        buildAboutBody()

        deckRoot = SwipeTabDeckLayout(context, createSwipeDeckHost()).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = false
        }
        deckRoot.addView(deckTopBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        topBarDivider = View(context)
        deckRoot.addView(topBarDivider)
        tabContentStage = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = false
            isFocusable = false
        }
        tabContentStage.addView(appearanceBody, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        tabContentStage.addView(benchToolsBody, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        tabContentStage.addView(optionsBody, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        tabContentStage.addView(aboutBody, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        deckRoot.addView(tabContentStage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val matchWrap = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sheet.bodyHost.addView(deckRoot, matchWrap)
        sheet.updateStrings(strings)

        applyLayoutMetrics()
        syncVisibleBody()
    }

    override fun onDetachedFromWindow() {
        cancelFontStepRepeat()
        cancelClipFeedback()
        cancelAboutLinkFeedback()
        cancelTabTransition()
        charRow.cancelAnimation()
        cursorRow.cancelAnimation()
        bgRow.cancelAnimation()
        super.onDetachedFromWindow()
    }

    private fun tabsForStage(stage: StageId = activeDeckStage): List<SheetKind> =
        listOf(primaryKindForStage(stage), SheetKind.OPTIONS, SheetKind.ABOUT)

    private fun primaryKindForStage(stage: StageId = activeDeckStage): SheetKind =
        if (stage == StageId.BENCH) SheetKind.TOOLS else SheetKind.APPEARANCE

    private fun normalizeKindForStage(kind: SheetKind, stage: StageId = activeDeckStage): SheetKind =
        if (kind in tabsForStage(stage)) kind else primaryKindForStage(stage)

    fun activeKind(): SheetKind? = activeKind
    fun activeDeckKey(): String? = if (!isOpen()) null else activeKind?.key

    fun isOpen(): Boolean = sheet.isOpen()
    fun isVisibleOrAnimating(): Boolean = sheet.isShowingOrAnimating()
    fun isBenchBarMode(): Boolean = activeDeckStage == StageId.BENCH
    fun isWideTwoColumnLayout(): Boolean = wideAttachedMode == true
    fun expandedColorRowKey(): ColorRowKey? = expandedColorRow
    fun currentDetentIndex(): Int = sheet.currentDetentIndex()
    fun detentCount(): Int = sheet.detentCount()
    fun currentVisibleBottomPx(): Float = sheet.currentVisibleBottomPx()

    fun toggleColorRow(key: ColorRowKey, animate: Boolean = true) {
        val next = if (expandedColorRow == key) null else key
        setExpandedColorRow(next, animate = animate)
    }

    fun collapseAllColorStrips(animate: Boolean = false) {
        setExpandedColorRow(null, animate = animate)
    }

    fun setExpandedColorRowKey(key: String?, animate: Boolean = false) {
        val target = when (key?.trim()?.lowercase()) {
            "text", "char" -> ColorRowKey.TEXT
            "cursor" -> ColorRowKey.CURSOR
            "background", "bg" -> ColorRowKey.BACKGROUND
            else -> null
        }
        setExpandedColorRow(target, animate = animate)
    }

    private fun setExpandedColorRow(target: ColorRowKey?, animate: Boolean) {
        expandedColorRow = target
        val prof = activeProfile()
        val tokens = DesignTokens.of(systemIsDark)
        val sheetFill = tokens.floatingSheetSurface(underlyingBg).fill
        if (target == ColorRowKey.TEXT && !charRow.isExpanded()) {
            charRow.prepareExpandHero(findPaletteIndexOrNull(prof.textPalette, prof.textColor))
            charRow.bindColors(prof.textColor, prof.textPalette, tokens, sheetFill)
        }
        if (target == ColorRowKey.CURSOR && !cursorRow.isExpanded()) {
            cursorRow.prepareExpandHero(findPaletteIndexOrNull(prof.cursorPalette, prof.cursorColor))
            cursorRow.bindColors(prof.cursorColor, prof.cursorPalette, tokens, sheetFill)
        }
        if (target == ColorRowKey.BACKGROUND && !bgRow.isExpanded()) {
            bgRow.prepareExpandHero(findPaletteIndexOrNull(prof.backgroundPalette, prof.backgroundColor))
            bgRow.bindColors(prof.backgroundColor, prof.backgroundPalette, tokens, sheetFill)
        }
        charRow.setExpanded(target == ColorRowKey.TEXT, animate = animate)
        cursorRow.setExpanded(target == ColorRowKey.CURSOR, animate = animate)
        bgRow.setExpanded(target == ColorRowKey.BACKGROUND, animate = animate)
        charRow.updateLabelAccent(tokens)
        cursorRow.updateLabelAccent(tokens)
        bgRow.updateLabelAccent(tokens)
    }

    // ======================== Interactive Two-Finger Pull-Down & Pull-Up ========================

    fun beginInteractivePull(stage: StageId) {
        cancelTabTransition()
        activeDeckStage = stage
        collapseAllColorStrips(animate = false)
        activeKind = activeKind?.let { normalizeKindForStage(it, stage) } ?: primaryKindForStage(stage)
        syncVisibleBody()
        applyLayoutMetrics()
        bindUi()
        sheet.beginInteractivePull()
        onActiveKindChanged(activeKind())
    }

    fun updateInteractivePull(pullDistancePx: Float) = sheet.updateInteractivePull(pullDistancePx)

    fun finishInteractivePull(
        pullDistancePx: Float,
        velocityYPxPerSec: Float,
        cancelled: Boolean,
    ): Boolean = sheet.finishInteractivePull(pullDistancePx, velocityYPxPerSec, cancelled)

    fun beginInteractiveDismiss() {
        cancelFontStepRepeat()
        cancelTabTransition()
        sheet.beginInteractiveDismiss()
    }

    fun updateInteractiveDismiss(dragUpDistancePx: Float) =
        sheet.updateInteractiveDismiss(dragUpDistancePx)

    fun finishInteractiveDismiss(
        dragUpDistancePx: Float,
        velocityYPxPerSec: Float,
        cancelled: Boolean,
    ): Boolean = sheet.finishInteractiveDismiss(dragUpDistancePx, velocityYPxPerSec, cancelled)

    // ======================== Show / Switch / Dismiss ========================

    fun show(kind: SheetKind, animate: Boolean = true) {
        cancelTabTransition()
        val stage = if (kind == SheetKind.TOOLS) StageId.BENCH else StageId.DEMO
        activeDeckStage = stage
        activeKind = normalizeKindForStage(kind, stage)
        collapseAllColorStrips(animate = false)
        syncVisibleBody()
        applyLayoutMetrics()
        bindUi()
        sheet.show(animate)
        onActiveKindChanged(activeKind)
    }

    fun showForStage(stage: StageId, preferredKind: SheetKind = SheetKind.APPEARANCE, animate: Boolean = true) {
        cancelTabTransition()
        activeDeckStage = stage
        activeKind = normalizeKindForStage(preferredKind, stage)
        collapseAllColorStrips(animate = false)
        syncVisibleBody()
        applyLayoutMetrics()
        bindUi()
        sheet.show(animate)
        onActiveKindChanged(activeKind())
    }

    fun switchTab(kind: SheetKind, animate: Boolean = true) {
        val target = normalizeKindForStage(kind, activeDeckStage)
        if (activeKind == target) return
        val prevKind = activeKind
        cancelFontStepRepeat()
        cancelTabTransition()
        collapseAllColorStrips(animate = false)
        activeKind = target
        bindUi()
        if (animate && isAttachedToWindow && isOpen() && prevKind != null) {
            val tabs = tabsForStage(activeDeckStage)
            val prevIdx = tabs.indexOf(prevKind)
            val targetIdx = tabs.indexOf(target)
            val movingForward = targetIdx > prevIdx
            val outgoing = bodyViewFor(prevKind)
            val incoming = bodyViewFor(target)
            listOf(appearanceBody, benchToolsBody, optionsBody, aboutBody).forEach { body ->
                if (body !== outgoing && body !== incoming) {
                    body.visibility = View.GONE
                    body.translationX = 0f
                    body.alpha = 1f
                }
            }
            val stageW = tabContentStage.width.toFloat().coerceAtLeast(metrics.pxF(220f))
            val slideDist = stageW * 0.24f
            outgoing.visibility = View.VISIBLE
            outgoing.translationX = 0f
            outgoing.alpha = 1f
            incoming.visibility = View.VISIBLE
            incoming.translationX = if (movingForward) slideDist else -slideDist
            incoming.alpha = 0f
            sheet.resetToFirstDetentAndRecompute(animate = true)
            animateTabBodies(
                outgoing = outgoing,
                incoming = incoming,
                outStartX = 0f,
                outEndX = if (movingForward) -slideDist * 0.55f else slideDist * 0.55f,
                outStartAlpha = 1f,
                inStartX = incoming.translationX,
                inStartAlpha = 0f,
                hideOutgoingOnEnd = true,
            )
        } else {
            syncVisibleBody()
            if (isOpen()) {
                sheet.resetToFirstDetentAndRecompute(animate = animate)
            }
        }
        onActiveKindChanged(target)
    }

    fun dismiss(animate: Boolean = true, notifyDismissed: Boolean = false) {
        cancelFontStepRepeat()
        cancelClipFeedback()
        cancelAboutLinkFeedback()
        cancelTabTransition()
        collapseAllColorStrips(animate = false)
        activeKind = null
        sheet.dismiss(animate, notifyDismissed)
        onActiveKindChanged(null)
    }

    fun render(
        state: SessionState,
        sysDark: Boolean,
        canvasBg: Int,
        fieldId: String,
        uiMetrics: UiMetrics,
        switchingSystemMode: Boolean = this.switchingSystemMode,
        benchFocusedFieldId: String? = this.benchFocusedFieldId,
        strings: AppStrings = this.strings,
    ) {
        val metricsChanged = metrics != uiMetrics
        val languageChanged = this.strings != strings
        val fieldChanged = demoFieldId != fieldId
        val benchFieldChanged = this.benchFocusedFieldId != benchFocusedFieldId
        val stageChanged = activeDeckStage != state.activeStage && !isVisibleOrAnimating()
        sessionState = state
        systemIsDark = sysDark
        underlyingBg = canvasBg
        demoFieldId = fieldId
        this.benchFocusedFieldId = benchFocusedFieldId
        this.switchingSystemMode = switchingSystemMode
        metrics = uiMetrics
        this.strings = strings
        if (languageChanged) {
            sheet.updateStrings(strings)
        }
        if (stageChanged) {
            activeDeckStage = state.activeStage
            syncVisibleBody()
        }

        if (metricsChanged) {
            applyLayoutMetrics()
        }
        bindUi()
        if ((metricsChanged ||
                languageChanged ||
                (fieldChanged && activeKind == SheetKind.OPTIONS) ||
                (benchFieldChanged && activeKind == SheetKind.TOOLS)) && isOpen()
        ) {
            sheet.recomputeDetents(animate = false)
        }
    }

    fun updateInsets(uiMetrics: UiMetrics, left: Int, top: Int, right: Int, bottom: Int) {
        val metricsChanged = metrics != uiMetrics
        metrics = uiMetrics
        applyLayoutMetrics()
        if (metricsChanged) {
            bindUi()
        }
        sheet.updateMetricsAndInsets(uiMetrics, left, top, right, bottom)
    }

    // ======================== Single-Glance Detent Measurement ========================

    private fun measureDetents(cardW: Int, maxViewportH: Int): IntArray {
        val targetKind = activeKind ?: primaryKindForStage()
        return intArrayOf(measureTabTotalHeightPx(targetKind, cardW, maxViewportH))
    }

    private fun measureTabTotalHeightPx(kind: SheetKind, cardW: Int, maxViewportH: Int): Int {
        val wSpec = MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY)
        val hSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        deckTopBar.measure(wSpec, hSpec)
        topBarDivider.measure(wSpec, hSpec)
        val targetBody = bodyViewFor(kind)
        targetBody.measure(wSpec, hSpec)
        val totalH = deckTopBar.measuredHeight + topBarDivider.measuredHeight + targetBody.measuredHeight
        return totalH.coerceIn(metrics.px(84f), maxViewportH)
    }

    private fun bodyViewFor(kind: SheetKind): View = when (kind) {
        SheetKind.APPEARANCE -> appearanceBody
        SheetKind.TOOLS -> benchToolsBody
        SheetKind.OPTIONS -> optionsBody
        SheetKind.ABOUT -> aboutBody
    }

    private fun cancelTabTransition() {
        tabTransitionAnimator?.cancel()
        tabTransitionAnimator = null
    }

    private fun animateTabBodies(
        outgoing: View?,
        incoming: View,
        outStartX: Float,
        outEndX: Float,
        outStartAlpha: Float,
        inStartX: Float,
        inStartAlpha: Float,
        hideOutgoingOnEnd: Boolean,
    ) {
        cancelTabTransition()
        tabTransitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MotionSpec.TAB_SWITCH_MS
            interpolator = MotionSpec.EASE_OUT_DECEL
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                incoming.translationX = inStartX * (1f - f)
                incoming.alpha = (inStartAlpha + (1f - inStartAlpha) * f).coerceIn(0f, 1f)
                if (outgoing != null) {
                    outgoing.translationX = outStartX + (outEndX - outStartX) * f
                    outgoing.alpha = (outStartAlpha * (1f - f)).coerceIn(0f, 1f)
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (tabTransitionAnimator === animation) tabTransitionAnimator = null
                    if (cancelled) return
                    incoming.translationX = 0f
                    incoming.alpha = 1f
                    incoming.visibility = View.VISIBLE
                    if (outgoing != null) {
                        outgoing.translationX = 0f
                        outgoing.alpha = 1f
                        if (hideOutgoingOnEnd) outgoing.visibility = View.GONE
                    }
                }
            })
            start()
        }
    }

    private fun syncVisibleBody() {
        val onBench = activeDeckStage == StageId.BENCH
        tabPrimaryBtn.root.id = if (onBench) R.id.deck_btn_tools else R.id.deck_btn_appearance
        tabPrimaryBtn.root.contentDescription = if (onBench) strings.tabToolsDesc else strings.tabAppearanceDesc
        tabPrimaryBtn.labelTv.text = if (onBench) strings.tabTools else strings.tabAppearance
        tabAboutBtn.root.visibility = View.VISIBLE

        stageSwitchBtn.root.id = if (onBench) R.id.deck_btn_demo else R.id.deck_btn_bench
        stageSwitchBtn.root.contentDescription = if (onBench) strings.stageDemoDesc else strings.stageBenchDesc
        stageSwitchBtn.glyph.kind = if (onBench) DeckGlyphKind.CANVAS else DeckGlyphKind.BENCH
        stageSwitchBtn.labelTv.text = if (onBench) strings.stageDemo else strings.stageBench

        val shownKind = activeKind?.let { normalizeKindForStage(it, activeDeckStage) }
        listOf(appearanceBody, benchToolsBody, optionsBody, aboutBody).forEach { body ->
            body.translationX = 0f
            body.alpha = 1f
        }
        appearanceBody.visibility = if (!onBench && shownKind == SheetKind.APPEARANCE) View.VISIBLE else View.GONE
        benchToolsBody.visibility = if (onBench && shownKind == SheetKind.TOOLS) View.VISIBLE else View.GONE
        optionsBody.visibility = if (shownKind == SheetKind.OPTIONS) View.VISIBLE else View.GONE
        aboutBody.visibility = if (shownKind == SheetKind.ABOUT) View.VISIBLE else View.GONE
    }

    // ======================== Construction ========================

    private fun buildDeckTopBar() {
        deckTopBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }

        tabSegmentBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        tabPrimaryBtn = createTabPill(R.id.deck_btn_appearance, strings.tabAppearance, strings.tabAppearanceDesc) {
            switchTab(primaryKindForStage(), animate = true)
        }
        tabOptionsBtn = createTabPill(R.id.deck_btn_options, strings.tabOptions, strings.tabOptionsDesc) {
            switchTab(SheetKind.OPTIONS, animate = true)
        }
        tabAboutBtn = createTabPill(R.id.deck_btn_about, strings.tabAbout, strings.tabAboutDesc) {
            switchTab(SheetKind.ABOUT, animate = true)
        }
        tabSegmentBox.addView(tabPrimaryBtn.root)
        tabSegmentBox.addView(tabOptionsBtn.root)
        tabSegmentBox.addView(tabAboutBtn.root)

        stageSwitchBtn = createQuickPill(
            viewId = R.id.deck_btn_bench,
            glyphKind = DeckGlyphKind.BENCH,
            label = strings.stageBench,
            contentDesc = strings.stageBenchDesc,
        ) {
            onSelectStage(if (activeDeckStage == StageId.BENCH) StageId.DEMO else StageId.BENCH)
        }

        colorModeBtn = createQuickPill(
            viewId = R.id.deck_btn_color_mode,
            glyphKind = DeckGlyphKind.SUN,
            label = strings.colorModeLight,
            contentDesc = strings.colorModeToggleDesc,
        ) { onToggleSystemColorMode() }

        deckTopBar.addView(tabSegmentBox)
        deckTopBar.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        deckTopBar.addView(stageSwitchBtn.root)
        deckTopBar.addView(colorModeBtn.root)
    }

    private fun buildBenchToolsBody() {
        benchToolsBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isBaselineAligned = false
            isFocusable = false
            visibility = View.GONE
        }

        toolClipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        toolClipLabelTv = TextView(context).apply {
            text = strings.toolsClipLabel
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            includeFontPadding = false
        }
        toolClipNormalBtn = TextView(context).apply {
            id = R.id.deck_tool_clip_normal
            text = strings.toolsClipNormal
            contentDescription = strings.toolsClipNormalDesc
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                onCopyTestClip(false)
                flashClipFeedback(sensitive = false)
            }
        }
        toolClipSensitiveBtn = TextView(context).apply {
            id = R.id.deck_tool_clip_sensitive
            text = strings.toolsClipSensitive
            contentDescription = strings.toolsClipSensitiveDesc
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                onCopyTestClip(true)
                flashClipFeedback(sensitive = true)
            }
        }
        toolClipRow.addView(toolClipLabelTv)
        toolClipRow.addView(toolClipNormalBtn)
        toolClipRow.addView(toolClipSensitiveBtn)

        toolRowDivider = View(context)

        toolRotationRow = LinearLayout(context).apply {
            id = R.id.deck_tool_rotation
            contentDescription = strings.toolsRotationDesc
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onOpenRotationActivity() }
        }
        val rotTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = false
        }
        toolRotationTitleTv = TextView(context).apply {
            text = strings.toolsRotationTitle
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        toolRotationSubTv = TextView(context).apply {
            text = strings.toolsRotationSubDefault
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        rotTextCol.addView(toolRotationTitleTv)
        rotTextCol.addView(toolRotationSubTv)
        toolRotationBadgeTv = TextView(context).apply {
            text = strings.toolsRotationOpen
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
        }
        toolRotationRow.addView(rotTextCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        toolRotationRow.addView(toolRotationBadgeTv)

        benchToolsBody.addView(toolClipRow)
        benchToolsBody.addView(toolRowDivider)
        benchToolsBody.addView(toolRotationRow)
    }

    private fun createTabPill(
        viewId: Int,
        label: String,
        contentDesc: String,
        onClick: () -> Unit,
    ): TabPillHolder {
        val root = LinearLayout(context).apply {
            id = viewId
            contentDescription = contentDesc
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onClick() }
        }
        val labelTv = TextView(context).apply {
            text = label
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            includeFontPadding = false
        }
        val dot = View(context).apply {
            UiPrimitives.applySquircleBg(this, metrics, Color.TRANSPARENT, 3f)
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        root.addView(labelTv)
        root.addView(dot)
        return TabPillHolder(root, labelTv, dot)
    }

    private fun createQuickPill(
        viewId: Int,
        glyphKind: DeckGlyphKind,
        label: String,
        contentDesc: String,
        onClick: () -> Unit,
    ): QuickPillHolder {
        val root = LinearLayout(context).apply {
            id = viewId
            contentDescription = contentDesc
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onClick() }
        }
        val glyph = DeckGlyphView(context, glyphKind, initialMetrics = metrics)
        val labelTv = TextView(context).apply {
            text = label
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        root.addView(glyph)
        root.addView(labelTv)
        return QuickPillHolder(root, glyph, labelTv)
    }

    private fun buildAppearanceBody() {
        appearanceBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = false
        }

        // --- Row 1: 字符 (current text color dot + font reset + stepper with scrub) ---
        charRow = InlineColorControlRow(
            context = context,
            label = strings.rowCharLabel,
            dotContentDesc = strings.rowCharDotDesc,
            initialMetrics = metrics,
            onToggleExpand = { toggleColorRow(ColorRowKey.TEXT, animate = true) },
            onCollapse = { setExpandedColorRow(null, animate = true) },
            onLongPressCurrentDot = {
                val prof = activeProfile()
                val idx = findPaletteIndex(prof.textPalette, prof.textColor)
                val initial = prof.textPalette.getOrElse(idx) { prof.textColor }
                val defColor = defaultForActiveMode().textPalette.getOrElse(idx) { initial }
                onRequestColorPicker(strings.colorPickerTitleText, initial, defColor) { picked ->
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.TEXT_COLOR)) {
                        it.withReplacedTextSwatch(idx, picked)
                    }
                }
            },
            onSwatchClick = { idx ->
                val prof = activeProfile()
                val color = prof.textPalette.getOrNull(idx) ?: return@InlineColorControlRow
                charRow.prepareCollapseHero(idx)
                if ((color and 0xFFFFFF) != (prof.textColor and 0xFFFFFF)) {
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.TEXT_COLOR)) {
                        it.copy(textColor = color)
                    }
                }
                setExpandedColorRow(null, animate = true)
            },
            onSwatchLongPress = { idx ->
                val prof = activeProfile()
                val initial = prof.textPalette.getOrElse(idx) { prof.textColor }
                val defColor = defaultForActiveMode().textPalette.getOrElse(idx) { initial }
                onRequestColorPicker(strings.colorPickerTitleText, initial, defColor) { picked ->
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.TEXT_COLOR)) {
                        it.withReplacedTextSwatch(idx, picked)
                    }
                }
            },
        )

        fontResetTv = TextView(context).apply {
            id = R.id.appearance_font_reset_btn
            text = strings.fontReset
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.FONT_SIZE)) {
                    it.copy(fontSizePt = ThemeStyleProfile.DEFAULT_FONT_SIZE_PT)
                }
            }
        }
        fontStepperBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipToOutline = true
        }
        fontMinusBtn = TextView(context).apply {
            id = R.id.appearance_font_minus_btn
            text = "−"
            contentDescription = strings.fontMinusDesc
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
        }
        fontStepperDiv1 = View(context)
        fontValueTv = TextView(context).apply {
            id = R.id.appearance_font_value
            contentDescription = strings.fontScrubDesc
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
        }
        fontStepperDiv2 = View(context)
        fontPlusBtn = TextView(context).apply {
            id = R.id.appearance_font_plus_btn
            text = "+"
            contentDescription = strings.fontPlusDesc
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
        }
        attachRepeatableFontStep(fontMinusBtn, deltaPt = -1)
        attachRepeatableFontStep(fontPlusBtn, deltaPt = +1)
        attachHorizontalFontScrub(fontValueTv)

        fontStepperBox.addView(fontMinusBtn)
        fontStepperBox.addView(fontStepperDiv1)
        fontStepperBox.addView(fontValueTv)
        fontStepperBox.addView(fontStepperDiv2)
        fontStepperBox.addView(fontPlusBtn)

        charRow.controlsHolder.addView(fontStepperBox)
        charRow.controlsHolder.addView(fontResetTv)

        // --- Row 2: 光标 (current cursor color dot + 4 shapes + hide cursor pill) ---
        cursorRow = InlineColorControlRow(
            context = context,
            label = strings.rowCursorLabel,
            dotContentDesc = strings.rowCursorDotDesc,
            initialMetrics = metrics,
            onToggleExpand = { toggleColorRow(ColorRowKey.CURSOR, animate = true) },
            onCollapse = { setExpandedColorRow(null, animate = true) },
            onLongPressCurrentDot = {
                val prof = activeProfile()
                val idx = findPaletteIndex(prof.cursorPalette, prof.cursorColor)
                val initial = prof.cursorPalette.getOrElse(idx) { prof.cursorColor }
                val defColor = defaultForActiveMode().cursorPalette.getOrElse(idx) { initial }
                onRequestColorPicker(strings.colorPickerTitleCursor, initial, defColor) { picked ->
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.CURSOR_COLOR)) {
                        it.withReplacedCursorSwatch(idx, picked)
                    }
                }
            },
            onSwatchClick = { idx ->
                val prof = activeProfile()
                val color = prof.cursorPalette.getOrNull(idx) ?: return@InlineColorControlRow
                cursorRow.prepareCollapseHero(idx)
                if ((color and 0xFFFFFF) != (prof.cursorColor and 0xFFFFFF)) {
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.CURSOR_COLOR)) {
                        it.copy(cursorColor = color)
                    }
                }
                setExpandedColorRow(null, animate = true)
            },
            onSwatchLongPress = { idx ->
                val prof = activeProfile()
                val initial = prof.cursorPalette.getOrElse(idx) { prof.cursorColor }
                val defColor = defaultForActiveMode().cursorPalette.getOrElse(idx) { initial }
                onRequestColorPicker(strings.colorPickerTitleCursor, initial, defColor) { picked ->
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.CURSOR_COLOR)) {
                        it.withReplacedCursorSwatch(idx, picked)
                    }
                }
            },
        )

        shapesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        CursorShape.entries.forEach { shape ->
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = false
                isFocusableInTouchMode = false
                setOnClickListener {
                    if (sessionState.effectiveCursorHidden()) {
                        onDispatch(AppAction.SetUserCursorHidden(false))
                    }
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.CURSOR_SHAPE)) {
                        it.copy(cursorShape = shape)
                    }
                }
            }
            val glyph = CursorShapeGlyphView(context, shape, initialMetrics = metrics)
            val labelTv = TextView(context).apply {
                text = strings.cursorShapeLabel(shape)
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            tile.addView(glyph)
            tile.addView(labelTv)
            shapeTiles += ShapeTileHolder(shape, tile, glyph, labelTv)
            shapesRow.addView(tile)
        }

        val hideTile = LinearLayout(context).apply {
            id = R.id.appearance_cursor_hide_btn
            contentDescription = strings.cursorHideDesc
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                onDispatch(AppAction.SetUserCursorHidden(!sessionState.effectiveCursorHidden()))
            }
        }
        val hideGlyph = CursorShapeGlyphView(context, shape = null, initialMetrics = metrics)
        val hideLabelTv = TextView(context).apply {
            text = strings.cursorHide
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            includeFontPadding = false
        }
        hideTile.addView(hideGlyph)
        hideTile.addView(hideLabelTv)
        shapeTiles += ShapeTileHolder(null, hideTile, hideGlyph, hideLabelTv)
        shapesRow.addView(hideTile)

        cursorRow.controlsHolder.addView(shapesRow)

        // --- Row 3: 背景 (current bg color dot + pattern pills + compact reset pill) ---
        bgRow = InlineColorControlRow(
            context = context,
            label = strings.rowBgLabel,
            dotContentDesc = strings.rowBgDotDesc,
            initialMetrics = metrics,
            onToggleExpand = { toggleColorRow(ColorRowKey.BACKGROUND, animate = true) },
            onCollapse = { setExpandedColorRow(null, animate = true) },
            onLongPressCurrentDot = {
                val prof = activeProfile()
                val idx = findPaletteIndex(prof.backgroundPalette, prof.backgroundColor)
                val initial = prof.backgroundPalette.getOrElse(idx) { prof.backgroundColor }
                val defColor = defaultForActiveMode().backgroundPalette.getOrElse(idx) { initial }
                onRequestColorPicker(strings.colorPickerTitleBackground, initial, defColor) { picked ->
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.BACKGROUND_COLOR)) {
                        it.withReplacedBackgroundSwatch(idx, picked)
                    }
                }
            },
            onSwatchClick = { idx ->
                val prof = activeProfile()
                val color = prof.backgroundPalette.getOrNull(idx) ?: return@InlineColorControlRow
                bgRow.prepareCollapseHero(idx)
                if ((color and 0xFFFFFF) != (prof.backgroundColor and 0xFFFFFF)) {
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.BACKGROUND_COLOR)) {
                        it.copy(backgroundColor = color)
                    }
                }
                setExpandedColorRow(null, animate = true)
            },
            onSwatchLongPress = { idx ->
                val prof = activeProfile()
                val initial = prof.backgroundPalette.getOrElse(idx) { prof.backgroundColor }
                val defColor = defaultForActiveMode().backgroundPalette.getOrElse(idx) { initial }
                onRequestColorPicker(strings.colorPickerTitleBackground, initial, defColor) { picked ->
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.BACKGROUND_COLOR)) {
                        it.withReplacedBackgroundSwatch(idx, picked)
                    }
                }
            },
        )

        patternRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        CanvasPattern.entries.forEach { pattern ->
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = false
                isFocusableInTouchMode = false
                setOnClickListener {
                    updateProfile(persist = true, clearOverlayFields = setOf(ProfileField.BACKGROUND_PATTERN)) {
                        it.copy(backgroundPattern = pattern)
                    }
                }
            }
            val glyph = CanvasPatternGlyphView(context, pattern, initialMetrics = metrics)
            val labelTv = TextView(context).apply {
                text = strings.canvasPatternLabel(pattern)
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                maxLines = 1
                includeFontPadding = false
            }
            tile.addView(glyph)
            tile.addView(labelTv)
            patternTiles += PatternTileHolder(pattern, tile, glyph, labelTv)
            patternRow.addView(tile)
        }

        resetBtn = TextView(context).apply {
            id = R.id.appearance_reset_btn
            text = strings.appearanceReset
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                val defaultProfile = defaultForActiveMode()
                if (activeProfile() == defaultProfile &&
                    persistedProfile() == defaultProfile &&
                    !sessionState.effectiveCursorHidden()
                ) {
                    return@setOnClickListener
                }
                val modeName = if (systemIsDark) strings.modeNameDark else strings.modeNameLight
                onRequestConfirmReset(modeName) {
                    if (sessionState.effectiveCursorHidden()) {
                        onDispatch(AppAction.SetUserCursorHidden(false))
                    }
                    updateProfile(persist = true, clearOverlayFields = ProfileField.ALL) { defaultForActiveMode() }
                }
            }
        }
        bgRow.controlsHolder.addView(patternRow)

        // Responsive slots: Portrait = 3 rows ([字符], [光标], [背景+恢复默认]);
        // Wide/Landscape = 2 rows ([字符 | 背景], [光标+恢复默认]).
        upperRowSlot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        upperVertDivider = View(context).apply { visibility = View.GONE }
        divBetweenRows1 = View(context)
        lowerRowSlot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        divBetweenRows2 = View(context)
        bottomRowSlot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        appearanceBody.addView(upperRowSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        appearanceBody.addView(divBetweenRows1)
        appearanceBody.addView(lowerRowSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        appearanceBody.addView(divBetweenRows2)
        appearanceBody.addView(bottomRowSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun attachAppearanceRowsForMode(wide: Boolean) {
        if (wideAttachedMode == wide) return
        wideAttachedMode = wide

        (charRow.parent as? ViewGroup)?.removeView(charRow)
        (upperVertDivider.parent as? ViewGroup)?.removeView(upperVertDivider)
        (bgRow.parent as? ViewGroup)?.removeView(bgRow)
        (cursorRow.parent as? ViewGroup)?.removeView(cursorRow)
        (resetBtn.parent as? ViewGroup)?.removeView(resetBtn)

        if (wide) {
            upperRowSlot.addView(charRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.04f))
            upperVertDivider.visibility = View.VISIBLE
            upperRowSlot.addView(upperVertDivider)
            upperRowSlot.addView(bgRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.96f))

            lowerRowSlot.addView(cursorRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            cursorRow.controlsHolder.addView(resetBtn)

            divBetweenRows2.visibility = View.GONE
            bottomRowSlot.visibility = View.GONE
        } else {
            upperVertDivider.visibility = View.GONE
            upperRowSlot.addView(charRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            lowerRowSlot.addView(cursorRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            bottomRowSlot.addView(bgRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            bgRow.controlsHolder.addView(resetBtn)

            divBetweenRows2.visibility = View.VISIBLE
            bottomRowSlot.visibility = View.VISIBLE
        }
    }

    private data class CheckOptionRowViews(
        val row: LinearLayout,
        val titleTv: TextView,
        val subTv: TextView,
        val checkTv: TextView,
    )

    private fun createCheckOptionRow(
        viewId: Int,
        title: String,
        subtitle: String,
        initialClickable: Boolean = true,
        onClick: () -> Unit,
    ): CheckOptionRowViews {
        val row = LinearLayout(context).apply {
            id = viewId
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = initialClickable
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onClick() }
        }
        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = TextView(context).apply {
            text = title
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val subTv = TextView(context).apply {
            text = subtitle
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleTv)
        textCol.addView(subTv)
        val checkTv = TextView(context).apply {
            text = "✓"
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(checkTv)
        return CheckOptionRowViews(row, titleTv, subTv, checkTv)
    }

    private fun buildOptionsBody() {
        optionsBody = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        optionsRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isBaselineAligned = false
        }

        val unfocusViews = createCheckOptionRow(
            viewId = R.id.advanced_two_finger_unfocus_row,
            title = strings.optTwoFingerTitle,
            subtitle = strings.optTwoFingerSub,
        ) {
            onDispatch(AppAction.SetTwoFingerSwipeUpUnfocus(!sessionState.effectiveTwoFingerSwipeUpUnfocus()))
        }
        twoFingerUnfocusRow = unfocusViews.row
        twoFingerUnfocusTitleTv = unfocusViews.titleTv
        twoFingerUnfocusSubTv = unfocusViews.subTv
        twoFingerUnfocusCheckTv = unfocusViews.checkTv
        optionsRow1.addView(twoFingerUnfocusRow)

        optionsDiv1 = View(context)
        optionsRow1.addView(optionsDiv1)

        val autoFocusViews = createCheckOptionRow(
            viewId = R.id.advanced_auto_focus_row,
            title = strings.optAutoFocusTitle,
            subtitle = strings.optAutoFocusSub,
        ) {
            onDispatch(AppAction.SetAutoFocusOnLaunch(!sessionState.effectiveAutoFocusOnLaunch()))
        }
        autoFocusRow = autoFocusViews.row
        autoFocusTitleTv = autoFocusViews.titleTv
        autoFocusSubTv = autoFocusViews.subTv
        autoFocusCheckTv = autoFocusViews.checkTv
        optionsRow1.addView(autoFocusRow)

        optionsBody.addView(
            optionsRow1,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        optionsRowSplitDivider = View(context)
        optionsBody.addView(optionsRowSplitDivider)

        optionsRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isBaselineAligned = false
        }

        val hideStatusViews = createCheckOptionRow(
            viewId = R.id.advanced_hide_status_bar_row,
            title = strings.optHideStatusTitle,
            subtitle = strings.optHideStatusSub,
        ) {
            onDispatch(AppAction.SetHideStatusBar(!sessionState.effectiveStatusBarHidden()))
        }
        hideStatusBarRow = hideStatusViews.row
        hideStatusBarTitleTv = hideStatusViews.titleTv
        hideStatusBarSubTv = hideStatusViews.subTv
        hideStatusBarCheckTv = hideStatusViews.checkTv
        optionsRow2.addView(hideStatusBarRow)

        optionsDiv2 = View(context)
        optionsRow2.addView(optionsDiv2)

        val reclaimViews = createCheckOptionRow(
            viewId = R.id.advanced_reclaim_status_bar_row,
            title = strings.optReclaimStatusTitle,
            subtitle = strings.optReclaimStatusSub,
            initialClickable = false,
        ) {
            if (!sessionState.effectiveStatusBarHidden()) return@createCheckOptionRow
            onDispatch(AppAction.SetReclaimStatusBarSpace(!sessionState.effectiveReclaimStatusBarSpace()))
        }
        reclaimStatusBarRow = reclaimViews.row
        reclaimStatusBarTitleTv = reclaimViews.titleTv
        reclaimStatusBarSubTv = reclaimViews.subTv
        reclaimStatusBarCheckTv = reclaimViews.checkTv
        optionsRow2.addView(reclaimStatusBarRow)

        optionsBody.addView(
            optionsRow2,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        optionsDivLanguage = View(context)
        optionsBody.addView(optionsDivLanguage)

        languageRow = LinearLayout(context).apply {
            id = R.id.advanced_language_row
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        languageTitleTv = TextView(context).apply {
            text = strings.optLanguageTitle
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        languageSegmentBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }

        fun createLanguagePill(
            viewId: Int,
            label: String,
            target: AppLanguage,
        ): TextView = TextView(context).apply {
            id = viewId
            text = label
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                if (sessionState.effectiveLanguage() != target) {
                    onDispatch(AppAction.SetLanguage(target))
                }
            }
        }
        langSystemBtn = createLanguagePill(R.id.advanced_language_system_btn, strings.optLanguageSystem, AppLanguage.SYSTEM)
        langZhBtn = createLanguagePill(R.id.advanced_language_zh_btn, strings.optLanguageZh, AppLanguage.ZH_CN)
        langEnBtn = createLanguagePill(R.id.advanced_language_en_btn, strings.optLanguageEn, AppLanguage.EN)
        languageSegmentBox.addView(langSystemBtn)
        languageSegmentBox.addView(langZhBtn)
        languageSegmentBox.addView(langEnBtn)

        languageRow.addView(languageTitleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        languageRow.addView(languageSegmentBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        optionsBody.addView(
            languageRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        optionsDivResetField = View(context).apply { visibility = View.GONE }
        optionsBody.addView(optionsDivResetField)

        resetFieldRow = LinearLayout(context).apply {
            id = R.id.advanced_reset_field_row
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onResetDemoField() }
        }
        resetFieldTitleTv = TextView(context).apply {
            text = strings.optResetFieldTitle
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        resetFieldSubTv = TextView(context).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        resetFieldRow.addView(resetFieldTitleTv)
        resetFieldRow.addView(resetFieldSubTv)
        optionsBody.addView(resetFieldRow)
    }

    private fun buildAboutBody() {
        aboutBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isBaselineAligned = false
            isFocusable = false
            visibility = View.GONE
        }

        aboutIdentityRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        aboutBrandIcon = AboutBrandIconView(context, initialMetrics = metrics).apply {
            isClickable = false
            isFocusable = false
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = false
        }
        val aboutTitleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        aboutAppNameTv = TextView(context).apply {
            text = AppAboutInfo.APP_NAME
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            maxLines = 1
            includeFontPadding = false
        }
        aboutVersionBadgeTv = TextView(context).apply {
            text = AppAboutInfo.resolveVersionLabel(context)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
        }
        aboutTitleRow.addView(aboutAppNameTv)
        aboutTitleRow.addView(aboutVersionBadgeTv)

        aboutAuthorTv = TextView(context).apply {
            text = AppAboutInfo.AUTHOR_NAME
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        textCol.addView(aboutTitleRow)
        textCol.addView(aboutAuthorTv)

        aboutLicenseBadgeTv = TextView(context).apply {
            text = AppAboutInfo.LICENSE_LABEL
            contentDescription = AppAboutInfo.LICENSE_FULL_NAME
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
        }

        aboutIdentityRow.addView(aboutBrandIcon)
        aboutIdentityRow.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        aboutIdentityRow.addView(aboutLicenseBadgeTv)

        aboutRowDivider = View(context)

        aboutLinksRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }

        fun bindLinkPillCopyAction(
            holder: QuickPillHolder,
            key: String,
            labelProvider: () -> String,
            url: String,
        ) {
            val copyAction = {
                onCopyExternalUrl(labelProvider(), url)
                flashAboutLinkCopied(key)
            }
            holder.root.setOnClickListener { copyAction() }
            holder.root.isLongClickable = true
            holder.root.setOnLongClickListener {
                copyAction()
                true
            }
        }

        aboutGithubBtn = createQuickPill(
            viewId = R.id.deck_about_github_btn,
            glyphKind = DeckGlyphKind.GITHUB,
            label = strings.aboutGithubLabel,
            contentDesc = strings.aboutCopyLinkDesc(strings.aboutGithubLabel),
        ) {}
        bindLinkPillCopyAction(
            holder = aboutGithubBtn,
            key = ABOUT_LINK_GITHUB,
            labelProvider = { strings.aboutGithubLabel },
            url = AppAboutInfo.GITHUB_REPO_URL,
        )

        aboutBilibiliBtn = createQuickPill(
            viewId = R.id.deck_about_bilibili_btn,
            glyphKind = DeckGlyphKind.BILIBILI,
            label = strings.aboutBilibiliLabel,
            contentDesc = strings.aboutCopyLinkDesc(strings.aboutBilibiliLabel),
        ) {}
        bindLinkPillCopyAction(
            holder = aboutBilibiliBtn,
            key = ABOUT_LINK_BILIBILI,
            labelProvider = { strings.aboutBilibiliLabel },
            url = AppAboutInfo.BILIBILI_HOME_URL,
        )

        aboutLinksRow.addView(aboutGithubBtn.root)
        aboutLinksRow.addView(aboutBilibiliBtn.root)

        aboutBody.addView(aboutIdentityRow)
        aboutBody.addView(aboutRowDivider)
        aboutBody.addView(aboutLinksRow)
    }

    // ======================== DPI-Immune Layout & Styling ========================

    private fun applyLayoutMetrics() {
        if (lastAppliedMetrics == metrics) return
        lastAppliedMetrics = metrics

        val wide = metrics.useWideSheetLayout
        val compactH = metrics.isCompactHeight
        val hairline = metrics.hairlinePx

        attachAppearanceRowsForMode(wide)

        // Unified top quick bar (Demo & Bench): generous concentric top breathing room
        val topBarPadH = metrics.px(13f)
        deckTopBar.setPadding(
            topBarPadH,
            metrics.px(if (compactH) 8.5f else 9.5f),
            topBarPadH,
            metrics.px(if (compactH) 5.5f else 7f),
        )
        val segPad = metrics.px(2.5f)
        tabSegmentBox.setPadding(segPad, segPad, segPad, segPad)

        val tabPadH = metrics.px(if (wide) 11f else 9.5f)
        val tabMinH = metrics.px(if (compactH) 23f else 27f)
        val dotSize = metrics.px(5f)
        listOf(tabPrimaryBtn, tabOptionsBtn, tabAboutBtn).forEachIndexed { idx, h ->
            h.root.minimumHeight = tabMinH
            h.root.setPadding(tabPadH, metrics.px(if (compactH) 2.5f else 4f), tabPadH, metrics.px(if (compactH) 2.5f else 4f))
            h.labelTv.setScaledTextSize(metrics, if (compactH) 12f else 12.5f)
            h.dotView.layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginStart = metrics.px(3.5f)
            }
            h.root.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (idx > 0) marginStart = metrics.px(2f)
            }
        }

        val pillH = metrics.px(if (compactH) 27f else 31f)
        val pillPadH = metrics.px(if (wide) 10.5f else 9.5f)
        val pillGap = metrics.px(7f)
        val pillIconGap = metrics.px(4.5f)
        listOf(stageSwitchBtn, colorModeBtn).forEachIndexed { idx, h ->
            h.root.minimumHeight = pillH
            h.root.setPadding(pillPadH, metrics.px(if (compactH) 2.5f else 3f), pillPadH, metrics.px(if (compactH) 2.5f else 3f))
            h.glyph.metrics = metrics
            h.glyph.sizePt = if (compactH) 13f else 13.5f
            h.labelTv.setScaledTextSize(metrics, 12f)
            h.labelTv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = pillIconGap }
            h.root.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                pillH,
            ).apply {
                marginStart = if (idx == 0) metrics.px(6f) else pillGap
            }
        }

        topBarDivider.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
            marginStart = topBarPadH
            marginEnd = topBarPadH
        }

        // --- Compact Appearance Row Metrics ---
        val rowPadH = metrics.px(13f)
        val rowPadV = metrics.px(if (compactH) 4.5f else 6.5f)
        val actionPillH = metrics.px(if (compactH) 27f else 31f)

        // --- Bench Tools Body Metrics (2 rows in portrait; 1 ultra-slim row in wide/landscape) ---
        toolClipLabelTv.setScaledTextSize(metrics, if (compactH) 12.5f else 13f)
        toolClipLabelTv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = metrics.px(if (wide) 8f else 10f) }

        val clipGap = metrics.px(if (wide) 6f else 7f)
        listOf(toolClipNormalBtn, toolClipSensitiveBtn).forEachIndexed { idx, btn ->
            btn.setScaledTextSize(metrics, if (compactH) 11.5f else 12f)
            btn.setPadding(metrics.px(8f), metrics.px(3f), metrics.px(8f), metrics.px(3f))
            btn.layoutParams = LinearLayout.LayoutParams(0, actionPillH, 1f).apply {
                if (idx > 0) marginStart = clipGap
            }
        }

        toolRotationTitleTv.setScaledTextSize(metrics, if (compactH) 12.5f else 13.5f)
        toolRotationSubTv.setScaledTextSize(metrics, if (compactH) 10f else 11f)
        (toolRotationSubTv.layoutParams as? LinearLayout.LayoutParams)?.topMargin = metrics.px(1.5f)
        toolRotationBadgeTv.setScaledTextSize(metrics, if (compactH) 11f else 11.5f)
        toolRotationBadgeTv.setPadding(metrics.px(9f), metrics.px(if (compactH) 3.5f else 4.5f), metrics.px(9f), metrics.px(if (compactH) 3.5f else 4.5f))
        toolRotationBadgeTv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = metrics.px(8f) }

        if (wide) {
            benchToolsBody.orientation = LinearLayout.HORIZONTAL
            benchToolsBody.gravity = Gravity.CENTER_VERTICAL
            benchToolsBody.setPadding(rowPadH, metrics.px(if (compactH) 5.5f else 7.5f), rowPadH, metrics.px(if (compactH) 3f else 4.5f))
            toolClipRow.setPadding(0, 0, 0, 0)
            toolClipRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.96f)
            toolRowDivider.layoutParams = LinearLayout.LayoutParams(hairline, metrics.px(if (compactH) 22f else 26f)).apply {
                marginStart = metrics.px(10f)
                marginEnd = metrics.px(10f)
            }
            toolRotationRow.minimumHeight = actionPillH
            toolRotationRow.setPadding(metrics.px(4f), metrics.px(2f), metrics.px(2f), metrics.px(2f))
            toolRotationRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.04f)
        } else {
            benchToolsBody.orientation = LinearLayout.VERTICAL
            benchToolsBody.gravity = Gravity.NO_GRAVITY
            benchToolsBody.setPadding(0, 0, 0, metrics.px(2f))
            toolClipRow.setPadding(rowPadH, metrics.px(if (compactH) 6f else 8.5f), rowPadH, metrics.px(if (compactH) 6f else 8.5f))
            toolClipRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            toolRowDivider.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
                marginStart = rowPadH
                marginEnd = rowPadH
            }
            toolRotationRow.minimumHeight = metrics.px(if (compactH) 36f else 46f)
            toolRotationRow.setPadding(rowPadH, metrics.px(if (compactH) 5f else 8f), rowPadH, metrics.px(if (compactH) 4f else 7f))
            toolRotationRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // --- Demo About Body Metrics (2 rows in portrait; 1 ultra-slim row in wide/landscape) ---
        val aboutIconSize = metrics.px(if (compactH) 28f else if (wide) 32f else 34f)
        aboutBrandIcon.layoutParams = LinearLayout.LayoutParams(aboutIconSize, aboutIconSize).apply {
            marginEnd = metrics.px(if (wide) 9f else 10f)
        }
        aboutAppNameTv.setScaledTextSize(metrics, if (compactH) 13.5f else 15f)
        aboutVersionBadgeTv.setScaledTextSize(metrics, if (compactH) 10f else 10.5f)
        aboutVersionBadgeTv.setPadding(
            metrics.px(6f),
            metrics.px(if (compactH) 1.5f else 2f),
            metrics.px(6f),
            metrics.px(if (compactH) 1.5f else 2f),
        )
        aboutVersionBadgeTv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = metrics.px(6f) }

        aboutAuthorTv.setScaledTextSize(metrics, if (compactH) 11f else 12f)
        aboutAuthorTv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = metrics.px(if (compactH) 2f else 3f) }

        aboutLicenseBadgeTv.setScaledTextSize(metrics, if (compactH) 11f else 12f)
        aboutLicenseBadgeTv.setPadding(
            metrics.px(if (compactH) 8.5f else 10f),
            metrics.px(if (compactH) 3f else 4f),
            metrics.px(if (compactH) 8.5f else 10f),
            metrics.px(if (compactH) 3f else 4f),
        )
        aboutLicenseBadgeTv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = metrics.px(8f) }

        val aboutLinkGap = metrics.px(if (wide) 6.5f else 7.5f)
        val aboutLinkIconGap = metrics.px(5f)
        listOf(aboutGithubBtn, aboutBilibiliBtn).forEachIndexed { idx, h ->
            h.root.minimumHeight = actionPillH
            h.root.setPadding(metrics.px(9f), metrics.px(3f), metrics.px(9f), metrics.px(3f))
            h.glyph.metrics = metrics
            h.glyph.sizePt = if (compactH) 13f else 14f
            h.labelTv.setScaledTextSize(metrics, if (compactH) 11.5f else 12f)
            h.labelTv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = aboutLinkIconGap }
            h.root.layoutParams = LinearLayout.LayoutParams(0, actionPillH, 1f).apply {
                if (idx > 0) marginStart = aboutLinkGap
            }
        }

        if (wide) {
            aboutBody.orientation = LinearLayout.HORIZONTAL
            aboutBody.gravity = Gravity.CENTER_VERTICAL
            aboutBody.setPadding(rowPadH, metrics.px(if (compactH) 6.5f else 8.5f), rowPadH, metrics.px(if (compactH) 3.5f else 5f))
            aboutIdentityRow.setPadding(0, 0, 0, 0)
            aboutIdentityRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.90f)
            aboutRowDivider.layoutParams = LinearLayout.LayoutParams(hairline, metrics.px(if (compactH) 24f else 28f)).apply {
                marginStart = metrics.px(10f)
                marginEnd = metrics.px(10f)
            }
            aboutLinksRow.setPadding(0, 0, 0, 0)
            aboutLinksRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.10f)
        } else {
            aboutBody.orientation = LinearLayout.VERTICAL
            aboutBody.gravity = Gravity.NO_GRAVITY
            aboutBody.setPadding(0, 0, 0, metrics.px(2f))
            aboutIdentityRow.setPadding(rowPadH, metrics.px(if (compactH) 7f else 10f), rowPadH, metrics.px(if (compactH) 7f else 10f))
            aboutIdentityRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            aboutRowDivider.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
                marginStart = rowPadH
                marginEnd = rowPadH
            }
            aboutLinksRow.setPadding(rowPadH, metrics.px(if (compactH) 6.5f else 9f), rowPadH, metrics.px(if (compactH) 3.5f else 5f))
            aboutLinksRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        upperRowSlot.setPadding(rowPadH, rowPadV, rowPadH, rowPadV)
        lowerRowSlot.setPadding(rowPadH, rowPadV, rowPadH, if (wide) metrics.px(2f) else rowPadV)
        bottomRowSlot.setPadding(rowPadH, rowPadV, rowPadH, metrics.px(2f))

        divBetweenRows1.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
            marginStart = rowPadH
            marginEnd = rowPadH
        }
        divBetweenRows2.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
            marginStart = rowPadH
            marginEnd = rowPadH
        }
        upperVertDivider.layoutParams = LinearLayout.LayoutParams(hairline, metrics.px(if (compactH) 22f else 26f)).apply {
            marginStart = metrics.px(9f)
            marginEnd = metrics.px(9f)
        }

        listOf(charRow, cursorRow, bgRow).forEach { it.applyMetrics(metrics, compactH) }

        // Row 1 (字符) controls: stretched full-width stepper so pressing −/+ never obscures readout
        fontStepperBox.layoutParams = LinearLayout.LayoutParams(0, actionPillH, 1f)
        val stepperBtnW = metrics.px(if (compactH) 38f else 44f)
        fontMinusBtn.setScaledTextSize(metrics, if (compactH) 16f else 17f)
        fontPlusBtn.setScaledTextSize(metrics, if (compactH) 16f else 17f)
        fontValueTv.setScaledTextSize(metrics, if (compactH) 12.5f else 13f)
        fontValueTv.minWidth = metrics.px(if (compactH) 56f else 68f)
        fontValueTv.setPadding(metrics.px(6f), 0, metrics.px(6f), 0)
        fontMinusBtn.layoutParams = LinearLayout.LayoutParams(stepperBtnW, actionPillH)
        fontStepperDiv1.layoutParams = LinearLayout.LayoutParams(hairline, metrics.px(if (compactH) 14f else 15f))
        fontValueTv.layoutParams = LinearLayout.LayoutParams(0, actionPillH, 1f)
        fontStepperDiv2.layoutParams = LinearLayout.LayoutParams(hairline, metrics.px(if (compactH) 14f else 15f))
        fontPlusBtn.layoutParams = LinearLayout.LayoutParams(stepperBtnW, actionPillH)

        fontResetTv.setScaledTextSize(metrics, 11.5f)
        fontResetTv.gravity = Gravity.CENTER
        fontResetTv.setPadding(metrics.px(9f), metrics.px(3f), metrics.px(9f), metrics.px(3f))
        fontResetTv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, actionPillH).apply {
            marginStart = metrics.px(6f)
        }

        // Row 2 (光标) controls: 5 equal peer tiles (4 shapes + 隐藏)
        shapesRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        val shapeTileGap = metrics.px(if (wide) 5.5f else 4.5f)
        shapeTiles.forEachIndexed { idx, h ->
            h.glyph.metrics = metrics
            h.glyph.compact = compactH
            if (wide) {
                h.tile.orientation = LinearLayout.HORIZONTAL
                h.tile.setPadding(metrics.px(6f), metrics.px(3f), metrics.px(6f), metrics.px(3f))
                h.labelTv.setScaledTextSize(metrics, 11.5f)
                h.labelTv.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = metrics.px(3.5f) }
                h.tile.layoutParams = LinearLayout.LayoutParams(
                    0,
                    actionPillH,
                    1f,
                ).apply { if (idx > 0) marginStart = shapeTileGap }
            } else {
                h.tile.orientation = LinearLayout.VERTICAL
                h.tile.setPadding(metrics.px(2f), metrics.px(3f), metrics.px(2f), metrics.px(3f))
                h.labelTv.setScaledTextSize(metrics, 9.5f)
                h.labelTv.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = metrics.px(1f) }
                h.tile.layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { if (idx > 0) marginStart = shapeTileGap }
            }
        }

        // Row 3 (背景) controls + compact Reset pill
        patternRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        val patternGap = metrics.px(6f)
        patternTiles.forEachIndexed { idx, h ->
            h.glyph.metrics = metrics
            h.glyph.compact = compactH
            h.tile.setPadding(metrics.px(7f), metrics.px(3f), metrics.px(7f), metrics.px(3f))
            h.labelTv.setScaledTextSize(metrics, if (compactH) 11.5f else 12f)
            h.labelTv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = metrics.px(4.5f) }
            h.tile.layoutParams = LinearLayout.LayoutParams(0, actionPillH, 1f).apply {
                if (idx > 0) marginStart = patternGap
            }
        }

        resetBtn.setScaledTextSize(metrics, 11.5f)
        resetBtn.setPadding(metrics.px(if (wide) 9.5f else 8.5f), metrics.px(3f), metrics.px(if (wide) 9.5f else 8.5f), metrics.px(3f))
        resetBtn.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, actionPillH).apply {
            marginStart = metrics.px(if (wide) 7f else 6f)
        }

        // --- Advanced Options Metrics (ultra-compact in landscape/compact height) ---
        val optMinH = metrics.px(if (compactH) 31f else 46f)
        val optPadH = metrics.px(13f)
        val optPadV = metrics.px(if (compactH) 3f else 7.5f)
        val optTitlePt = if (compactH) 12.5f else 14f
        val optSubPt = if (compactH) 10f else 11f
        val optCheckPt = if (compactH) 14f else 16f

        listOf(
            Triple(twoFingerUnfocusRow, twoFingerUnfocusTitleTv, twoFingerUnfocusSubTv) to twoFingerUnfocusCheckTv,
            Triple(autoFocusRow, autoFocusTitleTv, autoFocusSubTv) to autoFocusCheckTv,
            Triple(hideStatusBarRow, hideStatusBarTitleTv, hideStatusBarSubTv) to hideStatusBarCheckTv,
            Triple(reclaimStatusBarRow, reclaimStatusBarTitleTv, reclaimStatusBarSubTv) to reclaimStatusBarCheckTv,
        ).forEach { (views, checkTv) ->
            val (row, titleTv, subTv) = views
            row.minimumHeight = optMinH
            row.setPadding(optPadH, optPadV, optPadH, optPadV)
            titleTv.setScaledTextSize(metrics, optTitlePt)
            subTv.setScaledTextSize(metrics, optSubPt)
            subTv.maxLines = if (compactH) 1 else 2
            checkTv.setScaledTextSize(metrics, optCheckPt)
            checkTv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = metrics.px(8f) }
        }

        resetFieldRow.minimumHeight = metrics.px(if (compactH) 31f else 44f)
        resetFieldRow.setPadding(optPadH, optPadV, optPadH, optPadV)
        resetFieldTitleTv.setScaledTextSize(metrics, optTitlePt)
        resetFieldSubTv.setScaledTextSize(metrics, optSubPt)
        optionsBody.setPadding(0, 0, 0, metrics.px(if (compactH) 2f else 4f))

        optionsDivLanguage.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
            marginStart = optPadH
            marginEnd = optPadH
        }
        languageRow.minimumHeight = metrics.px(if (compactH) 31f else 44f)
        languageRow.setPadding(optPadH, metrics.px(if (compactH) 3f else 6f), optPadH, metrics.px(if (compactH) 3f else 6f))
        languageTitleTv.setScaledTextSize(metrics, optTitlePt)
        languageSegmentBox.setPadding(segPad, segPad, segPad, segPad)
        val langPillPadH = metrics.px(if (wide) 10.5f else 9f)
        val langPillPadV = metrics.px(if (compactH) 2.5f else 4f)
        val langPillMinH = metrics.px(if (compactH) 23f else 27f)
        listOf(langSystemBtn, langZhBtn, langEnBtn).forEachIndexed { idx, btn ->
            btn.minimumHeight = langPillMinH
            btn.setPadding(langPillPadH, langPillPadV, langPillPadH, langPillPadV)
            btn.setScaledTextSize(metrics, if (compactH) 11.5f else 12f)
            btn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (idx > 0) marginStart = metrics.px(2f)
            }
        }

        optionsDivResetField.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
            marginStart = optPadH
            marginEnd = optPadH
        }

        if (wide) {
            optionsRow1.orientation = LinearLayout.HORIZONTAL
            optionsRow1.gravity = Gravity.CENTER_VERTICAL
            twoFingerUnfocusRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            optionsDiv1.layoutParams = LinearLayout.LayoutParams(hairline, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                topMargin = metrics.px(6f)
                bottomMargin = metrics.px(6f)
            }
            autoFocusRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

            optionsRowSplitDivider.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
                marginStart = optPadH
                marginEnd = optPadH
            }

            optionsRow2.orientation = LinearLayout.HORIZONTAL
            optionsRow2.gravity = Gravity.CENTER_VERTICAL
            hideStatusBarRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            optionsDiv2.layoutParams = LinearLayout.LayoutParams(hairline, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                topMargin = metrics.px(6f)
                bottomMargin = metrics.px(6f)
            }
            reclaimStatusBarRow.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        } else {
            optionsRow1.orientation = LinearLayout.VERTICAL
            optionsRow1.gravity = Gravity.NO_GRAVITY
            twoFingerUnfocusRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            optionsDiv1.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
                marginStart = optPadH
                marginEnd = optPadH
            }
            autoFocusRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

            optionsRowSplitDivider.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
                marginStart = optPadH
                marginEnd = optPadH
            }

            optionsRow2.orientation = LinearLayout.VERTICAL
            optionsRow2.gravity = Gravity.NO_GRAVITY
            hideStatusBarRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            optionsDiv2.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, hairline).apply {
                marginStart = optPadH
                marginEnd = optPadH
            }
            reclaimStatusBarRow.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun bindUi() {
        val tokens = DesignTokens.of(systemIsDark)
        val profile = activeProfile()
        val defaultProfile = defaultForActiveMode()
        val sheetSurface = tokens.floatingSheetSurface(underlyingBg)

        sheet.styleChrome(tokens, underlyingBg)

        listOf(
            topBarDivider,
            toolRowDivider,
            aboutRowDivider,
            upperVertDivider,
            divBetweenRows1,
            divBetweenRows2,
            optionsDiv1,
            optionsRowSplitDivider,
            optionsDiv2,
            optionsDivLanguage,
            optionsDivResetField,
        ).forEach { it.setBackgroundColor(tokens.divider) }

        val onBench = activeDeckStage == StageId.BENCH
        tabPrimaryBtn.root.contentDescription = if (onBench) strings.tabToolsDesc else strings.tabAppearanceDesc
        tabPrimaryBtn.labelTv.text = if (onBench) strings.tabTools else strings.tabAppearance
        tabOptionsBtn.root.contentDescription = strings.tabOptionsDesc
        tabOptionsBtn.labelTv.text = strings.tabOptions
        tabAboutBtn.root.contentDescription = strings.tabAboutDesc
        tabAboutBtn.labelTv.text = strings.tabAbout
        stageSwitchBtn.root.contentDescription = if (onBench) strings.stageDemoDesc else strings.stageBenchDesc
        stageSwitchBtn.labelTv.text = if (onBench) strings.stageDemo else strings.stageBench
        colorModeBtn.root.contentDescription = strings.colorModeToggleDesc

        // --- Bind Unified Top Quick Strip (Demo & Bench) ---
        UiPrimitives.applySquircleBg(
            tabSegmentBox,
            metrics,
            fillColor = tokens.surfaceElevated,
            radiusPt = RadiusTokens.PILL,
        )
        val innerTabRadius = RadiusTokens.concentric(RadiusTokens.PILL, 2.5f)
        fun bindTab(holder: TabPillHolder, selected: Boolean, dotColor: Int?) {
            UiPrimitives.applySquircleBg(
                holder.root,
                metrics,
                fillColor = if (selected) sheetSurface.fill else Color.TRANSPARENT,
                radiusPt = innerTabRadius,
                strokeColor = if (selected) tokens.borderSubtle else null,
                strokePt = 1f,
                pressOverlayColor = tokens.pressOverlay,
            )
            holder.labelTv.setTextColor(if (selected) tokens.textPrimary else tokens.textSecondary)
            holder.labelTv.typeface = if (selected) UiPrimitives.MEDIUM_BOLD_TYPEFACE else UiPrimitives.MEDIUM_TYPEFACE
            if (dotColor != null) {
                UiPrimitives.applySquircleBg(holder.dotView, metrics, dotColor, 3f)
                holder.dotView.visibility = View.VISIBLE
            } else {
                holder.dotView.visibility = View.GONE
            }
        }
        val cursorHidden = sessionState.effectiveCursorHidden()
        val isCustomField = activeDeckStage == StageId.DEMO && demoFieldId != InputCatalog.DEFAULT_FIELD_ID
        val primaryKind = primaryKindForStage()
        bindTab(tabPrimaryBtn, activeKind == primaryKind, null)
        bindTab(tabOptionsBtn, activeKind == SheetKind.OPTIONS, if (isCustomField) tokens.accent else null)
        bindTab(tabAboutBtn, activeKind == SheetKind.ABOUT, null)

        fun bindQuickPill(
            holder: QuickPillHolder,
            fill: Int,
            contentColor: Int,
            radiusPt: Float,
            enabled: Boolean = true,
            strokeColor: Int? = null,
        ) {
            holder.root.isEnabled = enabled
            holder.root.isClickable = enabled
            UiPrimitives.applySquircleBg(
                holder.root,
                metrics,
                fillColor = fill,
                radiusPt = radiusPt,
                strokeColor = strokeColor,
                strokePt = 1f,
                pressOverlayColor = if (enabled) tokens.pressOverlay else Color.TRANSPARENT,
            )
            holder.glyph.iconColor = contentColor
            holder.labelTv.setTextColor(contentColor)
        }

        bindQuickPill(
            stageSwitchBtn,
            fill = tokens.accentSoft,
            contentColor = tokens.accent,
            radiusPt = RadiusTokens.PILL,
        )

        val modeGlyph = if (systemIsDark) DeckGlyphKind.MOON else DeckGlyphKind.SUN
        colorModeBtn.glyph.kind = modeGlyph
        colorModeBtn.labelTv.text = if (systemIsDark) strings.colorModeDark else strings.colorModeLight
        bindQuickPill(
            colorModeBtn,
            fill = tokens.surfaceElevated,
            contentColor = if (switchingSystemMode) tokens.textDisabled else tokens.textPrimary,
            radiusPt = RadiusTokens.PILL,
            enabled = !switchingSystemMode,
        )

        // --- Bind Bench Tools Tab ---
        toolClipLabelTv.text = strings.toolsClipLabel
        toolClipLabelTv.setTextColor(tokens.textPrimary)
        val normalCopied = clipFeedbackKind == false
        val sensitiveCopied = clipFeedbackKind == true
        toolClipNormalBtn.contentDescription = strings.toolsClipNormalDesc
        toolClipNormalBtn.text = if (normalCopied) strings.copiedCheck else strings.toolsClipNormal
        toolClipNormalBtn.setTextColor(if (normalCopied) tokens.success else tokens.accent)
        UiPrimitives.applySquircleBg(
            toolClipNormalBtn,
            metrics,
            fillColor = if (normalCopied) tokens.successSoft else tokens.accentSoft,
            radiusPt = RadiusTokens.PILL,
            pressOverlayColor = tokens.pressOverlay,
        )
        toolClipSensitiveBtn.contentDescription = strings.toolsClipSensitiveDesc
        toolClipSensitiveBtn.text = if (sensitiveCopied) strings.copiedCheck else strings.toolsClipSensitive
        toolClipSensitiveBtn.setTextColor(if (sensitiveCopied) tokens.success else tokens.warning)
        UiPrimitives.applySquircleBg(
            toolClipSensitiveBtn,
            metrics,
            fillColor = if (sensitiveCopied) tokens.successSoft else tokens.warningSoft,
            radiusPt = RadiusTokens.PILL,
            pressOverlayColor = tokens.pressOverlay,
        )
        UiPrimitives.applySquircleBg(
            toolRotationRow,
            metrics,
            fillColor = Color.TRANSPARENT,
            radiusPt = if (metrics.useWideSheetLayout) RadiusTokens.PILL else 0f,
            pressOverlayColor = tokens.pressOverlay,
        )
        toolRotationRow.contentDescription = strings.toolsRotationDesc
        toolRotationTitleTv.text = strings.toolsRotationTitle
        toolRotationTitleTv.setTextColor(tokens.textPrimary)
        toolRotationSubTv.text = benchFocusedFieldId?.let { strings.toolsRotationSubWithFocus(it) }
            ?: strings.toolsRotationSubDefault
        toolRotationSubTv.setTextColor(tokens.textTertiary)
        toolRotationBadgeTv.text = strings.toolsRotationOpen
        toolRotationBadgeTv.setTextColor(tokens.success)
        UiPrimitives.applySquircleBg(
            toolRotationBadgeTv,
            metrics,
            fillColor = tokens.successSoft,
            radiusPt = RadiusTokens.PILL,
        )

        // --- Bind Demo About Tab ---
        aboutBrandIcon.updateStyle(metrics, tokens.borderSubtle)
        aboutAppNameTv.setTextColor(tokens.textPrimary)
        aboutVersionBadgeTv.setTextColor(tokens.accent)
        UiPrimitives.applySquircleBg(
            aboutVersionBadgeTv,
            metrics,
            fillColor = tokens.accentSoft,
            radiusPt = RadiusTokens.BADGE,
        )
        aboutAuthorTv.setTextColor(tokens.textSecondary)
        aboutLicenseBadgeTv.setTextColor(tokens.textSecondary)
        UiPrimitives.applySquircleBg(
            aboutLicenseBadgeTv,
            metrics,
            fillColor = tokens.surfaceElevated,
            radiusPt = RadiusTokens.PILL,
            strokeColor = tokens.borderSubtle,
            strokePt = 1f,
        )

        val githubCopied = aboutCopiedLinkKey == ABOUT_LINK_GITHUB
        aboutGithubBtn.root.contentDescription = strings.aboutCopyLinkDesc(strings.aboutGithubLabel)
        aboutGithubBtn.labelTv.text = if (githubCopied) strings.copiedCheck else strings.aboutGithubLabel
        bindQuickPill(
            holder = aboutGithubBtn,
            fill = if (githubCopied) tokens.successSoft else tokens.surfaceElevated,
            contentColor = if (githubCopied) tokens.success else tokens.textPrimary,
            radiusPt = RadiusTokens.PILL,
            strokeColor = if (githubCopied) null else tokens.borderSubtle,
        )

        val bilibiliCopied = aboutCopiedLinkKey == ABOUT_LINK_BILIBILI
        aboutBilibiliBtn.root.contentDescription = strings.aboutCopyLinkDesc(strings.aboutBilibiliLabel)
        aboutBilibiliBtn.labelTv.text = if (bilibiliCopied) strings.copiedCheck else strings.aboutBilibiliLabel
        bindQuickPill(
            holder = aboutBilibiliBtn,
            fill = if (bilibiliCopied) tokens.successSoft else tokens.surfaceElevated,
            contentColor = if (bilibiliCopied) tokens.success else tokens.textPrimary,
            radiusPt = RadiusTokens.PILL,
            strokeColor = if (bilibiliCopied) null else tokens.borderSubtle,
        )

        // --- Bind Compact Inline-Color Appearance Rows ---
        charRow.updateLabel(strings.rowCharLabel, strings.rowCharDotDesc)
        cursorRow.updateLabel(strings.rowCursorLabel, strings.rowCursorDotDesc)
        bgRow.updateLabel(strings.rowBgLabel, strings.rowBgDotDesc)
        syncInlineRowLabelAlignment()
        charRow.bindColors(profile.textColor, profile.textPalette, tokens, sheetSurface.fill)
        cursorRow.bindColors(profile.cursorColor, profile.cursorPalette, tokens, sheetSurface.fill)
        bgRow.bindColors(profile.backgroundColor, profile.backgroundPalette, tokens, sheetSurface.fill)

        val minPt = ThemeStyleProfile.MIN_FONT_SIZE_PT.roundToInt()
        val maxPt = ThemeStyleProfile.MAX_FONT_SIZE_PT.roundToInt()
        val curPt = profile.fontSizePt.roundToInt()
        val isDefaultSize = curPt == ThemeStyleProfile.DEFAULT_FONT_SIZE_PT.roundToInt()

        fontValueTv.text = "$curPt pt"
        fontValueTv.contentDescription = strings.fontScrubDesc
        fontValueTv.setTextColor(tokens.textPrimary)
        fontMinusBtn.contentDescription = strings.fontMinusDesc
        fontPlusBtn.contentDescription = strings.fontPlusDesc
        fontResetTv.text = strings.fontReset
        fontResetTv.isEnabled = !isDefaultSize
        fontResetTv.isClickable = !isDefaultSize
        fontResetTv.setTextColor(if (!isDefaultSize) tokens.accent else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            fontResetTv,
            metrics,
            fillColor = if (!isDefaultSize) tokens.accentSoft else tokens.surfaceElevated,
            radiusPt = RadiusTokens.PILL,
            pressOverlayColor = if (!isDefaultSize) tokens.pressOverlay else Color.TRANSPARENT,
        )

        UiPrimitives.applySquircleBg(
            fontStepperBox,
            metrics,
            tokens.surfaceElevated,
            RadiusTokens.PILL,
            strokeColor = tokens.borderStrong,
            strokePt = 1f,
        )
        fontStepperDiv1.setBackgroundColor(tokens.divider)
        fontStepperDiv2.setBackgroundColor(tokens.divider)

        val canDec = curPt > minPt
        fontMinusBtn.isEnabled = canDec
        fontMinusBtn.setTextColor(if (canDec) tokens.textPrimary else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            fontMinusBtn,
            metrics,
            Color.TRANSPARENT,
            0f,
            pressOverlayColor = if (canDec) tokens.pressOverlay else Color.TRANSPARENT,
        )
        val canInc = curPt < maxPt
        fontPlusBtn.isEnabled = canInc
        fontPlusBtn.setTextColor(if (canInc) tokens.textPrimary else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            fontPlusBtn,
            metrics,
            Color.TRANSPARENT,
            0f,
            pressOverlayColor = if (canInc) tokens.pressOverlay else Color.TRANSPARENT,
        )

        shapeTiles.forEach { h ->
            val selected = if (h.shape == null) cursorHidden else (!cursorHidden && profile.cursorShape == h.shape)
            UiPrimitives.applySquircleBg(
                h.tile,
                metrics,
                fillColor = if (selected) tokens.accentSoft else tokens.surfaceElevated,
                radiusPt = RadiusTokens.PILL,
                strokeColor = if (selected) tokens.accent else null,
                strokePt = 1.3f,
                pressOverlayColor = tokens.pressOverlay,
            )
            h.glyph.cursorColor = if (h.shape == null && !selected) tokens.textSecondary else tokens.accent
            h.glyph.textColor = if (selected) tokens.accent else tokens.textPrimary
            h.labelTv.text = if (h.shape == null) strings.cursorHide else strings.cursorShapeLabel(h.shape)
            if (h.shape == null) h.tile.contentDescription = strings.cursorHideDesc
            h.labelTv.setTextColor(if (selected) tokens.accent else tokens.textSecondary)
        }

        patternTiles.forEach { h ->
            val selected = profile.backgroundPattern == h.pattern
            UiPrimitives.applySquircleBg(
                h.tile,
                metrics,
                fillColor = if (selected) tokens.accentSoft else tokens.surfaceElevated,
                radiusPt = RadiusTokens.PILL,
                strokeColor = if (selected) tokens.accent else null,
                strokePt = 1.3f,
                pressOverlayColor = tokens.pressOverlay,
            )
            h.glyph.surfaceColor = profile.backgroundColor
            h.glyph.strokeHintColor = if (selected) tokens.accent else tokens.borderStrong
            h.labelTv.text = strings.canvasPatternLabel(h.pattern)
            h.labelTv.setTextColor(if (selected) tokens.accent else tokens.textPrimary)
        }

        val hasChanges = profile != defaultProfile || persistedProfile() != defaultProfile || cursorHidden
        resetBtn.text = strings.appearanceReset
        resetBtn.isEnabled = hasChanges
        resetBtn.isClickable = hasChanges
        resetBtn.setTextColor(if (hasChanges) tokens.danger else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            resetBtn,
            metrics,
            fillColor = if (hasChanges) tokens.dangerSoft else tokens.surfaceElevated,
            radiusPt = RadiusTokens.PILL,
            pressOverlayColor = if (hasChanges) tokens.pressOverlay else Color.TRANSPARENT,
        )

        // --- Bind Advanced Options ---
        val optPressR = if (metrics.useWideSheetLayout) RadiusTokens.PILL else 0f

        val twoFingerUnfocus = sessionState.effectiveTwoFingerSwipeUpUnfocus()
        UiPrimitives.applySquircleBg(twoFingerUnfocusRow, metrics, Color.TRANSPARENT, optPressR, pressOverlayColor = tokens.pressOverlay)
        twoFingerUnfocusTitleTv.text = strings.optTwoFingerTitle
        twoFingerUnfocusSubTv.text = strings.optTwoFingerSub
        twoFingerUnfocusTitleTv.setTextColor(if (twoFingerUnfocus) tokens.accent else tokens.textPrimary)
        twoFingerUnfocusTitleTv.typeface = if (twoFingerUnfocus) UiPrimitives.MEDIUM_TYPEFACE else Typeface.DEFAULT
        twoFingerUnfocusSubTv.setTextColor(tokens.textTertiary)
        twoFingerUnfocusCheckTv.setTextColor(tokens.accent)
        twoFingerUnfocusCheckTv.visibility = if (twoFingerUnfocus) View.VISIBLE else View.INVISIBLE

        val autoFocus = sessionState.effectiveAutoFocusOnLaunch()
        UiPrimitives.applySquircleBg(autoFocusRow, metrics, Color.TRANSPARENT, optPressR, pressOverlayColor = tokens.pressOverlay)
        autoFocusTitleTv.text = strings.optAutoFocusTitle
        autoFocusSubTv.text = strings.optAutoFocusSub
        autoFocusTitleTv.setTextColor(if (autoFocus) tokens.accent else tokens.textPrimary)
        autoFocusTitleTv.typeface = if (autoFocus) UiPrimitives.MEDIUM_TYPEFACE else Typeface.DEFAULT
        autoFocusSubTv.setTextColor(tokens.textTertiary)
        autoFocusCheckTv.setTextColor(tokens.accent)
        autoFocusCheckTv.visibility = if (autoFocus) View.VISIBLE else View.INVISIBLE

        val hideStatusBar = sessionState.effectiveStatusBarHidden()
        UiPrimitives.applySquircleBg(hideStatusBarRow, metrics, Color.TRANSPARENT, optPressR, pressOverlayColor = tokens.pressOverlay)
        hideStatusBarTitleTv.text = strings.optHideStatusTitle
        hideStatusBarSubTv.text = strings.optHideStatusSub
        hideStatusBarTitleTv.setTextColor(if (hideStatusBar) tokens.accent else tokens.textPrimary)
        hideStatusBarTitleTv.typeface = if (hideStatusBar) UiPrimitives.MEDIUM_TYPEFACE else Typeface.DEFAULT
        hideStatusBarSubTv.setTextColor(tokens.textTertiary)
        hideStatusBarCheckTv.setTextColor(tokens.accent)
        hideStatusBarCheckTv.visibility = if (hideStatusBar) View.VISIBLE else View.INVISIBLE

        val reclaimSaved = sessionState.effectiveReclaimStatusBarSpace()
        val reclaimEnabled = hideStatusBar
        val reclaimActive = reclaimEnabled && reclaimSaved
        reclaimStatusBarRow.isEnabled = reclaimEnabled
        reclaimStatusBarRow.isClickable = reclaimEnabled
        UiPrimitives.applySquircleBg(
            reclaimStatusBarRow,
            metrics,
            Color.TRANSPARENT,
            optPressR,
            pressOverlayColor = if (reclaimEnabled) tokens.pressOverlay else Color.TRANSPARENT,
        )
        reclaimStatusBarTitleTv.text = strings.optReclaimStatusTitle
        reclaimStatusBarSubTv.text = strings.optReclaimStatusSub
        reclaimStatusBarTitleTv.setTextColor(
            when {
                !reclaimEnabled -> tokens.textDisabled
                reclaimActive -> tokens.accent
                else -> tokens.textPrimary
            },
        )
        reclaimStatusBarTitleTv.typeface = if (reclaimActive) UiPrimitives.MEDIUM_TYPEFACE else Typeface.DEFAULT
        reclaimStatusBarSubTv.setTextColor(if (reclaimEnabled) tokens.textTertiary else tokens.textDisabled)
        reclaimStatusBarCheckTv.setTextColor(if (reclaimEnabled) tokens.accent else tokens.textDisabled)
        reclaimStatusBarCheckTv.visibility = if (reclaimSaved) View.VISIBLE else View.INVISIBLE

        val activeLang = sessionState.effectiveLanguage()
        languageTitleTv.text = strings.optLanguageTitle
        languageTitleTv.setTextColor(tokens.textPrimary)
        UiPrimitives.applySquircleBg(
            languageSegmentBox,
            metrics,
            fillColor = tokens.surfaceElevated,
            radiusPt = RadiusTokens.PILL,
        )
        langSystemBtn.text = strings.optLanguageSystem
        langZhBtn.text = strings.optLanguageZh
        langEnBtn.text = strings.optLanguageEn
        fun bindLangPill(btn: TextView, selected: Boolean) {
            UiPrimitives.applySquircleBg(
                btn,
                metrics,
                fillColor = if (selected) sheetSurface.fill else Color.TRANSPARENT,
                radiusPt = innerTabRadius,
                strokeColor = if (selected) tokens.borderSubtle else null,
                strokePt = 1f,
                pressOverlayColor = tokens.pressOverlay,
            )
            btn.setTextColor(if (selected) tokens.textPrimary else tokens.textSecondary)
            btn.typeface = if (selected) UiPrimitives.MEDIUM_BOLD_TYPEFACE else UiPrimitives.MEDIUM_TYPEFACE
        }
        bindLangPill(langSystemBtn, activeLang == AppLanguage.SYSTEM)
        bindLangPill(langZhBtn, activeLang == AppLanguage.ZH_CN)
        bindLangPill(langEnBtn, activeLang == AppLanguage.EN)

        resetFieldRow.visibility = if (isCustomField) View.VISIBLE else View.GONE
        optionsDivResetField.visibility = if (isCustomField) View.VISIBLE else View.GONE
        if (isCustomField) {
            UiPrimitives.applySquircleBg(resetFieldRow, metrics, Color.TRANSPARENT, optPressR, pressOverlayColor = tokens.pressOverlay)
            resetFieldTitleTv.text = strings.optResetFieldTitle
            resetFieldTitleTv.setTextColor(tokens.accent)
            resetFieldSubTv.text = strings.optResetFieldSub(demoFieldId)
            resetFieldSubTv.setTextColor(tokens.textSecondary)
        }
    }

    private fun syncInlineRowLabelAlignment() {
        val charW = charRow.measureNaturalLabelWidthPx()
        val cursorW = cursorRow.measureNaturalLabelWidthPx()
        val bgW = bgRow.measureNaturalLabelWidthPx()
        if (metrics.useWideSheetLayout) {
            val leftW = maxOf(charW, cursorW)
            charRow.setMinLabelWidthPx(leftW)
            cursorRow.setMinLabelWidthPx(leftW)
            bgRow.setMinLabelWidthPx(0)
        } else {
            val unifiedW = maxOf(charW, cursorW, bgW)
            charRow.setMinLabelWidthPx(unifiedW)
            cursorRow.setMinLabelWidthPx(unifiedW)
            bgRow.setMinLabelWidthPx(unifiedW)
        }
    }

    private fun findPaletteIndex(palette: List<Int>, currentColor: Int): Int {
        val norm = currentColor and 0xFFFFFF
        val matched = palette.indexOfFirst { (it and 0xFFFFFF) == norm }
        return if (matched >= 0) matched else 0
    }

    private fun findPaletteIndexOrNull(palette: List<Int>, currentColor: Int): Int {
        val norm = currentColor and 0xFFFFFF
        return palette.indexOfFirst { (it and 0xFFFFFF) == norm }
    }

    private fun activeProfile(): ThemeStyleProfile = sessionState.effectiveDemoProfile(systemIsDark)

    private fun persistedProfile(): ThemeStyleProfile = sessionState.persistedConfig.profileFor(systemIsDark)

    private fun defaultForActiveMode(): ThemeStyleProfile =
        if (systemIsDark) ThemeStyleProfile.defaultDark() else ThemeStyleProfile.defaultLight()

    private fun updateProfile(
        persist: Boolean,
        clearOverlayFields: Set<ProfileField> = emptySet(),
        transform: (ThemeStyleProfile) -> ThemeStyleProfile,
    ) {
        onDispatch(
            AppAction.UpdateProfile(
                isDark = systemIsDark,
                persist = persist,
                clearOverlayFields = clearOverlayFields,
                transform = transform,
            ),
        )
    }

    private fun stepFontSize(deltaPt: Int, persist: Boolean): Boolean {
        val cur = activeProfile().fontSizePt.roundToInt()
        val minPt = ThemeStyleProfile.MIN_FONT_SIZE_PT.roundToInt()
        val maxPt = ThemeStyleProfile.MAX_FONT_SIZE_PT.roundToInt()
        val next = (cur + deltaPt).coerceIn(minPt, maxPt)
        if (next == cur) return false
        updateProfile(persist = persist, clearOverlayFields = setOf(ProfileField.FONT_SIZE)) {
            it.copy(fontSizePt = next.toFloat())
        }
        return if (deltaPt > 0) next < maxPt else next > minPt
    }

    private fun cancelFontStepRepeat() {
        activeStepRunnable?.let { uiHandler.removeCallbacks(it) }
        activeStepRunnable = null
    }

    private fun cancelClipFeedback() {
        clipFeedbackRunnable?.let { uiHandler.removeCallbacks(it) }
        clipFeedbackRunnable = null
        clipFeedbackKind = null
    }

    private fun flashClipFeedback(sensitive: Boolean) {
        clipFeedbackRunnable?.let { uiHandler.removeCallbacks(it) }
        clipFeedbackKind = sensitive
        bindUi()
        val r = Runnable {
            clipFeedbackRunnable = null
            clipFeedbackKind = null
            if (isAttachedToWindow) bindUi()
        }
        clipFeedbackRunnable = r
        uiHandler.postDelayed(r, CLIP_FEEDBACK_MS)
    }

    private fun cancelAboutLinkFeedback() {
        aboutCopiedFeedbackRunnable?.let { uiHandler.removeCallbacks(it) }
        aboutCopiedFeedbackRunnable = null
        aboutCopiedLinkKey = null
    }

    private fun flashAboutLinkCopied(linkKey: String) {
        aboutCopiedFeedbackRunnable?.let { uiHandler.removeCallbacks(it) }
        aboutCopiedLinkKey = linkKey
        bindUi()
        val r = Runnable {
            aboutCopiedFeedbackRunnable = null
            aboutCopiedLinkKey = null
            if (isAttachedToWindow) bindUi()
        }
        aboutCopiedFeedbackRunnable = r
        uiHandler.postDelayed(r, CLIP_FEEDBACK_MS)
    }

    private fun attachRepeatableFontStep(button: TextView, deltaPt: Int) {
        button.setOnClickListener { stepFontSize(deltaPt, persist = true) }
        var repeatTicks = 0
        var persistedAtLimit = false

        fun finishRepeatGesture(view: View, triggerClickIfNoRepeat: Boolean) {
            val wasPressed = view.isPressed
            view.isPressed = false
            cancelFontStepRepeat()
            val didRepeat = repeatTicks > 0
            val alreadyPersisted = persistedAtLimit
            repeatTicks = 0
            persistedAtLimit = false
            if (didRepeat && !alreadyPersisted) {
                updateProfile(persist = true) { it }
            } else if (triggerClickIfNoRepeat && wasPressed && !didRepeat && view.isEnabled) {
                view.performClick()
            }
        }

        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!view.isEnabled) return@setOnTouchListener false
                    view.drawableHotspotChanged(event.x, event.y)
                    view.isPressed = true
                    cancelFontStepRepeat()
                    repeatTicks = 0
                    persistedAtLimit = false
                    val runnable = object : Runnable {
                        override fun run() {
                            if (!view.isPressed || !view.isEnabled) {
                                cancelFontStepRepeat()
                                return
                            }
                            repeatTicks++
                            // Accelerate smoothly (±1 → ±2 → ±4pt) for effortless wide-range (16–60pt) adjustment.
                            val step = when {
                                repeatTicks > ACCEL_FAST_STEP_AFTER_TICKS -> deltaPt * 4
                                repeatTicks > ACCEL_STEP_AFTER_TICKS -> deltaPt * 2
                                else -> deltaPt
                            }
                            val stepped = stepFontSize(step, persist = false)
                            if (stepped && view.isEnabled) {
                                uiHandler.postDelayed(this, STEP_REPEAT_INTERVAL_MS)
                            } else {
                                // Hitting 16pt / 60pt synchronously disables `view` inside bindUi(),
                                // so Android will NOT deliver ACTION_UP to this listener; persist now.
                                persistedAtLimit = true
                                view.isPressed = false
                                cancelFontStepRepeat()
                                updateProfile(persist = true) { it }
                            }
                        }
                    }
                    activeStepRunnable = runnable
                    uiHandler.postDelayed(runnable, STEP_REPEAT_INITIAL_DELAY_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (view.isPressed) {
                        val slop = metrics.pxF(8f)
                        val inside = event.x >= -slop && event.x <= view.width + slop &&
                            event.y >= -slop && event.y <= view.height + slop
                        if (!inside) {
                            finishRepeatGesture(view, triggerClickIfNoRepeat = false)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    finishRepeatGesture(view, triggerClickIfNoRepeat = true)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    finishRepeatGesture(view, triggerClickIfNoRepeat = false)
                    true
                }
                else -> false
            }
        }
    }

    /**
     * Enables smooth horizontal drag scrubbing directly on the `24 pt` value readout so large
     * font jumps feel effortless with zero extra UI clutter.
     */
    private fun attachHorizontalFontScrub(valueView: TextView) {
        var activePointerId = MotionEvent.INVALID_POINTER_ID
        var downRawX = 0f
        var downRawY = 0f
        var startPt = ThemeStyleProfile.DEFAULT_FONT_SIZE_PT.roundToInt()
        var scrubbing = false

        valueView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = event.getPointerId(0)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startPt = activeProfile().fontSizePt.roundToInt()
                    scrubbing = false
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        if (scrubbing) {
                            scrubbing = false
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                            updateProfile(persist = true) { it }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                        event.findPointerIndex(activePointerId)
                    } else {
                        -1
                    }
                    if (pIdx < 0) return@setOnTouchListener true
                    val curRawX = event.getX(pIdx) + (event.rawX - event.x)
                    val curRawY = event.getY(pIdx) + (event.rawY - event.y)
                    val dx = curRawX - downRawX
                    val dy = curRawY - downRawY
                    if (!scrubbing && abs(dx) > touchSlopPx() * 0.55f && abs(dx) > abs(dy) * 1.15f) {
                        scrubbing = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (scrubbing) {
                        val pxPerPt = metrics.pxF(6.5f).coerceAtLeast(8f)
                        val minPt = ThemeStyleProfile.MIN_FONT_SIZE_PT.roundToInt()
                        val maxPt = ThemeStyleProfile.MAX_FONT_SIZE_PT.roundToInt()
                        val nextPt = (startPt + (dx / pxPerPt).roundToInt()).coerceIn(minPt, maxPt)
                        if (nextPt != activeProfile().fontSizePt.roundToInt()) {
                            updateProfile(persist = false, clearOverlayFields = setOf(ProfileField.FONT_SIZE)) {
                                it.copy(fontSizePt = nextPt.toFloat())
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (scrubbing) {
                        scrubbing = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        updateProfile(persist = true) { it }
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ======================== Horizontal Tab Swipe Bridge ========================

    private fun isLocalPointInsideDescendant(
        container: View,
        descendant: View,
        localX: Float,
        localY: Float,
    ): Boolean {
        if (descendant.visibility != View.VISIBLE || descendant.width <= 0 || descendant.height <= 0) return false
        var x = 0f
        var y = 0f
        var cur: View? = descendant
        while (cur != null && cur !== container) {
            x += cur.left + cur.translationX
            y += cur.top + cur.translationY
            cur = cur.parent as? View
        }
        if (cur !== container) return false
        return localX >= x && localX <= x + descendant.width &&
            localY >= y && localY <= y + descendant.height
    }

    private fun activeExpandedColorRowView(): View? = when (expandedColorRow) {
        ColorRowKey.TEXT -> charRow
        ColorRowKey.CURSOR -> cursorRow
        ColorRowKey.BACKGROUND -> bgRow
        null -> null
    }

    private fun createSwipeDeckHost(): SwipeTabDeckLayout.Host = object : SwipeTabDeckLayout.Host {
        override fun isDeckOpen(): Boolean = isOpen()
        override fun currentMetrics(): UiMetrics = metrics
        override fun currentActiveKind(): SheetKind? = activeKind
        override fun orderedTabs(): List<SheetKind> = tabsForStage()
        override fun primaryTabKind(): SheetKind = primaryKindForStage()
        override fun normalizeTabKind(kind: SheetKind): SheetKind = normalizeKindForStage(kind)
        override fun bodyViewForTab(kind: SheetKind): View = bodyViewFor(kind)
        override fun tabStageWidthPx(): Float =
            tabContentStage.width.toFloat().coerceAtLeast(metrics.pxF(220f))

        override fun shouldBlockHorizontalSwipe(container: View, localX: Float, localY: Float): Boolean {
            if (activeKind == SheetKind.APPEARANCE) {
                if (isLocalPointInsideDescendant(container, fontValueTv, localX, localY)) return true
                val expandedView = activeExpandedColorRowView()
                if (expandedView != null && isLocalPointInsideDescendant(container, expandedView, localX, localY)) return true
            }
            return false
        }

        override fun onPrepareHorizontalSwipe(): Map<SheetKind, Float> {
            collapseAllColorStrips(animate = false)
            cancelTabTransition()
            syncVisibleBody()
            val cardW = sheet.computeCardWidthPx()
            val maxH = sheet.currentMaxViewportHeightPx()
            return tabsForStage().associateWith { measureTabTotalHeightPx(it, cardW, maxH).toFloat() }
        }

        override fun updateLiveViewportHeight(heightPx: Float) {
            sheet.updateLiveViewportHeight(heightPx)
        }

        override fun onSwipeCommitted(
            fromKind: SheetKind,
            toKind: SheetKind,
            movingForward: Boolean,
            preparedNeighbor: SheetKind?,
            stageWidthPx: Float,
        ) {
            if (preparedNeighbor != null && preparedNeighbor != toKind) {
                bodyViewFor(preparedNeighbor).apply {
                    visibility = View.GONE
                    translationX = 0f
                    alpha = 1f
                }
            }
            val curBody = bodyViewFor(fromKind)
            val nextBody = bodyViewFor(toKind)
            activeKind = toKind
            bindUi()
            if (isAttachedToWindow) {
                if (preparedNeighbor != toKind) {
                    nextBody.translationX = if (movingForward) stageWidthPx else -stageWidthPx
                    nextBody.alpha = 0f
                    nextBody.visibility = View.VISIBLE
                }
                sheet.resetToFirstDetentAndRecompute(animate = true)
                animateTabBodies(
                    outgoing = curBody,
                    incoming = nextBody,
                    outStartX = curBody.translationX,
                    outEndX = if (movingForward) -stageWidthPx else stageWidthPx,
                    outStartAlpha = curBody.alpha,
                    inStartX = nextBody.translationX,
                    inStartAlpha = nextBody.alpha,
                    hideOutgoingOnEnd = true,
                )
            } else {
                syncVisibleBody()
                sheet.resetToFirstDetentAndRecompute(animate = false)
            }
            onActiveKindChanged(toKind)
        }

        override fun onSwipeCancelled(
            curKind: SheetKind,
            preparedNeighbor: SheetKind?,
            outgoingForward: Boolean,
            stageWidthPx: Float,
        ) {
            val curBody = bodyViewFor(curKind)
            val outgoingBody = preparedNeighbor?.let { bodyViewFor(it) }
            if (isAttachedToWindow) {
                sheet.recomputeDetents(animate = true)
                animateTabBodies(
                    outgoing = outgoingBody,
                    incoming = curBody,
                    outStartX = outgoingBody?.translationX ?: 0f,
                    outEndX = if (outgoingForward) stageWidthPx else -stageWidthPx,
                    outStartAlpha = outgoingBody?.alpha ?: 0f,
                    inStartX = curBody.translationX,
                    inStartAlpha = curBody.alpha,
                    hideOutgoingOnEnd = true,
                )
            } else {
                syncVisibleBody()
                sheet.recomputeDetents(animate = false)
            }
        }
    }

    companion object {
        private const val ABOUT_LINK_GITHUB = "github"
        private const val ABOUT_LINK_BILIBILI = "bilibili"
        private const val STEP_REPEAT_INITIAL_DELAY_MS = 340L
        private const val STEP_REPEAT_INTERVAL_MS = 68L
        private const val ACCEL_STEP_AFTER_TICKS = 5
        private const val ACCEL_FAST_STEP_AFTER_TICKS = 14
        private const val CLIP_FEEDBACK_MS = 950L
    }
}
