package com.copydeep.keyslate

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.copydeep.keyslate.automation.AppearancePatchRequest
import com.copydeep.keyslate.automation.EditActionRequest
import com.copydeep.keyslate.automation.HarnessContract
import com.copydeep.keyslate.automation.HostActionRequest
import com.copydeep.keyslate.automation.HostGeometrySnapshot
import com.copydeep.keyslate.automation.HostLifecycleState
import com.copydeep.keyslate.automation.HostRegistry
import com.copydeep.keyslate.automation.HostStateEnvelope
import com.copydeep.keyslate.automation.PayloadBudget
import com.copydeep.keyslate.automation.PrepareCaseRequest
import com.copydeep.keyslate.automation.StageHost
import com.copydeep.keyslate.automation.UiActionRequest
import com.copydeep.keyslate.automation.WaitConditionSpec
import com.copydeep.keyslate.automation.WaitFastCheck
import com.copydeep.keyslate.automation.evaluateWaitFastOnEditor
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.SolidFadeHorizontalScrollView
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.feature.gesture.TwoFingerPullLayout
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.i18n.LanguageResolver
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.session.ConfigRepository
import com.copydeep.keyslate.session.StageId
import org.json.JSONObject

/**
 * Standalone recreating rotation stage deliberately omitting `orientation|screenSize` from
 * `android:configChanges`. Rotating the device destroys and recreates this Activity while
 * [HostRegistry] explicitly surfaces `RECREATING` during the transition gap.
 */
class RotationRecreateActivity : Activity(), StageHost {

    private lateinit var pullLayout: TwoFingerPullLayout
    private lateinit var focusSink: View
    private lateinit var rootLayout: LinearLayout
    private lateinit var headerRow: LinearLayout
    private lateinit var titleTv: TextView
    private lateinit var headerSpacer: View
    private lateinit var chipScroll: SolidFadeHorizontalScrollView
    private lateinit var chipRow: LinearLayout
    private lateinit var bodyContainer: LinearLayout
    private lateinit var telemetryCard: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusTv: TextView
    private lateinit var resetEventsBtn: TextView
    private lateinit var metaTv: TextView
    private lateinit var telemetryDivider: View
    private lateinit var eventsScroll: CappedHeightScrollView
    private lateinit var eventsTv: TextView
    private lateinit var editorCard: LinearLayout
    private lateinit var editorScroll: ScrollView
    private lateinit var editor: ProtocolEditText
    private lateinit var recreateBtn: TextView
    private lateinit var passwordToggleBtn: TextView
    private lateinit var clearBtn: TextView
    private lateinit var closeBtn: TextView

    private var metrics: UiMetrics = UiMetrics.compute(1080, 2400)
    private var tokens: DesignTokens = DesignTokens.of(false)
    private var languagePref: AppLanguage = AppLanguage.SYSTEM
    private var languageOverride: AppLanguage? = null
    @Volatile
    private var activeResolvedLanguage: ResolvedLanguage = ResolvedLanguage.ZH_CN
    private var strings: AppStrings = AppStrings.ZH_CN
    private var landscapeSplitMode: Boolean = false
    private var twoFingerSwipeUpUnfocusEnabled: Boolean = true
    private var twoFingerUnfocusOverride: Boolean? = null
    private var savedTriggers: List<HostTriggerRule> = emptyList()
    private var lastAutoScrolledSeq: Long = -1L
    private var currentSpec: FieldSpec = InputCatalog.defaultSpec()
    private val currentFieldId: String get() = currentSpec.id
    private var recreateCountValue: Int = 0
    private var manualRecreating: Boolean = false
    private var requestedOrientationKey: String = "unspecified"
    private var isResumedState: Boolean = false
    private var pendingShowImeOnWindowFocus: Boolean = false
    private var imeVisible: Boolean = false
    private var imeBottomInsetPx: Int = 0
    private var hideStatusBarEnabled: Boolean = false
    private var reclaimStatusBarSpaceEnabled: Boolean = false
    private var leftInsetPx = 0
    private var rawTopInsetPx = 0
    private var topInsetPx = 0
    private var rightInsetPx = 0
    private var bottomInsetPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowChromeHelper.configureDisplayCutoutMode(this)

        val config = ConfigRepository(this).loadConfig()
        hideStatusBarEnabled = config.hideStatusBar
        reclaimStatusBarSpaceEnabled = config.reclaimStatusBarSpace
        languagePref = config.language
        metrics = UiMetrics.fromContext(this, reclaimTopInset = isStatusBarSpaceReclaimed())

        val restoredNote: String?
        val restoredPasswordVisible: Boolean
        val restoredWasFocused: Boolean
        val restoredWasImeVisible: Boolean
        val restoredIcPolicy: InputConnectionPolicy
        if (savedInstanceState != null) {
            recreateCountValue = savedInstanceState.getInt(STATE_RECREATE_COUNT, 0) + 1
            requestedOrientationKey = savedInstanceState.getString(STATE_ORIENTATION_KEY, "unspecified")
            currentSpec = FieldSpec.fromBundle(savedInstanceState.getBundle(STATE_FIELD_SPEC))
                ?: InputCatalog.byId(savedInstanceState.getString(STATE_FIELD_ID))
                ?: InputCatalog.defaultSpec()
            restoredNote = savedInstanceState.getString(STATE_CALLER_NOTE)
            restoredPasswordVisible = savedInstanceState.getBoolean(STATE_PASSWORD_VISIBLE, false)
            restoredWasFocused = savedInstanceState.getBoolean(STATE_WAS_FOCUSED, false)
            restoredWasImeVisible = savedInstanceState.getBoolean(STATE_WAS_IME_VISIBLE, false)
            twoFingerUnfocusOverride = if (savedInstanceState.getBoolean(STATE_HAS_UNFOCUS_OVERRIDE, false)) {
                savedInstanceState.getBoolean(STATE_UNFOCUS_OVERRIDE, true)
            } else {
                null
            }
            languageOverride = savedInstanceState.getString(STATE_LANGUAGE_OVERRIDE)?.let(AppLanguage::tryParse)
            restoredIcPolicy = savedInstanceState.getString(STATE_IC_POLICY_JSON)
                ?.let { runCatching { InputConnectionPolicy.fromJson(JSONObject(it)) }.getOrNull() }
                ?: InputConnectionPolicy.NONE
            savedTriggers = HostTriggerRule.listFromJsonString(savedInstanceState.getString(STATE_TRIGGERS_JSON))
        } else {
            recreateCountValue = 0
            requestedOrientationKey = "unspecified"
            currentSpec = InputCatalog.byId(intent?.getStringExtra(HarnessContract.EXTRA_FIELD_ID))
                ?: InputCatalog.defaultSpec()
            restoredNote = null
            restoredPasswordVisible = false
            restoredWasFocused = false
            restoredWasImeVisible = false
            restoredIcPolicy = InputConnectionPolicy.NONE
            savedTriggers = emptyList()
        }

