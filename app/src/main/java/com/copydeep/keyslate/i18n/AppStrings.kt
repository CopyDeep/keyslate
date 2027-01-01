package com.copydeep.keyslate.i18n

import com.copydeep.keyslate.AppAboutInfo
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputCategory
import com.copydeep.keyslate.protocol.InputConnectionMetricsSnapshot
import com.copydeep.keyslate.session.SystemNightModeController

/**
 * Strongly-typed, pure-Kotlin UI string pack parallel to [com.copydeep.keyslate.design.DesignTokens].
 * Supports instant, zero-recreate, zero-focus-loss language hot-switching across all views & modals.
 */
data class AppStrings(
    val language: ResolvedLanguage,

    // Control Deck chrome & top bar
    val grabberContentDesc: String,
    val tabAppearance: String,
    val tabAppearanceDesc: String,
    val tabTools: String,
    val tabToolsDesc: String,
    val tabOptions: String,
    val tabOptionsDesc: String,
    val tabAbout: String,
    val tabAboutDesc: String,
    val stageBench: String,
    val stageBenchDesc: String,
    val stageDemo: String,
    val stageDemoDesc: String,
    val colorModeLight: String,
    val colorModeDark: String,
    val colorModeToggleDesc: String,

    // Demo Appearance tab
    val rowCharLabel: String,
    val rowCharDotDesc: String,
    val rowCursorLabel: String,
    val rowCursorDotDesc: String,
    val rowBgLabel: String,
    val rowBgDotDesc: String,
    val fontReset: String,
    val fontMinusDesc: String,
    val fontPlusDesc: String,
    val fontScrubDesc: String,
    val cursorHide: String,
    val cursorHideDesc: String,
    val appearanceReset: String,
    val modeNameDark: String,
    val modeNameLight: String,
    val colorPickerTitleText: String,
    val colorPickerTitleCursor: String,
    val colorPickerTitleBackground: String,

    // Bench Tools tab
    val toolsClipLabel: String,
    val toolsClipNormal: String,
    val toolsClipNormalDesc: String,
    val toolsClipSensitive: String,
    val toolsClipSensitiveDesc: String,
    val copiedCheck: String,
    val toolsRotationTitle: String,
    val toolsRotationDesc: String,
    val toolsRotationSubDefault: String,
    val toolsRotationOpen: String,

    // Options ("高级 / More") tab
    val optTwoFingerTitle: String,
    val optTwoFingerSub: String,
    val optAutoFocusTitle: String,
    val optAutoFocusSub: String,
    val optHideStatusTitle: String,
    val optHideStatusSub: String,
    val optReclaimStatusTitle: String,
    val optReclaimStatusSub: String,
    val optLanguageTitle: String,
    val optLanguageSystem: String,
    val optLanguageZh: String,
    val optLanguageEn: String,
    val optResetFieldTitle: String,

    // About tab
    val aboutGithubLabel: String,
    val aboutBilibiliLabel: String,

    // Common modal actions & toasts
    val modalCancel: String,
    val modalConfirm: String,
    val modalSave: String,
    val modalDelete: String,
    val modalGotIt: String,
    val confirmResetPositive: String,
    val toastClipboardWriteFailed: String,
    val toastCopiedSensitive: String,
    val toastCopiedNormal: String,

    // ColorPickerModal
    val pickerTabSpectrum: String,
    val pickerTabRgb: String,
    val pickerResetDefaultDesc: String,
    val pickerSpectrumPadDesc: String,
    val pickerHueDesc: String,
    val pickerCompareDesc: String,
    val pickerHexIncompleteHint: String,
    val pickerApply: String,

    // AdbNightModeGuideModal
    val adbGuideTitle: String,
    val adbCopyCmd: String,
    val adbCopyFailed: String,
    val adbGrantCardLabel: String,
    val adbDirectCardLabelWithPerm: String,
    val adbDirectCardLabelFallback: String,

    // Protocol Bench
    val benchAddGroup: String,
    val benchAll: String,
    val benchCore: String,
    val benchCategories: String,
    val benchEditGroup: String,
    val benchEmptyHint: String,
    val benchStatusAllEmpty: String,
    val benchClearAllIdle: String,
    val benchFeedbackNewline: String,
    val benchFeedbackClearedZero: String,
    val benchFeedbackCleared: String,
    val benchFeedbackEventsCleared: String,
    val cardSample: String,
    val cardShowPlain: String,
    val cardHideMask: String,
    val cardClear: String,
    val cardResetEvents: String,

    // Sticky Protocol Inspector
    val inspectorIdleTitle: String,
    val inspectorPrevDesc: String,
    val inspectorNextDesc: String,
    val inspectorResetBtn: String,
    val inspectorExpandBtn: String,
    val inspectorCollapseBtn: String,
    val inspectorIdleMetrics: String,
    val inspectorEventIdle: String,
    val inspectorEventWaiting: String,
    val notConnected: String,

    // Group Picker & Group Modals
    val pickerNewTitle: String,
    val pickerSaveNew: String,
    val pickerSaveEdit: String,
    val pickerOrderHint: String,
    val pickerSelectAll: String,
    val pickerSelectNone: String,
    val pickerDeleteGroup: String,
    val pickerCatSelectAll: String,
    val pickerCatDeselectAll: String,
    val pickerFooterEmpty: String,
    val groupSaveEditTitle: String,
    val groupSaveNewTitle: String,
    val groupRenameTitle: String,
    val groupDeleteMessage: String,
    val groupNameQuickLabel: String,
    val groupNameErrEmpty: String,
    val groupActionEditMembers: String,
    val groupActionRename: String,
    val groupActionDelete: String,

    // Rotation Recreate Stage
    val rotationTitle: String,
    val rotationRebuild: String,
    val rotationClear: String,
    val rotationBack: String,
    val rotationOrientLandscape: String,
    val rotationOrientPortrait: String,
) {
    val isEnglish: Boolean get() = language == ResolvedLanguage.EN

    fun cursorShapeLabel(shape: CursorShape): String = if (isEnglish) {
        when (shape) {
            CursorShape.IOS_BAR -> "Round"
            CursorShape.THIN_BAR -> "Thin"
            CursorShape.TERMINAL_BLOCK -> "Block"
            CursorShape.TERMINAL_UNDERLINE -> "Line"
        }
    } else {
        shape.shortLabel
    }

    fun canvasPatternLabel(pattern: CanvasPattern): String = if (isEnglish) {
        when (pattern) {
            CanvasPattern.NONE -> "Plain"
            CanvasPattern.RULED -> "Ruled"
        }
    } else {
        pattern.label
    }

    fun categoryTitle(category: InputCategory): String = CatalogL10n.categoryTitle(category, language)
    fun categoryShortTitle(category: InputCategory): String = CatalogL10n.categoryShortTitle(category, language)
    fun quirkBadge(quirk: EditorQuirk): String = CatalogL10n.quirkBadge(quirk, language)
    fun quirkSummary(quirk: EditorQuirk): String = CatalogL10n.quirkSummary(quirk, language)
    fun fieldTitle(spec: FieldSpec): String = CatalogL10n.fieldTitle(spec, language)
    fun fieldSpecLabel(spec: FieldSpec): String = CatalogL10n.fieldSpecLabel(spec, language)
    fun fieldDescription(spec: FieldSpec): String = CatalogL10n.fieldDescription(spec, language)
    fun fieldHint(spec: FieldSpec): String = CatalogL10n.fieldHint(spec, language)

    fun toolsRotationSubWithFocus(fieldId: String): String =
        if (isEnglish) "Test recreate with focused field ($fieldId)" else "携带焦点 ($fieldId) 验证重建恢复"

    fun optResetFieldSub(fieldId: String): String =
        if (isEnglish) "Active field: $fieldId" else "当前测试框：$fieldId"

    fun aboutCopyLinkDesc(label: String): String =
        if (isEnglish) "Copy $label URL" else "复制 $label 地址"

    fun confirmResetTitle(modeName: String): String =
        if (isEnglish) "Reset $modeName" else "恢复「$modeName」默认参数"

    fun confirmResetMessage(modeName: String): String =
        if (isEnglish) {
            "Restore default font size, colors, cursor, and background for $modeName?"
        } else {
            "确定将${modeName}的字体大小、字体颜色、光标及背景样式恢复为默认设置吗？"
        }

    fun toastCopyUrlFailed(label: String): String =
        if (isEnglish) "Failed to copy $label URL" else "复制${label}地址失败"

    fun toastCopiedUrl(label: String): String =
        if (isEnglish) "Copied $label URL" else "已复制${label}地址"

    fun pickerChannelDesc(channel: String): String =
        if (isEnglish) "$channel channel" else "$channel 通道"

    fun nightModeGuidanceReason(guidance: SystemNightModeController.NightModeResult.NeedsAdbGuidance): String {
        if (!isEnglish) return guidance.reason
        return when (guidance.reasonCode) {
            SystemNightModeController.GuidanceReason.SECURE_SETTINGS_NOT_APPLIED ->
                "WRITE_SECURE_SETTINGS is granted, but this ROM did not apply ui_night_mode changes live. Use the direct ADB command below or Root access."
            SystemNightModeController.GuidanceReason.ROOT_TIMEOUT ->
                "Root switch timed out. Check the superuser prompt or use ADB instead."
            SystemNightModeController.GuidanceReason.ROOT_DENIED ->
                "Root access denied. Grant ADB permission or run the direct switch command."
            SystemNightModeController.GuidanceReason.ROOT_NOT_FOUND ->
                "No Root detected on this device. Grant ADB permission or run the direct switch command."
            SystemNightModeController.GuidanceReason.ROOT_ERROR ->
                "No usable Root access detected. Grant ADB permission or run the switch command."
            SystemNightModeController.GuidanceReason.RAW_OUTPUT ->
                guidance.rawDetail?.takeIf { it.isNotBlank() }
                    ?: "Root access denied. Grant ADB permission or run the direct switch command."
        }
    }

    fun benchStatusFilled(count: Int): String =
        if (isEnglish) "$count filled" else "已填 $count 项"

    fun benchStatusEvents(count: Int): String =
        if (isEnglish) "$count w/ events" else "有 $count 项事件"

    fun benchSummaryCustom(name: String, count: Int, status: String): String =
        if (isEnglish) "$name · $count · $status" else "「$name」· $count 项 · $status"

    fun benchSummaryCurrent(count: Int, status: String): String =
        if (isEnglish) "$count fields · $status" else "当前 $count 项 · $status"

    fun benchSummaryNamed(title: String, count: Int, status: String): String =
        if (isEnglish) "$title · $count · $status" else "$title · $count 项 · $status"

    fun benchClearAllCount(count: Int): String =
        if (isEnglish) "Clear All ($count)" else "全部清空 ($count)"

    fun benchClearEventsCount(count: Int): String =
        if (isEnglish) "Reset ($count)" else "清事件 ($count)"

    fun inspectorIdleMeta(total: Int, core: Int, splitMode: Boolean): String = if (isEnglish) {
        if (splitMode) "$total fields ($core core)" else "$total fields ($core core) · Tap '+ Group' to customize"
    } else {
        if (splitMode) "共 $total 项（核心 $core 项）" else "共 $total 项（核心 $core 项）· 点「+ 分组」自由组合"
    }

    fun inspectorMetricsLine(
        textLength: Int,
        selStart: Int,
        selEnd: Int,
        hasComposing: Boolean,
        compStart: Int,
        compEnd: Int,
        compPreview: String,
        m: InputConnectionMetricsSnapshot,
        detailed: Boolean,
    ): String {
        return if (isEnglish) {
            val compPart = if (hasComposing) " Comp:[$compStart,$compEnd]\"$compPreview\"" else ""
            if (detailed) {
                "Len:$textLength Sel:[$selStart,$selEnd]$compPart · Rd:${m.contextReadCount} Set:${m.setSelectionCount} Bat:${m.batchEditCount} Com:${m.commitTextCount} Del:${m.deleteSurroundingCount} Key:${m.keyEventCount} Anc:${m.requestCursorUpdatesCount}"
            } else {
                "Len:$textLength Sel:[$selStart,$selEnd]$compPart · Rd:${m.contextReadCount} Set:${m.setSelectionCount} Bat:${m.batchEditCount}"
            }
        } else {
            val compPart = if (hasComposing) " 组合:[$compStart,$compEnd]\"$compPreview\"" else ""
            if (detailed) {
                "字:$textLength 选:[$selStart,$selEnd]$compPart · 读:${m.contextReadCount} 选区:${m.setSelectionCount} 批:${m.batchEditCount} 提:${m.commitTextCount} 删:${m.deleteSurroundingCount} 键:${m.keyEventCount} 锚:${m.requestCursorUpdatesCount}"
            } else {
                "字:$textLength 选:[$selStart,$selEnd]$compPart · 读:${m.contextReadCount} 选区:${m.setSelectionCount} 批:${m.batchEditCount}"
            }
        }
    }

    fun inspectorEventLatest(seq: Long, type: String, detail: String): String =
        if (isEnglish) "Last #$seq $type · $detail" else "最近 #$seq $type · $detail"

    fun pickerEditTitle(name: String): String =
        if (isEnglish) "Edit \"$name\"" else "编辑「$name」"

    fun pickerFooterSelected(count: Int): String =
        if (isEnglish) "$count selected in order" else "已按序选择 $count 项"

    fun groupSaveSub(count: Int): String =
        if (isEnglish) "$count fields, ordered by tap" else "共 $count 项，按点击顺序排列"

    fun groupRenameSub(count: Int): String =
        if (isEnglish) "Contains $count fields" else "当前包含 $count 项"

    fun groupDeleteTitle(name: String): String =
        if (isEnglish) "Delete \"$name\"" else "删除「$name」"

    fun groupNameHint(suggestedName: String?): String = if (isEnglish) {
        if (!suggestedName.isNullOrBlank()) "Group name (e.g. $suggestedName, Passwords)" else "Enter group name"
    } else {
        if (!suggestedName.isNullOrBlank()) "输入分组名称（如 $suggestedName、密码专项）" else "输入分组名称"
    }

    fun groupNameErrReserved(name: String): String =
        if (isEnglish) "\"$name\" is a reserved built-in name" else "“$name”为内置保留名称，请换一个"

    fun groupNameErrDuplicate(name: String): String =
        if (isEnglish) "Group \"$name\" already exists" else "已存在同名分组“$name”"

    fun groupActionsSub(count: Int): String =
        if (isEnglish) "$count fields · displayed in selection order" else "包含 $count 项测试框 · 按勾选顺序展示"

    fun rotationStatus(
        recreateCount: Int,
        orient: String,
        icCount: Int,
        fieldId: String,
        inputTypeHex: String,
        splitMode: Boolean,
    ): String = if (isEnglish) {
        if (splitMode) {
            "Rec:$recreateCount · $orient · IC:$icCount · $fieldId"
        } else {
            "Rec:$recreateCount · $orient · IC:$icCount · $fieldId ($inputTypeHex)"
        }
    } else {
        if (splitMode) {
            "重建:$recreateCount · $orient · IC:$icCount · $fieldId"
        } else {
            "重建:$recreateCount · $orient · IC:$icCount · $fieldId ($inputTypeHex)"
        }
    }

    fun rotationMeta(
        inputTypeHex: String,
        summary: String,
        viewIdHex: String,
        textLength: Int,
        selStart: Int,
        selEnd: Int,
        hasComposing: Boolean,
        compStart: Int,
        compEnd: Int,
        compText: String,
        contextReads: Int,
        splitMode: Boolean,
    ): String = if (isEnglish) {
        val comp = if (hasComposing) " Comp:[$compStart,$compEnd]\"$compText\"" else ""
        if (splitMode) {
            "$inputTypeHex · $summary\nviewId=0x$viewIdHex · Len:$textLength Sel:[$selStart,$selEnd]$comp · Rd:$contextReads"
        } else {
            "viewId=0x$viewIdHex · $summary | Len:$textLength Sel:[$selStart,$selEnd]$comp · Rd:$contextReads"
        }
    } else {
        val comp = if (hasComposing) " 组合:[$compStart,$compEnd]\"$compText\"" else ""
        if (splitMode) {
            "$inputTypeHex · $summary\nviewId=0x$viewIdHex · 字:$textLength 选:[$selStart,$selEnd]$comp · 读:$contextReads"
        } else {
            "viewId=0x$viewIdHex · $summary | 字:$textLength 选:[$selStart,$selEnd]$comp · 读:$contextReads"
        }
    }

    fun rotationEventsEmpty(splitMode: Boolean): String = if (isEnglish) {
        if (splitMode) {
            "No events yet (type on the right, tap Rebuild or rotate)"
        } else {
            "Events: none (type below, tap Rebuild or rotate device)"
        }
    } else {
        if (splitMode) {
            "暂无事件（点击右侧输入，点「重建」或旋转屏幕验证恢复）"
        } else {
            "事件流: 暂无（点击输入框开始输入，点「重建」或旋转屏幕验证恢复）"
        }
    }

    fun rotationPresetLabel(fieldId: String): String = if (isEnglish) {
        when (fieldId) {
            InputCatalog.DEFAULT_FIELD_ID -> "MultiLine"
            "text_email" -> "Email"
            "text_visible_password" -> "Visible PW"
            "text_password" -> "Password"
            "number_plain" -> "Number"
            "action_send_multiline" -> "Multi Send"
            "edge_classless_multiline_send" -> "Classless"
            "behavior_webview_empty_composing" -> "WebView"
            else -> fieldId
        }
    } else {
        when (fieldId) {
            InputCatalog.DEFAULT_FIELD_ID -> "普通多行"
            "text_email" -> "邮箱(SOFT)"
            "text_visible_password" -> "明文密码"
            "text_password" -> "密文密码"
            "number_plain" -> "纯数字"
            "action_send_multiline" -> "多行发送"
            "edge_classless_multiline_send" -> "无类多行"
            "behavior_webview_empty_composing" -> "WebView"
            else -> fieldId
        }
    }

    companion object {
        val ZH_CN = AppStrings(
            language = ResolvedLanguage.ZH_CN,
            grabberContentDesc = "上下拖动展开或收起控制板",
            tabAppearance = "外观",
            tabAppearanceDesc = "外观设置",
            tabTools = "工具",
            tabToolsDesc = "测试工具",
            tabOptions = "高级",
            tabOptionsDesc = "高级设置",
            tabAbout = "关于",
            tabAboutDesc = "关于 KeySlate",
            stageBench = "测试",
            stageBenchDesc = "输入测试页",
            stageDemo = "白板",
            stageDemoDesc = "返回演示白板",
            colorModeLight = "浅色",
            colorModeDark = "深色",
            colorModeToggleDesc = "切换系统深浅色模式",
            rowCharLabel = "字符",
            rowCharDotDesc = "展开字符颜色预设",
            rowCursorLabel = "光标",
            rowCursorDotDesc = "展开光标颜色预设",
            rowBgLabel = "背景",
            rowBgDotDesc = "展开背景颜色预设",
            fontReset = "重置",
            fontMinusDesc = "减小字体",
            fontPlusDesc = "增大字体",
            fontScrubDesc = "左右滑动调整字号",
            cursorHide = "隐藏",
            cursorHideDesc = "隐藏光标",
            appearanceReset = "恢复默认",
            modeNameDark = "深色外观",
            modeNameLight = "浅色外观",
            colorPickerTitleText = "编辑字符颜色",
            colorPickerTitleCursor = "编辑光标颜色",
            colorPickerTitleBackground = "编辑背景颜色",
            toolsClipLabel = "剪贴板",
            toolsClipNormal = "普通文本",
            toolsClipNormalDesc = "复制普通测试文本",
            toolsClipSensitive = "敏感文本",
            toolsClipSensitiveDesc = "复制敏感测试文本",
            copiedCheck = "已复制 ✓",
            toolsRotationTitle = "旋转重建测试",
            toolsRotationDesc = "打开旋转重建测试页",
            toolsRotationSubDefault = "独立 Activity 验证真实旋转与重建恢复",
            toolsRotationOpen = "打开 →",
            optTwoFingerTitle = "双指上滑失焦",
            optTwoFingerSub = "在白板、测试页与重建页双指上滑时失焦并收起键盘",
            optAutoFocusTitle = "进入白板自动聚焦",
            optAutoFocusSub = "冷启动或切回白板时自动聚焦并弹出键盘",
            optHideStatusTitle = "隐藏状态栏",
            optHideStatusSub = "隐藏顶部系统状态栏，适合纯净演示与录屏",
            optReclaimStatusTitle = "回收状态栏空间",
            optReclaimStatusSub = "隐藏状态栏后移除顶部留白并重算可用高度",
            optLanguageTitle = "语言",
            optLanguageSystem = "跟随系统",
            optLanguageZh = "简体中文",
            optLanguageEn = "English",
            optResetFieldTitle = "恢复默认白板类型",
            aboutGithubLabel = AppAboutInfo.GITHUB_REPO_LABEL,
            aboutBilibiliLabel = AppAboutInfo.BILIBILI_HOME_LABEL,
            modalCancel = "取消",
            modalConfirm = "确认",
            modalSave = "保存",
            modalDelete = "删除",
            modalGotIt = "知道了",
            confirmResetPositive = "重置",
            toastClipboardWriteFailed = "剪贴板写入失败",
            toastCopiedSensitive = "已复制敏感测试文本 (EXTRA_IS_SENSITIVE)",
            toastCopiedNormal = "已复制普通测试文本",
            pickerTabSpectrum = "色谱",
            pickerTabRgb = "RGB",
            pickerResetDefaultDesc = "恢复预设默认色",
            pickerSpectrumPadDesc = "二维饱和度与明度取色面",
            pickerHueDesc = "色相",
            pickerCompareDesc = "原色与新色对比，点击左半部分恢复原色",
            pickerHexIncompleteHint = "请输入完整的 6 位十六进制色值",
            pickerApply = "应用",
            adbGuideTitle = "需要 Root 或 ADB 授权",
            adbCopyCmd = "复制命令",
            adbCopyFailed = "复制失败",
            adbGrantCardLabel = "方式 1：一次性 ADB 授权（WRITE_SECURE_SETTINGS）",
            adbDirectCardLabelWithPerm = "直接通过 ADB 切换系统深浅色",
            adbDirectCardLabelFallback = "方式 2：直接通过 ADB 立即切换（兼容全部 ROM）",
            benchAddGroup = "+ 分组",
            benchAll = "全部",
            benchCore = "核心",
            benchCategories = "分类",
            benchEditGroup = "编辑分组",
            benchEmptyHint = "当前分组暂无可显示项",
            benchStatusAllEmpty = "均为空",
            benchClearAllIdle = "全部清空",
            benchFeedbackNewline = "commitText(\"\\n\") 换行",
            benchFeedbackClearedZero = "已清空 [0,0]",
            benchFeedbackCleared = "已清空",
            benchFeedbackEventsCleared = "已清事件",
            cardSample = "样本",
            cardShowPlain = "明文",
            cardHideMask = "密文",
            cardClear = "清空",
            cardResetEvents = "清事件",
            inspectorIdleTitle = "点击任意输入框查看实发 EditorInfo",
            inspectorPrevDesc = "上一项输入框",
            inspectorNextDesc = "下一项输入框",
            inspectorResetBtn = "清事件",
            inspectorExpandBtn = "事件▾",
            inspectorCollapseBtn = "收起▴",
            inspectorIdleMetrics = "字:0 选:[0,0] · 读:0 选区:0 批:0",
            inspectorEventIdle = "最近事件：等待聚焦输入框",
            inspectorEventWaiting = "最近事件：等待连接…",
            notConnected = "未创建连接",
            pickerNewTitle = "新建测试组",
            pickerSaveNew = "保存为组",
            pickerSaveEdit = "保存修改",
            pickerOrderHint = "按点击顺序排列 · 仅预览信息，无输入框",
            pickerSelectAll = "全选",
            pickerSelectNone = "全不选",
            pickerDeleteGroup = "删除分组",
            pickerCatSelectAll = "全选本类",
            pickerCatDeselectAll = "取消本类",
            pickerFooterEmpty = "点选类型按序加入",
            groupSaveEditTitle = "保存分组修改",
            groupSaveNewTitle = "保存为测试组",
            groupRenameTitle = "重命名测试组",
            groupDeleteMessage = "确定删除这个自定义测试组吗？不会影响内置输入类型列表。",
            groupNameQuickLabel = "快捷名称：",
            groupNameErrEmpty = "分组名称不能为空",
            groupActionEditMembers = "编辑成员与顺序",
            groupActionRename = "重命名分组",
            groupActionDelete = "删除分组",
            rotationTitle = "旋转重建",
            rotationRebuild = "重建",
            rotationClear = "清空",
            rotationBack = "返回",
            rotationOrientLandscape = "横屏",
            rotationOrientPortrait = "竖屏",
        )

        val EN = AppStrings(
            language = ResolvedLanguage.EN,
            grabberContentDesc = "Drag up or down to expand or collapse control deck",
            tabAppearance = "Style",
            tabAppearanceDesc = "Appearance settings",
            tabTools = "Tools",
            tabToolsDesc = "Bench tools",
            tabOptions = "More",
            tabOptionsDesc = "Advanced options",
            tabAbout = "About",
            tabAboutDesc = "About KeySlate",
            stageBench = "Bench",
            stageBenchDesc = "Open protocol bench",
            stageDemo = "Board",
            stageDemoDesc = "Return to whiteboard",
            colorModeLight = "Light",
            colorModeDark = "Dark",
            colorModeToggleDesc = "Toggle system dark/light mode",
            rowCharLabel = "Text",
            rowCharDotDesc = "Expand text color presets",
            rowCursorLabel = "Cursor",
            rowCursorDotDesc = "Expand cursor color presets",
            rowBgLabel = "BG",
            rowBgDotDesc = "Expand background color presets",
            fontReset = "Reset",
            fontMinusDesc = "Decrease font size",
            fontPlusDesc = "Increase font size",
            fontScrubDesc = "Drag horizontally to adjust font size",
            cursorHide = "Hide",
            cursorHideDesc = "Hide cursor",
            appearanceReset = "Reset",
            modeNameDark = "Dark Theme",
            modeNameLight = "Light Theme",
            colorPickerTitleText = "Edit Text Color",
            colorPickerTitleCursor = "Edit Cursor Color",
            colorPickerTitleBackground = "Edit Background Color",
            toolsClipLabel = "Clipboard",
            toolsClipNormal = "Plain",
            toolsClipNormalDesc = "Copy plain test text",
            toolsClipSensitive = "Sensitive",
            toolsClipSensitiveDesc = "Copy sensitive test text",
            copiedCheck = "Copied ✓",
            toolsRotationTitle = "Rotation Recreate",
            toolsRotationDesc = "Open rotation recreate test page",
            toolsRotationSubDefault = "Standalone Activity for real destroy & recreate tests",
            toolsRotationOpen = "Open →",
            optTwoFingerTitle = "2-Finger Swipe Up to Unfocus",
            optTwoFingerSub = "Unfocus editor and hide keyboard across all stages",
            optAutoFocusTitle = "Auto-Focus Whiteboard",
            optAutoFocusSub = "Focus editor and show keyboard on launch or return",
            optHideStatusTitle = "Hide Status Bar",
            optHideStatusSub = "Hide system status bar for clean demos & capture",
            optReclaimStatusTitle = "Reclaim Status Bar Space",
            optReclaimStatusSub = "Remove top cutout gap and expand usable height",
            optLanguageTitle = "Language",
            optLanguageSystem = "System",
            optLanguageZh = "简体中文",
            optLanguageEn = "English",
            optResetFieldTitle = "Reset Whiteboard Input Type",
            aboutGithubLabel = "GitHub",
            aboutBilibiliLabel = "Bilibili",
            modalCancel = "Cancel",
            modalConfirm = "Confirm",
            modalSave = "Save",
            modalDelete = "Delete",
            modalGotIt = "Got It",
            confirmResetPositive = "Reset",
            toastClipboardWriteFailed = "Failed to write clipboard",
            toastCopiedSensitive = "Copied sensitive test text (EXTRA_IS_SENSITIVE)",
            toastCopiedNormal = "Copied plain test text",
            pickerTabSpectrum = "Spectrum",
            pickerTabRgb = "RGB",
            pickerResetDefaultDesc = "Restore default swatch color",
            pickerSpectrumPadDesc = "2D saturation and brightness picker",
            pickerHueDesc = "Hue",
            pickerCompareDesc = "Before and after comparison; tap left half to revert",
            pickerHexIncompleteHint = "Enter a complete 6-digit hex color",
            pickerApply = "Apply",
            adbGuideTitle = "Root or ADB Permission Required",
            adbCopyCmd = "Copy",
            adbCopyFailed = "Failed",
            adbGrantCardLabel = "Option 1: One-time ADB Grant (WRITE_SECURE_SETTINGS)",
            adbDirectCardLabelWithPerm = "Switch System Theme Directly via ADB",
            adbDirectCardLabelFallback = "Option 2: Direct ADB Toggle (Works on All ROMs)",
            benchAddGroup = "+ Group",
            benchAll = "All",
            benchCore = "Core",
            benchCategories = "Types",
            benchEditGroup = "Edit",
            benchEmptyHint = "No fields in this group",
            benchStatusAllEmpty = "All empty",
            benchClearAllIdle = "Clear All",
            benchFeedbackNewline = "commitText(\"\\n\") newline",
            benchFeedbackClearedZero = "Cleared [0,0]",
            benchFeedbackCleared = "Cleared",
            benchFeedbackEventsCleared = "Events cleared",
            cardSample = "Sample",
            cardShowPlain = "Show",
            cardHideMask = "Mask",
            cardClear = "Clear",
            cardResetEvents = "Reset",
            inspectorIdleTitle = "Tap any field to inspect live EditorInfo",
            inspectorPrevDesc = "Previous field",
            inspectorNextDesc = "Next field",
            inspectorResetBtn = "Reset",
            inspectorExpandBtn = "Log▾",
            inspectorCollapseBtn = "Hide▴",
            inspectorIdleMetrics = "Len:0 Sel:[0,0] · Rd:0 Set:0 Bat:0",
            inspectorEventIdle = "Last event: focus a field",
            inspectorEventWaiting = "Last event: waiting for IME…",
            notConnected = "No IC",
            pickerNewTitle = "New Test Group",
            pickerSaveNew = "Save Group",
            pickerSaveEdit = "Save Changes",
            pickerOrderHint = "Ordered by tap · preview only, no editors",
            pickerSelectAll = "All",
            pickerSelectNone = "None",
            pickerDeleteGroup = "Delete Group",
            pickerCatSelectAll = "Select All",
            pickerCatDeselectAll = "Deselect",
            pickerFooterEmpty = "Tap items to add in order",
            groupSaveEditTitle = "Save Group Changes",
            groupSaveNewTitle = "Save Test Group",
            groupRenameTitle = "Rename Test Group",
            groupDeleteMessage = "Delete this custom group? Built-in input fields are unaffected.",
            groupNameQuickLabel = "Quick fill: ",
            groupNameErrEmpty = "Group name cannot be empty",
            groupActionEditMembers = "Edit Fields & Order",
            groupActionRename = "Rename Group",
            groupActionDelete = "Delete Group",
            rotationTitle = "Recreate",
            rotationRebuild = "Rebuild",
            rotationClear = "Clear",
            rotationBack = "Back",
            rotationOrientLandscape = "Land",
            rotationOrientPortrait = "Port",
        )

        fun of(language: ResolvedLanguage): AppStrings = when (language) {
            ResolvedLanguage.ZH_CN -> ZH_CN
            ResolvedLanguage.EN -> EN
        }
    }
}
