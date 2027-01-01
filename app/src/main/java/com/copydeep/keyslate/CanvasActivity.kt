package com.copydeep.keyslate

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.view.OneShotPreDrawListener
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
import com.copydeep.keyslate.design.AdbNightModeGuideModal
import com.copydeep.keyslate.design.ConfirmModal
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.ModalHost
import com.copydeep.keyslate.design.MotionSpec
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.feature.appearance.AppearanceSheetView
import com.copydeep.keyslate.feature.appearance.ColorPickerModal
import com.copydeep.keyslate.feature.bench.TypeBenchView
import com.copydeep.keyslate.feature.gesture.TwoFingerPullLayout
import com.copydeep.keyslate.feature.stage.DemoStageView
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.i18n.LanguageResolver
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.session.AppAction
import com.copydeep.keyslate.session.ConfigRepository
import com.copydeep.keyslate.session.CustomFieldGroup
import com.copydeep.keyslate.session.SessionStore
import com.copydeep.keyslate.session.SheetKind
import com.copydeep.keyslate.session.StageId
import com.copydeep.keyslate.session.SystemNightModeController
import kotlin.math.abs

class CanvasActivity : Activity(), StageHost {

    private lateinit var store: SessionStore
    private val modalHost = ModalHost()

    private lateinit var pullLayout: TwoFingerPullLayout
    private lateinit var stageHostView: FrameLayout
    private lateinit var controlDeck: AppearanceSheetView
    private lateinit var demoStage: DemoStageView
    private lateinit var benchView: TypeBenchView

    private var metrics: UiMetrics = UiMetrics.compute(1080, 2400)
    @Volatile
    private var activeResolvedLanguage: ResolvedLanguage = ResolvedLanguage.ZH_CN
    private var strings: AppStrings = AppStrings.ZH_CN
    private var isResumedState: Boolean = false
    private var switchingSystemMode: Boolean = false
    private var lastNightModeMask: Int = Configuration.UI_MODE_NIGHT_UNDEFINED
    private var pendingNightModeSwitchRunnable: Runnable? = null
    private var pendingAutoFocusOnLaunch: Boolean = false
    private var requestedOrientationKey: String = "unspecified"

    private var leftInsetPx = 0
    private var visibleTopInsetPx = 0
    private var rawTopInsetPx = 0
    private var topInsetPx = 0
    private var rightInsetPx = 0
    private var bottomInsetPx = 0
    private var imeVisible = false
    private var imeBottomInsetPx = 0
    private var lastAppliedStatusBarHidden: Boolean? = null
    private var statusBarShowRetries: Int = 0
    private val postConfigSyncRunnable = Runnable {
        if (isDestroyed || isFinishing) return@Runnable
        val nextMetrics = UiMetrics.fromContext(this, reclaimTopInset = store.state.isStatusBarSpaceReclaimed())
        if (nextMetrics != metrics) {
            metrics = nextMetrics
            pullLayout.updateMetrics(metrics)
            lastAppliedStatusBarHidden = null
            refreshAllUi()
        } else {
            lastAppliedStatusBarHidden = null
            applySystemBars()
        }
    }

    private var overlayBackCallback: Any? = null
    private var pageAnimator: ValueAnimator? = null
    private var pagePreDrawListener: OneShotPreDrawListener? = null
    private var pageTransitionActive: Boolean = false
    private var pageProgress: Float = 0f
    private var pageToken: Int = 0

