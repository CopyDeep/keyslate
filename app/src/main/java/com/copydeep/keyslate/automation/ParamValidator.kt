package com.copydeep.keyslate.automation

import android.os.Bundle
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.ColorMath
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.EditorStateSnapshot
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.session.StageId
import com.copydeep.keyslate.session.ThemeStyleProfile
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

class ValidationException(
    val errorCode: HarnessContract.ErrorCode,
    override val message: String,
) : IllegalArgumentException(message)

data class PayloadBudget(
    val sinceSeq: Long = 0L,
    val maxEvents: Int = TelemetryStore.DEFAULT_MAX_RETURNED_EVENTS,
    val maxTextChars: Int = EditorStateSnapshot.DEFAULT_MAX_TEXT_CHARS,
    val includeEvents: Boolean = true,
)

/**
 * Strict, defensive request parsing and boundary validation for Protocol v1.0 RPC calls.
 * Rejects `NaN`, `Infinity`, malformed JSON/Base64/HEX, unknown enum keys, and unsafe limits.
 */
object ParamValidator {
    const val DEFAULT_WAIT_TIMEOUT_MS = 3000L
    const val MAX_WAIT_TIMEOUT_MS = 30_000L
    const val DEFAULT_MAIN_THREAD_TIMEOUT_MS = 4000L

    private val STRUCTURED_EXTRA_KEYS: Set<String> = setOf(
        "icPolicy",
        "triggers",
        "secondary",
        "appearance",
        "clipboard",
        "replaceSwatch",
        "quirks",
        "fieldIds",
        "eventTypes",
        "textPalette",
        "cursorPalette",
        "backgroundPalette",
        "steps",
    )

    /**
     * Merges optional JSON `payload` extra (or JSON `arg`) with flat Bundle extras into one
     * normalized [JSONObject]. Throws [ValidationException] on malformed JSON.
     */
    @Suppress("DEPRECATION")
    fun parseRequestObject(arg: String?, extras: Bundle?): JSONObject {
        val rawPayloadB64 = extras?.getString(HarnessContract.EXTRA_PAYLOAD_B64)?.trim()
        val rawPayload = extras?.getString(HarnessContract.EXTRA_PAYLOAD)?.trim()
        val trimmedArg = arg?.trim()
        val obj = when {
            !rawPayloadB64.isNullOrEmpty() -> parseJsonObjectOrThrow(decodeBase64Utf8(rawPayloadB64, HarnessContract.EXTRA_PAYLOAD_B64))
            !rawPayload.isNullOrEmpty() -> parseJsonObjectOrThrow(rawPayload)
            !trimmedArg.isNullOrEmpty() && trimmedArg.startsWith("b64:", ignoreCase = true) ->
                parseJsonObjectOrThrow(decodeBase64Utf8(trimmedArg.substring(4).trim(), "arg"))
            !trimmedArg.isNullOrEmpty() && trimmedArg.startsWith("{") -> parseJsonObjectOrThrow(trimmedArg)
            else -> JSONObject()
        }

        if (extras != null) {
            for (key in extras.keySet()) {
                if (key == HarnessContract.EXTRA_PAYLOAD || key == HarnessContract.EXTRA_PAYLOAD_B64) continue
                if (!obj.has(key)) {
                    val value = extras.get(key)
                    if (value != null) {
                        if ((value is Float && !value.isFinite()) || (value is Double && !value.isFinite())) {
                            throw ValidationException(
                                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                                "Non-finite number for '$key'",
                            )
                        }
                        if (key in STRUCTURED_EXTRA_KEYS && value is String && (value.trim().startsWith("{") || value.trim().startsWith("["))) {
                            runCatching {
                                if (value.trim().startsWith("{")) JSONObject(value) else JSONArray(value)
                            }.onSuccess { parsed ->
                                obj.put(key, parsed)
                            }.onFailure {
                                obj.put(key, value)
                            }
                        } else {
                            obj.put(key, value)
                        }
                    }
                }
            }
        }
        return obj
    }

