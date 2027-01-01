package com.copydeep.keyslate.protocol

import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.keyslate.i18n.CatalogL10n
import com.copydeep.keyslate.i18n.ResolvedLanguage
import org.json.JSONArray
import org.json.JSONObject

enum class InputCategory(
    val key: String,
    val title: String,
    val shortTitle: String,
) {
    TEXT_BASIC("text_basic", "基础文本", "基础"),
    TEXT_CAPS("text_caps", "大小写与冲突控制", "大小写"),
    TEXT_SEMANTIC("text_semantic", "语义文本变体", "语义"),
    PASSWORD_PRIVACY("password_privacy", "密码与隐私标志", "密码隐私"),
    NUMBER_PHONE_TIME("number_phone_time", "数字、电话与时间", "数字时间"),
    IME_ACTIONS("ime_actions", "回车动作键 (ImeOptions)", "回车动作"),
    IME_FLAGS_EDGE("ime_flags_edge", "真实生态与协议边界", "生态边界"),
    BEHAVIOR_SANDBOX("behavior_sandbox", "编辑器行为与交互沙盒", "行为沙盒");

    companion object {
        fun fromKey(key: String?): InputCategory? {
            if (key.isNullOrBlank()) return null
            val normalized = key.trim().lowercase()
            return entries.firstOrNull {
                it.key.equals(normalized, ignoreCase = true) ||
                    it.name.equals(normalized, ignoreCase = true)
            }
        }
    }
}

/**
 * Composable host-side `InputConnection` / editor behavior quirks.
 * Multiple quirks can be combined simultaneously on any [FieldSpec] inside the
 * editor's interception pipeline.
 */
enum class EditorQuirk(
    val key: String,
    val badge: String,
    val summary: String,
    val isRawTerminalLike: Boolean = false,
) {
    RAW_STRICT(
        key = "raw_strict",
        badge = "严格裸连接",
        summary = "上下文查询返回 null，deleteSurrounding/setSelection 返回 false，强制校验虚拟按键降级",
        isRawTerminalLike = true,
    ),
    EMPTY_ECHO_RAW(
        key = "empty_echo_raw",
        badge = "空回显终端",
        summary = "模拟 Termux Editable 清空态：getTextBeforeCursor 返回空串 \"\"，检验原始按键删除与方向键",
        isRawTerminalLike = true,
    ),
    CHAT_CLEAR_RESTART(
        key = "chat_clear_restart",
        badge = "发后清空重启",
        summary = "触发回车动作后同步清空文本并调用 imm.restartInput()，检验 Shift/AutoCaps 重置",
    ),
    UPPERCASE_STRIP_SPACE(
        key = "uppercase_strip_space",
        badge = "Filter强改写",
        summary = "附加 InputFilter 强制转大写并过滤空白，检验 ComposingSpan 与选区回声兼容",
    ),
    WEBVIEW_EMPTY_COMPOSING(
        key = "webview_empty_composing",
        badge = "WebView边缘",
        summary = "模拟 WebView 组合态边缘行为：折叠空 composing span 并持续记录选区变化",
    ),
    PASSWORD_REBIND(
        key = "password_rebind",
        badge = "真切明密文",
        summary = "切换明密文时真实变更 PASSWORD ↔ VISIBLE_PASSWORD（或数字密码）并触发 restartInput()",
    );

    fun toJson(lang: ResolvedLanguage = ResolvedLanguage.ZH_CN): JSONObject = JSONObject().apply {
        put("key", key)
        put("badge", CatalogL10n.quirkBadge(this@EditorQuirk, lang))
        put("summary", CatalogL10n.quirkSummary(this@EditorQuirk, lang))
    }

    companion object {
        fun fromKey(raw: String?): EditorQuirk? {
            val trimmed = raw?.trim() ?: return null
            if (trimmed.isEmpty()) return null
            return entries.firstOrNull {
                it.key.equals(trimmed, ignoreCase = true) ||
                    it.name.equals(trimmed, ignoreCase = true)
            }
        }

        fun parseSet(raws: Collection<String>): Set<EditorQuirk> {
            val out = LinkedHashSet<EditorQuirk>()
            raws.forEach { raw ->
                fromKey(raw)?.let { out += it }
            }
            return out
        }
    }
}