    private val storeListener = SessionStore.Listener {
        refreshAllUi()
        HostRegistry.notifyHostMutation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        configureDisplayCutoutMode()

        store = SessionStore(ConfigRepository(this))
        store.addListener(storeListener)
        lastNightModeMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        strings = resolveStrings()
        metrics = UiMetrics.fromContext(this, reclaimTopInset = store.state.isStatusBarSpaceReclaimed())

        buildHierarchy()
        setContentView(pullLayout)
        HostRegistry.attachPrimary(this)

        if (savedInstanceState != null) {
            restoreSavedState(savedInstanceState)
        } else {
            applyLaunchIntent(intent)
        }
        refreshAllUi()

        if (savedInstanceState == null && shouldAutoFocusOnColdLaunch(intent)) {
            pendingAutoFocusOnLaunch = true
            demoStage.focusEditor(showKeyboard = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_STAGE, store.state.activeStage.key)
        outState.putBoolean(STATE_USER_CURSOR_HIDDEN, store.state.userCursorHidden)
        outState.putString(STATE_ORIENTATION_KEY, requestedOrientationKey)
        outState.putString(STATE_BENCH_FILTER, benchView.getActiveFilterKey())
        outState.putString(STATE_DEMO_FIELD_ID, demoStage.editor.currentSpec.id)
        outState.putBundle(STATE_DEMO_FIELD_SPEC, demoStage.editor.currentSpec.toBundle())
        outState.putString(STATE_DEMO_CALLER_NOTE, demoStage.editor.callerNote)
        outState.putBoolean(STATE_DEMO_PASSWORD_VISIBLE, demoStage.editor.isPasswordPlainVisible())
        outState.putString(STATE_DEMO_TEXT, demoStage.editor.text?.toString().orEmpty())
        outState.putInt(STATE_DEMO_SEL_START, demoStage.editor.selectionStart)
        outState.putInt(STATE_DEMO_SEL_END, demoStage.editor.selectionEnd)
        outState.putBoolean(STATE_DUAL_SLOT_ACTIVE, demoStage.isDualSlotActive())
        outState.putString(STATE_ACTIVE_SLOT, demoStage.activeSlotName())
        if (demoStage.isDualSlotActive()) {
            outState.putString(STATE_SEC_FIELD_ID, demoStage.secondaryEditor.currentSpec.id)
            outState.putBundle(STATE_SEC_FIELD_SPEC, demoStage.secondaryEditor.currentSpec.toBundle())
            outState.putString(STATE_SEC_CALLER_NOTE, demoStage.secondaryEditor.callerNote)
            outState.putBoolean(STATE_SEC_PASSWORD_VISIBLE, demoStage.secondaryEditor.isPasswordPlainVisible())
            outState.putString(STATE_SEC_TEXT, demoStage.secondaryEditor.text?.toString().orEmpty())
            outState.putInt(STATE_SEC_SEL_START, demoStage.secondaryEditor.selectionStart)
            outState.putInt(STATE_SEC_SEL_END, demoStage.secondaryEditor.selectionEnd)
        }
    }

    private fun restoreSavedState(state: Bundle) {
        val stage = StageId.tryParse(state.getString(STATE_STAGE)) ?: StageId.DEMO
        if (state.getBoolean(STATE_USER_CURSOR_HIDDEN, false)) {
            store.dispatch(AppAction.SetUserCursorHidden(true))
        }
        val restoredOrient = state.getString(STATE_ORIENTATION_KEY)
        if (!restoredOrient.isNullOrBlank() && restoredOrient != "unspecified") {
            setOrientationMode(restoredOrient)
        }
        val restoredSpec = FieldSpec.fromBundle(state.getBundle(STATE_DEMO_FIELD_SPEC))
            ?: InputCatalog.byId(state.getString(STATE_DEMO_FIELD_ID))
        val restoredNote = state.getString(STATE_DEMO_CALLER_NOTE)
        if (restoredSpec != null && (restoredSpec != InputCatalog.defaultSpec() || restoredNote != null)) {
            demoStage.applyFieldSpec(
                spec = restoredSpec,
                clearText = false,
                resetEvents = false,
                restartInput = false,
                note = restoredNote,
            )
            if (state.getBoolean(STATE_DEMO_PASSWORD_VISIBLE, false) && restoredSpec.isPassword) {
                demoStage.editor.setPasswordPlainVisible(visible = true, rebindEditorInfo = true, recordEvent = false)
            }
        }
        val text = state.getString(STATE_DEMO_TEXT).orEmpty()
        if (text.isNotEmpty()) {
            demoStage.editor.setTextProgrammatic(
                newText = text,
                selectionStart = state.getInt(STATE_DEMO_SEL_START, text.length),
                selectionEnd = state.getInt(STATE_DEMO_SEL_END, text.length),
                resetEvents = false,
            )
        }
        if (state.getBoolean(STATE_DUAL_SLOT_ACTIVE, false)) {
            demoStage.setDualSlotEnabled(true)
            val secSpec = FieldSpec.fromBundle(state.getBundle(STATE_SEC_FIELD_SPEC))
                ?: InputCatalog.byId(state.getString(STATE_SEC_FIELD_ID))
            val secNote = state.getString(STATE_SEC_CALLER_NOTE)
            if (secSpec != null) {
                demoStage.applyFieldSpec(
                    spec = secSpec,
                    slot = DemoStageView.SLOT_SECONDARY,
                    clearText = false,
                    resetEvents = false,
                    restartInput = false,
                    note = secNote,
                )
                if (state.getBoolean(STATE_SEC_PASSWORD_VISIBLE, false) && secSpec.isPassword) {
                    demoStage.secondaryEditor.setPasswordPlainVisible(visible = true, rebindEditorInfo = true, recordEvent = false)
                }
            }
            val secText = state.getString(STATE_SEC_TEXT).orEmpty()
            if (secText.isNotEmpty()) {
                demoStage.secondaryEditor.setTextProgrammatic(
                    newText = secText,
                    selectionStart = state.getInt(STATE_SEC_SEL_START, secText.length),
                    selectionEnd = state.getInt(STATE_SEC_SEL_END, secText.length),
                    resetEvents = false,
                )
            }
        }
        val benchFilter = state.getString(STATE_BENCH_FILTER)
        if (!benchFilter.isNullOrBlank()) {
            benchView.selectFilter(benchFilter)
        }
        switchStageInternal(stage, animate = false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            lastAppliedStatusBarHidden = null
            statusBarShowRetries = 0
            applySystemBars()
        }
        if (hasFocus && pendingAutoFocusOnLaunch) {
            pendingAutoFocusOnLaunch = false
            if (store.state.activeStage == StageId.DEMO && !controlDeck.isOpen()) {
                demoStage.focusEditor(showKeyboard = false)
                showImeForEditor(demoStage.editor)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingAutoFocusOnLaunch = false
        applyLaunchIntent(intent)
        refreshAllUi()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nextNightMask = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (nextNightMask != lastNightModeMask) {
            lastNightModeMask = nextNightMask
            switchingSystemMode = false
        }
        lastAppliedStatusBarHidden = null
        statusBarShowRetries = 0
        metrics = UiMetrics.fromContext(this, reclaimTopInset = store.state.isStatusBarSpaceReclaimed())
        pullLayout.updateMetrics(metrics)
        refreshAllUi()
        ViewCompat.requestApplyInsets(pullLayout)
        pullLayout.removeCallbacks(postConfigSyncRunnable)
        pullLayout.post(postConfigSyncRunnable)
        HostRegistry.notifyHostMutation()
    }

    override fun onResume() {
        super.onResume()
        isResumedState = true
        lastAppliedStatusBarHidden = null
        statusBarShowRetries = 0
        val freshMetrics = UiMetrics.fromContext(this, reclaimTopInset = store.state.isStatusBarSpaceReclaimed())
        if (freshMetrics != metrics) {
            metrics = freshMetrics
            pullLayout.updateMetrics(metrics)
            refreshAllUi()
        } else {
            applySystemBars()
        }
        ViewCompat.requestApplyInsets(pullLayout)
        pullLayout.removeCallbacks(postConfigSyncRunnable)
        pullLayout.post(postConfigSyncRunnable)
        HostRegistry.notifyHostMutation()
    }

    override fun onPause() {
        isResumedState = false
        HostRegistry.notifyHostMutation()
        super.onPause()
    }

    override fun onDestroy() {
        pullLayout.removeCallbacks(postConfigSyncRunnable)
        pendingNightModeSwitchRunnable?.let { pullLayout.removeCallbacks(it) }
        pendingNightModeSwitchRunnable = null
        switchingSystemMode = false
        cancelPageTransition()
        unregisterOverlayBackCallback()
        store.removeListener(storeListener)
        modalHost.dismissAll()
        SystemNightModeController.cancelActive()
        HostRegistry.detachPrimary(this)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        if (handleBackNavigation()) return
        super.onBackPressed()
    }

    private fun handleBackNavigation(): Boolean {
        if (controlDeck.isOpen()) {
            dismissDeck(animate = true)
            return true
        }
        if (store.state.activeStage == StageId.BENCH) {
            if (benchView.closePicker()) return true
            switchStageInternal(StageId.DEMO, animate = true, autoFocusDemoIfEnabled = true)
            return true
        }
        return false
    }

    private fun buildHierarchy() {
        stageHostView = FrameLayout(this).apply { id = R.id.keyslate_stage_host }

        demoStage = DemoStageView(
            context = this,
            onStateChanged = {
                if (controlDeck.isVisibleOrAnimating()) {
                    refreshFloatingChrome()
                    updateDemoClearanceShift(controlDeck.currentVisibleBottomPx())
                }
            },
            onTelemetryChanged = {
                if (controlDeck.isVisibleOrAnimating()) {
                    updateDemoClearanceShift(controlDeck.currentVisibleBottomPx())
                }
            },
            initialMetrics = metrics,
        )

        benchView = TypeBenchView(
            context = this,
            modalHost = modalHost,
            initialCustomGroups = store.state.customGroups,
            onCustomGroupsChanged = { groups ->
                store.dispatch(AppAction.SaveCustomGroups(groups))
            },
            onPickerVisibilityChanged = { syncOverlayBackCallback() },
            initialMetrics = metrics,
            initialStrings = strings,
        )

        stageHostView.addView(demoStage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        stageHostView.addView(benchView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        controlDeck = AppearanceSheetView(
            context = this,
            onDispatch = { action ->
                store.dispatch(action)
            },
            onResetDemoField = {
                demoStage.resetToDefaultField(clearText = false, resetEvents = false)
                dismissDeck(animate = true)
            },
            onRequestColorPicker = { title, initial, defaultColor, onPicked ->
                val titleProvider: ((AppStrings) -> String)? = when (title) {
                    strings.colorPickerTitleText -> { s -> s.colorPickerTitleText }
                    strings.colorPickerTitleCursor -> { s -> s.colorPickerTitleCursor }
                    strings.colorPickerTitleBackground -> { s -> s.colorPickerTitleBackground }
                    else -> null
                }
                ColorPickerModal(
                    context = this,
                    modalHost = modalHost,
                    title = title,
                    initialColor = initial,
                    defaultColor = defaultColor,
                    tokens = DesignTokens.of(isSystemDarkMode()),
                    metrics = metrics,
                    strings = strings,
                    titleProvider = titleProvider,
                    onColorPicked = onPicked,
                ).show()
            },
            onRequestConfirmReset = { modeName, onConfirm ->
                val isDarkReset = modeName == strings.modeNameDark
                ConfirmModal(
                    context = this,
                    modalHost = modalHost,
                    title = strings.confirmResetTitle(modeName),
                    message = strings.confirmResetMessage(modeName),
                    positiveLabel = strings.confirmResetPositive,
                    tokens = DesignTokens.of(isSystemDarkMode()),
                    metrics = metrics,
                    strings = strings,
                    titleProvider = { s -> s.confirmResetTitle(if (isDarkReset) s.modeNameDark else s.modeNameLight) },
                    messageProvider = { s -> s.confirmResetMessage(if (isDarkReset) s.modeNameDark else s.modeNameLight) },
                    positiveLabelProvider = { s -> s.confirmResetPositive },
                    onConfirm = onConfirm,
                ).show()
            },
            onSelectStage = { target ->
                dismissDeck(animate = true)
                switchStageInternal(target, animate = true, autoFocusDemoIfEnabled = true)
            },
            onToggleSystemColorMode = { toggleSystemColorMode() },
            onCopyTestClip = { sensitive -> copyQuickClipboard(sensitive) },
            onOpenRotationActivity = {
                dismissDeck(animate = true)
                launchRotationRecreate(benchView.getFocusedEditor()?.currentSpec?.id, focus = true, showIme = true)
            },
            onCopyExternalUrl = { label, url -> copyExternalUrl(label, url) },
            onActiveKindChanged = {
                syncOverlayBackCallback()
                HostRegistry.notifyHostMutation()
            },
            onVisibleBottomChanged = { visibleBottomPx ->
                updateDemoClearanceShift(visibleBottomPx)
            },
            onDismissed = { onDeckClosed() },
            initialMetrics = metrics,
            initialStrings = strings,
        )

        pullLayout = TwoFingerPullLayout(
            context = this,
            contentView = stageHostView,
            overlayView = controlDeck,
            isDeckOpen = { controlDeck.isOpen() },
            canStartPullDown = { !benchView.isPickerOpen() },
            canStartSwipeUpUnfocus = {
                store.state.effectiveTwoFingerSwipeUpUnfocus() &&
                    (store.state.activeStage == StageId.DEMO ||
                        (store.state.activeStage == StageId.BENCH && !benchView.isPickerOpen()))
            },
            onPullStart = {
                pendingAutoFocusOnLaunch = false
                refreshFloatingChrome(force = true)
                controlDeck.beginInteractivePull(store.state.activeStage)
                pullLayout.setOverlayBackdropActive(true)
                syncOverlayBackCallback()
            },
            onPullUpdate = { pullPx ->
                controlDeck.updateInteractivePull(pullPx)
            },
            onPullFinish = { pullPx, velocityY, cancelled ->
                val opened = controlDeck.finishInteractivePull(pullPx, velocityY, cancelled)
                pullLayout.setOverlayBackdropActive(opened)
                syncOverlayBackCallback()
                HostRegistry.notifyHostMutation()
            },
            onTwoFingerSwipeUpUnfocus = {
                pendingAutoFocusOnLaunch = false
                if (store.state.activeStage == StageId.BENCH) {
                    benchView.unfocusAndHideKeyboard(clearInspector = false)
                } else {
                    demoStage.unfocusAndHideKeyboard()
                }
                hideKeyboard()
                HostRegistry.notifyHostMutation()
            },
            onDismissDragStart = {
                controlDeck.beginInteractiveDismiss()
            },
            onDismissDragUpdate = { dragUpPx ->
                controlDeck.updateInteractiveDismiss(dragUpPx)
            },
            onDismissDragFinish = { dragUpPx, velocityY, cancelled ->
                val closing = controlDeck.finishInteractiveDismiss(dragUpPx, velocityY, cancelled)
                if (closing) {
                    pullLayout.setOverlayBackdropActive(false)
                    syncOverlayBackCallback()
                    HostRegistry.notifyHostMutation()
                }
            },
            onBackdropDismiss = { dismissDeck(animate = true) },
            initialMetrics = metrics,
        ).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        updateActivePageVisibility()

        ViewCompat.setOnApplyWindowInsetsListener(pullLayout) { _, insets ->
            val barsAndCutout = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val barsAndCutoutIgnoringVis = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            leftInsetPx = barsAndCutout.left
            visibleTopInsetPx = barsAndCutout.top
            rawTopInsetPx = maxOf(barsAndCutout.top, barsAndCutoutIgnoringVis.top)
            val reclaimTop = store.state.isStatusBarSpaceReclaimed()
            topInsetPx = if (reclaimTop) 0 else rawTopInsetPx
            rightInsetPx = barsAndCutout.right
            val nextImeVisible = insets.isVisible(WindowInsetsCompat.Type.ime()) || ime.bottom > 0
            val imeChanged = nextImeVisible != imeVisible || ime.bottom != imeBottomInsetPx
            imeVisible = nextImeVisible
            imeBottomInsetPx = ime.bottom
            bottomInsetPx = maxOf(ime.bottom, barsAndCutout.bottom)
            val nextMetrics = UiMetrics.fromContext(this, reclaimTopInset = reclaimTop)
            val metricsChanged = nextMetrics != metrics
            if (metricsChanged) {
                metrics = nextMetrics
                pullLayout.updateMetrics(metrics)
                refreshAllUi()
            } else {
                applyInsets()
                updateDemoClearanceShift(controlDeck.currentVisibleBottomPx())
            }
            val statusBarVisibleNow = insets.isVisible(WindowInsetsCompat.Type.statusBars())
            if (!store.state.effectiveStatusBarHidden() && !statusBarVisibleNow && statusBarShowRetries < 2) {
                statusBarShowRetries++
                pullLayout.post {
                    if (!isDestroyed && !isFinishing && !store.state.effectiveStatusBarHidden()) {
                        lastAppliedStatusBarHidden = null
                        applySystemBars()
                    }
                }
            } else if (statusBarVisibleNow) {
                statusBarShowRetries = 0
            }
            if (imeChanged) HostRegistry.notifyHostMutation()
            insets
        }
        ViewCompat.requestApplyInsets(pullLayout)
    }

    // ======================== Navigation & Control Deck ========================

    private fun openDeck(preferredKind: SheetKind = SheetKind.APPEARANCE, animate: Boolean = true) {
        pendingAutoFocusOnLaunch = false
        refreshFloatingChrome(force = true)
        controlDeck.showForStage(store.state.activeStage, preferredKind = preferredKind, animate = animate)
        pullLayout.setOverlayBackdropActive(true)
        syncOverlayBackCallback()
        HostRegistry.notifyHostMutation()
    }

    private fun dismissDeck(animate: Boolean) {
        if (!controlDeck.isOpen()) {
            pullLayout.setOverlayBackdropActive(false)
            updateDemoClearanceShift(0f)
            return
        }
        pullLayout.setOverlayBackdropActive(false)
        controlDeck.dismiss(animate = animate, notifyDismissed = false)
        onDeckClosed()
    }

    private fun onDeckClosed() {
        pullLayout.setOverlayBackdropActive(false)
        syncOverlayBackCallback()
        refreshFloatingChrome()
        HostRegistry.notifyHostMutation()
    }

    private fun updateDemoClearanceShift(deckVisibleBottomPx: Float) {
        if (pageTransitionActive) return
        if (store.state.activeStage != StageId.DEMO || deckVisibleBottomPx <= 0.5f) {
            if (demoStage.translationY != 0f) {
                demoStage.translationY = 0f
            }
            return
        }
        val shift = demoStage.computeClearanceShiftPx(deckVisibleBottomPx, bottomInsetPx)
        if (abs(demoStage.translationY - shift) > 0.25f) {
            demoStage.translationY = shift
        }
    }

    private fun switchStageInternal(
        target: StageId,
        animate: Boolean,
        categoryKey: String? = null,
        autoFocusDemoIfEnabled: Boolean = false,
    ) {
        if (target == StageId.ROTATION_RECREATE) {
            launchRotationRecreate(demoStage.editor.currentSpec.id, focus = true, showIme = true)
            return
        }
        val prev = store.state.activeStage
        val shouldAutoFocusDemo = autoFocusDemoIfEnabled &&
            target == StageId.DEMO &&
            prev != StageId.DEMO &&
            store.state.effectiveAutoFocusOnLaunch()
        if (target != StageId.DEMO) {
            pendingAutoFocusOnLaunch = false
        }
        val demoTransYBeforeSwitch = demoStage.translationY
        if (!animate) {
            if (controlDeck.isVisibleOrAnimating()) {
                controlDeck.dismiss(animate = false, notifyDismissed = false)
                pullLayout.setOverlayBackdropActive(false)
            }
            updateDemoClearanceShift(0f)
        } else {
            if (controlDeck.isOpen()) {
                dismissDeck(animate = true)
            }
            if (target == prev) {
                updateDemoClearanceShift(0f)
            }
        }

        if (target == StageId.BENCH) {
            benchView.ensureRendered()
            if (categoryKey != null) benchView.selectFilter(categoryKey)
        }
        if (target != prev) {
            if (prev == StageId.BENCH) {
                benchView.closePicker()
                benchView.unfocusAndHideKeyboard(clearInspector = false, hideKeyboard = !shouldAutoFocusDemo)
            }
            if (prev == StageId.DEMO) demoStage.unfocusAndHideKeyboard()
            if (!shouldAutoFocusDemo) hideKeyboard()
        }
        store.dispatch(AppAction.SetActiveStage(target))

        if (animate && target != prev) {
            animatePageTransition(
                toBench = target == StageId.BENCH,
                startDemoTransY = demoTransYBeforeSwitch,
            )
        } else {
            updateActivePageVisibility()
        }
        if (target == StageId.DEMO && prev != StageId.DEMO) {
            if (shouldAutoFocusDemo) {
                demoStage.focusEditor(showKeyboard = false)
                showImeForEditor(demoStage.activeEditor())
            } else {
                demoStage.unfocusAndHideKeyboard()
            }
        }
        syncOverlayBackCallback()
        refreshFloatingChrome()
        applySystemBars()
        pullLayout.setBackgroundColor(underlyingBackgroundColor())
    }

    private fun setPageTransitionLayers(enabled: Boolean) {
        val layerType = if (enabled && stageHostView.isAttachedToWindow) {
            View.LAYER_TYPE_HARDWARE
        } else {
            View.LAYER_TYPE_NONE
        }
        if (demoStage.layerType != layerType) demoStage.setLayerType(layerType, null)
        if (benchView.layerType != layerType) benchView.setLayerType(layerType, null)
    }

    private fun applyPageTransitionFrame(
        p: Float,
        slidePx: Float,
        demoParallaxPx: Float,
        startDemoTransY: Float,
    ) {
        pageProgress = p
        benchView.alpha = p
        benchView.translationX = (1f - p) * slidePx
        demoStage.alpha = 1f - p * 0.28f
        demoStage.translationX = -p * demoParallaxPx
        demoStage.translationY = startDemoTransY * (1f - p)
    }

    private fun cancelPageTransition() {
        pageToken++
        pagePreDrawListener?.removeListener()
        pagePreDrawListener = null
        pageAnimator?.cancel()
        pageAnimator = null
        pageTransitionActive = false
        setPageTransitionLayers(false)
    }

    private fun updateActivePageVisibility() {
        cancelPageTransition()
        val onBench = store.state.activeStage == StageId.BENCH
        pageProgress = if (onBench) 1f else 0f
        demoStage.visibility = if (onBench) View.GONE else View.VISIBLE
        demoStage.alpha = 1f
        demoStage.translationX = 0f
        demoStage.translationY = 0f
        benchView.visibility = if (onBench) View.VISIBLE else View.GONE
        benchView.alpha = 1f
        benchView.translationX = 0f
    }

    private fun animatePageTransition(toBench: Boolean, startDemoTransY: Float = 0f) {
        val target = if (toBench) 1f else 0f
        val start = pageProgress.coerceIn(0f, 1f)
        cancelPageTransition()
        val token = pageToken
        if (abs(target - start) < 0.001f || isDestroyed || isFinishing) {
            updateActivePageVisibility()
            return
        }

        val hostW = stageHostView.width.toFloat().takeIf { it > 0f } ?: metrics.usableWidthPx.toFloat()
        val slidePx = (hostW * 0.16f).coerceIn(metrics.pxF(56f), metrics.pxF(112f))
        val demoParallaxPx = slidePx * 0.34f

        pageTransitionActive = true
        demoStage.visibility = View.VISIBLE
        benchView.visibility = View.VISIBLE
        applyPageTransitionFrame(start, slidePx, demoParallaxPx, startDemoTransY)

        val starter = Runnable {
            if (token != pageToken || isDestroyed || isFinishing) return@Runnable
            pagePreDrawListener = null
            val fullDur = if (toBench) MotionSpec.PAGE_ENTER_MS else MotionSpec.PAGE_EXIT_MS
            val dur = (fullDur * abs(target - start)).toLong().coerceAtLeast(160L)
            setPageTransitionLayers(true)
            var cancelled = false
            pageAnimator = ValueAnimator.ofFloat(start, target).apply {
                duration = dur
                interpolator = MotionSpec.PAGE_EASE
                addUpdateListener { anim ->
                    val p = (anim.animatedValue as Float).coerceIn(0f, 1f)
                    applyPageTransitionFrame(p, slidePx, demoParallaxPx, startDemoTransY)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: Animator) {
                        if (cancelled || token != pageToken) return
                        pageAnimator = null
                        pageProgress = target
                        updateActivePageVisibility()
                    }
                })
                start()
            }
        }
        if (toBench && start < 0.01f && benchView.isAttachedToWindow) {
            // Defer animation start until Bench finishes its first measure/layout pass so
            // lazy card instantiation does not consume the opening frames of the transition.
            pagePreDrawListener = OneShotPreDrawListener.add(benchView, starter)
        } else {
            starter.run()
        }
    }

    private fun toggleSystemColorMode() {
        if (switchingSystemMode || SystemNightModeController.isBusy()) return
        val targetDark = !isSystemDarkMode()
        switchingSystemMode = true
        dismissDeck(animate = true)
        pendingNightModeSwitchRunnable?.let { pullLayout.removeCallbacks(it) }
        val task = Runnable {
            pendingNightModeSwitchRunnable = null
            if (isDestroyed || isFinishing) {
                switchingSystemMode = false
                return@Runnable
            }
            val started = SystemNightModeController.switchSystemNightMode(this, targetDark) { result ->
                switchingSystemMode = false
                if (isDestroyed || isFinishing) return@switchSystemNightMode
                when (result) {
                    is SystemNightModeController.NightModeResult.Success -> refreshAllUi()
                    is SystemNightModeController.NightModeResult.NeedsAdbGuidance -> {
                        refreshAllUi()
                        AdbNightModeGuideModal(
                            context = this,
                            modalHost = modalHost,
                            guidance = result,
                            tokens = DesignTokens.of(isSystemDarkMode()),
                            metrics = metrics,
                            strings = strings,
                        ).show()
                    }
                }
            }
            if (!started) {
                switchingSystemMode = false
                refreshFloatingChrome()
            }
        }
        pendingNightModeSwitchRunnable = task
        pullLayout.postDelayed(task, MotionSpec.SHEET_DISMISS_MS)
    }

    // ======================== Rendering & System Chrome ========================

    private fun underlyingBackgroundColor(sysDark: Boolean = isSystemDarkMode()): Int =
        if (store.state.activeStage == StageId.DEMO) {
            store.state.effectiveDemoProfile(sysDark).backgroundColor
        } else {
            DesignTokens.of(sysDark).surfacePage
        }

    private fun resolveStrings(): AppStrings {
        val resolved = LanguageResolver.resolve(this, store.state.effectiveLanguage())
        activeResolvedLanguage = resolved
        return AppStrings.of(resolved)
    }

    private fun refreshAllUi() {
        val sysDark = isSystemDarkMode()
        val state = store.state
        strings = resolveStrings()
        val reclaimTop = state.isStatusBarSpaceReclaimed()
        val nextMetrics = UiMetrics.fromContext(this, reclaimTopInset = reclaimTop)
        if (nextMetrics != metrics) {
            metrics = nextMetrics
            pullLayout.updateMetrics(metrics)
        }
        topInsetPx = if (reclaimTop) 0 else rawTopInsetPx

        val demoProfile = state.effectiveDemoProfile(sysDark)
        val benchProfile = state.persistedConfig.profileFor(sysDark)
        val tokens = DesignTokens.of(sysDark)

        pullLayout.setBackgroundColor(underlyingBackgroundColor(sysDark))
        demoStage.render(
            profile = demoProfile,
            uiMetrics = metrics,
            leftInsetPx = leftInsetPx,
            topInsetPx = topInsetPx,
            rightInsetPx = rightInsetPx,
            bottomInsetPx = bottomInsetPx,
            centered = state.effectiveCentered(),
            cursorHidden = state.effectiveCursorHidden(),
        )
        if (demoStage.editor.currentSpec.id != InputCatalog.DEFAULT_FIELD_ID) {
            demoStage.editor.updateLocalizedHint(strings.fieldHint(demoStage.editor.currentSpec))
        }
        if (demoStage.isDualSlotActive() && demoStage.secondaryEditor.currentSpec.id != InputCatalog.DEFAULT_FIELD_ID) {
            demoStage.secondaryEditor.updateLocalizedHint(strings.fieldHint(demoStage.secondaryEditor.currentSpec))
        }
        benchView.syncCustomGroups(state.customGroups)
        benchView.render(
            profile = benchProfile,
            tokens = tokens,
            metrics = metrics,
            leftInset = leftInsetPx,
            topInset = topInsetPx,
            rightInset = rightInsetPx,
            bottomInset = bottomInsetPx,
            strings = strings,
        )
        if (controlDeck.isVisibleOrAnimating()) {
            refreshFloatingChrome()
        }
        val deckTopInset = if (metrics.isCompactHeight) visibleTopInsetPx else topInsetPx
        controlDeck.updateInsets(metrics, leftInsetPx, deckTopInset, rightInsetPx, bottomInsetPx)
        applySystemBars()
        modalHost.onConfigurationUpdated(metrics, tokens, strings)
        if (controlDeck.isVisibleOrAnimating()) {
            updateDemoClearanceShift(controlDeck.currentVisibleBottomPx())
        }
    }

    private fun refreshFloatingChrome(force: Boolean = false) {
        if (!force && !controlDeck.isVisibleOrAnimating()) return
        val sysDark = isSystemDarkMode()
        val state = store.state
        strings = resolveStrings()
        val bg = underlyingBackgroundColor(sysDark)
        controlDeck.render(
            state = state,
            sysDark = sysDark,
            canvasBg = bg,
            fieldId = demoStage.editor.currentSpec.id,
            uiMetrics = metrics,
            switchingSystemMode = switchingSystemMode,
            benchFocusedFieldId = benchView.getFocusedEditor()?.currentSpec?.id,
            strings = strings,
        )
    }

    private fun applyInsets() {
        demoStage.updateInsets(metrics, leftInsetPx, topInsetPx, rightInsetPx, bottomInsetPx)
        benchView.updateInsets(metrics, leftInsetPx, topInsetPx, rightInsetPx, bottomInsetPx)
        val deckTopInset = if (metrics.isCompactHeight) visibleTopInsetPx else topInsetPx
        controlDeck.updateInsets(metrics, leftInsetPx, deckTopInset, rightInsetPx, bottomInsetPx)
    }

    private fun configureDisplayCutoutMode() = WindowChromeHelper.configureDisplayCutoutMode(this)

    private fun applySystemBars() {
        val bg = underlyingBackgroundColor()
        WindowChromeHelper.applyEdgeToEdgeSystemBars(this, bg)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val hideStatus = store.state.effectiveStatusBarHidden()
        if (lastAppliedStatusBarHidden != hideStatus) {
            lastAppliedStatusBarHidden = hideStatus
            statusBarShowRetries = 0
            if (hideStatus) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.statusBars())
            } else {
                @Suppress("DEPRECATION")
                window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                controller.show(WindowInsetsCompat.Type.statusBars())
            }
        }
    }

    private fun syncOverlayBackCallback() {
        val shouldIntercept = controlDeck.isOpen() || store.state.activeStage == StageId.BENCH
        if (shouldIntercept) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && overlayBackCallback == null) {
                val cb = OnBackInvokedCallback { handleBackNavigation() }
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
                overlayBackCallback = cb
            }
        } else {
            unregisterOverlayBackCallback()
        }
    }

    private fun unregisterOverlayBackCallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (overlayBackCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
            overlayBackCallback = null
        }
    }

    private fun shouldAutoFocusOnColdLaunch(intent: Intent?): Boolean {
        if (!store.state.effectiveAutoFocusOnLaunch() ||
            store.state.activeStage != StageId.DEMO ||
            controlDeck.isOpen()
        ) {
            return false
        }
        val extras = intent?.extras ?: return true
        if (extras.getBoolean(HarnessContract.EXTRA_RESET_SESSION, false)) return false
        if (extras.containsKey(HarnessContract.EXTRA_FOCUS)) return false
        if (extras.containsKey(HarnessContract.EXTRA_STAGE)) return false
        return true
    }

    private fun applyLaunchIntent(intent: Intent?) {
        val extras = intent?.extras ?: return
        if (extras.getBoolean(HarnessContract.EXTRA_RESET_SESSION, false)) {
            applyResetSession()
        }
        val targetStage = StageId.tryParse(extras.getString(HarnessContract.EXTRA_STAGE))
        val launchFieldId = extras.getString(HarnessContract.EXTRA_FIELD_ID)
        val hasText = extras.containsKey(HarnessContract.EXTRA_TEXT)
        val launchText = if (hasText) extras.getString(HarnessContract.EXTRA_TEXT).orEmpty() else null
        val hasFocus = extras.containsKey(HarnessContract.EXTRA_FOCUS)
        val launchFocus = extras.getBoolean(HarnessContract.EXTRA_FOCUS, false)
        val launchShowIme = extras.getBoolean(HarnessContract.EXTRA_SHOW_IME, true)

        if (targetStage == StageId.ROTATION_RECREATE) {
            launchRotationRecreate(
                fieldId = launchFieldId,
                focus = if (hasFocus) launchFocus else true,
                showIme = launchShowIme,
                initialText = launchText,
            )
            return
        }
        if (targetStage != null) {
            switchStageInternal(targetStage, animate = false)
        }
        InputCatalog.byId(launchFieldId)?.let { spec ->
            if (store.state.activeStage == StageId.BENCH) {
                benchView.focusAndScrollToField(spec.id, showIme = hasFocus && launchFocus && launchShowIme)
            } else {
                demoStage.applyFieldSpec(spec, clearText = false, resetEvents = false, restartInput = true)
            }
        }
        if (hasText) {
            resolveEditor(launchFieldId).setTextProgrammatic(launchText.orEmpty())
        }
        if (hasFocus) {
            if (store.state.activeStage == StageId.BENCH) {
                if (launchFocus) {
                    if (!launchFieldId.isNullOrBlank()) {
                        benchView.focusAndScrollToField(launchFieldId, showIme = launchShowIme)
                    } else {
                        benchView.stepVisibleField(0, showIme = launchShowIme)
                    }
                } else {
                    benchView.unfocusAndHideKeyboard(clearInspector = false)
                }
            } else {
                if (launchFocus) {
                    demoStage.focusEditor(showKeyboard = launchShowIme)
                } else {
                    demoStage.unfocusAndHideKeyboard()
                }
            }
        }
    }

    private fun launchRotationRecreate(
        fieldId: String?,
        focus: Boolean,
        showIme: Boolean,
        initialText: String? = null,
    ) {
        val intent = Intent(this, RotationRecreateActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (!fieldId.isNullOrBlank()) putExtra(HarnessContract.EXTRA_FIELD_ID, fieldId)
            if (initialText != null) putExtra(HarnessContract.EXTRA_TEXT, initialText)
            putExtra(HarnessContract.EXTRA_FOCUS, focus)
            putExtra(HarnessContract.EXTRA_SHOW_IME, showIme)
        }
        startActivity(intent)
    }

    private fun copyQuickClipboard(sensitive: Boolean) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = if (sensitive) "Secret-PIN-9527" else "KeySlate-Test-Clip-2026"
        val clip = ClipData.newPlainText("keyslate_quick_clip", text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                } else {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
        }
        val ok = cm != null && runCatching { cm.setPrimaryClip(clip) }.isSuccess
        if (!ok) {
            Toast.makeText(this, strings.toastClipboardWriteFailed, Toast.LENGTH_SHORT).show()
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            // API 33+ shows the native system clipboard overlay alongside our inline green pill.
            Toast.makeText(
                this,
                if (sensitive) strings.toastCopiedSensitive else strings.toastCopiedNormal,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun copyExternalUrl(label: String, url: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val ok = cm != null && runCatching {
            cm.setPrimaryClip(ClipData.newPlainText("keyslate_about_url", url))
        }.isSuccess
        if (!ok) {
            Toast.makeText(this, strings.toastCopyUrlFailed(label), Toast.LENGTH_SHORT).show()
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, strings.toastCopiedUrl(label), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showImeForEditor(editor: View) {
        editor.post {
            if (!editor.isFocused || !hasWindowFocus()) return@post
            WindowCompat.getInsetsController(window, editor).show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        val token = currentFocus?.windowToken ?: pullLayout.windowToken
        imm.hideSoftInputFromWindow(token, 0)
    }

    private fun isSystemDarkMode(): Boolean = WindowChromeHelper.isSystemDarkMode(this)

    private fun currentRotationDegrees(): Int = WindowChromeHelper.currentRotationDegrees(this)

    private fun resolveEditor(
        fieldId: String?,
        slot: String? = null,
        allowCreate: Boolean = true,
    ): ProtocolEditText {
        if (store.state.activeStage == StageId.DEMO && slot != null) {
            return demoStage.editorForSlot(slot)
        }
        if (!fieldId.isNullOrBlank()) {
            if (store.state.activeStage == StageId.DEMO) {
                if (demoStage.editor.currentSpec.id == fieldId) return demoStage.editor
                if (demoStage.isDualSlotActive() && demoStage.secondaryEditor.currentSpec.id == fieldId) {
                    return demoStage.secondaryEditor
                }
            }
            val benchEditor = if (allowCreate) {
                benchView.findEditorById(fieldId)
            } else {
                benchView.peekEditorById(fieldId)
            }
            benchEditor?.let { return it }
        }
        if (store.state.activeStage == StageId.BENCH) {
            benchView.getFocusedEditor()?.let { return it }
        }
        return demoStage.activeEditor()
    }

    // ======================== StageHost Implementation ========================

    override val hostStageId: StageId get() = store.state.activeStage
    override val isResumedHost: Boolean get() = isResumedState
    override val isFinishingOrDestroyed: Boolean get() = isFinishing || isDestroyed
    override val recreateCount: Int get() = 0
    override val currentResolvedLanguage: ResolvedLanguage get() = activeResolvedLanguage

    override fun activeTelemetryStore(fieldId: String?, slot: String?): TelemetryStore =
        resolveEditor(fieldId, slot, allowCreate = false).telemetry

    override fun evaluateWaitFast(spec: WaitConditionSpec): WaitFastCheck {
        val editor = resolveEditor(spec.fieldId, spec.slot, allowCreate = false)
        val matched = evaluateWaitFastOnEditor(
            hostStage = store.state.activeStage,
            recreateCount = 0,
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
        val sysDark = isSystemDarkMode()
        val editor = resolveEditor(fieldId, slot)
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
            canvasVisibleRectPx = if (store.state.activeStage == StageId.DEMO) demoStage.computeVisibleCanvasRect() else null,
            currentIme = currentIme,
        )
        return HostStateEnvelope(
            hostState = HostLifecycleState.ATTACHED,
            isResumed = isResumedState,
            activeStage = store.state.activeStage,
            deckOpen = controlDeck.isOpen(),
            deckTab = controlDeck.activeDeckKey(),
            expandedColorRow = controlDeck.expandedColorRowKey()?.name?.lowercase(),
            benchFilter = benchView.getActiveFilterKey(),
            benchVisibleCount = benchView.getVisibleFieldIds().size,
            benchFocusedIndex = benchView.getFocusedFieldIndexInVisible(),
            inspectorExpanded = benchView.isInspectorExpanded(),
            pickerOpen = benchView.isPickerOpen(),
            openModalCount = modalHost.activeCount(),
            requestedOrientation = requestedOrientationKey,
            customGroupCount = store.state.customGroups.size,
            recreateCount = 0,
            lastEventFieldId = if (store.state.activeStage == StageId.BENCH) {
                benchView.getLastEventFieldId()
            } else {
                demoStage.activeEditor().currentSpec.id
            },
            dualSlotActive = store.state.activeStage == StageId.DEMO && demoStage.isDualSlotActive(),
            activeSlot = if (store.state.activeStage == StageId.DEMO) demoStage.activeSlotName() else null,
            geometry = geometry,
            appearanceJson = store.state.appearanceToJson(sysDark, activeResolvedLanguage),
            editor = snap,
        )
    }

    override fun applyPrepareCase(request: PrepareCaseRequest) {
        pendingAutoFocusOnLaunch = false
        dismissDeck(animate = false)

        request.appearance?.let { applyAppearancePatch(it) }

        val targetStage = request.stage ?: store.state.activeStage
        if (targetStage == StageId.BENCH) {
            switchStageInternal(StageId.BENCH, animate = false, categoryKey = request.category)
            val spec = request.spec
            val ed = if (spec != null) {
                benchView.applyFieldSimulationOverride(
                    fieldId = spec.id,
                    specOverride = spec,
                    icPolicy = request.icPolicy ?: com.copydeep.keyslate.protocol.InputConnectionPolicy.NONE,
                    triggers = request.triggers.orEmpty(),
                    note = request.note,
                    clearNoteIfNull = true,
                )
                benchView.focusAndScrollToField(spec.id, showIme = request.focus && request.showIme)
            } else {
                benchView.getFocusedEditor()?.also { focused ->
                    if (request.icPolicy != null || request.triggers != null) {
                        focused.applySimulationConfig(
                            policy = request.icPolicy ?: focused.icPolicy,
                            triggers = request.triggers ?: emptyList(),
                        )
                    }
                }
            }
            if (ed != null) {
                if (request.note != null) ed.callerNote = request.note
                if (request.clear) {
                    ed.clearInput(resetEvents = request.resetEvents, restartIme = true)
                } else if (request.resetEvents) {
                    ed.resetTelemetry()
                }
                if (request.useSample) {
                    ed.fillSampleText(resetEvents = false)
                } else if (request.text != null) {
                    ed.setTextProgrammatic(request.text, request.selectionStart, request.selectionEnd)
                }
                if (!request.focus) {
                    benchView.unfocusAndHideKeyboard(clearInspector = false)
                    hideKeyboard()
                }
            }
            return
        }

        if (store.state.activeStage != StageId.DEMO) {
            switchStageInternal(StageId.DEMO, animate = false)
        }
        val targetSlot = request.slot ?: DemoStageView.SLOT_PRIMARY
        val shouldEnableDual = request.dualSlot == true ||
            request.secondary != null ||
            targetSlot == DemoStageView.SLOT_SECONDARY
        if (request.dualSlot != null || shouldEnableDual) {
            demoStage.setDualSlotEnabled(shouldEnableDual)
        }

        request.secondary?.let { sec ->
            val secSpec = sec.spec
            if (secSpec != null) {
                demoStage.applyFieldSpec(
                    spec = secSpec,
                    slot = DemoStageView.SLOT_SECONDARY,
                    clearText = sec.clear,
                    resetEvents = sec.resetEvents,
                    restartInput = false,
                    note = sec.note,
                    useSample = sec.useSample,
                    icPolicy = sec.icPolicy ?: com.copydeep.keyslate.protocol.InputConnectionPolicy.NONE,
                    triggers = sec.triggers.orEmpty(),
                )
            } else {
                val secEd = demoStage.secondaryEditor
                if (sec.note != null) secEd.callerNote = sec.note
                if (sec.clear) {
                    secEd.clearInput(resetEvents = sec.resetEvents, restartIme = false)
                } else if (sec.resetEvents) {
                    secEd.resetTelemetry()
                }
                if (sec.icPolicy != null || sec.triggers != null) {
                    secEd.applySimulationConfig(
                        policy = sec.icPolicy ?: secEd.icPolicy,
                        triggers = sec.triggers.orEmpty(),
                    )
                }
                if (sec.useSample) secEd.fillSampleText(resetEvents = false)
            }
            if (sec.text != null) {
                demoStage.secondaryEditor.setTextProgrammatic(sec.text, sec.selectionStart, sec.selectionEnd)
            }
        }

        val targetEditor = demoStage.editorForSlot(targetSlot)
        val spec = request.spec
        if (spec != null) {
            demoStage.applyFieldSpec(
                spec = spec,
                slot = targetSlot,
                clearText = request.clear,
                resetEvents = request.resetEvents,
                restartInput = true,
                note = request.note,
                useSample = request.useSample,
                icPolicy = request.icPolicy ?: com.copydeep.keyslate.protocol.InputConnectionPolicy.NONE,
                triggers = request.triggers.orEmpty(),
            )
        } else {
            if (request.note != null) targetEditor.callerNote = request.note
            if (request.clear) {
                targetEditor.clearInput(resetEvents = request.resetEvents, restartIme = true)
            } else if (request.resetEvents) {
                targetEditor.resetTelemetry()
            }
            if (request.icPolicy != null || request.triggers != null) {
                targetEditor.applySimulationConfig(
                    policy = request.icPolicy ?: targetEditor.icPolicy,
                    triggers = request.triggers.orEmpty(),
                )
            }
            if (request.useSample) targetEditor.fillSampleText(resetEvents = false)
        }
        if (request.text != null) {
            targetEditor.setTextProgrammatic(request.text, request.selectionStart, request.selectionEnd)
        }
        if (request.focus) {
            demoStage.focusSlot(targetSlot, showKeyboard = request.showIme)
        } else {
            demoStage.unfocusAndHideKeyboard()
        }
    }

    override fun applyEditAction(request: EditActionRequest) {
        val ed = resolveEditor(request.fieldId, request.slot)
        when (request.action) {
            "set_text" -> {
                ed.setTextProgrammatic(
                    newText = request.text.orEmpty(),
                    selectionStart = request.selectionStart,
                    selectionEnd = request.selectionEnd,
                    resetEvents = request.resetEvents,
                )
            }
            "insert_text" -> {
                ed.insertTextExternal(
                    offset = request.offset ?: request.start,
                    insertion = request.text.orEmpty(),
                    recordTextChange = true,
                )
            }
            "delete_range" -> {
                val len = ed.length()
                val start = request.start ?: 0
                val end = request.end ?: len
                ed.deleteRangeExternal(start, end, recordTextChange = true)
            }
            "clear" -> {
                if (request.scope == "all") {
                    demoStage.editor.clearInput(resetEvents = request.resetEvents, restartIme = request.restartIme)
                    demoStage.secondaryEditor.clearInput(resetEvents = request.resetEvents, restartIme = false)
                    if (!request.keepFocus) demoStage.unfocusAndHideKeyboard()
                    benchView.clearAllFields(resetEvents = request.resetEvents)
                } else {
                    ed.clearInput(resetEvents = request.resetEvents, restartIme = request.restartIme)
                    if (request.keepFocus) {
                        if (!ed.isFocused) ed.requestFocus()
                    } else if (ed === demoStage.editor || ed === demoStage.secondaryEditor) {
                        demoStage.unfocusAndHideKeyboard()
                    } else if (store.state.activeStage == StageId.BENCH) {
                        benchView.unfocusAndHideKeyboard(clearInspector = false)
                    } else {
                        ed.clearFocus()
                        hideKeyboard()
                    }
                }
            }
            "set_selection" -> {
                val len = ed.length()
                val start = request.selectionStart ?: len
                val end = request.selectionEnd ?: start
                ed.setSelectionSafe(start, end)
            }
            "reset_events" -> ed.resetTelemetry()
            "focus" -> {
                dismissDeck(animate = false)
                if (store.state.activeStage == StageId.BENCH && !request.fieldId.isNullOrBlank()) {
                    benchView.focusAndScrollToField(request.fieldId, showIme = request.showIme)
                } else if (store.state.activeStage == StageId.DEMO && (request.slot != null || ed === demoStage.editor || ed === demoStage.secondaryEditor)) {
                    val slotName = request.slot ?: if (ed === demoStage.secondaryEditor) DemoStageView.SLOT_SECONDARY else DemoStageView.SLOT_PRIMARY
                    demoStage.focusSlot(slotName, showKeyboard = request.showIme)
                } else {
                    ed.requestFocus()
                    if (request.showIme) {
                        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showSoftInput(ed, 0)
                    }
                }
            }
            "unfocus" -> {
                pendingAutoFocusOnLaunch = false
                if (store.state.activeStage == StageId.BENCH) {
                    benchView.unfocusAndHideKeyboard(clearInspector = false)
                } else {
                    demoStage.unfocusAndHideKeyboard()
                }
                currentFocus?.clearFocus()
                hideKeyboard()
            }
        }
    }

    override fun applyHostAction(request: HostActionRequest) {
        when (request.action) {
            "toggle_password" -> {
                val ed = resolveEditor(request.fieldId, request.slot)
                val target = request.visible ?: !ed.isPasswordPlainVisible()
                ed.setPasswordPlainVisible(target, rebindEditorInfo = true)
            }
            "restart_input" -> resolveEditor(request.fieldId, request.slot).restartImeSession(recordEvent = true)
            "fill_sample" -> resolveEditor(request.fieldId, request.slot).fillSampleText(resetEvents = false)
            "select_all" -> resolveEditor(request.fieldId, request.slot).selectAll()
            "cancel_composing" -> resolveEditor(request.fieldId, request.slot).cancelComposingExternal(recordEvent = true)
            "finish_composing" -> resolveEditor(request.fieldId, request.slot).finishComposingExternal(recordEvent = true)
            "replace_text" -> {
                val ed = resolveEditor(request.fieldId, request.slot)
                ed.replaceTextExternal(request.start, request.end, request.text.orEmpty(), recordTextChange = true)
            }
            "set_orientation" -> {
                request.orientation?.let { setOrientationMode(it) }
            }
            "reset_demo_field" -> {
                demoStage.resetToDefaultField(clearText = false, resetEvents = false)
                refreshFloatingChrome()
            }
            "launch_stage" -> {
                val target = request.stage ?: StageId.DEMO
                dismissDeck(animate = false)
                switchStageInternal(target, animate = false, categoryKey = request.category)
            }
            "set_bench_filter" -> {
                if (store.state.activeStage != StageId.BENCH) {
                    switchStageInternal(StageId.BENCH, animate = false)
                }
                benchView.selectFilter(request.category)
            }
        }
    }

    override fun applyUiAction(request: UiActionRequest) {
        when (request.action) {
            "open_deck" -> {
                val preferred = when (request.tab) {
                    "options" -> SheetKind.OPTIONS
                    "about" -> SheetKind.ABOUT
                    "tools" -> SheetKind.TOOLS
                    "appearance" -> SheetKind.APPEARANCE
                    else -> if (store.state.activeStage == StageId.BENCH) SheetKind.TOOLS else SheetKind.APPEARANCE
                }
                openDeck(preferredKind = preferred, animate = false)
            }
            "close_deck" -> dismissDeck(animate = false)
            "deck_tab" -> {
                val target = when (request.tab) {
                    "options" -> SheetKind.OPTIONS
                    "about" -> SheetKind.ABOUT
                    "tools" -> SheetKind.TOOLS
                    else -> if (store.state.activeStage == StageId.BENCH) SheetKind.TOOLS else SheetKind.APPEARANCE
                }
                if (!controlDeck.isOpen()) {
                    openDeck(preferredKind = target, animate = false)
                } else {
                    controlDeck.switchTab(target, animate = false)
                }
            }
            "expand_color_row" -> {
                if (store.state.activeStage != StageId.DEMO) {
                    switchStageInternal(StageId.DEMO, animate = false)
                }
                if (!controlDeck.isOpen()) {
                    openDeck(preferredKind = SheetKind.APPEARANCE, animate = false)
                } else if (controlDeck.activeKind() != SheetKind.APPEARANCE) {
                    controlDeck.switchTab(SheetKind.APPEARANCE, animate = false)
                }
                val rowArg = request.row?.takeUnless { it == "none" }
                controlDeck.setExpandedColorRowKey(rowArg, animate = false)
            }
            "bench_step" -> {
                if (store.state.activeStage != StageId.BENCH) {
                    switchStageInternal(StageId.BENCH, animate = false)
                }
                if (request.index != null) {
                    benchView.focusVisibleFieldAt(request.index, showIme = request.showIme)
                } else {
                    val delta = if (request.direction == "prev" || request.direction == "previous") -1 else +1
                    benchView.stepVisibleField(delta, showIme = request.showIme)
                }
            }
            "bench_fill_samples" -> {
                if (store.state.activeStage != StageId.BENCH) {
                    switchStageInternal(StageId.BENCH, animate = false)
                }
                benchView.fillSamplesInCurrentScope()
            }
            "bench_inspector" -> {
                if (store.state.activeStage != StageId.BENCH) {
                    switchStageInternal(StageId.BENCH, animate = false)
                }
                val next = request.expanded ?: !benchView.isInspectorExpanded()
                benchView.setInspectorExpanded(next)
            }
            "bench_picker" -> {
                dismissDeck(animate = false)
                if (store.state.activeStage != StageId.BENCH) {
                    switchStageInternal(StageId.BENCH, animate = false)
                }
                val shouldOpen = request.open ?: !benchView.isPickerOpen()
                if (!shouldOpen) {
                    benchView.closePicker()
                } else if (!request.groupId.isNullOrBlank()) {
                    if (!benchView.openEditGroupPicker(request.groupId)) {
                        benchView.openCreateGroupPicker()
                    }
                } else {
                    benchView.openCreateGroupPicker()
                }
            }
            "open_tools" -> {
                if (store.state.activeStage != StageId.BENCH) {
                    switchStageInternal(StageId.BENCH, animate = false)
                }
                openDeck(preferredKind = SheetKind.TOOLS, animate = false)
            }
            "dismiss_modals" -> modalHost.dismissAll()
            "back" -> {
                if (modalHost.activeCount() > 0) {
                    modalHost.dismissAll()
                } else {
                    handleBackNavigation()
                }
            }
        }
        HostRegistry.notifyHostMutation()
    }

    override fun applyCustomGroupsUpdate(groups: List<CustomFieldGroup>) {
        store.dispatch(AppAction.SaveCustomGroups(groups))
    }

    override fun applyAppearancePatch(request: AppearancePatchRequest) {
        val sysDark = isSystemDarkMode()
        val targetDark = when (request.targetMode) {
            "light" -> false
            "dark" -> true
            else -> sysDark
        }
        store.dispatch(
            AppAction.ApplyAppearancePatch(
                systemIsDark = sysDark,
                targetDark = targetDark,
                fontSizePt = request.fontSizePt,
                textColor = request.textColor,
                cursorShape = request.cursorShape,
                cursorColor = request.cursorColor,
                backgroundColor = request.backgroundColor,
                backgroundPattern = request.backgroundPattern,
                textPalette = request.textPalette,
                cursorPalette = request.cursorPalette,
                backgroundPalette = request.backgroundPalette,
                replaceSwatchRow = request.replaceSwatchRow,
                replaceSwatchIndex = request.replaceSwatchIndex,
                replaceSwatchColor = request.replaceSwatchColor,
                resetProfile = request.resetProfile,
                cursorVisible = request.cursorVisible,
                centered = request.centered,
                hideStatusBar = request.hideStatusBar,
                reclaimStatusBarSpace = request.reclaimStatusBarSpace,
                twoFingerSwipeUpUnfocus = request.twoFingerSwipeUpUnfocus,
                autoFocusOnLaunch = request.autoFocusOnLaunch,
                language = request.language,
                clearOverrides = request.clearOverrides,
                persist = request.persist,
            ),
        )
        if (request.resetDemoField) {
            demoStage.resetToDefaultField(clearText = false, resetEvents = false)
            refreshFloatingChrome()
        }
        ViewCompat.requestApplyInsets(pullLayout)
    }

    override fun applyResetSession() {
        pendingAutoFocusOnLaunch = false
        modalHost.dismissAll()
        dismissDeck(animate = false)
        if (requestedOrientationKey != "unspecified") {
            setOrientationMode("unspecified")
        }
        store.dispatch(AppAction.ResetSession)
        demoStage.resetToDefaultField(clearText = true, resetEvents = true)
        benchView.resetSimulationOverrides()
        benchView.clearAllFields(resetEvents = true)
        switchStageInternal(StageId.DEMO, animate = false)
        demoStage.unfocusAndHideKeyboard()
        ViewCompat.requestApplyInsets(pullLayout)
        refreshAllUi()
    }

    private fun setOrientationMode(mode: String) {
        requestedOrientationKey = WindowChromeHelper.applyOrientationMode(this, mode)
        HostRegistry.notifyHostMutation()
    }

    companion object {
        private const val STATE_STAGE = "state_stage"
        private const val STATE_USER_CURSOR_HIDDEN = "state_user_cursor_hidden"
        private const val STATE_ORIENTATION_KEY = "state_orientation_key"
        private const val STATE_BENCH_FILTER = "state_bench_filter"
        private const val STATE_DEMO_FIELD_ID = "state_demo_field_id"
        private const val STATE_DEMO_FIELD_SPEC = "state_demo_field_spec"
        private const val STATE_DEMO_CALLER_NOTE = "state_demo_caller_note"
        private const val STATE_DEMO_PASSWORD_VISIBLE = "state_demo_password_visible"
        private const val STATE_DEMO_TEXT = "state_demo_text"
        private const val STATE_DEMO_SEL_START = "state_demo_sel_start"
        private const val STATE_DEMO_SEL_END = "state_demo_sel_end"
        private const val STATE_DUAL_SLOT_ACTIVE = "state_dual_slot_active"
        private const val STATE_ACTIVE_SLOT = "state_active_slot"
        private const val STATE_SEC_FIELD_ID = "state_sec_field_id"
        private const val STATE_SEC_FIELD_SPEC = "state_sec_field_spec"
        private const val STATE_SEC_CALLER_NOTE = "state_sec_caller_note"
        private const val STATE_SEC_PASSWORD_VISIBLE = "state_sec_password_visible"
        private const val STATE_SEC_TEXT = "state_sec_text"
        private const val STATE_SEC_SEL_START = "state_sec_sel_start"
        private const val STATE_SEC_SEL_END = "state_sec_sel_end"
    }
}