    fun decodeBase64Utf8(raw: String, fieldName: String): String = runCatching {
        String(Base64.getDecoder().decode(raw.trim()), Charsets.UTF_8)
    }.getOrElse {
        throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid base64 in '$fieldName'")
    }

    fun encodeBase64Utf8(raw: String): String =
        Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.UTF_8))

    fun wantsBase64Response(extras: Bundle?, req: JSONObject?): Boolean {
        val fromReq = req?.optString("responseEncoding")?.trim()
        if (!fromReq.isNullOrEmpty()) return fromReq.equals("base64", ignoreCase = true)
        val fromExtra = extras?.getString("responseEncoding")?.trim()
        return fromExtra.equals("base64", ignoreCase = true)
    }

    private fun parseJsonObjectOrThrow(raw: String): JSONObject = runCatching {
        JSONObject(raw)
    }.getOrElse { e ->
        throw ValidationException(
            HarnessContract.ErrorCode.INVALID_JSON,
            "Invalid JSON payload: ${e.message}",
        )
    }

    fun optString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.opt(key)?.toString()
    }

    fun optNonBlankString(obj: JSONObject, key: String): String? =
        optString(obj, key)?.trim()?.takeIf { it.isNotEmpty() }

    fun optBoolean(obj: JSONObject, key: String): Boolean? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key)
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> when (raw.trim().lowercase()) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> throw ValidationException(
                    HarnessContract.ErrorCode.INVALID_ARGUMENT,
                    "Invalid boolean for '$key': $raw",
                )
            }
            else -> throw ValidationException(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "Invalid boolean for '$key': $raw",
            )
        }
    }

    fun optIntOrHex(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return parseIntOrHexValue(obj.opt(key), key)
    }

    internal fun parseIntOrHexValue(raw: Any?, key: String): Int? = when (raw) {
        null -> null
        is Int -> raw
        is Long -> {
            if (raw < Int.MIN_VALUE.toLong() || raw > 0xFFFFFFFFL) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Integer overflow for '$key': $raw")
            }
            raw.toInt()
        }
        is Double -> {
            if (!raw.isFinite() || raw % 1.0 != 0.0 || raw < Int.MIN_VALUE.toDouble() || raw > 0xFFFFFFFFL.toDouble()) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid integer for '$key': $raw")
            }
            raw.toLong().toInt()
        }
        is String -> parseFlexibleInt(raw) ?: throw ValidationException(
            HarnessContract.ErrorCode.INVALID_ARGUMENT,
            "Invalid integer/hex for '$key': $raw",
        )
        else -> throw ValidationException(
            HarnessContract.ErrorCode.INVALID_ARGUMENT,
            "Invalid integer for '$key': $raw",
        )
    }

    fun optLong(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key)
        return when (raw) {
            is Long -> raw
            is Int -> raw.toLong()
            is Double -> {
                if (!raw.isFinite()) {
                    throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Non-finite long for '$key'")
                }
                raw.toLong()
            }
            is String -> raw.trim().toLongOrNull() ?: throw ValidationException(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "Invalid long for '$key': $raw",
            )
            else -> throw ValidationException(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "Invalid long for '$key': $raw",
            )
        }
    }

    fun optFiniteFloat(
        obj: JSONObject,
        key: String,
        min: Float = -Float.MAX_VALUE,
        max: Float = Float.MAX_VALUE,
    ): Float? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key)
        val parsed = when (raw) {
            is Float -> raw
            is Double -> raw.toFloat()
            is Int -> raw.toFloat()
            is Long -> raw.toFloat()
            is String -> raw.trim().toFloatOrNull()
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid float for '$key': $raw")
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid float for '$key': $raw")
        }
        if (!parsed.isFinite()) {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Non-finite float for '$key'")
        }
        if (parsed < min || parsed > max) {
            throw ValidationException(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "Value for '$key' ($parsed) out of range [$min, $max]",
            )
        }
        return parsed
    }

    fun optColor(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key)
        return when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is String -> ColorMath.parseHex(raw)
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid hex color for '$key': $raw")
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid color for '$key': $raw")
        }
    }

    fun optColorPalette(obj: JSONObject, key: String): List<Int>? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val arr = obj.optJSONArray(key)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key' must be a JSON array of ${ThemeStyleProfile.PALETTE_SIZE} colors")
        if (arr.length() != ThemeStyleProfile.PALETTE_SIZE) {
            throw ValidationException(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "'$key' must contain exactly ${ThemeStyleProfile.PALETTE_SIZE} colors, got ${arr.length()}",
            )
        }
        val out = ArrayList<Int>(ThemeStyleProfile.PALETTE_SIZE)
        for (i in 0 until arr.length()) {
            val raw = arr.opt(i)
            val parsed = when (raw) {
                is Int -> raw
                is Long -> raw.toInt()
                is String -> ColorMath.parseHex(raw)
                else -> null
            } ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid color at '$key[$i]': $raw")
            out += parsed
        }
        return out
    }

    fun optReplaceSwatch(obj: JSONObject, key: String = "replaceSwatch"): Triple<String, Int, Int>? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val sw = obj.optJSONObject(key)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key' must be a JSON object {row, index, color}")
        val row = optNonBlankString(sw, "row")?.lowercase()?.let {
            when (it) {
                "text", "char" -> "text"
                "cursor" -> "cursor"
                "background", "bg" -> "background"
                else -> null
            }
        } ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid replaceSwatch.row (expected text|cursor|background)")
        val index = optIntOrHex(sw, "index")?.takeIf { it in 0 until ThemeStyleProfile.PALETTE_SIZE }
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "replaceSwatch.index must be in 0..${ThemeStyleProfile.PALETTE_SIZE - 1}")
        val color = optColor(sw, "color")
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "replaceSwatch.color is required")
        return Triple(row, index, color)
    }

    fun optTargetMode(obj: JSONObject, key: String = "targetMode"): String? {
        val raw = optNonBlankString(obj, key)?.lowercase() ?: return null
        return when (raw) {
            "current", "light", "dark" -> raw
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown targetMode: $raw (expected current|light|dark)")
        }
    }

    fun optOrientation(obj: JSONObject, key: String = "orientation"): String? {
        val raw = optNonBlankString(obj, key)?.lowercase() ?: return null
        return when (raw) {
            "portrait", "landscape", "sensor", "unspecified" -> raw
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown orientation: $raw (expected portrait|landscape|sensor|unspecified)")
        }
    }

    fun optCursorShape(obj: JSONObject, key: String): CursorShape? {
        val raw = optNonBlankString(obj, key) ?: return null
        return CursorShape.tryParse(raw)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown cursorShape: $raw")
    }

    fun optCanvasPattern(obj: JSONObject, key: String): CanvasPattern? {
        val raw = optNonBlankString(obj, key) ?: return null
        return CanvasPattern.tryParse(raw)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown backgroundPattern: $raw")
    }

    fun optAppLanguage(obj: JSONObject, key: String = "language"): AppLanguage? {
        val raw = optNonBlankString(obj, key) ?: return null
        return AppLanguage.tryParse(raw)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown language: $raw (expected system|zh_cn|en)")
    }

    fun optStageId(obj: JSONObject, key: String): StageId? {
        val raw = optNonBlankString(obj, key) ?: return null
        return StageId.tryParse(raw)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown stage: $raw")
    }

    fun optQuirks(obj: JSONObject, key: String): Set<EditorQuirk>? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key)
        val names: List<String> = when (raw) {
            is JSONArray -> List(raw.length()) { i -> raw.optString(i).trim() }.filter { it.isNotEmpty() }
            is String -> raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid quirks for '$key'")
        }
        val out = LinkedHashSet<EditorQuirk>()
        names.forEach { name ->
            val parsed = EditorQuirk.fromKey(name)
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown quirk: $name")
            out += parsed
        }
        return out
    }

    fun optSlot(obj: JSONObject, key: String = "slot"): String? {
        val raw = optNonBlankString(obj, key)?.lowercase() ?: return null
        return when (raw) {
            "primary", "secondary" -> raw
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown slot: $raw (expected primary|secondary)")
        }
    }

    fun optInputConnectionPolicy(obj: JSONObject, key: String = "icPolicy"): InputConnectionPolicy? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val pObj = obj.optJSONObject(key)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key' must be a JSON object")

        val nullCtx = LinkedHashSet<String>()
        optStringList(pObj, "nullContextMethods")?.forEach { name ->
            val norm = InputConnectionPolicy.normalizeContextMethod(name)
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown context method in nullContextMethods: $name")
            nullCtx += norm
        }

        val emptyCtx = LinkedHashSet<String>()
        optStringList(pObj, "emptyContextMethods")?.forEach { name ->
            val norm = InputConnectionPolicy.normalizeContextMethod(name)
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown context method in emptyContextMethods: $name")
            emptyCtx += norm
        }

        val reject = LinkedHashSet<String>()
        optStringList(pObj, "rejectMethods")?.forEach { name ->
            val norm = InputConnectionPolicy.normalizeRejectableMethod(name)
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown rejectable method in rejectMethods: $name")
            reject += norm
        }

        val allowRegex = optNonBlankString(pObj, "allowRegex")?.also { pattern ->
            runCatching { Regex(pattern) }.getOrElse { e ->
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid allowRegex: ${e.message}")
            }
        }
        val rejectRegex = optNonBlankString(pObj, "rejectRegex")?.also { pattern ->
            runCatching { Regex(pattern) }.getOrElse { e ->
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid rejectRegex: ${e.message}")
            }
        }
        val clampMax = optIntOrHex(pObj, "clampSelectionMax")?.also { v ->
            if (v < 0) throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "clampSelectionMax must be >= 0")
        }

        return InputConnectionPolicy(
            nullContextMethods = nullCtx,
            emptyContextMethods = emptyCtx,
            rejectMethods = reject,
            allowRegex = allowRegex,
            rejectRegex = rejectRegex,
            clampSelectionMax = clampMax,
        )
    }

    fun optTriggers(obj: JSONObject, key: String = "triggers"): List<HostTriggerRule>? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val arr = obj.optJSONArray(key)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key' must be a JSON array")
        val out = mutableListOf<HostTriggerRule>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i)
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key[$i]' must be a JSON object")
            val onEvent = optNonBlankString(item, "onEvent")
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key[$i].onEvent' is required")
            if (onEvent !in TelemetryEventType.ALL) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown trigger onEvent: $onEvent")
            }
            val action = optNonBlankString(item, "action")?.lowercase()
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key[$i].action' is required")
            if (action !in HostTriggerRule.ALLOWED_ACTIONS) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown trigger action: $action")
            }
            val afterCount = (optIntOrHex(item, "afterCount") ?: 1).also {
                if (it < 1) throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key[$i].afterCount' must be >= 1")
            }
            val delayMs = (optLong(item, "delayMs") ?: 0L).also {
                if (it < 0L || it > MAX_WAIT_TIMEOUT_MS) {
                    throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'$key[$i].delayMs' out of range [0, $MAX_WAIT_TIMEOUT_MS]")
                }
            }
            val repeat = optBoolean(item, "repeat") ?: false
            val id = optString(item, "id").orEmpty()
            val text = decodeOptionalText(item)
            val start = optIntOrHex(item, "start")
            val end = optIntOrHex(item, "end")
            out += HostTriggerRule(
                id = id,
                onEvent = onEvent,
                afterCount = afterCount,
                repeat = repeat,
                delayMs = delayMs,
                action = action,
                text = text,
                start = start,
                end = end,
            )
        }
        return out
    }

    fun optStringList(obj: JSONObject, key: String): List<String>? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key)
        return when (raw) {
            is JSONArray -> {
                val out = ArrayList<String>(raw.length())
                for (i in 0 until raw.length()) {
                    val elem = raw.opt(i)
                    if (elem !is String) {
                        throw ValidationException(
                            HarnessContract.ErrorCode.INVALID_ARGUMENT,
                            "Expected string at '$key[$i]'",
                        )
                    }
                    val trimmed = elem.trim()
                    if (trimmed.isNotEmpty()) out += trimmed
                }
                out
            }
            is String -> raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Invalid list for '$key'")
        }
    }

    fun decodeOptionalText(obj: JSONObject, fallbackArg: String? = null): String? {
        val b64 = optString(obj, "textB64")
        if (b64 != null) {
            return decodeBase64Utf8(b64, "textB64")
        }
        if (obj.has("text") && !obj.isNull("text")) {
            return obj.optString("text")
        }
        if (fallbackArg != null && !fallbackArg.trim().startsWith("{") && !fallbackArg.trim().startsWith("b64:", ignoreCase = true)) {
            return fallbackArg
        }
        return null
    }

    fun parsePayloadBudget(obj: JSONObject): PayloadBudget = buildValidatedPayloadBudget(
        sinceSeq = optLong(obj, "sinceSeq") ?: 0L,
        maxEvents = optIntOrHex(obj, "maxEvents") ?: TelemetryStore.DEFAULT_MAX_RETURNED_EVENTS,
        maxTextChars = optIntOrHex(obj, "maxTextChars") ?: EditorStateSnapshot.DEFAULT_MAX_TEXT_CHARS,
        includeEvents = optBoolean(obj, "includeEvents") ?: true,
    )

    internal fun buildValidatedPayloadBudget(
        sinceSeq: Long = 0L,
        maxEvents: Int = TelemetryStore.DEFAULT_MAX_RETURNED_EVENTS,
        maxTextChars: Int = EditorStateSnapshot.DEFAULT_MAX_TEXT_CHARS,
        includeEvents: Boolean = true,
    ): PayloadBudget {
        if (sinceSeq < 0L) throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "sinceSeq must be >= 0")
        if (maxEvents < 0) throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "maxEvents must be >= 0")
        if (maxTextChars < 0) throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "maxTextChars must be >= 0")
        return PayloadBudget(
            sinceSeq = sinceSeq,
            maxEvents = maxEvents.coerceAtMost(TelemetryStore.MAX_RETURNED_EVENTS),
            maxTextChars = maxTextChars.coerceAtMost(EditorStateSnapshot.MAX_ALLOWED_TEXT_CHARS),
            includeEvents = includeEvents,
        )
    }

    fun parseTimeoutMs(obj: JSONObject, defaultMs: Long = DEFAULT_WAIT_TIMEOUT_MS): Long {
        val raw = optLong(obj, "timeoutMs") ?: defaultMs
        if (raw < 0L) {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "timeoutMs must be >= 0")
        }
        return raw.coerceIn(0L, MAX_WAIT_TIMEOUT_MS)
    }

    fun parseFontSizePt(obj: JSONObject, key: String = "fontSize"): Float? =
        optFiniteFloat(
            obj = obj,
            key = key,
            min = ThemeStyleProfile.MIN_FONT_SIZE_PT,
            max = ThemeStyleProfile.MAX_FONT_SIZE_PT,
        )

    fun parseFlexibleInt(raw: String?): Int? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        return runCatching {
            when {
                trimmed.startsWith("0x", ignoreCase = true) -> {
                    val hexDigits = trimmed.substring(2)
                    if (hexDigits.isEmpty() || hexDigits.length > 8 || !hexDigits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                        return null
                    }
                    java.lang.Long.parseLong(hexDigits, 16).toInt()
                }
                trimmed.startsWith("#") -> {
                    val hexDigits = trimmed.substring(1)
                    if (hexDigits.isEmpty() || hexDigits.length > 8 || !hexDigits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                        return null
                    }
                    java.lang.Long.parseLong(hexDigits, 16).toInt()
                }
                else -> trimmed.toInt()
            }
        }.getOrNull()
    }
}
