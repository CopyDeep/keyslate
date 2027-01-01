package com.copydeep.keyslate.feature.bench

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.OneShotPreDrawListener
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.ConfirmModal
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.ModalHost
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.SolidFadeHorizontalScrollView
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.EditorInfoCodec
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputCategory
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.session.CustomFieldGroup
import com.copydeep.keyslate.session.ThemeStyleProfile
import java.util.UUID
import kotlin.math.abs

/**
 * Streamlined, lazy-instantiated IME-agnostic multi-field protocol bench.
 *
 * Cards are created lazily on first visibility (rather than instantiating all 80+ EditTexts
 * upfront), cached by `fieldId` to preserve entered text across filter switches, and paired
 * with a constant-height [ProtocolInspectorView] and zero-EditText [GroupPickerView].
 */
class TypeBenchView(
    context: Context,
    private val modalHost: ModalHost,
    initialCustomGroups: List<CustomFieldGroup>,
    private val onCustomGroupsChanged: (List<CustomFieldGroup>) -> Unit,
    private val onPickerVisibilityChanged: (Boolean) -> Unit,
    initialMetrics: UiMetrics? = null,
    initialStrings: AppStrings = AppStrings.ZH_CN,
) : FrameLayout(context) {

    private sealed interface FilterTab {
        data object All : FilterTab
        data object Core : FilterTab
        data class Category(val category: InputCategory) : FilterTab
        data class CustomGroup(val groupId: String) : FilterTab
    }

    private data class BenchVisualKey(
        val cursorShape: CursorShape,
        val cursorColor: Int,
        val tokens: DesignTokens,
        val metrics: UiMetrics,
        val language: ResolvedLanguage,
    )

    private class CardSlotView(
        context: Context,
        val spec: FieldSpec,
        val orderNumber: Int?,
        estimatedHeightPx: Int,
    ) : FrameLayout(context) {
        var mountedCard: FieldCardView? = null
            private set

        init {
            minimumHeight = estimatedHeightPx
        }

        fun mount(card: FieldCardView, matchParentHeight: Boolean) {
            if (mountedCard === card && card.parent === this) {
                card.setOrderBadge(orderNumber)
                return
            }
            (card.parent as? ViewGroup)?.removeView(card)
            removeAllViews()
            minimumHeight = 0
            card.setOrderBadge(orderNumber)
            addView(
                card,
                LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (matchParentHeight) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            mountedCard = card
        }

        fun unmount(): FieldCardView? {
            val prev = mountedCard ?: return null
            if (prev.parent === this) removeView(prev)
            mountedCard = null
            return prev
        }
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val cardCache = LinkedHashMap<String, FieldCardView>()
    private val sectionHeaderCache = LinkedHashMap<InputCategory, TextView>()
    private val visibleSpecsInOrder = mutableListOf<FieldSpec>()
    private val visibleSlotsInOrder = mutableListOf<CardSlotView>()
    private val slotByFieldId = LinkedHashMap<String, CardSlotView>()
    private val filterChipViews = mutableListOf<Pair<FilterTab, TextView>>()
    private val customGroups = mutableListOf<CustomFieldGroup>().apply { addAll(initialCustomGroups) }
    private val nonEmptyFieldIds = HashSet<String>()
    private val telemetryFieldIds = HashSet<String>()

    private var listRendered: Boolean = false
    private var renderedSidebarMode: Boolean = false
    private var renderedColumnCount: Int = 1
    private var renderedScale: Float = -1f
    private var activeFilter: FilterTab = FilterTab.All
    private var categoriesExpanded: Boolean = false
    private var focusedCard: FieldCardView? = null
    private var lastEventFieldId: String? = null

    private var currentProfile: ThemeStyleProfile = ThemeStyleProfile.defaultLight()
    private var currentTokens: DesignTokens = DesignTokens.of(false)
    private var currentMetrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
    private var strings: AppStrings = initialStrings
    private var visualStyleVersion: Long = 1L
    private var lastAppliedVisualKey: BenchVisualKey? = null
    private var visualsDirty: Boolean = false
    private var insetsDirty: Boolean = false
    private var inspectorBindScheduled: Boolean = false
    private val inspectorBindRunnable = Runnable {
        inspectorBindScheduled = false
        if (isAttachedToWindow) {
            inspectorView.bindEditor(focusedCard?.editor, null)
        }
    }
    private var leftInsetPx = 0
    private var topInsetPx = 0
    private var rightInsetPx = 0
    private var bottomInsetPx = 0

    private val focusSink: View
    private val mainWorkbench: LinearLayout
    private val sidebarPane: FrameLayout
    private val sidebarScroll: ScrollView
    private val sidebarGridContainer: LinearLayout
    private val sidebarDivider: View
    private val contentColumn: LinearLayout
    private val stickyHeader: LinearLayout
    private val topNavRow: LinearLayout
    private val filterScroll: SolidFadeHorizontalScrollView
    private val filterRow: LinearLayout
    private var addGroupBtn: TextView? = null
    private var categoriesToggleBtn: TextView? = null
    private var customDividerView: View? = null
    private var categoryDividerView: View? = null
    private val inspectorView: ProtocolInspectorView
    private val headerDivider: View

    private val scrollView: ScrollView
    private val listContainer: LinearLayout
    private val listSummaryBar: LinearLayout
    private val listSummaryTv: TextView
    private val editGroupBtn: TextView
    private val clearAllBtn: TextView
    private val emptyHintView: TextView

    private var pickerView: GroupPickerView? = null

    init {
        id = R.id.bench_root

        focusSink = View(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(focusSink, LayoutParams(1, 1))

        mainWorkbench = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isBaselineAligned = false
        }

        // Landscape left 2-column vertical group sidebar (intentionally leaves rail swipe unblocked)
        sidebarPane = FrameLayout(context).apply { visibility = View.GONE }
        sidebarScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
        }
        sidebarGridContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        sidebarScroll.addView(
            sidebarGridContainer,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        sidebarPane.addView(
            sidebarScroll,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        sidebarDivider = View(context).apply { visibility = View.GONE }

        contentColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        stickyHeader = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        topNavRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        filterScroll = SolidFadeHorizontalScrollView(context).apply {
            id = R.id.bench_filter_bar
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        filterScroll.addView(filterRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        topNavRow.addView(filterScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        stickyHeader.addView(topNavRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        inspectorView = ProtocolInspectorView(
            context = context,
            onResetFocusedTelemetry = {
                val card = focusedCard ?: return@ProtocolInspectorView
                if (!card.editor.hasTelemetry()) return@ProtocolInspectorView
                card.editor.resetTelemetry()
                telemetryFieldIds.remove(card.spec.id)
                if (lastEventFieldId == card.spec.id) lastEventFieldId = null
                card.refreshDynamicStatus()
                refreshSummaryBar()
                inspectorView.bindEditor(card.editor, null)
            },
            onStepField = { delta ->
                stepVisibleField(delta, showIme = true)
            },
            initialMetrics = currentMetrics,
            initialStrings = strings,
        )
        stickyHeader.addView(inspectorView)

        headerDivider = View(context)
        contentColumn.addView(stickyHeader, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        contentColumn.addView(headerDivider)

        scrollView = ScrollView(context).apply {
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = false
            setOnScrollChangeListener { _, _, _, _, _ ->
                hydrateVisibleSlots()
            }
        }
        listContainer = LinearLayout(context).apply {
            id = R.id.bench_list_container
            orientation = LinearLayout.VERTICAL
        }

        listSummaryBar = LinearLayout(context).apply {
            id = R.id.bench_summary_bar
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listSummaryTv = TextView(context).apply {
            id = R.id.bench_summary_text
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        editGroupBtn = TextView(context).apply {
            id = R.id.bench_edit_group_btn
            text = strings.benchEditGroup
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            visibility = View.GONE
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { activeCustomGroup()?.let { openGroupPicker(editGroup = it) } }
        }
        clearAllBtn = TextView(context).apply {
            id = R.id.bench_clear_btn
            text = strings.benchClearAllIdle
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { clearCurrentScopeFields() }
        }
        listSummaryBar.addView(listSummaryTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        listSummaryBar.addView(editGroupBtn)
        listSummaryBar.addView(clearAllBtn)

        emptyHintView = TextView(context).apply {
            text = strings.benchEmptyHint
            gravity = Gravity.CENTER
            visibility = View.GONE
        }

        scrollView.addView(listContainer, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        contentColumn.addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        mainWorkbench.addView(sidebarPane, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        mainWorkbench.addView(sidebarDivider, LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT))
        mainWorkbench.addView(contentColumn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(mainWorkbench, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        renderedSidebarMode = currentMetrics.useBenchLandscapeSidebar
        applyChromeStructureForMode()
        rebuildFilterChips()
    }

    override fun onDetachedFromWindow() {
        uiHandler.removeCallbacksAndMessages(null)
        removeCallbacks(inspectorBindRunnable)
        inspectorBindScheduled = false
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility == View.VISIBLE) {
            flushPendingVisualsIfVisible()
        }
    }

    private fun flushPendingVisualsIfVisible() {
        if (visibility != View.VISIBLE) return
        if (visualsDirty) {
            visualsDirty = false
            insetsDirty = false
            applyVisuals()
        } else if (insetsDirty) {
            insetsDirty = false
            applyInsetsOnly()
        }
    }

    private fun scheduleInspectorBind() {
        if (!isAttachedToWindow) {
            inspectorView.bindEditor(focusedCard?.editor, null)
            return
        }
        if (!inspectorBindScheduled) {
            inspectorBindScheduled = true
            postOnAnimation(inspectorBindRunnable)
        }
    }

    // ======================== Public API ========================

    fun ensureRendered() {
        if (visualsDirty) {
            visualsDirty = false
            insetsDirty = false
            applyVisuals()
        } else if (insetsDirty) {
            insetsDirty = false
            applyInsetsOnly()
        }
        if (!listRendered) {
            listRendered = true
            rebuildVisibleList()
        }
    }

    fun getInstantiatedCardCount(): Int = cardCache.size

    fun getRenderedColumnCount(): Int = renderedColumnCount

    fun isSidebarMode(): Boolean = renderedSidebarMode

    fun isInspectorSplitMode(): Boolean = inspectorView.isSplitLayout()

    fun isInspectorExpanded(): Boolean = inspectorView.isExpanded()

    fun setInspectorExpanded(expanded: Boolean) {
        inspectorView.setExpanded(expanded)
    }

    fun isCategoriesExpanded(): Boolean = categoriesExpanded

    fun setCategoriesExpanded(expanded: Boolean) {
        if (categoriesExpanded == expanded) return
        categoriesExpanded = expanded
        rebuildFilterChips()
        if (expanded && !renderedSidebarMode) {
            filterScroll.post {
                filterScroll.smoothScrollBy(currentMetrics.px(110f), 0)
            }
        }
    }

    fun getVisibleFieldIds(): List<String> = visibleSpecsInOrder.map { it.id }

    fun getFocusedFieldIndexInVisible(): Int {
        val focusedId = focusedCard?.spec?.id ?: return -1
        return visibleSpecsInOrder.indexOfFirst { it.id == focusedId }
    }

    fun stepVisibleField(delta: Int, showIme: Boolean = true): ProtocolEditText? {
        ensureRendered()
        closePicker()
        if (visibleSpecsInOrder.isEmpty()) return null
        val curIdx = getFocusedFieldIndexInVisible()
        val targetIdx = when {
            curIdx < 0 -> if (delta >= 0) 0 else visibleSpecsInOrder.lastIndex
            else -> (curIdx + delta).coerceIn(0, visibleSpecsInOrder.lastIndex)
        }
        return focusVisibleFieldAt(targetIdx, showIme = showIme)
    }

    fun focusVisibleFieldAt(index: Int, showIme: Boolean = true): ProtocolEditText? {
        ensureRendered()
        closePicker()
        val spec = visibleSpecsInOrder.getOrNull(index) ?: return null
        val target = ensureCardMountedForSpec(spec)
        target.editor.requestFocus()
        scrollToViewAndShowIme(target, target.editor, smooth = true, showIme = showIme)
        syncInspectorNavigationPosition()
        return target.editor
    }

    fun fillSamplesInCurrentScope(): Int {
        ensureRendered()
        var filled = 0
        visibleSpecsInOrder.forEach { spec ->
            if (spec.sampleText != null) {
                val card = ensureCardMountedForSpec(spec)
                if (card.editor.fillSampleText(resetEvents = false)) {
                    updateCardTrackedState(card)
                    filled++
                }
            }
        }
        inspectorView.bindEditor(focusedCard?.editor, null)
        return filled
    }

    fun openEditGroupPicker(groupId: String): Boolean {
        val group = customGroups.firstOrNull { it.id == groupId || it.name == groupId } ?: return false
        openGroupPicker(editGroup = group)
        return true
    }

    fun syncCustomGroups(groups: List<CustomFieldGroup>) {
        if (customGroups != groups) {
            customGroups.clear()
            customGroups.addAll(groups)
            val editingId = pickerView?.currentEditingGroupId()
            if (isPickerOpen() && editingId != null && customGroups.none { it.id == editingId }) {
                closePicker()
            }
            val lostActiveGroup = activeFilter is FilterTab.CustomGroup && activeCustomGroup() == null
            if (lostActiveGroup) {
                if (listRendered) resetAllFieldsAndUnfocus()
                activeFilter = FilterTab.All
            }
            rebuildFilterChips()
            if (listRendered) {
                rebuildVisibleList()
                if (lostActiveGroup) scrollView.scrollTo(0, 0)
            }
        }
    }

    fun render(
        profile: ThemeStyleProfile,
        tokens: DesignTokens,
        metrics: UiMetrics,
        leftInset: Int,
        topInset: Int,
        rightInset: Int,
        bottomInset: Int,
        strings: AppStrings = this.strings,
    ) {
        val insetsChanged = leftInsetPx != leftInset ||
            topInsetPx != topInset ||
            rightInsetPx != rightInset ||
            bottomInsetPx != bottomInset
        val nextKey = BenchVisualKey(
            cursorShape = profile.cursorShape,
            cursorColor = profile.cursorColor,
            tokens = tokens,
            metrics = metrics,
            language = strings.language,
        )
        val visualsChanged = lastAppliedVisualKey != nextKey
        currentProfile = profile
        currentTokens = tokens
        currentMetrics = metrics
        this.strings = strings
        leftInsetPx = leftInset
        topInsetPx = topInset
        rightInsetPx = rightInset
        bottomInsetPx = bottomInset

        if (!visualsChanged && !insetsChanged && !visualsDirty && !insetsDirty) return
        if (visibility != View.VISIBLE) {
            if (visualsChanged) visualsDirty = true
            if (insetsChanged) insetsDirty = true
            return
        }
        if (visualsChanged || visualsDirty) {
            visualsDirty = false
            insetsDirty = false
            applyVisuals()
        } else if (insetsChanged || insetsDirty) {
            insetsDirty = false
            applyInsetsOnly()
        }
    }

    fun updateInsets(
        metrics: UiMetrics,
        leftInset: Int,
        topInset: Int,
        rightInset: Int,
        bottomInset: Int,
    ) {
        val metricsChanged = currentMetrics != metrics
        val insetsChanged = leftInsetPx != leftInset ||
            topInsetPx != topInset ||
            rightInsetPx != rightInset ||
            bottomInsetPx != bottomInset
        currentMetrics = metrics
        leftInsetPx = leftInset
        topInsetPx = topInset
        rightInsetPx = rightInset
        bottomInsetPx = bottomInset
        if (!metricsChanged && !insetsChanged) return
        if (visibility != View.VISIBLE) {
            if (metricsChanged) visualsDirty = true
            insetsDirty = true
            return
        }
        if (metricsChanged) {
            visualsDirty = false
            insetsDirty = false
            applyVisuals()
        } else {
            insetsDirty = false
            applyInsetsOnly()
        }
    }

    fun isPickerOpen(): Boolean = pickerView?.visibility == View.VISIBLE

    fun closePicker(): Boolean {
        val pv = pickerView ?: return false
        if (pv.visibility != View.VISIBLE) return false
        pv.visibility = View.GONE
        mainWorkbench.visibility = View.VISIBLE
        onPickerVisibilityChanged(false)
        return true
    }

    fun openCreateGroupPicker() = openGroupPicker(editGroup = null)

    fun unfocusAndHideKeyboard(clearInspector: Boolean = false, hideKeyboard: Boolean = true) {
        val prev = focusedCard
        if (clearInspector) {
            focusedCard = null
        }
        focusSink.requestFocus()
        prev?.editor?.clearFocus()
        prev?.setFocusedVisual(false)
        if (clearInspector) {
            inspectorView.bindEditor(null, null)
        } else {
            inspectorView.bindEditor(focusedCard?.editor, null)
        }
        syncInspectorNavigationPosition()
        if (hideKeyboard) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(windowToken ?: prev?.editor?.windowToken, 0)
        }
    }

    private fun resetAllFieldsAndUnfocus() {
        unfocusAndHideKeyboard(clearInspector = true)
        cardCache.values.forEach { card ->
            uiHandler.removeCallbacksAndMessages(card)
            card.hideFeedback()
            if (!card.editor.text.isNullOrEmpty() || card.editor.hasTelemetry()) {
                card.editor.clearInput(
                    resetEvents = true,
                    restartIme = false,
                    recordClearedEvent = false,
                )
            }
            card.refreshDynamicStatus()
        }
        nonEmptyFieldIds.clear()
        telemetryFieldIds.clear()
        lastEventFieldId = null
    }

    private fun switchActiveFilter(next: FilterTab, resetState: Boolean = true) {
        if (activeFilter == next) return
        if (resetState && listRendered) {
            resetAllFieldsAndUnfocus()
        }
        activeFilter = next
        if (next is FilterTab.Category && !categoriesExpanded) {
            categoriesExpanded = true
            rebuildFilterChips()
        } else {
            refreshFilterChipVisuals()
        }
        if (listRendered) {
            rebuildVisibleList()
            scrollView.scrollTo(0, 0)
        }
    }

    fun selectFilter(filterKey: String?) {
        closePicker()
        val next = when {
            filterKey.isNullOrBlank() || filterKey.equals("all", true) -> FilterTab.All
            filterKey.equals("core", true) || filterKey == "核心" -> FilterTab.Core
            else -> {
                val byCustom = customGroups.firstOrNull {
                    it.id.equals(filterKey, true) || it.name.equals(filterKey, true)
                }
                if (byCustom != null) {
                    FilterTab.CustomGroup(byCustom.id)
                } else {
                    InputCategory.fromKey(filterKey)?.let { FilterTab.Category(it) } ?: FilterTab.All
                }
            }
        }
        switchActiveFilter(next, resetState = true)
    }

    fun findEditorById(fieldId: String): ProtocolEditText? {
        val spec = InputCatalog.byId(fieldId) ?: return null
        return getOrCreateCard(spec).editor
    }

    /** Passive lookup that never instantiates new UI cards (safe for wait/telemetry checks). */
    fun peekEditorById(fieldId: String): ProtocolEditText? = cardCache[fieldId]?.editor

    fun getFocusedEditor(): ProtocolEditText? = focusedCard?.editor
    fun getLastEventFieldId(): String? = lastEventFieldId

    fun focusAndScrollToField(fieldId: String, showIme: Boolean): ProtocolEditText? {
        val spec = InputCatalog.byId(fieldId) ?: return null
        ensureRendered()
        closePicker()

        val hidden = when (val f = activeFilter) {
            FilterTab.All -> false
            FilterTab.Core -> !spec.isCore
            is FilterTab.Category -> f.category != spec.category
            is FilterTab.CustomGroup -> {
                val g = customGroups.firstOrNull { it.id == f.groupId }
                g == null || fieldId !in g.fieldIds
            }
        }
        if (hidden) {
            switchActiveFilter(FilterTab.All, resetState = false)
        }

        val card = ensureCardMountedForSpec(spec)
        card.editor.requestFocus()
        scrollToViewAndShowIme(card, card.editor, smooth = false, showIme = showIme)
        return card.editor
    }

    private fun scrollToViewAndShowIme(
        targetView: View,
        editor: ProtocolEditText,
        smooth: Boolean,
        showIme: Boolean,
    ) {
        val performScroll = {
            hydrateVisibleSlots()
            val targetY = (cardTopInList(targetView) - currentMetrics.px(8f)).coerceAtLeast(0)
            if (smooth) {
                scrollView.smoothScrollTo(0, targetY)
            } else {
                scrollView.scrollTo(0, targetY)
            }
            hydrateVisibleSlots()
            if (showIme && editor.isFocused && editor.isAttachedToWindow) {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(editor, 0)
            }
        }
        if (scrollView.isLaidOut && targetView.isLaidOut && !scrollView.isLayoutRequested) {
            scrollView.post(performScroll)
        } else {
            OneShotPreDrawListener.add(scrollView) { performScroll() }
        }
    }

    fun clearAllFields(resetEvents: Boolean = false) {
        cardCache.values.forEach { card ->
            if (resetEvents) {
                uiHandler.removeCallbacksAndMessages(card)
                card.hideFeedback()
            }
            if (!card.editor.text.isNullOrEmpty() || (resetEvents && card.editor.hasTelemetry())) {
                card.editor.clearInput(
                    resetEvents = resetEvents,
                    restartIme = card.editor.isFocused,
                    recordClearedEvent = !resetEvents,
                )
            }
            card.refreshDynamicStatus()
        }
        nonEmptyFieldIds.clear()
        if (resetEvents) {
            telemetryFieldIds.clear()
            lastEventFieldId = null
        }
        refreshSummaryBar()
        inspectorView.bindEditor(focusedCard?.editor, null)
    }

    fun applyFieldSimulationOverride(
        fieldId: String,
        specOverride: FieldSpec? = null,
        icPolicy: InputConnectionPolicy? = null,
        triggers: List<HostTriggerRule>? = null,
        note: String? = null,
        clearNoteIfNull: Boolean = false,
    ): ProtocolEditText? {
        val baseSpec = InputCatalog.byId(fieldId) ?: return null
        val card = getOrCreateCard(baseSpec)
        val ed = card.editor
        if (specOverride != null && specOverride != ed.currentSpec) {
            ed.enableNestedVerticalScroll = specOverride.multiLine
            ed.applyFieldSpec(
                spec = specOverride,
                multiLineMinLines = if (specOverride.multiLine) 2 else null,
                multiLineMaxLines = if (specOverride.multiLine) 4 else null,
                restartInput = true,
                note = note,
            )
        } else if (note != null || clearNoteIfNull) {
            ed.callerNote = note
        }
        if (icPolicy != null || triggers != null) {
            ed.applySimulationConfig(
                policy = icPolicy ?: ed.icPolicy,
                triggers = triggers ?: emptyList(),
            )
        }
        card.refreshDynamicStatus()
        return ed
    }

    fun resetSimulationOverrides() {
        cardCache.values.forEach { card ->
            if (card.editor.currentSpec != card.spec) {
                card.editor.enableNestedVerticalScroll = card.spec.multiLine
                card.editor.applyFieldSpec(
                    spec = card.spec,
                    multiLineMinLines = if (card.spec.multiLine) 2 else null,
                    multiLineMaxLines = if (card.spec.multiLine) 4 else null,
                    restartInput = false,
                )
            } else {
                card.editor.clearSimulationConfig()
                card.editor.callerNote = null
            }
            card.refreshDynamicStatus()
        }
    }

    fun getActiveFilterKey(): String = when (val f = activeFilter) {
        FilterTab.All -> "all"
        FilterTab.Core -> "core"
        is FilterTab.Category -> f.category.key
        is FilterTab.CustomGroup -> f.groupId
    }

    // ======================== Lazy Card Factory & Slot Hydration ========================

    private fun syncCardStyleIfNeeded(card: FieldCardView) {
        if (card.appliedStyleVersion != visualStyleVersion) {
            card.applyStyle(
                uiMetrics = currentMetrics,
                designTokens = currentTokens,
                cursorShape = currentProfile.cursorShape,
                cursorColor = currentProfile.cursorColor,
                appStrings = strings,
            )
            card.appliedStyleVersion = visualStyleVersion
        }
    }

    private fun ensureSlotMounted(slot: CardSlotView): FieldCardView {
        val existing = slot.mountedCard
        if (existing != null) {
            syncCardStyleIfNeeded(existing)
            return existing
        }
        val card = getOrCreateCard(slot.spec)
        slot.mount(card, matchParentHeight = renderedColumnCount > 1)
        return card
    }

    private fun ensureCardMountedForSpec(spec: FieldSpec): FieldCardView {
        val slot = slotByFieldId[spec.id]
        return if (slot != null) {
            ensureSlotMounted(slot)
        } else {
            getOrCreateCard(spec)
        }
    }

    private fun estimateSlotHeightPx(spec: FieldSpec): Int {
        val compact = currentMetrics.useBenchCompactCardHeader
        val heightPt = when {
            spec.multiLine && compact -> 142f
            spec.multiLine -> 162f
            compact -> 108f
            else -> 128f
        }
        return currentMetrics.px(heightPt)
    }

    private fun hydrateVisibleSlots() {
        if (!listRendered || visibleSlotsInOrder.isEmpty()) return
        val viewportH = scrollView.height
        if (viewportH <= 0) return
        val scrollY = scrollView.scrollY
        val bufferPx = maxOf((viewportH * 0.85f).toInt(), currentMetrics.px(360f))
        val visTop = scrollY - bufferPx
        val visBottom = scrollY + viewportH + bufferPx
        for (slot in visibleSlotsInOrder) {
            val top = cardTopInList(slot)
            val bottom = top + slot.height.coerceAtLeast(slot.minimumHeight)
            if (bottom < visTop) continue
            if (top > visBottom) break
            ensureSlotMounted(slot)
        }
    }

    private fun getOrCreateCard(spec: FieldSpec): FieldCardView {
        cardCache[spec.id]?.let { existing ->
            syncCardStyleIfNeeded(existing)
            return existing
        }
        val card = FieldCardView(
            context = context,
            spec = spec,
            initialMetrics = currentMetrics,
            initialTokens = currentTokens,
            initialCursorShape = currentProfile.cursorShape,
            initialCursorColor = currentProfile.cursorColor,
            initialStrings = strings,
        ).apply {
            appliedStyleVersion = visualStyleVersion
        }

        card.editor.onUnfocusRequested = {
            unfocusAndHideKeyboard(clearInspector = false)
        }

        card.editor.setOnEditorActionListener { _, actionId, _ ->
            lastEventFieldId = spec.id
            val masked = actionId and EditorInfo.IME_MASK_ACTION
            showInlineCardFeedback(card, "EditorAction: ${EditorInfoCodec.actionName(actionId, strings.language)}")
            when (masked) {
                EditorInfo.IME_ACTION_NEXT -> {
                    moveToAdjacentVisible(card, +1)
                    true
                }
                EditorInfo.IME_ACTION_PREVIOUS -> {
                    moveToAdjacentVisible(card, -1)
                    true
                }
                EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_DONE,
                -> true
                else -> actionId != EditorInfo.IME_ACTION_UNSPECIFIED && actionId != EditorInfo.IME_ACTION_NONE
            }
        }

        card.editor.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                val switched = focusedCard !== card
                val prev = focusedCard
                focusedCard = card
                if (prev != null && prev !== card) prev.setFocusedVisual(false)
                if (switched && card.editor.hasTelemetry()) {
                    card.editor.resetTelemetry()
                }
                card.setFocusedVisual(true)
                updateCardTrackedState(card)
                syncInspectorNavigationPosition()
                inspectorView.bindEditor(card.editor, null)
            } else if (focusedCard === card) {
                card.setFocusedVisual(false)
                inspectorView.bindEditor(card.editor, null)
            }
        }

        card.editor.onTelemetryUpdated = { ed, event ->
            if (ed.isFocused && focusedCard !== card) {
                val prev = focusedCard
                focusedCard = card
                prev?.setFocusedVisual(false)
                card.setFocusedVisual(true)
            }
            if (event != null && event.type != TelemetryEventType.INPUT_CONNECTION_CREATED) {
                lastEventFieldId = spec.id
            }
            updateCardTrackedState(card)
            if (event != null) {
                when (event.type) {
                    TelemetryEventType.COMMIT_NEWLINE -> showInlineCardFeedback(card, strings.benchFeedbackNewline)
                    TelemetryEventType.KEY_EVENT -> showInlineCardFeedback(card, "KeyEvent: ${event.detail}")
                    TelemetryEventType.SET_SELECTION -> showInlineCardFeedback(card, event.detail)
                    TelemetryEventType.QUIRK_TRIGGERED -> showInlineCardFeedback(card, event.detail)
                    TelemetryEventType.CLEARED -> showInlineCardFeedback(card, strings.benchFeedbackClearedZero)
                }
            }
            if (focusedCard === card) {
                scheduleInspectorBind()
            }
        }

        card.onCardCleared = { clearedText ->
            if (lastEventFieldId == spec.id) lastEventFieldId = null
            updateCardTrackedState(card)
            showInlineCardFeedback(card, if (clearedText) strings.benchFeedbackCleared else strings.benchFeedbackEventsCleared)
            if (focusedCard === card) {
                inspectorView.bindEditor(card.editor, null)
            }
        }

        cardCache[spec.id] = card
        return card
    }

    private fun updateCardTrackedState(card: FieldCardView) {
        card.refreshDynamicStatus()
        val hasText = !card.editor.text.isNullOrEmpty()
        val hasTel = card.editor.hasTelemetry()
        val textChanged = if (hasText) nonEmptyFieldIds.add(card.spec.id) else nonEmptyFieldIds.remove(card.spec.id)
        val telChanged = if (hasTel) telemetryFieldIds.add(card.spec.id) else telemetryFieldIds.remove(card.spec.id)
        if (textChanged || telChanged) refreshSummaryBar()
    }

    private fun showInlineCardFeedback(card: FieldCardView, message: String) {
        card.showFeedback(message)
        uiHandler.removeCallbacksAndMessages(card)
        uiHandler.postAtTime({ card.hideFeedback() }, card, SystemClock.uptimeMillis() + 3000L)
    }

    private fun moveToAdjacentVisible(from: FieldCardView, step: Int): Boolean {
        val curIdx = visibleSpecsInOrder.indexOfFirst { it.id == from.spec.id }
        if (curIdx < 0) return false
        val targetSpec = visibleSpecsInOrder.getOrNull(curIdx + step) ?: return false
        val target = ensureCardMountedForSpec(targetSpec)
        target.editor.requestFocus()
        scrollToViewAndShowIme(target, target.editor, smooth = true, showIme = false)
        return true
    }

    private fun cardTopInList(view: View): Int {
        var top = view.top
        var parent = view.parent
        while (parent is View && parent !== listContainer) {
            top += parent.top
            parent = parent.parent
        }
        return top
    }

    private fun clearCurrentScopeFields() {
        visibleSpecsInOrder.forEach { spec ->
            val card = cardCache[spec.id] ?: return@forEach
            uiHandler.removeCallbacksAndMessages(card)
            card.hideFeedback()
            if (!card.editor.text.isNullOrEmpty() || card.editor.hasTelemetry()) {
                card.editor.clearInput(resetEvents = true, restartIme = card.editor.isFocused, recordClearedEvent = false)
                nonEmptyFieldIds.remove(card.spec.id)
                telemetryFieldIds.remove(card.spec.id)
                if (lastEventFieldId == card.spec.id) lastEventFieldId = null
                card.refreshDynamicStatus()
            }
        }
        refreshSummaryBar()
        inspectorView.bindEditor(focusedCard?.editor, null)
    }

    private fun syncInspectorNavigationPosition() {
        inspectorView.updateNavigationPosition(
            focusedIndex = getFocusedFieldIndexInVisible(),
            visibleCount = visibleSpecsInOrder.size,
        )
    }

    // ======================== Custom Groups & Picker ========================

    private fun activeCustomGroup(): CustomFieldGroup? {
        val tab = activeFilter as? FilterTab.CustomGroup ?: return null
        return customGroups.firstOrNull { it.id == tab.groupId }
    }

    private fun openGroupPicker(editGroup: CustomFieldGroup?) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)

        val pv = pickerView ?: GroupPickerView(
            context = context,
            onCancel = { closePicker() },
            onRequestSave = { editing, ids -> promptGroupNameAndSave(editing, ids) },
            onRequestDelete = { group -> confirmDeleteGroup(group, alsoClosePicker = true) },
            initialMetrics = currentMetrics,
            initialStrings = strings,
        ).also { created ->
            pickerView = created
            addView(created, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        pv.updateInsets(currentMetrics, leftInsetPx, topInsetPx, rightInsetPx, bottomInsetPx)
        pv.render(currentTokens, currentMetrics, refreshSelection = false, newStrings = strings)
        if (editGroup != null) pv.openForEdit(editGroup) else pv.openForCreate()
        mainWorkbench.visibility = View.GONE
        pv.visibility = View.VISIBLE
        onPickerVisibilityChanged(true)
    }

    private fun promptGroupNameAndSave(editingGroup: CustomFieldGroup?, orderedFieldIds: List<String>) {
        if (orderedFieldIds.isEmpty()) return
        val isEdit = editingGroup != null
        val fieldCount = orderedFieldIds.size
        GroupNameModal(
            context = context,
            modalHost = modalHost,
            title = if (isEdit) strings.groupSaveEditTitle else strings.groupSaveNewTitle,
            subtitle = strings.groupSaveSub(fieldCount),
            initialName = editingGroup?.name.orEmpty(),
            suggestedName = if (isEdit) null else CustomFieldGroup.suggestDefaultName(customGroups),
            existingNames = customGroups.map { it.name }.toSet(),
            confirmLabel = strings.modalSave,
            tokens = currentTokens,
            metrics = currentMetrics,
            strings = strings,
            titleProvider = { s -> if (isEdit) s.groupSaveEditTitle else s.groupSaveNewTitle },
            subtitleProvider = { s -> s.groupSaveSub(fieldCount) },
            confirmLabelProvider = { s -> s.modalSave },
            onConfirm = { enteredName ->
                val saved = if (editingGroup != null) {
                    val idx = customGroups.indexOfFirst { it.id == editingGroup.id }
                    if (idx < 0) {
                        closePicker()
                        return@GroupNameModal
                    }
                    val updated = customGroups[idx].copy(name = enteredName, fieldIds = orderedFieldIds)
                    customGroups[idx] = updated
                    updated
                } else {
                    CustomFieldGroup(
                        id = "grp_${UUID.randomUUID().toString().take(8)}",
                        name = enteredName,
                        fieldIds = orderedFieldIds,
                    ).also { customGroups += it }
                }
                if (listRendered) resetAllFieldsAndUnfocus()
                activeFilter = FilterTab.CustomGroup(saved.id)
                rebuildFilterChips()
                closePicker()
                if (listRendered) {
                    rebuildVisibleList()
                    scrollView.scrollTo(0, 0)
                }
                onCustomGroupsChanged(customGroups.toList())
            },
        ).show()
    }

    private fun showGroupActions(group: CustomFieldGroup) {
        GroupActionsModal(
            context = context,
            modalHost = modalHost,
            group = group,
            tokens = currentTokens,
            metrics = currentMetrics,
            strings = strings,
            onEditMembers = { openGroupPicker(editGroup = group) },
            onRename = {
                val fieldCount = group.fieldIds.size
                GroupNameModal(
                    context = context,
                    modalHost = modalHost,
                    title = strings.groupRenameTitle,
                    subtitle = strings.groupRenameSub(fieldCount),
                    initialName = group.name,
                    existingNames = customGroups.map { it.name }.toSet(),
                    confirmLabel = strings.modalConfirm,
                    tokens = currentTokens,
                    metrics = currentMetrics,
                    strings = strings,
                    titleProvider = { s -> s.groupRenameTitle },
                    subtitleProvider = { s -> s.groupRenameSub(fieldCount) },
                    confirmLabelProvider = { s -> s.modalConfirm },
                    onConfirm = { newName ->
                        val idx = customGroups.indexOfFirst { it.id == group.id }
                        if (idx >= 0) {
                            customGroups[idx] = customGroups[idx].copy(name = newName)
                            rebuildFilterChips()
                            refreshSummaryBar()
                            onCustomGroupsChanged(customGroups.toList())
                        }
                    },
                ).show()
            },
            onDelete = { confirmDeleteGroup(group, alsoClosePicker = false) },
        ).show()
    }

    private fun confirmDeleteGroup(group: CustomFieldGroup, alsoClosePicker: Boolean) {
        ConfirmModal(
            context = context,
            modalHost = modalHost,
            title = strings.groupDeleteTitle(group.name),
            message = strings.groupDeleteMessage,
            positiveLabel = strings.modalDelete,
            tokens = currentTokens,
            metrics = currentMetrics,
            strings = strings,
            titleProvider = { s -> s.groupDeleteTitle(group.name) },
            messageProvider = { s -> s.groupDeleteMessage },
            positiveLabelProvider = { s -> s.modalDelete },
            onConfirm = {
                val removed = customGroups.removeAll { it.id == group.id }
                if (!removed) {
                    if (alsoClosePicker) closePicker()
                    return@ConfirmModal
                }
                val deletedActive = (activeFilter as? FilterTab.CustomGroup)?.groupId == group.id
                if (deletedActive) {
                    if (listRendered) resetAllFieldsAndUnfocus()
                    activeFilter = FilterTab.All
                }
                if (alsoClosePicker) closePicker()
                rebuildFilterChips()
                if (listRendered) {
                    rebuildVisibleList()
                    if (deletedActive) scrollView.scrollTo(0, 0)
                }
                onCustomGroupsChanged(customGroups.toList())
            },
        ).show()
    }

    // ======================== Filter Strip / Sidebar & List Assembly ========================

    private fun applyChromeStructureForMode() {
        val sidebar = renderedSidebarMode
        mainWorkbench.orientation = if (sidebar) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        sidebarPane.visibility = if (sidebar) View.VISIBLE else View.GONE
        sidebarDivider.visibility = if (sidebar) View.VISIBLE else View.GONE
        topNavRow.visibility = if (sidebar) View.GONE else View.VISIBLE
        contentColumn.layoutParams = if (sidebar) {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        filterScroll.id = if (sidebar) View.NO_ID else R.id.bench_filter_bar
        sidebarScroll.id = if (sidebar) R.id.bench_filter_bar else View.NO_ID
    }

    private fun syncSidebarModeIfNeeded(): Boolean {
        val nextSidebar = currentMetrics.useBenchLandscapeSidebar
        if (nextSidebar == renderedSidebarMode) return false
        renderedSidebarMode = nextSidebar
        applyChromeStructureForMode()
        rebuildFilterChips()
        scrollActiveFilterChipIntoView()
        return true
    }

    private fun scrollActiveFilterChipIntoView() {
        val chip = filterChipViews.firstOrNull { it.first == activeFilter }?.second ?: return
        if (renderedSidebarMode) {
            sidebarScroll.post {
                val targetY = (chip.top - (sidebarScroll.height - chip.height) / 2).coerceAtLeast(0)
                sidebarScroll.scrollTo(0, targetY)
            }
        } else {
            filterScroll.post {
                val targetX = (chip.left - (filterScroll.width - chip.width) / 2).coerceAtLeast(0)
                filterScroll.scrollTo(targetX, 0)
            }
        }
    }

    private fun rebuildFilterChips() {
        filterRow.removeAllViews()
        sidebarGridContainer.removeAllViews()
        filterChipViews.clear()
        categoriesToggleBtn = null
        customDividerView = null
        categoryDividerView = null

        val addBtn = TextView(context).apply {
            id = R.id.bench_add_group_btn
            text = strings.benchAddGroup
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = false
            setOnClickListener { openGroupPicker(editGroup = null) }
        }
        addGroupBtn = addBtn

        val toggleBtn = TextView(context).apply {
            id = R.id.bench_categories_toggle_btn
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { setCategoriesExpanded(!categoriesExpanded) }
        }
        categoriesToggleBtn = toggleBtn

        if (renderedSidebarMode) {
            sidebarGridContainer.addView(addBtn)

            val allChip = createFilterChip(FilterTab.All, "${strings.benchAll} (${InputCatalog.all.size})", null)
            val coreChip = createFilterChip(FilterTab.Core, "${strings.benchCore} (${InputCatalog.coreSpecs().size})", null)
            filterChipViews += FilterTab.All to allChip
            filterChipViews += FilterTab.Core to coreChip
            sidebarGridContainer.addView(allChip)
            sidebarGridContainer.addView(coreChip)

            if (customGroups.isNotEmpty()) {
                val sep = View(context)
                customDividerView = sep
                sidebarGridContainer.addView(sep)

                customGroups.forEach { group ->
                    val tab = FilterTab.CustomGroup(group.id)
                    val chip = createFilterChip(tab, "${group.name} (${group.fieldIds.size})") {
                        showGroupActions(group)
                    }
                    filterChipViews += tab to chip
                    sidebarGridContainer.addView(chip)
                }
            }

            val catSep = View(context)
            categoryDividerView = catSep
            sidebarGridContainer.addView(catSep)
            sidebarGridContainer.addView(toggleBtn)

            if (categoriesExpanded) {
                InputCategory.entries.forEach { cat ->
                    val count = InputCatalog.filter(category = cat).size
                    val tab = FilterTab.Category(cat)
                    val chip = createFilterChip(tab, "${strings.categoryShortTitle(cat)} ($count)", null)
                    filterChipViews += tab to chip
                    sidebarGridContainer.addView(chip)
                }
            }
        } else {
            filterRow.addView(addBtn)

            customGroups.forEach { group ->
                val tab = FilterTab.CustomGroup(group.id)
                val chip = createFilterChip(tab, "${group.name} (${group.fieldIds.size})") { showGroupActions(group) }
                filterChipViews += tab to chip
                filterRow.addView(chip)
            }

            if (customGroups.isNotEmpty()) {
                val sep = View(context)
                customDividerView = sep
                filterRow.addView(sep)
            }

            listOf(
                FilterTab.All to "${strings.benchAll} (${InputCatalog.all.size})",
                FilterTab.Core to "${strings.benchCore} (${InputCatalog.coreSpecs().size})",
            ).forEach { (tab, label) ->
                val chip = createFilterChip(tab, label, null)
                filterChipViews += tab to chip
                filterRow.addView(chip)
            }

            val catSep = View(context)
            categoryDividerView = catSep
            filterRow.addView(catSep)
            filterRow.addView(toggleBtn)

            if (categoriesExpanded) {
                InputCategory.entries.forEach { cat ->
                    val count = InputCatalog.filter(category = cat).size
                    val tab = FilterTab.Category(cat)
                    val chip = createFilterChip(tab, "${strings.categoryShortTitle(cat)} ($count)", null)
                    filterChipViews += tab to chip
                    filterRow.addView(chip)
                }
            }
        }

        refreshFilterChipVisuals()
    }

    private fun createFilterChip(tab: FilterTab, label: String, onLongPress: (() -> Unit)?): TextView =
        TextView(context).apply {
            text = label
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = false
            setOnClickListener {
                switchActiveFilter(tab, resetState = true)
            }
            if (onLongPress != null) {
                isLongClickable = true
                setOnLongClickListener {
                    onLongPress()
                    true
                }
            }
        }

    private fun refreshFilterChipVisuals() {
        val m = currentMetrics
        val t = currentTokens
        val sidebar = renderedSidebarMode

        val textPt = if (sidebar) 12f else 12.5f
        val padH = m.px(if (sidebar) 8f else 11f)
        val padV = m.px(6f)
        val chipRadius = if (sidebar) RadiusTokens.TILE else RadiusTokens.CHIP
        val minCellH = if (sidebar) m.px(32f) else 0
        val gap = m.px(7f)

        addGroupBtn?.let { btn ->
            btn.setScaledTextSize(m, textPt)
            btn.setPadding(padH, padV, padH, padV)
            btn.minHeight = minCellH
            btn.setTextColor(t.accent)
            UiPrimitives.applySquircleBg(
                btn,
                m,
                fillColor = t.accentSoft,
                radiusPt = chipRadius,
                strokeColor = ColorMath.withAlpha(t.accent, if (t.isDark) 105 else 75),
                strokePt = 1f,
                pressOverlayColor = t.pressOverlay,
            )
        }

        listOfNotNull(customDividerView, categoryDividerView).forEach { sep ->
            if (sidebar) {
                sep.setBackgroundColor(t.divider)
                sep.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m.hairlinePx).apply {
                    topMargin = m.px(8f)
                    bottomMargin = m.px(2f)
                }
            } else {
                sep.setBackgroundColor(t.borderStrong)
                sep.layoutParams = LinearLayout.LayoutParams(m.hairlinePx, m.px(16f)).apply {
                    marginStart = m.px(9f)
                    marginEnd = m.px(2f)
                }
            }
        }

        categoriesToggleBtn?.let { btn ->
            val activeCat = (activeFilter as? FilterTab.Category)?.category
            btn.text = when {
                categoriesExpanded -> if (sidebar) "${strings.benchCategories} ▾" else "${strings.benchCategories} ◂"
                activeCat != null -> "${strings.categoryShortTitle(activeCat)} ▸"
                else -> "${strings.benchCategories} ▸"
            }
            btn.setScaledTextSize(m, textPt)
            btn.setPadding(padH, padV, padH, padV)
            btn.minHeight = minCellH
            if (!sidebar) {
                btn.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = gap
                }
            }
            when {
                !categoriesExpanded && activeCat != null -> {
                    UiPrimitives.applySquircleBg(
                        btn,
                        m,
                        fillColor = t.accentSoft,
                        radiusPt = chipRadius,
                        strokeColor = ColorMath.withAlpha(t.accent, if (t.isDark) 105 else 75),
                        strokePt = 1f,
                        pressOverlayColor = t.pressOverlay,
                    )
                    btn.setTextColor(t.accent)
                }
                categoriesExpanded -> {
                    UiPrimitives.applySquircleBg(
                        btn,
                        m,
                        fillColor = t.surfaceCard,
                        radiusPt = chipRadius,
                        strokeColor = t.borderStrong,
                        strokePt = StrokeTokens.STANDARD,
                        pressOverlayColor = t.pressOverlay,
                    )
                    btn.setTextColor(t.textPrimary)
                }
                else -> {
                    UiPrimitives.applySquircleBg(
                        btn,
                        m,
                        fillColor = t.surfacePill,
                        radiusPt = chipRadius,
                        strokeColor = t.borderSubtle,
                        strokePt = StrokeTokens.SUBTLE,
                        pressOverlayColor = t.pressOverlay,
                    )
                    btn.setTextColor(t.textSecondary)
                }
            }
        }

        filterChipViews.forEach { (tab, chip) ->
            chip.setScaledTextSize(m, textPt)
            chip.setPadding(padH, padV, padH, padV)
            chip.minHeight = minCellH
            if (!sidebar) {
                chip.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = gap
                }
            }
            val selected = tab == activeFilter
            val isCustom = tab is FilterTab.CustomGroup
            when {
                selected -> {
                    UiPrimitives.applySquircleBg(chip, m, t.accent, chipRadius, pressOverlayColor = t.accentPressed)
                    chip.setTextColor(t.textOnAccent)
                }
                isCustom -> {
                    UiPrimitives.applySquircleBg(
                        chip,
                        m,
                        fillColor = t.surfaceCustomChip,
                        radiusPt = chipRadius,
                        strokeColor = ColorMath.withAlpha(t.accent, if (t.isDark) 95 else 70),
                        strokePt = 1f,
                        pressOverlayColor = t.pressOverlay,
                    )
                    chip.setTextColor(t.accent)
                }
                else -> {
                    UiPrimitives.applySquircleBg(
                        chip,
                        m,
                        fillColor = t.surfaceCard,
                        radiusPt = chipRadius,
                        strokeColor = t.borderSubtle,
                        strokePt = 1f,
                        pressOverlayColor = t.pressOverlay,
                    )
                    chip.setTextColor(t.textPrimary)
                }
            }
        }

        if (sidebar) {
            val rowGap = m.px(6f)
            for (i in 0 until sidebarGridContainer.childCount) {
                val child = sidebarGridContainer.getChildAt(i)
                if (child === customDividerView || child === categoryDividerView) continue
                child.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = if (i == 0) 0 else rowGap
                }
            }
        }
    }

    private fun rebuildVisibleList() {
        if (!listRendered) return
        val prevFocused = focusedCard
        val prevFocusedId = prevFocused?.spec?.id
        val restoreEditorFocus = prevFocused?.editor?.isFocused == true

        visibleSlotsInOrder.forEach { slot -> slot.unmount() }
        listContainer.removeAllViews()
        visibleSpecsInOrder.clear()
        visibleSlotsInOrder.clear()
        slotByFieldId.clear()

        listContainer.addView(listSummaryBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val customGroup = activeCustomGroup()
        val columns = currentMetrics.benchColumnCount
        val rowGap = currentMetrics.px(12f)
        val colGap = currentMetrics.px(12f)
        renderedColumnCount = columns
        renderedScale = currentMetrics.scale

        if (customGroup != null) {
            val validSpecs = customGroup.fieldIds.mapNotNull { InputCatalog.byId(it) }
            val slots = validSpecs.mapIndexed { idx, spec ->
                CardSlotView(context, spec, orderNumber = idx + 1, estimatedHeightPx = estimateSlotHeightPx(spec))
            }
            addSlotGrid(
                slots = slots,
                columns = columns,
                firstRowTopMarginPx = currentMetrics.px(6f),
                rowGapPx = rowGap,
                colGapPx = colGap,
            )
        } else {
            val catFilter = (activeFilter as? FilterTab.Category)?.category
            val coreOnly = activeFilter == FilterTab.Core
            val groups = InputCatalog.grouped(filterCategory = catFilter, coreOnly = coreOnly)
            groups.forEachIndexed { secIdx, (category, specs) ->
                val header = sectionHeaderCache.getOrPut(category) {
                    UiPrimitives.sectionHeader(context, "", currentTokens, currentMetrics)
                }
                header.text = "${strings.categoryTitle(category)} (${specs.size})"
                header.setScaledTextSize(currentMetrics, 13f)
                header.setTextColor(currentTokens.textSecondary)
                header.setPadding(
                    currentMetrics.px(4f),
                    currentMetrics.px(if (secIdx == 0) 8f else 22f),
                    currentMetrics.px(4f),
                    currentMetrics.px(8f),
                )
                listContainer.addView(header)

                val slots = specs.map { spec ->
                    CardSlotView(context, spec, orderNumber = null, estimatedHeightPx = estimateSlotHeightPx(spec))
                }
                addSlotGrid(
                    slots = slots,
                    columns = columns,
                    firstRowTopMarginPx = 0,
                    rowGapPx = rowGap,
                    colGapPx = colGap,
                )
            }
        }

        // Eagerly hydrate the opening viewport slots + previously focused slot so the first frame
        // renders smoothly without blank placeholders, leaving off-screen cards lazily uninstantiated.
        val eagerCount = if (columns > 1) INITIAL_EAGER_SLOTS_TWO_COL else INITIAL_EAGER_SLOTS_ONE_COL
        val limit = minOf(eagerCount, visibleSlotsInOrder.size)
        for (i in 0 until limit) {
            ensureSlotMounted(visibleSlotsInOrder[i])
        }
        val prevFocusedSlot = prevFocusedId?.let { slotByFieldId[it] }
        if (prevFocusedSlot != null) {
            ensureSlotMounted(prevFocusedSlot)
        }

        if (prevFocused != null && prevFocusedSlot == null) {
            prevFocused.setFocusedVisual(false)
            focusedCard = null
            inspectorView.bindEditor(null, null)
            focusSink.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(windowToken ?: prevFocused.editor.windowToken, 0)
        } else if (prevFocused != null && restoreEditorFocus && !prevFocused.editor.isFocused) {
            prevFocused.editor.requestFocus()
        }
        emptyHintView.visibility = if (visibleSpecsInOrder.isEmpty()) View.VISIBLE else View.GONE
        listContainer.addView(emptyHintView)
        syncInspectorNavigationPosition()
        refreshSummaryBar()
        OneShotPreDrawListener.add(scrollView) { hydrateVisibleSlots() }
    }

    private fun addSlotGrid(
        slots: List<CardSlotView>,
        columns: Int,
        firstRowTopMarginPx: Int,
        rowGapPx: Int,
        colGapPx: Int,
    ) {
        if (slots.isEmpty()) return
        if (columns <= 1) {
            slots.forEachIndexed { idx, slot ->
                visibleSpecsInOrder += slot.spec
                visibleSlotsInOrder += slot
                slotByFieldId[slot.spec.id] = slot
                listContainer.addView(
                    slot,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = if (idx == 0) firstRowTopMarginPx else rowGapPx
                    },
                )
            }
            return
        }

        val halfGapStart = colGapPx / 2
        val halfGapEnd = colGapPx - halfGapStart
        var rowIdx = 0
        var i = 0
        while (i < slots.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            val leftSlot = slots[i]
            visibleSpecsInOrder += leftSlot.spec
            visibleSlotsInOrder += leftSlot
            slotByFieldId[leftSlot.spec.id] = leftSlot
            row.addView(
                leftSlot,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginEnd = halfGapStart
                },
            )

            if (i + 1 < slots.size) {
                val rightSlot = slots[i + 1]
                visibleSpecsInOrder += rightSlot.spec
                visibleSlotsInOrder += rightSlot
                slotByFieldId[rightSlot.spec.id] = rightSlot
                row.addView(
                    rightSlot,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        marginStart = halfGapEnd
                    },
                )
            } else {
                row.addView(
                    View(context),
                    LinearLayout.LayoutParams(0, 0, 1f).apply {
                        marginStart = halfGapEnd
                    },
                )
            }

            listContainer.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = if (rowIdx == 0) firstRowTopMarginPx else rowGapPx
                },
            )
            rowIdx++
            i += 2
        }
    }

    private fun refreshSummaryBar() {
        val t = currentTokens
        val m = currentMetrics
        val customGroup = activeCustomGroup()
        val nonEmptyCount = visibleSpecsInOrder.count { it.id in nonEmptyFieldIds }
        val telemetryCount = visibleSpecsInOrder.count { it.id in telemetryFieldIds }
        val hasNonEmpty = nonEmptyCount > 0
        val canClear = hasNonEmpty || telemetryCount > 0

        val statusPart = when {
            hasNonEmpty -> strings.benchStatusFilled(nonEmptyCount)
            telemetryCount > 0 -> strings.benchStatusEvents(telemetryCount)
            else -> strings.benchStatusAllEmpty
        }
        val count = visibleSpecsInOrder.size
        listSummaryTv.text = when (val f = activeFilter) {
            is FilterTab.CustomGroup -> if (customGroup != null) {
                strings.benchSummaryCustom(customGroup.name, count, statusPart)
            } else {
                strings.benchSummaryCurrent(count, statusPart)
            }
            is FilterTab.Category -> strings.benchSummaryNamed(strings.categoryTitle(f.category), count, statusPart)
            FilterTab.Core -> strings.benchSummaryNamed(strings.benchCore, count, statusPart)
            FilterTab.All -> strings.benchSummaryNamed(strings.benchAll, count, statusPart)
        }
        listSummaryTv.setScaledTextSize(m, 12.5f)
        listSummaryTv.setTextColor(t.textSecondary)

        editGroupBtn.text = strings.benchEditGroup
        editGroupBtn.visibility = if (customGroup != null) View.VISIBLE else View.GONE
        if (customGroup != null) {
            editGroupBtn.setScaledTextSize(m, 12f)
            editGroupBtn.setPadding(m.px(9f), m.px(4f), m.px(9f), m.px(4f))
            editGroupBtn.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = m.px(6f)
            }
            editGroupBtn.setTextColor(t.accent)
            UiPrimitives.applySquircleBg(editGroupBtn, m, t.accentSoft, RadiusTokens.PILL, pressOverlayColor = t.pressOverlay)
        }

        clearAllBtn.text = when {
            hasNonEmpty -> strings.benchClearAllCount(nonEmptyCount)
            telemetryCount > 0 -> strings.benchClearEventsCount(telemetryCount)
            else -> strings.benchClearAllIdle
        }
        clearAllBtn.isEnabled = canClear
        clearAllBtn.isClickable = canClear
        clearAllBtn.setScaledTextSize(m, 12f)
        clearAllBtn.setPadding(m.px(9f), m.px(4f), m.px(9f), m.px(4f))
        clearAllBtn.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = m.px(6f)
        }
        clearAllBtn.setTextColor(if (canClear) t.textPrimary else t.textDisabled)
        UiPrimitives.applySquircleBg(
            clearAllBtn,
            m,
            fillColor = if (canClear) t.surfacePill else t.surfacePillDisabled,
            radiusPt = RadiusTokens.PILL,
            strokeColor = if (canClear) t.borderSubtle else null,
            strokePt = StrokeTokens.SUBTLE,
            pressOverlayColor = if (canClear) t.pressOverlay else Color.TRANSPARENT,
        )
    }

    private fun applyVisuals() {
        val t = currentTokens
        val m = currentMetrics
        val langChanged = lastAppliedVisualKey?.language != strings.language
        lastAppliedVisualKey = BenchVisualKey(
            cursorShape = currentProfile.cursorShape,
            cursorColor = currentProfile.cursorColor,
            tokens = t,
            metrics = m,
            language = strings.language,
        )
        visualStyleVersion++

        val sidebarChanged = syncSidebarModeIfNeeded()

        setBackgroundColor(t.surfacePage)
        mainWorkbench.setBackgroundColor(t.surfacePage)
        sidebarPane.setBackgroundColor(t.surfacePage)
        sidebarDivider.setBackgroundColor(t.divider)
        contentColumn.setBackgroundColor(t.surfacePage)
        stickyHeader.setBackgroundColor(t.surfacePage)
        headerDivider.setBackgroundColor(t.divider)
        val hdLp = headerDivider.layoutParams
        if (hdLp == null || hdLp.height != m.hairlinePx) {
            headerDivider.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m.hairlinePx)
        }
        filterScroll.solidFadeColor = t.surfacePage
        filterScroll.setFadingEdgeLength(m.px(16f))

        if (!sidebarChanged) {
            if (langChanged) {
                rebuildFilterChips()
            } else {
                refreshFilterChipVisuals()
            }
        }

        inspectorView.applyMetricsAndTokens(m, t, strings)

        listSummaryBar.setPadding(m.px(4f), m.px(8f), m.px(2f), m.px(4f))
        emptyHintView.text = strings.benchEmptyHint
        emptyHintView.setScaledTextSize(m, 14f)
        emptyHintView.setTextColor(t.textSecondary)
        emptyHintView.setPadding(m.px(16f), m.px(48f), m.px(16f), m.px(48f))

        val coreOnlyForHeaders = activeFilter == FilterTab.Core
        sectionHeaderCache.forEach { (cat, hdr) ->
            val catCount = InputCatalog.filter(category = cat, coreOnly = coreOnlyForHeaders).size
            hdr.text = "${strings.categoryTitle(cat)} ($catCount)"
            hdr.setScaledTextSize(m, 13f)
            hdr.setTextColor(t.textSecondary)
        }

        // Only immediately restyle mounted visible slots + focused card; off-screen cached cards
        // lazily catch up via visualStyleVersion when scrolled into view or mounted.
        visibleSlotsInOrder.forEach { slot ->
            slot.mountedCard?.let(::syncCardStyleIfNeeded)
        }
        focusedCard?.let(::syncCardStyleIfNeeded)

        if (isPickerOpen()) {
            pickerView?.render(t, m, newStrings = strings)
        }
        if (listRendered && (m.benchColumnCount != renderedColumnCount || abs(m.scale - renderedScale) > 1e-4f)) {
            rebuildVisibleList()
        } else {
            refreshSummaryBar()
        }
        applyInsetsOnly()
    }

    private fun applyInsetsOnly() {
        val m = currentMetrics
        if (syncSidebarModeIfNeeded()) {
            inspectorView.applyMetricsAndTokens(m, currentTokens, strings)
        }
        val compact = m.isCompactHeight
        if (renderedSidebarMode) {
            val symSideInsetPx = maxOf(leftInsetPx, rightInsetPx)
            val sidebarTotalW = symSideInsetPx + m.px(m.benchSidebarWidthPt)
            sidebarPane.layoutParams = LinearLayout.LayoutParams(sidebarTotalW, ViewGroup.LayoutParams.MATCH_PARENT)
            sidebarDivider.layoutParams = LinearLayout.LayoutParams(m.hairlinePx, ViewGroup.LayoutParams.MATCH_PARENT)
            sidebarScroll.setPadding(
                symSideInsetPx + m.px(10f),
                topInsetPx + m.px(6f),
                m.px(10f),
                bottomInsetPx + m.px(12f),
            )
            stickyHeader.setPadding(
                m.px(10f),
                topInsetPx + m.px(6f),
                symSideInsetPx + m.px(10f),
                m.px(6f),
            )
            inspectorView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            listContainer.setPadding(m.px(10f), m.px(2f), symSideInsetPx + m.px(10f), m.px(24f))
            scrollView.setPadding(0, 0, 0, bottomInsetPx + m.px(14f))
        } else {
            stickyHeader.setPadding(
                leftInsetPx + m.px(14f),
                topInsetPx + m.px(if (compact) 4f else 8f),
                rightInsetPx + m.px(14f),
                m.px(if (compact) 5f else 8f),
            )
            inspectorView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = m.px(if (compact) 5f else 7f)
            }
            listContainer.setPadding(leftInsetPx + m.px(14f), m.px(2f), rightInsetPx + m.px(14f), m.px(24f))
            scrollView.setPadding(0, 0, 0, bottomInsetPx + m.px(18f))
        }
        if (isPickerOpen()) {
            pickerView?.updateInsets(m, leftInsetPx, topInsetPx, rightInsetPx, bottomInsetPx)
        }
        if (listRendered && (m.benchColumnCount != renderedColumnCount || abs(m.scale - renderedScale) > 1e-4f)) {
            rebuildVisibleList()
        }
    }

    companion object {
        private const val INITIAL_EAGER_SLOTS_ONE_COL = 6
        private const val INITIAL_EAGER_SLOTS_TWO_COL = 8
    }
}
