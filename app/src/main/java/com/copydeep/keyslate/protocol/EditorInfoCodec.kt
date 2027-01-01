package com.copydeep.keyslate.protocol

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.keyslate.i18n.ResolvedLanguage
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * IME-agnostic, purely objective Android `EditorInfo` bitmask decoding.
 */
data class DecodedEditorInfo(
    val inputType: Int,
    val imeOptions: Int,
    val inputClass: Int,
    val inputClassName: String,
    val variation: Int,
    val variationName: String,
    val inputFlags: List<String>,
    val imeActionMask: Int,
    val imeActionName: String,
    val imeFlags: List<String>,
    val actionLabel: String?,
    val actionId: Int,
    val isClassless: Boolean,
    val hasTextExclusiveFlags: Boolean,
    val isHiddenPasswordVariation: Boolean,
    val isVisiblePasswordVariation: Boolean,
    val isMultiLineBitSet: Boolean,
    val noEnterAction: Boolean,
    val noPersonalizedLearning: Boolean,
    val forceAscii: Boolean,
) {
    val isPasswordVariation: Boolean
        get() = isHiddenPasswordVariation || isVisiblePasswordVariation

    /** Concise single-line summary for compact Inspector chrome. */
    fun compactSummary(): String {
        val parts = mutableListOf<String>()
        val classPart = if (variationName != "NORMAL" && variationName != "NONE") {
            "$inputClassName($variationName)"
        } else {
            inputClassName
        }
        parts += classPart
        if (inputFlags.isNotEmpty()) {
            parts += inputFlags.take(3).joinToString("+") +
                if (inputFlags.size > 3) "+…" else ""
        }
        val actionPart = when {
            !actionLabel.isNullOrBlank() -> "Label:\"$actionLabel\"(id=$actionId)/$imeActionName"
            else -> imeActionName
        }
        parts += if (noEnterAction) "$actionPart[NO_ENTER]" else actionPart
        if (noPersonalizedLearning) parts += "NO_LEARN"
        if (forceAscii) parts += "FORCE_ASCII"
        return parts.joinToString(" · ")
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("inputType", inputType)
        put("inputTypeHex", EditorInfoCodec.formatHex(inputType))
        put("imeOptions", imeOptions)
        put("imeOptionsHex", EditorInfoCodec.formatHex(imeOptions))
        put("inputClass", inputClass)
        put("inputClassName", inputClassName)
        put("variation", variation)
        put("variationName", variationName)
        put("inputFlags", JSONArray(inputFlags))
        put("imeActionMask", imeActionMask)
        put("imeActionName", imeActionName)
        put("imeFlags", JSONArray(imeFlags))
        put("actionLabel", actionLabel ?: JSONObject.NULL)
        put("actionId", actionId)
        put("isClassless", isClassless)
        put("hasTextExclusiveFlags", hasTextExclusiveFlags)
        put("isPasswordVariation", isPasswordVariation)
        put("isHiddenPasswordVariation", isHiddenPasswordVariation)
        put("isVisiblePasswordVariation", isVisiblePasswordVariation)
        put("isMultiLineBitSet", isMultiLineBitSet)
        put("noEnterAction", noEnterAction)
        put("noPersonalizedLearning", noPersonalizedLearning)
        put("forceAscii", forceAscii)
        put("compactSummary", compactSummary())
    }
}

/**
 * Pure Kotlin Android `EditorInfo` bitmask codec (zero View dependency).
 */
object EditorInfoCodec {

    // API 33 constant: InputType.TYPE_TEXT_FLAG_ENABLE_TEXT_CONVERSION_SUGGESTIONS (0x00100000)
    const val FLAG_TEXT_CONVERSION_SUGGESTIONS: Int = 0x00100000

    private const val TEXT_EXCLUSIVE_FLAGS: Int =
        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
            InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE

