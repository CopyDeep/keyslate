package com.copydeep.keyslate.feature.bench

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.copydeep.keyslate.R
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.DesignTokens
import com.copydeep.keyslate.design.RadiusTokens
import com.copydeep.keyslate.design.StrokeTokens
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.design.UiPrimitives
import com.copydeep.keyslate.design.setScaledTextSize
import com.copydeep.keyslate.i18n.AppStrings
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputCategory
import com.copydeep.keyslate.session.CustomFieldGroup

/**
 * Full-screen, zero-EditText categorized catalog picker for assembling custom test groups
 * in exact tap order (`1`, `2`, `3`, ...), rendered strictly via [UiMetrics] and [DesignTokens].
 */
class GroupPickerView(
    context: Context,
    private val onCancel: () -> Unit,
    private val onRequestSave: (editingGroup: CustomFieldGroup?, orderedFieldIds: List<String>) -> Unit,
    private val onRequestDelete: (group: CustomFieldGroup) -> Unit,
    initialMetrics: UiMetrics? = null,
    initialStrings: AppStrings = AppStrings.ZH_CN,
) : LinearLayout(context) {

    private val orderedSelection = LinkedHashSet<String>()
    private val sectionHolders = mutableListOf<SectionHolder>()
    private val rowByFieldId = LinkedHashMap<String, RowHolder>()
    private val lastRenderedRowOrder = HashMap<String, Int?>()
    private var lastRenderedSelectionThemeKey: Triple<DesignTokens, UiMetrics, AppStrings>? = null

    private var editingGroup: CustomFieldGroup? = null
    private var tokens: DesignTokens = DesignTokens.of(false)
    private var metrics: UiMetrics = initialMetrics ?: UiMetrics.fromContext(context)
    private var strings: AppStrings = initialStrings
    private var leftInsetPx = 0
    private var topInsetPx = 0
    private var rightInsetPx = 0
    private var bottomInsetPx = 0

    private val headerBar: LinearLayout
    private val cancelBtn: TextView
    private val titleTv: TextView
    private val subtitleTv: TextView
    private val orderHintTv: TextView
    private val selectAllBtn: TextView
    private val selectNoneBtn: TextView
    private val headerDivider: View

    private val scrollView: ScrollView
    private val listContainer: LinearLayout

    private val footerDivider: View
    private val footerBar: LinearLayout
    private val deleteGroupBtn: TextView
    private val footerSummaryTv: TextView
    private val saveBtn: TextView

    private data class SectionHolder(
        val category: InputCategory,
        val specs: List<FieldSpec>,
        val headerRow: LinearLayout,
        val titleTv: TextView,
        val toggleAllBtn: TextView,
        val card: LinearLayout,
        val dividers: List<View>,
    )

    private data class RowHolder(
        val spec: FieldSpec,
        val rowView: LinearLayout,
        val orderBadgeTv: TextView,
        val titleTv: TextView,
        val quirkBadgeTv: Pair<EditorQuirk, TextView>?,
        val specBadgeTv: TextView,
        val descTv: TextView,
    )

    init {
        id = R.id.bench_group_picker_root
        orientation = VERTICAL
        isClickable = true
        isFocusable = true

        headerBar = LinearLayout(context).apply { orientation = VERTICAL }
        val topRow = FrameLayout(context)
        cancelBtn = TextView(context).apply {
            text = strings.modalCancel
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            isClickable = true
            isFocusable = true
            setOnClickListener { onCancel() }
        }
        titleTv = TextView(context).apply {
            text = strings.pickerNewTitle
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        subtitleTv = TextView(context).apply {
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            maxLines = 1
        }
        topRow.addView(
            cancelBtn,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL),
        )
        topRow.addView(
            titleTv,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        topRow.addView(
            subtitleTv,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL),
        )

        val quickRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        orderHintTv = TextView(context).apply {
            text = strings.pickerOrderHint
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        selectAllBtn = TextView(context).apply {
            id = R.id.bench_picker_select_all_btn
            text = strings.pickerSelectAll
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            maxLines = 1
            isClickable = true
            isFocusable = true
            setOnClickListener {
                InputCatalog.all.forEach { orderedSelection += it.id }
                refreshSelectionUi()
            }
        }
        selectNoneBtn = TextView(context).apply {
            id = R.id.bench_picker_select_none_btn
            text = strings.pickerSelectNone
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            maxLines = 1
            isClickable = true
            isFocusable = true
            setOnClickListener {
                orderedSelection.clear()
                refreshSelectionUi()
            }
        }
        quickRow.addView(orderHintTv, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        quickRow.addView(selectAllBtn)
        quickRow.addView(selectNoneBtn)

        headerBar.addView(topRow)
        headerBar.addView(quickRow)
        headerDivider = View(context)

        scrollView = ScrollView(context).apply {
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = false
        }
        listContainer = LinearLayout(context).apply { orientation = VERTICAL }
        buildCatalogList()
        scrollView.addView(listContainer, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        footerDivider = View(context)
        footerBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        deleteGroupBtn = TextView(context).apply {
            text = strings.pickerDeleteGroup
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnClickListener { editingGroup?.let(onRequestDelete) }
        }
        footerSummaryTv = TextView(context).apply {
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        saveBtn = TextView(context).apply {
            id = R.id.bench_picker_save_btn
            text = strings.pickerSaveNew
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (orderedSelection.isNotEmpty()) {
                    onRequestSave(editingGroup, orderedSelection.toList())
                }
            }
        }
        footerBar.addView(deleteGroupBtn)
        footerBar.addView(footerSummaryTv, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        footerBar.addView(saveBtn)

        addView(headerBar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(headerDivider)
        addView(scrollView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(footerDivider)
        addView(footerBar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun buildCatalogList() {
        InputCatalog.grouped().forEach { (category, specs) ->
            val headerRow = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val headerTitle = TextView(context).apply {
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                includeFontPadding = false
            }
            val toggleAllBtn = TextView(context).apply {
                text = strings.pickerCatSelectAll
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                includeFontPadding = false
                maxLines = 1
                isClickable = true
                isFocusable = true
                setOnClickListener { toggleCategory(specs) }
            }
            headerRow.addView(headerTitle, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            headerRow.addView(toggleAllBtn)
            listContainer.addView(headerRow)

            val card = LinearLayout(context).apply {
                orientation = VERTICAL
                clipToOutline = true
            }
            val dividers = mutableListOf<View>()
            specs.forEachIndexed { idx, spec ->
                if (idx > 0) {
                    val div = View(context)
                    dividers += div
                    card.addView(div)
                }
                val holder = buildSpecRow(spec)
                rowByFieldId[spec.id] = holder
                card.addView(holder.rowView)
            }
            listContainer.addView(card)
            sectionHolders += SectionHolder(category, specs, headerRow, headerTitle, toggleAllBtn, card, dividers)
        }
    }

    private fun buildSpecRow(spec: FieldSpec): RowHolder {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleField(spec.id) }
        }
        val orderBadge = TextView(context).apply {
            typeface = UiPrimitives.MEDIUM_BOLD_TYPEFACE
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        row.addView(orderBadge)

        val infoCol = LinearLayout(context).apply { orientation = VERTICAL }
        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            text = strings.fieldTitle(spec)
            typeface = UiPrimitives.MEDIUM_TYPEFACE
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleRow.addView(titleTv, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val primaryQuirk = spec.displayQuirks().firstOrNull()
        val quirkPair = if (primaryQuirk != null) {
            val tv = TextView(context).apply {
                text = strings.quirkBadge(primaryQuirk)
                typeface = UiPrimitives.MEDIUM_TYPEFACE
                includeFontPadding = false
                maxLines = 1
            }
            titleRow.addView(tv)
            primaryQuirk to tv
        } else {
            null
        }

        val specBadge = TextView(context).apply {
            text = strings.fieldSpecLabel(spec)
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val descTv = TextView(context).apply {
            text = strings.fieldDescription(spec)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        infoCol.addView(titleRow)
        infoCol.addView(specBadge)
        infoCol.addView(descTv)
        row.addView(infoCol, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        return RowHolder(spec, row, orderBadge, titleTv, quirkPair, specBadge, descTv)
    }

    fun currentEditingGroupId(): String? = editingGroup?.id

    fun openForCreate() {
        editingGroup = null
        orderedSelection.clear()
        titleTv.text = strings.pickerNewTitle
        saveBtn.text = strings.pickerSaveNew
        deleteGroupBtn.visibility = View.GONE
        scrollView.scrollTo(0, 0)
        refreshSelectionUi(forceAllRows = false)
    }

    fun openForEdit(group: CustomFieldGroup) {
        editingGroup = group
        orderedSelection.clear()
        group.fieldIds.forEach { fid ->
            if (InputCatalog.byId(fid) != null) orderedSelection += fid
        }
        titleTv.text = strings.pickerEditTitle(group.name)
        saveBtn.text = strings.pickerSaveEdit
        deleteGroupBtn.visibility = View.VISIBLE
        scrollView.scrollTo(0, 0)
        refreshSelectionUi(forceAllRows = false)
    }

    fun render(
        newTokens: DesignTokens,
        newMetrics: UiMetrics,
        refreshSelection: Boolean = true,
        newStrings: AppStrings = this.strings,
    ) {
        tokens = newTokens
        metrics = newMetrics
        strings = newStrings

        cancelBtn.text = strings.modalCancel
        val edit = editingGroup
        titleTv.text = if (edit != null) strings.pickerEditTitle(edit.name) else strings.pickerNewTitle
        orderHintTv.text = strings.pickerOrderHint
        selectAllBtn.text = strings.pickerSelectAll
        selectNoneBtn.text = strings.pickerSelectNone
        deleteGroupBtn.text = strings.pickerDeleteGroup
        saveBtn.text = if (edit != null) strings.pickerSaveEdit else strings.pickerSaveNew

        setBackgroundColor(tokens.surfacePage)
        headerBar.setBackgroundColor(tokens.surfacePage)
        footerBar.setBackgroundColor(tokens.surfaceCard)
        headerDivider.setBackgroundColor(tokens.divider)
        headerDivider.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.hairlinePx)
        footerDivider.setBackgroundColor(tokens.divider)
        footerDivider.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.hairlinePx)

        val compactH = metrics.isCompactHeight
        val footerBtnH = metrics.px(if (compactH) 36f else 42f)

        cancelBtn.setScaledTextSize(metrics, if (compactH) 13f else 13.5f)
        cancelBtn.setTextColor(tokens.textPrimary)
        cancelBtn.setPadding(metrics.px(11f), metrics.px(if (compactH) 5f else 6f), metrics.px(11f), metrics.px(if (compactH) 5f else 6f))
        UiPrimitives.applySquircleBg(
            cancelBtn,
            metrics,
            fillColor = tokens.surfacePill,
            radiusPt = RadiusTokens.PILL,
            pressOverlayColor = tokens.pressOverlay,
        )

        titleTv.setScaledTextSize(metrics, if (compactH) 15.5f else 16.5f)
        titleTv.setTextColor(tokens.textPrimary)
        (titleTv.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.marginStart = metrics.px(72f)
            lp.marginEnd = metrics.px(72f)
            titleTv.layoutParams = lp
        }
        subtitleTv.setScaledTextSize(metrics, 12f)
        subtitleTv.setTextColor(tokens.textSecondary)

        orderHintTv.setScaledTextSize(metrics, 11.5f)
        orderHintTv.setTextColor(tokens.textTertiary)
        (orderHintTv.parent as? LinearLayout)?.layoutParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = metrics.px(if (compactH) 4f else 6f) }

        selectAllBtn.setScaledTextSize(metrics, 12.5f)
        selectAllBtn.setPadding(metrics.px(10f), metrics.px(5f), metrics.px(10f), metrics.px(5f))
        selectNoneBtn.setScaledTextSize(metrics, 12.5f)
        selectNoneBtn.setPadding(metrics.px(10f), metrics.px(5f), metrics.px(10f), metrics.px(5f))
        selectNoneBtn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = metrics.px(6f)
        }

        deleteGroupBtn.setScaledTextSize(metrics, if (compactH) 13.5f else 14f)
        deleteGroupBtn.setPadding(metrics.px(14f), 0, metrics.px(14f), 0)
        deleteGroupBtn.setTextColor(tokens.danger)
        deleteGroupBtn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, footerBtnH).apply {
            marginEnd = metrics.px(8f)
        }
        UiPrimitives.applySquircleBg(deleteGroupBtn, metrics, tokens.dangerSoft, RadiusTokens.BUTTON, pressOverlayColor = tokens.pressOverlay)

        footerSummaryTv.setScaledTextSize(metrics, if (compactH) 12.5f else 13f)
        footerSummaryTv.setTextColor(tokens.textSecondary)

        saveBtn.setScaledTextSize(metrics, if (compactH) 13.5f else 14.5f)
        saveBtn.setPadding(metrics.px(18f), 0, metrics.px(18f), 0)
        saveBtn.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, footerBtnH).apply {
            marginStart = metrics.px(10f)
        }

        sectionHolders.forEachIndexed { idx, s ->
            s.headerRow.setPadding(metrics.px(4f), metrics.px(if (idx == 0) 10f else 20f), metrics.px(2f), metrics.px(8f))
            s.titleTv.setScaledTextSize(metrics, 13f)
            s.titleTv.setTextColor(tokens.textSecondary)
            s.toggleAllBtn.setScaledTextSize(metrics, 12f)
            s.toggleAllBtn.setPadding(metrics.px(8f), metrics.px(3f), metrics.px(8f), metrics.px(3f))
            UiPrimitives.applySquircleBg(s.card, metrics, tokens.surfaceCard, RadiusTokens.CARD)
            s.dividers.forEach { d ->
                d.setBackgroundColor(tokens.divider)
                d.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, metrics.hairlinePx).apply {
                    marginStart = metrics.px(50f)
                }
            }
        }

        val badgeSize = metrics.px(24f)
        rowByFieldId.values.forEach { h ->
            h.rowView.setPadding(metrics.px(14f), metrics.px(11f), metrics.px(14f), metrics.px(11f))
            h.orderBadgeTv.layoutParams = LayoutParams(badgeSize, badgeSize).apply { marginEnd = metrics.px(12f) }
            h.orderBadgeTv.setScaledTextSize(metrics, 12f)
            h.titleTv.text = strings.fieldTitle(h.spec)
            h.titleTv.setScaledTextSize(metrics, 14.5f)
            h.specBadgeTv.text = strings.fieldSpecLabel(h.spec)
            h.specBadgeTv.setScaledTextSize(metrics, 11f)
            h.specBadgeTv.setTextColor(tokens.textSecondary)
            h.descTv.text = strings.fieldDescription(h.spec)
            h.descTv.setScaledTextSize(metrics, 11.5f)
            h.descTv.setTextColor(tokens.textTertiary)
            h.descTv.setLineSpacing(metrics.pxF(1.5f), 1f)
            h.quirkBadgeTv?.let { (q, tv) ->
                tv.text = strings.quirkBadge(q)
                tv.setScaledTextSize(metrics, 10f)
                tv.setPadding(metrics.px(6f), metrics.px(2f), metrics.px(6f), metrics.px(2f))
                tv.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = metrics.px(6f)
                }
                tv.setTextColor(if (q.isRawTerminalLike) tokens.warning else tokens.accent)
                UiPrimitives.applySquircleBg(tv, metrics, if (q.isRawTerminalLike) tokens.warningSoft else tokens.accentSoft, RadiusTokens.BADGE)
            }
        }

        applyInsets()
        if (refreshSelection) {
            refreshSelectionUi(forceAllRows = true)
        } else {
            lastRenderedSelectionThemeKey = null
        }
    }

    fun updateInsets(uiMetrics: UiMetrics, left: Int, top: Int, right: Int, bottom: Int) {
        val metricsChanged = metrics != uiMetrics
        metrics = uiMetrics
        leftInsetPx = left
        topInsetPx = top
        rightInsetPx = right
        bottomInsetPx = bottom
        if (metricsChanged) {
            render(tokens, uiMetrics, refreshSelection = true)
        } else {
            applyInsets()
        }
    }

    private fun applyInsets() {
        val compactH = metrics.isCompactHeight
        val symH = if (metrics.useBenchLandscapeSidebar) maxOf(leftInsetPx, rightInsetPx) else 0
        val padLeft = if (symH > 0) symH else leftInsetPx
        val padRight = if (symH > 0) symH else rightInsetPx
        val wideExtraH = if (metrics.useWideSheetLayout) {
            val contentMaxPx = metrics.px(680f)
            val avail = (metrics.usableWidthPx - padLeft - padRight - contentMaxPx).coerceAtLeast(0)
            avail / 2
        } else {
            0
        }
        val headerPadV = metrics.px(if (compactH) 6f else 8f)
        val footerPadV = metrics.px(if (compactH) 7f else 10f)
        headerBar.setPadding(
            padLeft + wideExtraH + metrics.px(14f),
            topInsetPx + headerPadV,
            padRight + wideExtraH + metrics.px(14f),
            headerPadV,
        )
        listContainer.setPadding(
            padLeft + wideExtraH + metrics.px(16f),
            metrics.px(4f),
            padRight + wideExtraH + metrics.px(16f),
            metrics.px(20f),
        )
        footerBar.setPadding(
            padLeft + wideExtraH + metrics.px(16f),
            footerPadV,
            padRight + wideExtraH + metrics.px(16f),
            bottomInsetPx + footerPadV,
        )
    }

    private fun toggleField(fieldId: String) {
        if (!orderedSelection.remove(fieldId)) orderedSelection += fieldId
        refreshSelectionUi()
    }

    private fun toggleCategory(specs: List<FieldSpec>) {
        val allSelected = specs.all { it.id in orderedSelection }
        if (allSelected) specs.forEach { orderedSelection.remove(it.id) } else specs.forEach { orderedSelection += it.id }
        refreshSelectionUi()
    }

    private fun refreshSelectionUi(forceAllRows: Boolean = false) {
        val themeKey = Triple(tokens, metrics, strings)
        val force = forceAllRows || lastRenderedSelectionThemeKey != themeKey
        lastRenderedSelectionThemeKey = themeKey

        val total = InputCatalog.all.size
        val selectedCount = orderedSelection.size
        subtitleTv.text = "$selectedCount / $total"

        val canAll = selectedCount < total
        selectAllBtn.isEnabled = canAll
        selectAllBtn.setTextColor(if (canAll) tokens.accent else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            selectAllBtn,
            metrics,
            if (canAll) tokens.accentSoft else tokens.surfacePillDisabled,
            RadiusTokens.PILL,
            pressOverlayColor = if (canAll) tokens.pressOverlay else Color.TRANSPARENT,
        )

        val canNone = selectedCount > 0
        selectNoneBtn.isEnabled = canNone
        selectNoneBtn.setTextColor(if (canNone) tokens.textSecondary else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            selectNoneBtn,
            metrics,
            if (canNone) tokens.surfacePill else tokens.surfacePillDisabled,
            RadiusTokens.PILL,
            pressOverlayColor = if (canNone) tokens.pressOverlay else Color.TRANSPARENT,
        )

        val orderMap = HashMap<String, Int>(selectedCount)
        var pos = 1
        orderedSelection.forEach { orderMap[it] = pos++ }

        sectionHolders.forEach { s ->
            val countInCat = s.specs.count { it.id in orderMap }
            val allInCat = countInCat == s.specs.size
            val catTitle = strings.categoryTitle(s.category)
            s.titleTv.text = if (countInCat > 0) "$catTitle ($countInCat/${s.specs.size})" else "$catTitle (${s.specs.size})"
            s.toggleAllBtn.text = if (allInCat) strings.pickerCatDeselectAll else strings.pickerCatSelectAll
            s.toggleAllBtn.setTextColor(if (allInCat) tokens.textSecondary else tokens.accent)
            UiPrimitives.applySquircleBg(
                s.toggleAllBtn,
                metrics,
                if (allInCat) tokens.surfacePill else tokens.accentSoft,
                RadiusTokens.SMALL_PILL,
                pressOverlayColor = tokens.pressOverlay,
            )
        }

        rowByFieldId.forEach { (fid, h) ->
            val idx = orderMap[fid]
            val hasCached = lastRenderedRowOrder.containsKey(fid)
            val prevIdx = lastRenderedRowOrder[fid]
            if (!force && hasCached && prevIdx == idx) return@forEach
            lastRenderedRowOrder[fid] = idx
            if (idx != null) {
                h.orderBadgeTv.text = idx.toString()
                h.orderBadgeTv.setTextColor(tokens.textOnAccent)
                UiPrimitives.applySquircleBg(h.orderBadgeTv, metrics, tokens.accent, 12f)
                h.titleTv.setTextColor(tokens.accent)
                UiPrimitives.applySquircleBg(
                    h.rowView,
                    metrics,
                    fillColor = ColorMath.withAlpha(tokens.accent, if (tokens.isDark) 24 else 14),
                    radiusPt = 0f,
                    pressOverlayColor = tokens.pressOverlay,
                )
            } else {
                h.orderBadgeTv.text = ""
                UiPrimitives.applySquircleBg(h.orderBadgeTv, metrics, Color.TRANSPARENT, 12f, strokeColor = tokens.borderStrong, strokePt = 1.4f)
                h.titleTv.setTextColor(tokens.textPrimary)
                UiPrimitives.applySquircleBg(h.rowView, metrics, Color.TRANSPARENT, 0f, pressOverlayColor = tokens.pressOverlay)
            }
        }

        footerSummaryTv.text = if (selectedCount == 0) strings.pickerFooterEmpty else strings.pickerFooterSelected(selectedCount)
        val canSave = selectedCount > 0
        saveBtn.isEnabled = canSave
        saveBtn.isClickable = canSave
        saveBtn.setTextColor(if (canSave) tokens.textOnAccent else tokens.textDisabled)
        UiPrimitives.applySquircleBg(
            saveBtn,
            metrics,
            fillColor = if (canSave) tokens.accent else tokens.surfacePillDisabled,
            radiusPt = RadiusTokens.BUTTON,
            pressOverlayColor = if (canSave) tokens.accentPressed else Color.TRANSPARENT,
        )
    }
}