        val isDark = WindowChromeHelper.isSystemDarkMode(this)
        tokens = DesignTokens.of(isDark)
        val profile = config.profileFor(isDark)
        twoFingerSwipeUpUnfocusEnabled = twoFingerUnfocusOverride ?: config.twoFingerSwipeUpUnfocus
        updateResolvedLanguage()
        landscapeSplitMode = isLandscapeSplitMode(metrics)

        rootLayout = LinearLayout(this).apply {
            id = R.id.rotation_stage_root
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.surfacePage)
        }

        headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        titleTv = TextView(this).apply {
            text = strings.rotationTitle
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            setTextColor(tokens.textPrimary)
            maxLines = 1
            includeFontPadding = false
        }
        headerSpacer = View(this)

        fun headerPill(
            viewId: Int,
            label: String,
            textColor: Int,
            onClick: () -> Unit,
        ): TextView = TextView(this).apply {
            if (viewId != View.NO_ID) id = viewId
            text = label
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            setTextColor(textColor)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onClick() }
        }
        recreateBtn = headerPill(
            viewId = R.id.rotation_recreate_btn,
            label = strings.rotationRebuild,
            textColor = tokens.accent,
        ) { triggerRecreate() }
        passwordToggleBtn = headerPill(
            viewId = View.NO_ID,
            label = strings.cardShowPlain,
            textColor = tokens.accent,
        ) {
            val next = !editor.isPasswordPlainVisible()
            editor.setPasswordPlainVisible(next, rebindEditorInfo = true)
            refreshPasswordToggle()
        }.apply { visibility = View.GONE }
        clearBtn = headerPill(
            viewId = View.NO_ID,
            label = strings.rotationClear,
            textColor = tokens.textSecondary,
        ) {
            if (!editor.text.isNullOrEmpty()) {
                editor.clearInput(
                    resetEvents = true,
                    restartIme = editor.isFocused,
                    recordClearedEvent = false,
                )
                refreshTelemetry()
            }
        }
        closeBtn = headerPill(
            viewId = View.NO_ID,
            label = strings.rotationBack,
            textColor = tokens.accent,
        ) { finish() }

        chipScroll = SolidFadeHorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            solidFadeColor = tokens.surfacePage
            isFocusable = false
            isFocusableInTouchMode = false
        }
        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        PRESET_FIELD_IDS.forEach { id ->
            val chip = TextView(this).apply {
                text = strings.rotationPresetLabel(id)
                tag = id
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                isClickable = true
                isFocusable = false
                isFocusableInTouchMode = false
                setOnClickListener {
                    val preset = InputCatalog.byId(id) ?: return@setOnClickListener
                    if (currentSpec != preset || editor.callerNote != null) {
                        currentSpec = preset
                        applyCurrentSpec(restartInput = true, note = null)
                        refreshChipVisuals()
                    }
                }
            }
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        bodyContainer = LinearLayout(this).apply {
            isBaselineAligned = false
            isFocusable = false
        }

        telemetryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            isFocusable = false
        }
        val telemetryHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
        }
        statusDot = View(this).apply {
            UiPrimitives.applySquircleBg(this, metrics, tokens.textTertiary, 3f)
            isFocusable = false
        }
        statusTv = TextView(this).apply {
            id = R.id.rotation_stage_status
            typeface = Typeface.MONOSPACE
            setTextColor(tokens.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        resetEventsBtn = TextView(this).apply {
            text = strings.inspectorResetBtn
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            setTextColor(tokens.textSecondary)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            isClickable = false
            isEnabled = false
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener {
                if (!editor.hasTelemetry()) return@setOnClickListener
                editor.resetTelemetry()
                lastAutoScrolledSeq = -1L
                refreshTelemetry()
            }
        }
        telemetryHeaderRow.addView(statusDot)
        telemetryHeaderRow.addView(statusTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        telemetryHeaderRow.addView(resetEventsBtn)

        metaTv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextColor(tokens.textSecondary)
        }
        telemetryDivider = View(this).apply {
            setBackgroundColor(tokens.divider)
        }
        eventsScroll = CappedHeightScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isFocusable = false
            isFocusableInTouchMode = false
        }
        eventsTv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextColor(tokens.accent)
        }
        eventsScroll.addView(eventsTv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        telemetryCard.addView(telemetryHeaderRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        telemetryCard.addView(metaTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        telemetryCard.addView(telemetryDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.hairlinePx))
        telemetryCard.addView(eventsScroll)

        editorCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
        }
        editorScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        editor = ProtocolEditText(this, initialMetrics = metrics).apply {
            id = R.id.rotation_stage_editor
            applyVisualStyle(
                fontSizePt = editorFontSizePt(),
                textColor = tokens.textPrimary,
                hintColor = ColorMath.withAlpha(tokens.textPrimary, 95),
                shape = profile.cursorShape,
                cursorColor = profile.cursorColor,
                uiMetrics = metrics,
            )
            onTelemetryUpdated = { _, _ -> scheduleTelemetryRefresh() }
            onUnfocusRequested = { unfocusEditor() }
            setOnFocusChangeListener { _, _ ->
                updateEditorCardChrome()
                scheduleTelemetryRefresh()
            }
        }
        editorScroll.addView(editor, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        editorCard.addView(editorScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        assembleResponsiveLayout()
        applyResponsiveChromeMetrics()
        refreshChipVisuals()

        applyCurrentSpec(restartInput = false, note = restoredNote)
        if (!restoredIcPolicy.isEmpty || savedTriggers.isNotEmpty()) {
            editor.applySimulationConfig(restoredIcPolicy, savedTriggers)
        }
        if (restoredPasswordVisible && currentSpec.isPassword) {
            editor.setPasswordPlainVisible(visible = true, rebindEditorInfo = true, recordEvent = false)
        }
        refreshPasswordToggle()

        if (savedInstanceState == null) {
            intent?.getStringExtra(HarnessContract.EXTRA_TEXT)?.let { initText ->
                editor.setTextProgrammatic(initText)
            }
        }

        focusSink = View(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = false
        }
        val emptyOverlay = View(this).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
        }
        pullLayout = TwoFingerPullLayout(
            context = this,
            contentView = rootLayout,
            overlayView = emptyOverlay,
            isDeckOpen = { false },
            canStartPullDown = { false },
            canStartSwipeUpUnfocus = { twoFingerSwipeUpUnfocusEnabled },
            onPullStart = {},
            onPullUpdate = {},
            onPullFinish = { _, _, _ -> },
            onTwoFingerSwipeUpUnfocus = {
                unfocusEditor()
                HostRegistry.notifyHostMutation()
            },
            onBackdropDismiss = {},
            initialMetrics = metrics,
        ).apply {
            addView(focusSink, 0, FrameLayout.LayoutParams(1, 1))
        }

        setContentView(pullLayout)
        applySystemBars(tokens)
        chipScroll.post { scrollSelectedChipIntoView() }

        ViewCompat.setOnApplyWindowInsetsListener(pullLayout) { _, insets ->
            val barsAndCutout = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            leftInsetPx = barsAndCutout.left
            rawTopInsetPx = barsAndCutout.top
            topInsetPx = if (isStatusBarSpaceReclaimed()) 0 else rawTopInsetPx
            rightInsetPx = barsAndCutout.right
            imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime()) || ime.bottom > 0
            imeBottomInsetPx = ime.bottom
            bottomInsetPx = maxOf(ime.bottom, barsAndCutout.bottom)
            val nextMetrics = UiMetrics.fromContext(this, reclaimTopInset = isStatusBarSpaceReclaimed())
            if (nextMetrics != metrics) {
                metrics = nextMetrics
                pullLayout.updateMetrics(metrics)
                val nextSplit = isLandscapeSplitMode(metrics)
                if (nextSplit != landscapeSplitMode) {
                    landscapeSplitMode = nextSplit
                    assembleResponsiveLayout()
                }
                applyResponsiveChromeMetrics()
                refreshChipVisuals()
                refreshTelemetry()
            }
            applyRootPadding()
            HostRegistry.notifyHostMutation()
            insets
        }
        ViewCompat.requestApplyInsets(pullLayout)

        HostRegistry.attachOverlay(this)
        refreshTelemetry()

        if (savedInstanceState == null) {
            if (intent?.getBooleanExtra(HarnessContract.EXTRA_FOCUS, false) == true) {
                val showIme = intent.getBooleanExtra(HarnessContract.EXTRA_SHOW_IME, true)
                focusEditor(showIme)
            }
        } else if (restoredWasFocused) {
            focusEditor(showIme = restoredWasImeVisible)
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        InputCatalog.byId(intent.getStringExtra(HarnessContract.EXTRA_FIELD_ID))?.let { spec ->
            if (currentSpec != spec) {
                currentSpec = spec
                applyCurrentSpec(restartInput = true, note = null)
                refreshChipVisuals()
                chipScroll.post { scrollSelectedChipIntoView() }
            }
        }
        intent.getStringExtra(HarnessContract.EXTRA_TEXT)?.let { initText ->
            editor.setTextProgrammatic(initText)
        }
        if (intent.getBooleanExtra(HarnessContract.EXTRA_FOCUS, false)) {
            focusEditor(intent.getBooleanExtra(HarnessContract.EXTRA_SHOW_IME, true))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_RECREATE_COUNT, recreateCountValue)
        outState.putString(STATE_ORIENTATION_KEY, requestedOrientationKey)
        outState.putString(STATE_FIELD_ID, currentSpec.id)
        outState.putBundle(STATE_FIELD_SPEC, currentSpec.toBundle())
        outState.putString(STATE_CALLER_NOTE, editor.callerNote)
        outState.putBoolean(STATE_PASSWORD_VISIBLE, editor.isPasswordPlainVisible())
        outState.putBoolean(STATE_WAS_FOCUSED, editor.isFocused)
        outState.putBoolean(STATE_WAS_IME_VISIBLE, imeVisible || pendingShowImeOnWindowFocus)
        outState.putBoolean(STATE_HAS_UNFOCUS_OVERRIDE, twoFingerUnfocusOverride != null)
        twoFingerUnfocusOverride?.let { outState.putBoolean(STATE_UNFOCUS_OVERRIDE, it) }
        languageOverride?.let { outState.putString(STATE_LANGUAGE_OVERRIDE, it.key) }
        if (!editor.icPolicy.isEmpty) {
            outState.putString(STATE_IC_POLICY_JSON, editor.icPolicy.toJson().toString())
        }
        if (savedTriggers.isNotEmpty()) {
            outState.putString(STATE_TRIGGERS_JSON, HostTriggerRule.listToJsonString(savedTriggers))
        }
    }

    override fun onResume() {
        super.onResume()
        isResumedState = true
        val latestCfg = ConfigRepository(this).loadConfig()
        twoFingerSwipeUpUnfocusEnabled = twoFingerUnfocusOverride ?: latestCfg.twoFingerSwipeUpUnfocus
        hideStatusBarEnabled = latestCfg.hideStatusBar
        reclaimStatusBarSpaceEnabled = latestCfg.reclaimStatusBarSpace
        languagePref = latestCfg.language
        if (updateResolvedLanguage()) {
            applyLocalizedLabels()
        }
        topInsetPx = if (isStatusBarSpaceReclaimed()) 0 else rawTopInsetPx
        applySystemBars(tokens)
        applyRootPadding()
        HostRegistry.attachOverlay(this)
        refreshTelemetry()
        if (pendingShowImeOnWindowFocus) {
            pullLayout.post {
                if (hasWindowFocus() && pendingShowImeOnWindowFocus) {
                    consumePendingShowIme()
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingShowImeOnWindowFocus) {
            consumePendingShowIme()
        }
    }

    override fun onPause() {
        isResumedState = false
        HostRegistry.notifyHostMutation()
        super.onPause()
    }

    override fun onDestroy() {
        HostRegistry.detachOverlay(this, isRecreating = isChangingConfigurations || manualRecreating)
        super.onDestroy()
    }

    fun triggerRecreate() {
        manualRecreating = true
        recreate()
    }

    fun setOrientationMode(mode: String) {
        requestedOrientationKey = WindowChromeHelper.applyOrientationMode(this, mode)
        HostRegistry.notifyHostMutation()
    }

    private fun isStatusBarSpaceReclaimed(): Boolean =
        hideStatusBarEnabled && reclaimStatusBarSpaceEnabled

    private fun editorFontSizePt(): Float = if (landscapeSplitMode) 16.5f else 18f

    private fun assembleResponsiveLayout() {
        rootLayout.removeAllViews()
        headerRow.removeAllViews()
        bodyContainer.removeAllViews()

        val split = landscapeSplitMode
        headerRow.addView(titleTv)
        if (split) {
            headerRow.addView(chipScroll)
        } else {
            headerRow.addView(headerSpacer)
        }
        listOf(recreateBtn, passwordToggleBtn, clearBtn, closeBtn).forEach { btn ->
            headerRow.addView(btn)
        }

        rootLayout.addView(headerRow)
        if (!split) {
            rootLayout.addView(chipScroll)
        }

        bodyContainer.orientation = if (split) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        bodyContainer.addView(telemetryCard)
        bodyContainer.addView(editorCard)
        rootLayout.addView(bodyContainer)
    }

    private fun applyResponsiveChromeMetrics() {
        val m = metrics
        val t = tokens
        val split = landscapeSplitMode

        titleTv.setScaledTextSize(m, if (split) 14f else 15.5f)
        titleTv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        if (!split) {
            headerSpacer.layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val pillTextPt = if (split) 11.5f else 12f
        val pillPadH = m.px(if (split) 8f else 9f)
        val pillPadV = m.px(if (split) 4.5f else 5f)
        val pillGap = m.px(if (split) 5f else 6f)
        val pillRadius = if (split) RadiusTokens.PILL else RadiusTokens.INPUT_WELL
        val actionPills = listOf(recreateBtn, passwordToggleBtn, clearBtn, closeBtn)
        actionPills.forEachIndexed { idx, btn ->
            btn.setScaledTextSize(m, pillTextPt)
            btn.setPadding(pillPadH, pillPadV, pillPadH, pillPadV)
            if (btn !== clearBtn) {
                UiPrimitives.applySquircleBg(
                    view = btn,
                    metrics = m,
                    fillColor = t.accentSoft,
                    radiusPt = pillRadius,
                    pressOverlayColor = t.pressOverlay,
                )
            }
            btn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (idx > 0 || split) marginStart = pillGap
            }
        }

        chipScroll.solidFadeColor = t.surfacePage
        chipScroll.setFadingEdgeLength(m.px(if (split) 18f else 16f))
        headerRow.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        if (split) {
            chipScroll.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply {
                marginStart = m.px(8f)
                marginEnd = m.px(2f)
            }
        } else {
            chipScroll.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = m.px(8f)
            }
        }

        val chipTextPt = if (split) 11.5f else 12f
        val chipPadH = m.px(if (split) 8.5f else 10f)
        val chipPadV = m.px(if (split) 4.5f else 5f)
        val chipGap = m.px(if (split) 6f else 7f)
        for (i in 0 until chipRow.childCount) {
            val tv = chipRow.getChildAt(i) as? TextView ?: continue
            tv.setScaledTextSize(m, chipTextPt)
            tv.setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            tv.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (i > 0) marginStart = chipGap
            }
        }

        bodyContainer.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ).apply {
            topMargin = m.px(if (split) 7f else 8f)
        }

        // Telemetry card styling & responsive placement
        UiPrimitives.applySquircleBg(
            view = telemetryCard,
            metrics = m,
            fillColor = t.surfaceCard,
            radiusPt = RadiusTokens.CARD,
            strokeColor = t.borderSubtle,
            strokePt = StrokeTokens.STANDARD,
        )
        telemetryCard.setPadding(
            m.px(if (split) 11f else 12f),
            m.px(if (split) 9f else 9f),
            m.px(if (split) 11f else 12f),
            m.px(if (split) 9f else 9f),
        )
        val dotSize = m.px(6f)
        statusDot.layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
            marginEnd = m.px(6f)
        }
        UiPrimitives.applySquircleBg(
            statusDot,
            m,
            if (editor.isFocused) t.accent else t.textTertiary,
            3f,
        )
        statusTv.setScaledTextSize(m, if (split) 11.5f else 12f)
        resetEventsBtn.setScaledTextSize(m, if (split) 10.5f else 11f)
        resetEventsBtn.setPadding(m.px(7f), m.px(2.5f), m.px(7f), m.px(2.5f))
        resetEventsBtn.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = m.px(6f)
        }
        refreshClearAndResetButtons()

        metaTv.setScaledTextSize(m, if (split) 10.5f else 11.5f)
        metaTv.setLineSpacing(m.pxF(1.5f), 1f)
        metaTv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = m.px(if (split) 4f else 3f)
        }

        telemetryDivider.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            m.hairlinePx,
        ).apply {
            topMargin = m.px(if (split) 6f else 5f)
            bottomMargin = m.px(if (split) 5f else 4f)
        }

        eventsTv.setScaledTextSize(m, if (split) 10.5f else 11f)
        eventsTv.setLineSpacing(m.pxF(2f), 1f)
        eventsScroll.maxHeightPx = if (split) 0 else m.px(96f)
        eventsScroll.layoutParams = if (split) {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Editor card styling & responsive placement
        updateEditorCardChrome()
        editorCard.setPadding(
            m.px(if (split) 12f else 14f),
            m.px(if (split) 10f else 12f),
            m.px(if (split) 12f else 14f),
            m.px(if (split) 10f else 12f),
        )
        editor.applyVisualStyle(
            fontSizePt = editorFontSizePt(),
            textColor = t.textPrimary,
            hintColor = ColorMath.withAlpha(t.textPrimary, 95),
            shape = editor.cursorShape,
            cursorColor = editor.cursorColor,
            uiMetrics = m,
        )

        if (split) {
            telemetryCard.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                SPLIT_TELEMETRY_WEIGHT,
            )
            editorCard.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                SPLIT_EDITOR_WEIGHT,
            ).apply {
                marginStart = m.px(8f)
            }
        } else {
            telemetryCard.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            editorCard.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                topMargin = m.px(10f)
            }
        }
    }

    private fun applyRootPadding() {
        val (padLeft, padRight) = computeHorizontalPaddingsPx(leftInsetPx, rightInsetPx, metrics)
        val topPad = topInsetPx + metrics.px(if (landscapeSplitMode) 6f else 10f)
        val bottomPad = bottomInsetPx + metrics.px(if (landscapeSplitMode) 8f else 12f)
        rootLayout.setPadding(padLeft, topPad, padRight, bottomPad)
    }

    private fun scrollSelectedChipIntoView() {
        for (i in 0 until chipRow.childCount) {
            val child = chipRow.getChildAt(i)
            if (child.tag == currentFieldId) {
                val targetX = (child.left - (chipScroll.width - child.width) / 2).coerceAtLeast(0)
                chipScroll.scrollTo(targetX, 0)
                break
            }
        }
    }

    private fun effectiveLanguage(): AppLanguage = languageOverride ?: languagePref

    private fun updateResolvedLanguage(): Boolean {
        val next = LanguageResolver.resolve(this, effectiveLanguage())
        val changed = next != activeResolvedLanguage
        activeResolvedLanguage = next
        strings = AppStrings.of(next)
        return changed
    }

    private fun applyLocalizedLabels() {
        titleTv.text = strings.rotationTitle
        recreateBtn.text = strings.rotationRebuild
        clearBtn.text = strings.rotationClear
        closeBtn.text = strings.rotationBack
        resetEventsBtn.text = strings.inspectorResetBtn
        for (i in 0 until chipRow.childCount) {
            val tv = chipRow.getChildAt(i) as? TextView ?: continue
            val fid = tv.tag as? String ?: continue
            tv.text = strings.rotationPresetLabel(fid)
        }
        editor.updateLocalizedHint(strings.fieldHint(currentSpec))
        refreshPasswordToggle()
        refreshTelemetry()
    }

    private fun refreshPasswordToggle() {
        passwordToggleBtn.visibility = if (currentSpec.isPassword) View.VISIBLE else View.GONE
        if (currentSpec.isPassword) {
            passwordToggleBtn.text = if (editor.isPasswordPlainVisible()) strings.cardHideMask else strings.cardShowPlain
        }
    }

    private fun applyCurrentSpec(restartInput: Boolean, note: String? = editor.callerNote) {
        val spec = currentSpec
        editor.applyFieldSpec(
            spec = spec,
            multiLineMinLines = if (spec.multiLine) (if (landscapeSplitMode) 2 else 4) else null,
            multiLineMaxLines = if (spec.multiLine) Int.MAX_VALUE else null,
            restartInput = restartInput,
            note = note,
        )
        editor.updateLocalizedHint(strings.fieldHint(spec))
        refreshPasswordToggle()
        refreshTelemetry()
    }

    private fun refreshChipVisuals() {
        val radiusPt = if (landscapeSplitMode) RadiusTokens.PILL else RadiusTokens.BUTTON
        for (i in 0 until chipRow.childCount) {
            val tv = chipRow.getChildAt(i) as? TextView ?: continue
            val selected = tv.tag == currentFieldId
            UiPrimitives.applySquircleBg(
                view = tv,
                metrics = metrics,
                fillColor = if (selected) tokens.accent else tokens.surfaceCard,
                radiusPt = radiusPt,
                strokeColor = if (selected) null else tokens.borderSubtle,
                strokePt = 1f,
                pressOverlayColor = if (selected) tokens.accentPressed else tokens.pressOverlay,
            )
            tv.setTextColor(if (selected) tokens.textOnAccent else tokens.textPrimary)
        }
    }

    private fun updateEditorCardChrome() {
        val focused = editor.isFocused
        val wellBg = if (focused) tokens.surfaceRecessedFocused else tokens.surfaceRecessed
        UiPrimitives.applySquircleBg(
            view = editorCard,
            metrics = metrics,
            fillColor = wellBg,
            radiusPt = RadiusTokens.CARD,
            strokeColor = if (focused) tokens.accent else tokens.borderSubtle,
            strokePt = if (focused) StrokeTokens.ACTIVE else StrokeTokens.STANDARD,
        )
        editor.setFadingEdgeSolidColor(wellBg)
        editor.applyAdaptiveScrollbar(wellBg)
    }

    private fun refreshClearAndResetButtons() {
        val m = metrics
        val t = tokens
        val split = landscapeSplitMode
        val pillRadius = if (split) RadiusTokens.PILL else RadiusTokens.INPUT_WELL

        val hasText = !editor.text.isNullOrEmpty()
        clearBtn.isEnabled = hasText
        clearBtn.isClickable = hasText
        clearBtn.setTextColor(if (hasText) t.textPrimary else t.textDisabled)
        UiPrimitives.applySquircleBg(
            view = clearBtn,
            metrics = m,
            fillColor = if (hasText) t.surfacePill else t.surfacePillDisabled,
            radiusPt = pillRadius,
            strokeColor = if (hasText) t.borderSubtle else null,
            strokePt = StrokeTokens.SUBTLE,
            pressOverlayColor = if (hasText) t.pressOverlay else Color.TRANSPARENT,
        )

        val hasEvents = editor.hasTelemetry()
        resetEventsBtn.visibility = View.VISIBLE
        resetEventsBtn.isEnabled = hasEvents
        resetEventsBtn.isClickable = hasEvents
        resetEventsBtn.setTextColor(if (hasEvents) t.textSecondary else t.textDisabled)
        UiPrimitives.applySquircleBg(
            view = resetEventsBtn,
            metrics = m,
            fillColor = if (hasEvents) t.surfacePill else t.surfacePillDisabled,
            radiusPt = RadiusTokens.SMALL_PILL,
            pressOverlayColor = if (hasEvents) t.pressOverlay else Color.TRANSPARENT,
        )
    }

    private var telemetryRefreshScheduled: Boolean = false
    private val telemetryRefreshRunnable = Runnable {
        telemetryRefreshScheduled = false
        if (!isDestroyed && !isFinishing) {
            refreshTelemetry()
        }
    }

    private fun scheduleTelemetryRefresh() {
        if (!telemetryRefreshScheduled) {
            telemetryRefreshScheduled = true
            editor.postOnAnimation(telemetryRefreshRunnable)
        }
    }

    private fun refreshTelemetry() {
        val maxEvents = if (landscapeSplitMode) MAX_EVENTS_LANDSCAPE else MAX_EVENTS_PORTRAIT
        val snap = editor.readInspectorSummary(maxEvents = maxEvents)
        val orient = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            strings.rotationOrientLandscape
        } else {
            strings.rotationOrientPortrait
        }
        UiPrimitives.applySquircleBg(statusDot, metrics, if (editor.isFocused) tokens.accent else tokens.textTertiary, 3f)
        refreshClearAndResetButtons()

        val inputHex = snap.effectiveInputTypeHex(strings.notConnected)
        val statusStr = strings.rotationStatus(
            recreateCount = recreateCountValue,
            orient = orient,
            icCount = snap.inputConnectionCount,
            fieldId = snap.fieldId,
            inputTypeHex = inputHex,
            splitMode = landscapeSplitMode,
        )
        if (statusTv.text != statusStr) statusTv.text = statusStr
        val metaStr = strings.rotationMeta(
            inputTypeHex = inputHex,
            summary = snap.decodedEditorInfo.compactSummary(),
            viewIdHex = Integer.toHexString(editor.id),
            textLength = snap.textLength,
            selStart = snap.selectionStart,
            selEnd = snap.selectionEnd,
            hasComposing = snap.hasComposing,
            compStart = snap.composingStart,
            compEnd = snap.composingEnd,
            compText = snap.composingText,
            contextReads = snap.metrics.contextReadCount,
            splitMode = landscapeSplitMode,
        )
        if (metaTv.text != metaStr) metaTv.text = metaStr
        if (snap.events.isEmpty()) {
            lastAutoScrolledSeq = -1L
            eventsTv.setTextColor(tokens.textTertiary)
            val emptyStr = strings.rotationEventsEmpty(landscapeSplitMode)
            if (eventsTv.text != emptyStr) eventsTv.text = emptyStr
        } else {
            eventsTv.setTextColor(tokens.accent)
            val eventsStr = snap.events.joinToString("\n") { "#${it.seq} ${it.type} · ${it.detail}" }
            if (eventsTv.text != eventsStr) eventsTv.text = eventsStr
            val latestSeq = snap.events.last().seq
            if (landscapeSplitMode && latestSeq != lastAutoScrolledSeq) {
                lastAutoScrolledSeq = latestSeq
                eventsScroll.post {
                    val targetY = (eventsTv.bottom - eventsScroll.height).coerceAtLeast(0)
                    eventsScroll.scrollTo(0, targetY)
                }
            }
        }
    }

    private fun focusEditor(showIme: Boolean) {
        editor.requestFocus()
        if (showIme) {
            if (hasWindowFocus()) {
                pendingShowImeOnWindowFocus = false
                showImeForEditor()
            } else {
                pendingShowImeOnWindowFocus = true
            }
        } else {
            pendingShowImeOnWindowFocus = false
        }
    }

    private fun consumePendingShowIme() {
        pendingShowImeOnWindowFocus = false
        if (editor.isFocused) {
            showImeForEditor()
        }
    }

    private fun showImeForEditor() {
        editor.post {
            if (isDestroyed || isFinishing || !editor.isFocused || !hasWindowFocus()) return@post
            WindowCompat.getInsetsController(window, editor).show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun unfocusEditor() {
        pendingShowImeOnWindowFocus = false
        focusSink.requestFocus()
        editor.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(pullLayout.windowToken ?: editor.windowToken, 0)
        refreshTelemetry()
    }

    private fun applySystemBars(tokens: DesignTokens) {
        WindowChromeHelper.applyEdgeToEdgeSystemBars(this, tokens.surfacePage)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hideStatusBarEnabled) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            @Suppress("DEPRECATION")
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun isSystemDarkMode(): Boolean = WindowChromeHelper.isSystemDarkMode(this)

    private fun currentRotationDegrees(): Int = WindowChromeHelper.currentRotationDegrees(this)

    // ======================== StageHost Implementation ========================

    override val hostStageId: StageId get() = StageId.ROTATION_RECREATE
    override val isResumedHost: Boolean get() = isResumedState
    override val isFinishingOrDestroyed: Boolean get() = isFinishing || isDestroyed
    override val recreateCount: Int get() = recreateCountValue
    override val currentResolvedLanguage: ResolvedLanguage get() = activeResolvedLanguage

    override fun activeTelemetryStore(fieldId: String?, slot: String?): TelemetryStore = editor.telemetry

    override fun evaluateWaitFast(spec: WaitConditionSpec): WaitFastCheck {
        val matched = evaluateWaitFastOnEditor(
            hostStage = StageId.ROTATION_RECREATE,
            recreateCount = recreateCountValue,
            imeVisible = imeVisible,
            editor = editor,
            spec = spec,
        )
        return WaitFastCheck(matched = matched, telemetryStore = editor.telemetry)
    }

    override fun captureStateEnvelope(
        context: Context,
        fieldId: String?,
        budget: PayloadBudget,
        slot: String?,
    ): HostStateEnvelope {
        val isDark = isSystemDarkMode()
        val tokens = DesignTokens.of(isDark)
        val snap = editor.snapshotState(
            sinceSeq = budget.sinceSeq,
            maxEvents = budget.maxEvents,
            resolvedLanguage = activeResolvedLanguage,
        )
        val currentIme = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()
        val geometry = HostGeometrySnapshot(
            screenWidthPx = metrics.displayWidthPx,
            screenHeightPx = metrics.displayHeightPx,
            usableWidthPx = metrics.usableWidthPx,
            usableHeightPx = metrics.usableHeightPx,
            rotationDegrees = currentRotationDegrees(),
            densityDpi = metrics.systemDensityDpi,
            fontScale = metrics.systemFontScale,
            effectiveScale = metrics.scale,
            imeVisible = imeVisible,
            imeBottomInsetPx = imeBottomInsetPx,
            editorBoundsPx = editor.computeScreenBounds(),
            cursorScreenRectPx = editor.computeCursorScreenRect(),
            canvasVisibleRectPx = null,
            currentIme = currentIme,
        )
        val appearanceJson = JSONObject().apply {
            put("isSystemDark", isDark)
            put("backgroundHex", ColorMath.toHex(tokens.surfacePage))
            put("textColorHex", ColorMath.toHex(tokens.textPrimary))
            put("fontSize", editorFontSizePt().toDouble())
            put("cursorShape", editor.cursorShape.key)
            put("twoFingerSwipeUpUnfocus", twoFingerSwipeUpUnfocusEnabled)
            put("hideStatusBar", hideStatusBarEnabled)
            put("reclaimStatusBarSpace", reclaimStatusBarSpaceEnabled)
            put("language", effectiveLanguage().key)
            put("resolvedLanguage", activeResolvedLanguage.key)
        }
        return HostStateEnvelope(
            hostState = HostLifecycleState.ATTACHED,
            isResumed = isResumedState,
            activeStage = StageId.ROTATION_RECREATE,
            deckOpen = false,
            deckTab = null,
            requestedOrientation = requestedOrientationKey,
            recreateCount = recreateCountValue,
            lastEventFieldId = currentFieldId,
            geometry = geometry,
            appearanceJson = appearanceJson,
            editor = snap,
        )
    }

    override fun applyPrepareCase(request: PrepareCaseRequest) {
        if (request.stage != null && request.stage != StageId.ROTATION_RECREATE) {
            finish()
            return
        }
        request.appearance?.let(::applyAppearancePatch)
        val spec = request.spec
        if (spec != null) {
            currentSpec = spec
            editor.applyFieldSpec(
                spec = spec,
                multiLineMinLines = if (spec.multiLine) (if (landscapeSplitMode) 2 else 4) else null,
                restartInput = true,
                note = request.note,
            )
            editor.updateLocalizedHint(strings.fieldHint(spec))
            refreshChipVisuals()
            chipScroll.post { scrollSelectedChipIntoView() }
            refreshPasswordToggle()
        } else if (request.note != null) {
            editor.callerNote = request.note
        }
        if (request.clear) {
            editor.clearInput(resetEvents = request.resetEvents, restartIme = false)
        } else if (request.resetEvents) {
            editor.resetTelemetry()
        }
        val nextPolicy = request.icPolicy ?: InputConnectionPolicy.NONE
        val nextTriggers = request.triggers.orEmpty()
        savedTriggers = nextTriggers
        editor.applySimulationConfig(policy = nextPolicy, triggers = nextTriggers)
        if (request.useSample) {
            editor.fillSampleText(resetEvents = false)
        } else if (request.text != null) {
            editor.setTextProgrammatic(request.text, request.selectionStart, request.selectionEnd)
        }
        if (request.focus) focusEditor(request.showIme) else unfocusEditor()
        refreshTelemetry()
    }

    override fun applyEditAction(request: EditActionRequest) {
        when (request.action) {
            "set_text" -> editor.setTextProgrammatic(
                newText = request.text.orEmpty(),
                selectionStart = request.selectionStart,
                selectionEnd = request.selectionEnd,
                resetEvents = request.resetEvents,
            )
            "insert_text" -> editor.insertTextExternal(
                offset = request.offset ?: request.start,
                insertion = request.text.orEmpty(),
                recordTextChange = true,
            )
            "delete_range" -> editor.deleteRangeExternal(
                start = request.start ?: 0,
                end = request.end ?: editor.length(),
                recordTextChange = true,
            )
            "clear" -> {
                editor.clearInput(resetEvents = request.resetEvents, restartIme = request.restartIme)
                if (request.keepFocus) editor.requestFocus() else unfocusEditor()
            }
            "set_selection" -> {
                val len = editor.length()
                val s = request.selectionStart ?: len
                val e = request.selectionEnd ?: s
                editor.setSelectionSafe(s, e)
            }
            "reset_events" -> editor.resetTelemetry()
            "focus" -> focusEditor(request.showIme)
            "unfocus" -> unfocusEditor()
        }
    }

    override fun applyHostAction(request: HostActionRequest) {
        when (request.action) {
            "toggle_password" -> {
                val target = request.visible ?: !editor.isPasswordPlainVisible()
                editor.setPasswordPlainVisible(target, rebindEditorInfo = true)
                refreshPasswordToggle()
            }
            "restart_input" -> editor.restartImeSession(recordEvent = true)
            "fill_sample" -> editor.fillSampleText(resetEvents = false)
            "select_all" -> editor.selectAll()
            "cancel_composing" -> editor.cancelComposingExternal(recordEvent = true)
            "finish_composing" -> editor.finishComposingExternal(recordEvent = true)
            "replace_text" -> editor.replaceTextExternal(request.start, request.end, request.text.orEmpty(), recordTextChange = true)
            "recreate" -> triggerRecreate()
            "set_orientation" -> request.orientation?.let(::setOrientationMode)
            "close_rotation" -> finish()
            "launch_stage" -> {
                if (request.stage != null && request.stage != StageId.ROTATION_RECREATE) {
                    finish()
                }
            }
        }
    }

    override fun applyUiAction(request: UiActionRequest) {
        if (request.action == "back") {
            finish()
        }
    }

    override fun applyAppearancePatch(request: AppearancePatchRequest) {
        if (request.clearOverrides) {
            twoFingerUnfocusOverride = null
            languageOverride = null
            val cfg = ConfigRepository(this).loadConfig()
            twoFingerSwipeUpUnfocusEnabled = cfg.twoFingerSwipeUpUnfocus
            hideStatusBarEnabled = cfg.hideStatusBar
            reclaimStatusBarSpaceEnabled = cfg.reclaimStatusBarSpace
            languagePref = cfg.language
        }
        if (request.twoFingerSwipeUpUnfocus != null) {
            twoFingerUnfocusOverride = request.twoFingerSwipeUpUnfocus
            twoFingerSwipeUpUnfocusEnabled = request.twoFingerSwipeUpUnfocus
        }
        if (request.hideStatusBar != null) {
            hideStatusBarEnabled = request.hideStatusBar
        }
        if (request.reclaimStatusBarSpace != null) {
            reclaimStatusBarSpaceEnabled = request.reclaimStatusBarSpace
        }
        if (request.language != null) {
            if (request.persist) {
                val repo = ConfigRepository(this)
                val updated = repo.loadConfig().copy(language = request.language)
                repo.saveConfig(updated)
                languagePref = request.language
                languageOverride = null
            } else {
                languageOverride = request.language
            }
        }
        if (updateResolvedLanguage()) {
            applyLocalizedLabels()
        }
        topInsetPx = if (isStatusBarSpaceReclaimed()) 0 else rawTopInsetPx
        applySystemBars(tokens)
        applyRootPadding()
    }

    override fun applyResetSession() {
        finish()
    }

    private class CappedHeightScrollView(context: Context) : ScrollView(context) {
        var maxHeightPx: Int = 0
            set(value) {
                if (field != value) {
                    field = value
                    requestLayout()
                }
            }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val cap = maxHeightPx
            val effectiveSpec = if (cap > 0 && MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) {
                val maxH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST) {
                    minOf(MeasureSpec.getSize(heightMeasureSpec), cap)
                } else {
                    cap
                }
                MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
            } else {
                heightMeasureSpec
            }
            super.onMeasure(widthMeasureSpec, effectiveSpec)
        }
    }

    companion object {
        private const val HORIZONTAL_BASE_PADDING_PT = 14f
        private const val SPLIT_EDITOR_WEIGHT = 0.58f
        private const val SPLIT_TELEMETRY_WEIGHT = 0.42f
        private const val MAX_EVENTS_PORTRAIT = 4
        private const val MAX_EVENTS_LANDSCAPE = 10
        private const val STATE_RECREATE_COUNT = "recreate_count"

        /**
         * Whether [RotationRecreateActivity] uses its compact single-row top bar + side-by-side
         * editor/telemetry split layout (wide landscape phones, tablets, unfolded foldables).
         */
        internal fun isLandscapeSplitMode(metrics: UiMetrics): Boolean =
            metrics.isLandscape && metrics.useWideSheetLayout

        /**
         * Computes left/right root paddings for [RotationRecreateActivity].
         * In wide landscape layouts, mirrors the larger display cutout / side-bar inset onto both
         * horizontal edges so content stays visually centered and symmetric with the camera cutout.
         */
        internal fun computeHorizontalPaddingsPx(
            leftInsetPx: Int,
            rightInsetPx: Int,
            metrics: UiMetrics,
        ): Pair<Int, Int> {
            val safeLeft = leftInsetPx.coerceAtLeast(0)
            val safeRight = rightInsetPx.coerceAtLeast(0)
            val basePad = metrics.px(HORIZONTAL_BASE_PADDING_PT)
            return if (isLandscapeSplitMode(metrics)) {
                val symSideInset = maxOf(safeLeft, safeRight)
                val pad = symSideInset + basePad
                pad to pad
            } else {
                (safeLeft + basePad) to (safeRight + basePad)
            }
        }
        private const val STATE_ORIENTATION_KEY = "orientation_key"
        private const val STATE_FIELD_ID = "field_id"
        private const val STATE_FIELD_SPEC = "field_spec"
        private const val STATE_CALLER_NOTE = "caller_note"
        private const val STATE_PASSWORD_VISIBLE = "password_visible"
        private const val STATE_WAS_FOCUSED = "was_focused"
        private const val STATE_WAS_IME_VISIBLE = "was_ime_visible"
        private const val STATE_HAS_UNFOCUS_OVERRIDE = "has_unfocus_override"
        private const val STATE_UNFOCUS_OVERRIDE = "unfocus_override"
        private const val STATE_LANGUAGE_OVERRIDE = "language_override"
        private const val STATE_IC_POLICY_JSON = "ic_policy_json"
        private const val STATE_TRIGGERS_JSON = "triggers_json"

        private val PRESET_FIELD_IDS = listOf(
            InputCatalog.DEFAULT_FIELD_ID,
            "text_email",
            "text_visible_password",
            "text_password",
            "number_plain",
            "action_send_multiline",
            "edge_classless_multiline_send",
            "behavior_webview_empty_composing",
        )
    }
}