    fun decode(
        inputType: Int,
        imeOptions: Int,
        actionLabel: CharSequence? = null,
        actionId: Int = EditorInfo.IME_ACTION_UNSPECIFIED,
    ): DecodedEditorInfo {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val flagsBits = inputType and InputType.TYPE_MASK_FLAGS

        val inputClassName = when (inputClass) {
            InputType.TYPE_NULL -> "TYPE_NULL"
            InputType.TYPE_CLASS_TEXT -> "CLASS_TEXT"
            InputType.TYPE_CLASS_NUMBER -> "CLASS_NUMBER"
            InputType.TYPE_CLASS_PHONE -> "CLASS_PHONE"
            InputType.TYPE_CLASS_DATETIME -> "CLASS_DATETIME"
            else -> "UNKNOWN_CLASS(0x${Integer.toHexString(inputClass).uppercase()})"
        }

        val variationName = decodeVariationName(inputClass, variation)
        val inputFlags = decodeInputFlags(inputClass, flagsBits)

        val isClassless = inputClass == InputType.TYPE_NULL
        val hasTextExclusiveFlags = (inputType and TEXT_EXCLUSIVE_FLAGS) != 0
        val isHiddenPasswordVariation = isHiddenPasswordInputType(inputType)
        val isVisiblePasswordVariation = when (inputClass) {
            InputType.TYPE_CLASS_TEXT, InputType.TYPE_NULL ->
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            else -> false
        }

        val imeActionMask = imeOptions and EditorInfo.IME_MASK_ACTION
        val imeActionName = decodeActionName(imeActionMask)
        val imeFlags = decodeImeFlags(imeOptions)

        return DecodedEditorInfo(
            inputType = inputType,
            imeOptions = imeOptions,
            inputClass = inputClass,
            inputClassName = inputClassName,
            variation = variation,
            variationName = variationName,
            inputFlags = inputFlags,
            imeActionMask = imeActionMask,
            imeActionName = imeActionName,
            imeFlags = imeFlags,
            actionLabel = actionLabel?.toString(),
            actionId = actionId,
            isClassless = isClassless,
            hasTextExclusiveFlags = hasTextExclusiveFlags,
            isHiddenPasswordVariation = isHiddenPasswordVariation,
            isVisiblePasswordVariation = isVisiblePasswordVariation,
            isMultiLineBitSet = (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0,
            noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0,
            noPersonalizedLearning = (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0,
            forceAscii = (imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII) != 0,
        )
    }

    fun isHiddenPasswordInputType(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT, InputType.TYPE_NULL ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /**
     * Computes the authentic Android `inputType` when toggling a password field's visibility eye.
     */
    fun computeToggledPasswordInputType(baseInputType: Int, visible: Boolean): Int {
        if (!visible) return baseInputType
        val inputClass = baseInputType and InputType.TYPE_MASK_CLASS
        val variation = baseInputType and InputType.TYPE_MASK_VARIATION
        return when (inputClass) {
            InputType.TYPE_CLASS_NUMBER -> {
                if (variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) {
                    (baseInputType and InputType.TYPE_MASK_VARIATION.inv()) or InputType.TYPE_NUMBER_VARIATION_NORMAL
                } else {
                    baseInputType
                }
            }
            InputType.TYPE_CLASS_TEXT, InputType.TYPE_NULL -> {
                if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                ) {
                    (baseInputType and InputType.TYPE_MASK_VARIATION.inv()) or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    baseInputType
                }
            }
            else -> baseInputType
        }
    }

    fun formatHex(value: Int): String = String.format(Locale.ROOT, "0x%08X", value)

    fun actionName(actionId: Int, lang: ResolvedLanguage = ResolvedLanguage.ZH_CN): String =
        if (lang == ResolvedLanguage.EN) {
            when (actionId) {
                EditorInfo.IME_ACTION_SEARCH -> "Search (SEARCH)"
                EditorInfo.IME_ACTION_SEND -> "Send (SEND)"
                EditorInfo.IME_ACTION_GO -> "Go (GO)"
                EditorInfo.IME_ACTION_NEXT -> "Next (NEXT)"
                EditorInfo.IME_ACTION_PREVIOUS -> "Previous (PREVIOUS)"
                EditorInfo.IME_ACTION_DONE -> "Done (DONE)"
                EditorInfo.IME_ACTION_NONE -> "None (NONE)"
                EditorInfo.IME_ACTION_UNSPECIFIED -> "Default (UNSPECIFIED)"
                else -> "Custom Action ($actionId)"
            }
        } else {
            when (actionId) {
                EditorInfo.IME_ACTION_SEARCH -> "搜索 (SEARCH)"
                EditorInfo.IME_ACTION_SEND -> "发送 (SEND)"
                EditorInfo.IME_ACTION_GO -> "前往 (GO)"
                EditorInfo.IME_ACTION_NEXT -> "下一项 (NEXT)"
                EditorInfo.IME_ACTION_PREVIOUS -> "上一项 (PREVIOUS)"
                EditorInfo.IME_ACTION_DONE -> "完成 (DONE)"
                EditorInfo.IME_ACTION_NONE -> "无动作 (NONE)"
                EditorInfo.IME_ACTION_UNSPECIFIED -> "默认 (UNSPECIFIED)"
                else -> "自定义动作 ($actionId)"
            }
        }

    fun shortActionTag(actionId: Int): String = when (actionId) {
        EditorInfo.IME_ACTION_SEARCH -> "SEARCH"
        EditorInfo.IME_ACTION_SEND -> "SEND"
        EditorInfo.IME_ACTION_GO -> "GO"
        EditorInfo.IME_ACTION_NEXT -> "NEXT"
        EditorInfo.IME_ACTION_PREVIOUS -> "PREV"
        EditorInfo.IME_ACTION_DONE -> "DONE"
        EditorInfo.IME_ACTION_NONE -> "NONE"
        EditorInfo.IME_ACTION_UNSPECIFIED -> "DEFAULT"
        else -> "ID:$actionId"
    }

    private fun decodeVariationName(inputClass: Int, variation: Int): String = when (inputClass) {
        InputType.TYPE_CLASS_TEXT, InputType.TYPE_NULL -> when (variation) {
            0 -> if (inputClass == InputType.TYPE_NULL) "NONE" else "NORMAL"
            InputType.TYPE_TEXT_VARIATION_URI -> "URI"
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS -> "EMAIL"
            InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT -> "EMAIL_SUBJECT"
            InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE -> "SHORT_MSG"
            InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE -> "LONG_MSG"
            InputType.TYPE_TEXT_VARIATION_PERSON_NAME -> "PERSON_NAME"
            InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS -> "POSTAL_ADDR"
            InputType.TYPE_TEXT_VARIATION_PASSWORD -> "PASSWORD"
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD -> "VISIBLE_PW"
            InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT -> "WEB_EDIT"
            InputType.TYPE_TEXT_VARIATION_FILTER -> "FILTER"
            InputType.TYPE_TEXT_VARIATION_PHONETIC -> "PHONETIC"
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> "WEB_EMAIL"
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> "WEB_PW"
            else -> "VAR_0x${Integer.toHexString(variation).uppercase()}"
        }
        InputType.TYPE_CLASS_NUMBER -> when (variation) {
            InputType.TYPE_NUMBER_VARIATION_NORMAL -> "NORMAL"
            InputType.TYPE_NUMBER_VARIATION_PASSWORD -> "NUMBER_PW"
            else -> "VAR_0x${Integer.toHexString(variation).uppercase()}"
        }
        InputType.TYPE_CLASS_DATETIME -> when (variation) {
            InputType.TYPE_DATETIME_VARIATION_NORMAL -> "DATETIME"
            InputType.TYPE_DATETIME_VARIATION_DATE -> "DATE"
            InputType.TYPE_DATETIME_VARIATION_TIME -> "TIME"
            else -> "VAR_0x${Integer.toHexString(variation).uppercase()}"
        }
        InputType.TYPE_CLASS_PHONE -> if (variation == 0) "NORMAL" else "VAR_0x${Integer.toHexString(variation).uppercase()}"
        else -> if (variation == 0) "NONE" else "VAR_0x${Integer.toHexString(variation).uppercase()}"
    }

    private fun decodeInputFlags(inputClass: Int, flagsBits: Int): List<String> {
        if (flagsBits == 0) return emptyList()
        val out = mutableListOf<String>()
        var knownMask = 0
        when (inputClass) {
            InputType.TYPE_CLASS_TEXT, InputType.TYPE_NULL -> {
                knownMask = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
                    InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                    FLAG_TEXT_CONVERSION_SUGGESTIONS
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) out += "CAP_CHARS"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_CAP_WORDS) != 0) out += "CAP_WORDS"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0) out += "CAP_SENT"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) != 0) out += "AUTO_CORRECT"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE) != 0) out += "AUTO_COMPLETE"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) out += "MULTI_LINE"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0) out += "IME_MULTI_LINE"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) out += "NO_SUGGEST"
                if ((flagsBits and FLAG_TEXT_CONVERSION_SUGGESTIONS) != 0) out += "TEXT_CONV"
            }
            InputType.TYPE_CLASS_NUMBER -> {
                knownMask = InputType.TYPE_NUMBER_FLAG_SIGNED or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE
                if ((flagsBits and InputType.TYPE_NUMBER_FLAG_SIGNED) != 0) out += "SIGNED"
                if ((flagsBits and InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0) out += "DECIMAL"
                if ((flagsBits and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) out += "DIRTY_MULTI_LINE"
            }
            else -> {
                out += "FLAGS_0x${Integer.toHexString(flagsBits).uppercase()}"
                knownMask = flagsBits
            }
        }
        val unknownBits = flagsBits and knownMask.inv()
        if (unknownBits != 0) {
            out += "UNKNOWN_FLAGS_0x${Integer.toHexString(unknownBits).uppercase()}"
        }
        return out
    }

    private fun decodeActionName(actionMask: Int): String = when (actionMask) {
        EditorInfo.IME_ACTION_UNSPECIFIED -> "UNSPECIFIED"
        EditorInfo.IME_ACTION_NONE -> "NONE"
        EditorInfo.IME_ACTION_GO -> "GO"
        EditorInfo.IME_ACTION_SEARCH -> "SEARCH"
        EditorInfo.IME_ACTION_SEND -> "SEND"
        EditorInfo.IME_ACTION_NEXT -> "NEXT"
        EditorInfo.IME_ACTION_DONE -> "DONE"
        EditorInfo.IME_ACTION_PREVIOUS -> "PREVIOUS"
        else -> "RESERVED($actionMask)"
    }

    private fun decodeImeFlags(imeOptions: Int): List<String> {
        val out = mutableListOf<String>()
        val flagBits = imeOptions and EditorInfo.IME_MASK_ACTION.inv()
        val knownMask = EditorInfo.IME_FLAG_NO_ENTER_ACTION or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_ACCESSORY_ACTION or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_FLAG_FORCE_ASCII or
            EditorInfo.IME_FLAG_NAVIGATE_NEXT or
            EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS
        if ((imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) out += "NO_ENTER_ACTION"
        if ((imeOptions and EditorInfo.IME_FLAG_NO_EXTRACT_UI) != 0) out += "NO_EXTRACT_UI"
        if ((imeOptions and EditorInfo.IME_FLAG_NO_FULLSCREEN) != 0) out += "NO_FULLSCREEN"
        if ((imeOptions and EditorInfo.IME_FLAG_NO_ACCESSORY_ACTION) != 0) out += "NO_ACCESSORY"
        if ((imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) out += "NO_LEARN"
        if ((imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII) != 0) out += "FORCE_ASCII"
        if ((imeOptions and EditorInfo.IME_FLAG_NAVIGATE_NEXT) != 0) out += "NAV_NEXT"
        if ((imeOptions and EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS) != 0) out += "NAV_PREV"
        val unknownBits = flagBits and knownMask.inv()
        if (unknownBits != 0) {
            out += "UNKNOWN_IME_FLAGS_0x${Integer.toHexString(unknownBits).uppercase()}"
        }
        return out
    }
}