/**
 * Pure, immutable specification of an Android input field & host quirk pipeline.
 */
data class FieldSpec(
    val id: String,
    val category: InputCategory,
    val title: String,
    val specLabel: String,
    val description: String,
    val hint: String,
    val inputType: Int,
    val imeOptions: Int = EditorInfo.IME_FLAG_NO_EXTRACT_UI,
    val multiLine: Boolean = false,
    val isPassword: Boolean = false,
    val maxLength: Int? = null,
    val customActionLabel: String? = null,
    val customActionId: Int = EditorInfo.IME_ACTION_UNSPECIFIED,
    val privateImeOptions: String? = null,
    /**
     * Strips `IME_FLAG_NO_ENTER_ACTION` that Android's `TextView` automatically appends
     * to multiline editors (matching real multiline chat/translation action boxes).
     */
    val clearNoEnterAction: Boolean = false,
    /**
     * Writes [inputType] and [imeOptions] verbatim into `EditorInfo` inside
     * `onCreateInputConnection` so `TYPE_NULL` / classless / unknown-class bitmasks reach
     * the IME without `TextView` normalization.
     */
    val exactRawEditorInfo: Boolean = false,
    /** Composable host quirks active for this field. */
    val quirks: Set<EditorQuirk> = if (isPassword) setOf(EditorQuirk.PASSWORD_REBIND) else emptySet(),
    /** Optional 1-tap sample text (e.g., Emoji clusters, AutoCaps boundaries, long paste). */
    val sampleText: String? = null,
    /** High-signal non-redundant subset displayed in the default "核心" bench view. */
    val isCore: Boolean = false,
) {
    /** Effective `imeOptions` expected to reach the IME after TextView + override rules. */
    fun effectiveImeOptions(): Int {
        if (exactRawEditorInfo) {
            return if (clearNoEnterAction) {
                imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION.inv()
            } else {
                imeOptions
            }
        }
        val isMultilineText = (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        return when {
            clearNoEnterAction -> imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION.inv()
            isMultilineText -> imeOptions or EditorInfo.IME_FLAG_NO_ENTER_ACTION
            else -> imeOptions
        }
    }

    /** Neutral, objective Android `EditorInfo` decoding for this spec. */
    fun decodedEditorInfo(): DecodedEditorInfo = EditorInfoCodec.decode(
        inputType = inputType,
        imeOptions = effectiveImeOptions(),
        actionLabel = customActionLabel,
        actionId = customActionId,
    )

    /** Visible non-default quirks suitable for compact card badges. */
    fun displayQuirks(): List<EditorQuirk> =
        quirks.filter { it != EditorQuirk.PASSWORD_REBIND }

    fun hasQuirk(quirk: EditorQuirk): Boolean = quirk in quirks

    fun toCatalogJson(lang: ResolvedLanguage = ResolvedLanguage.ZH_CN): JSONObject = JSONObject().apply {
        put("id", id)
        put("category", category.key)
        put("title", CatalogL10n.fieldTitle(this@FieldSpec, lang))
        put("specLabel", CatalogL10n.fieldSpecLabel(this@FieldSpec, lang))
        put("description", CatalogL10n.fieldDescription(this@FieldSpec, lang))
        put("isCore", isCore)
        put("quirks", JSONArray(quirks.map { it.key }))
        put("hasSample", sampleText != null)
        put("inputType", inputType)
        put("inputTypeHex", EditorInfoCodec.formatHex(inputType))
        put("imeOptions", effectiveImeOptions())
        put("imeOptionsHex", EditorInfoCodec.formatHex(effectiveImeOptions()))
        put("actionLabel", customActionLabel ?: JSONObject.NULL)
        put("actionId", customActionId)
        put("privateImeOptions", privateImeOptions ?: JSONObject.NULL)
        put("multiLine", multiLine)
        put("isPassword", isPassword)
        put("maxLength", maxLength ?: JSONObject.NULL)
        put("clearNoEnterAction", clearNoEnterAction)
        put("exactRawEditorInfo", exactRawEditorInfo)
        put("decodedEditorInfo", decodedEditorInfo().toJson())
    }

    /** Pure-Kotlin state map suitable for both JVM tests and Android [Bundle] persistence. */
    fun toSerializedMap(): Map<String, Any?> = linkedMapOf(
        KEY_ID to id,
        KEY_CATEGORY to category.key,
        KEY_TITLE to title,
        KEY_SPEC_LABEL to specLabel,
        KEY_DESCRIPTION to description,
        KEY_HINT to hint,
        KEY_INPUT_TYPE to inputType,
        KEY_IME_OPTIONS to imeOptions,
        KEY_MULTI_LINE to multiLine,
        KEY_IS_PASSWORD to isPassword,
        KEY_MAX_LENGTH to maxLength,
        KEY_CUSTOM_ACTION_LABEL to customActionLabel,
        KEY_CUSTOM_ACTION_ID to customActionId,
        KEY_PRIVATE_IME_OPTIONS to privateImeOptions,
        KEY_CLEAR_NO_ENTER_ACTION to clearNoEnterAction,
        KEY_EXACT_RAW_EDITOR_INFO to exactRawEditorInfo,
        KEY_QUIRKS to quirks.map { it.key },
        KEY_SAMPLE_TEXT to sampleText,
        KEY_IS_CORE to isCore,
    )

    /** Serializes the full [FieldSpec] (including custom bitmasks and quirk overrides) into a [Bundle]. */
    fun toBundle(): Bundle = Bundle().apply {
        putString(KEY_ID, id)
        putString(KEY_CATEGORY, category.key)
        putString(KEY_TITLE, title)
        putString(KEY_SPEC_LABEL, specLabel)
        putString(KEY_DESCRIPTION, description)
        putString(KEY_HINT, hint)
        putInt(KEY_INPUT_TYPE, inputType)
        putInt(KEY_IME_OPTIONS, imeOptions)
        putBoolean(KEY_MULTI_LINE, multiLine)
        putBoolean(KEY_IS_PASSWORD, isPassword)
        maxLength?.let { putInt(KEY_MAX_LENGTH, it) }
        customActionLabel?.let { putString(KEY_CUSTOM_ACTION_LABEL, it) }
        putInt(KEY_CUSTOM_ACTION_ID, customActionId)
        privateImeOptions?.let { putString(KEY_PRIVATE_IME_OPTIONS, it) }
        putBoolean(KEY_CLEAR_NO_ENTER_ACTION, clearNoEnterAction)
        putBoolean(KEY_EXACT_RAW_EDITOR_INFO, exactRawEditorInfo)
        putStringArrayList(KEY_QUIRKS, ArrayList(quirks.map { it.key }))
        sampleText?.let { putString(KEY_SAMPLE_TEXT, it) }
        putBoolean(KEY_IS_CORE, isCore)
    }

    companion object {
        private const val KEY_ID = "id"
        private const val KEY_CATEGORY = "category"
        private const val KEY_TITLE = "title"
        private const val KEY_SPEC_LABEL = "specLabel"
        private const val KEY_DESCRIPTION = "description"
        private const val KEY_HINT = "hint"
        private const val KEY_INPUT_TYPE = "inputType"
        private const val KEY_IME_OPTIONS = "imeOptions"
        private const val KEY_MULTI_LINE = "multiLine"
        private const val KEY_IS_PASSWORD = "isPassword"
        private const val KEY_MAX_LENGTH = "maxLength"
        private const val KEY_CUSTOM_ACTION_LABEL = "customActionLabel"
        private const val KEY_CUSTOM_ACTION_ID = "customActionId"
        private const val KEY_PRIVATE_IME_OPTIONS = "privateImeOptions"
        private const val KEY_CLEAR_NO_ENTER_ACTION = "clearNoEnterAction"
        private const val KEY_EXACT_RAW_EDITOR_INFO = "exactRawEditorInfo"
        private const val KEY_QUIRKS = "quirks"
        private const val KEY_SAMPLE_TEXT = "sampleText"
        private const val KEY_IS_CORE = "isCore"

        fun fromSerializedMap(map: Map<String, Any?>): FieldSpec? {
            val id = (map[KEY_ID] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val inputType = (map[KEY_INPUT_TYPE] as? Number)?.toInt() ?: return null
            val imeOptions = (map[KEY_IME_OPTIONS] as? Number)?.toInt() ?: EditorInfo.IME_FLAG_NO_EXTRACT_UI
            val category = InputCategory.fromKey(map[KEY_CATEGORY] as? String) ?: InputCategory.IME_FLAGS_EDGE
            val rawQuirks = (map[KEY_QUIRKS] as? Collection<*>)?.mapNotNull { it as? String }
            val isPassword = (map[KEY_IS_PASSWORD] as? Boolean) ?: false
            val quirks = if (rawQuirks != null) {
                EditorQuirk.parseSet(rawQuirks)
            } else if (isPassword) {
                setOf(EditorQuirk.PASSWORD_REBIND)
            } else {
                emptySet()
            }
            return FieldSpec(
                id = id,
                category = category,
                title = (map[KEY_TITLE] as? String) ?: id,
                specLabel = (map[KEY_SPEC_LABEL] as? String) ?: "",
                description = (map[KEY_DESCRIPTION] as? String) ?: "",
                hint = (map[KEY_HINT] as? String) ?: "",
                inputType = inputType,
                imeOptions = imeOptions,
                multiLine = (map[KEY_MULTI_LINE] as? Boolean) ?: false,
                isPassword = isPassword,
                maxLength = (map[KEY_MAX_LENGTH] as? Number)?.toInt(),
                customActionLabel = map[KEY_CUSTOM_ACTION_LABEL] as? String,
                customActionId = (map[KEY_CUSTOM_ACTION_ID] as? Number)?.toInt() ?: EditorInfo.IME_ACTION_UNSPECIFIED,
                privateImeOptions = map[KEY_PRIVATE_IME_OPTIONS] as? String,
                clearNoEnterAction = (map[KEY_CLEAR_NO_ENTER_ACTION] as? Boolean) ?: false,
                exactRawEditorInfo = (map[KEY_EXACT_RAW_EDITOR_INFO] as? Boolean) ?: false,
                quirks = quirks,
                sampleText = map[KEY_SAMPLE_TEXT] as? String,
                isCore = (map[KEY_IS_CORE] as? Boolean) ?: false,
            )
        }

        fun fromBundle(bundle: Bundle?): FieldSpec? {
            if (bundle == null || !bundle.containsKey(KEY_ID) || !bundle.containsKey(KEY_INPUT_TYPE)) return null
            val map = linkedMapOf<String, Any?>(
                KEY_ID to bundle.getString(KEY_ID),
                KEY_CATEGORY to bundle.getString(KEY_CATEGORY),
                KEY_TITLE to bundle.getString(KEY_TITLE),
                KEY_SPEC_LABEL to bundle.getString(KEY_SPEC_LABEL),
                KEY_DESCRIPTION to bundle.getString(KEY_DESCRIPTION),
                KEY_HINT to bundle.getString(KEY_HINT),
                KEY_INPUT_TYPE to bundle.getInt(KEY_INPUT_TYPE),
                KEY_IME_OPTIONS to bundle.getInt(KEY_IME_OPTIONS, EditorInfo.IME_FLAG_NO_EXTRACT_UI),
                KEY_MULTI_LINE to bundle.getBoolean(KEY_MULTI_LINE, false),
                KEY_IS_PASSWORD to bundle.getBoolean(KEY_IS_PASSWORD, false),
                KEY_MAX_LENGTH to if (bundle.containsKey(KEY_MAX_LENGTH)) bundle.getInt(KEY_MAX_LENGTH) else null,
                KEY_CUSTOM_ACTION_LABEL to bundle.getString(KEY_CUSTOM_ACTION_LABEL),
                KEY_CUSTOM_ACTION_ID to bundle.getInt(KEY_CUSTOM_ACTION_ID, EditorInfo.IME_ACTION_UNSPECIFIED),
                KEY_PRIVATE_IME_OPTIONS to bundle.getString(KEY_PRIVATE_IME_OPTIONS),
                KEY_CLEAR_NO_ENTER_ACTION to bundle.getBoolean(KEY_CLEAR_NO_ENTER_ACTION, false),
                KEY_EXACT_RAW_EDITOR_INFO to bundle.getBoolean(KEY_EXACT_RAW_EDITOR_INFO, false),
                KEY_QUIRKS to bundle.getStringArrayList(KEY_QUIRKS),
                KEY_SAMPLE_TEXT to bundle.getString(KEY_SAMPLE_TEXT),
                KEY_IS_CORE to bundle.getBoolean(KEY_IS_CORE, false),
            )
            return fromSerializedMap(map)
        }
    }
}
