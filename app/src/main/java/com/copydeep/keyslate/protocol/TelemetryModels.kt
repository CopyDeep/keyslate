package com.copydeep.keyslate.protocol

import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Surrogate-pair-safe UTF-16 truncation preventing unpaired high surrogates in JSON / previews.
 */
object TextTruncation {
    fun truncateUtf16Safe(text: String, maxChars: Int): String {
        val safeMax = maxChars.coerceAtLeast(0)
        if (safeMax == 0) return ""
        if (text.length <= safeMax) return text
        val cut = if (Character.isHighSurrogate(text[safeMax - 1]) &&
            Character.isLowSurrogate(text[safeMax])
        ) {
            safeMax - 1
        } else {
            safeMax
        }
        return text.substring(0, cut)
    }
}

/**
 * Canonical enumeration of telemetry events captured from the Android IME protocol.
 */
object TelemetryEventType {
    const val INPUT_CONNECTION_CREATED = "input_connection_created"
    const val COMMIT_TEXT = "commit_text"
    const val COMMIT_NEWLINE = "commit_newline"
    const val SET_COMPOSING = "set_composing"
    const val SET_COMPOSING_REGION = "set_composing_region"
    const val FINISH_COMPOSING = "finish_composing"
    const val DELETE_SURROUNDING = "delete_surrounding"
    const val REPLACE_TEXT = "replace_text"
    const val COMMIT_CORRECTION = "commit_correction"
    const val COMMIT_CONTENT = "commit_content"
    const val SET_SELECTION = "set_selection"
    const val BATCH_EDIT = "batch_edit"
    const val EDITOR_ACTION = "editor_action"
    const val KEY_EVENT = "key_event"
    const val REQUEST_CURSOR_UPDATES = "request_cursor_updates"
    const val CONTEXT_MENU_ACTION = "context_menu_action"
    const val PRIVATE_COMMAND = "private_command"
    const val TEXT_CHANGED = "text_changed"
    const val SELECTION_CHANGED = "selection_changed"
    const val RESTART_INPUT = "restart_input"
    const val QUIRK_TRIGGERED = "quirk_triggered"
    const val TRIGGER_FIRED = "trigger_fired"
    const val CLEARED = "cleared"

    val ALL: List<String> = listOf(
        INPUT_CONNECTION_CREATED,
        COMMIT_TEXT,
        COMMIT_NEWLINE,
        SET_COMPOSING,
        SET_COMPOSING_REGION,
        FINISH_COMPOSING,
        DELETE_SURROUNDING,
        REPLACE_TEXT,
        COMMIT_CORRECTION,
        COMMIT_CONTENT,
        SET_SELECTION,
        BATCH_EDIT,
        EDITOR_ACTION,
        KEY_EVENT,
        REQUEST_CURSOR_UPDATES,
        CONTEXT_MENU_ACTION,
        PRIVATE_COMMAND,
        TEXT_CHANGED,
        SELECTION_CHANGED,
        RESTART_INPUT,
        QUIRK_TRIGGERED,
        TRIGGER_FIRED,
        CLEARED,
    )

    fun formatKeyEventDetail(event: KeyEvent): String {
        val actionName = when (event.action) {
            KeyEvent.ACTION_DOWN -> "DOWN"
            KeyEvent.ACTION_UP -> "UP"
            else -> event.action.toString()
        }
        val keyName = KeyEvent.keyCodeToString(event.keyCode)
        return "$keyName $actionName flags=0x${Integer.toHexString(event.flags)}"
    }

    fun formatActionDetail(actionId: Int): String =
        "actionId=$actionId (${EditorInfoCodec.shortActionTag(actionId)})"
}

/**
 * Exact snapshot of the `EditorInfo` delivered to Android's InputMethodManager
 * inside `onCreateInputConnection`.
 */
data class ActualEditorInfoSnapshot(
    val inputType: Int,
    val imeOptions: Int,
    val actionLabel: String?,
    val actionId: Int,
    val privateImeOptions: String?,
    val initialSelStart: Int,
    val initialSelEnd: Int,
    val createdAtMs: Long,
    val fieldId: Int = 0,
    val fieldName: String? = null,
    val hintText: String? = null,
    val packageName: String? = null,
    val initialCapsMode: Int = 0,
    val contentMimeTypes: List<String> = emptyList(),
) {
    val inputTypeHex: String get() = EditorInfoCodec.formatHex(inputType)
    val imeOptionsHex: String get() = EditorInfoCodec.formatHex(imeOptions)
    val fieldIdHex: String get() = EditorInfoCodec.formatHex(fieldId)

    fun toJson(): JSONObject = JSONObject().apply {
        put("inputType", inputType)
        put("inputTypeHex", inputTypeHex)
        put("imeOptions", imeOptions)
        put("imeOptionsHex", imeOptionsHex)
        put("actionLabel", actionLabel ?: JSONObject.NULL)
        put("actionId", actionId)
        put("privateImeOptions", privateImeOptions ?: JSONObject.NULL)
        put("initialSelStart", initialSelStart)
        put("initialSelEnd", initialSelEnd)
        put("createdAtMs", createdAtMs)
        put("fieldId", fieldId)
        put("fieldIdHex", fieldIdHex)
        put("fieldName", fieldName ?: JSONObject.NULL)
        put("hintText", hintText ?: JSONObject.NULL)
        put("packageName", packageName ?: JSONObject.NULL)
        put("initialCapsMode", initialCapsMode)
        put("contentMimeTypes", JSONArray(contentMimeTypes))
    }
}

/**
 * Comprehensive objective counters for `InputConnection` & Editable callbacks.
 */
data class InputConnectionMetricsSnapshot(
    val getTextBeforeCursorCount: Int = 0,
    val getTextAfterCursorCount: Int = 0,
    val getSelectedTextCount: Int = 0,
    val getSurroundingTextCount: Int = 0,
    val getExtractedTextCount: Int = 0,
    val setSelectionCount: Int = 0,
    val batchEditCount: Int = 0,
    val commitTextCount: Int = 0,
    val setComposingCount: Int = 0,
    val setComposingRegionCount: Int = 0,
    val finishComposingCount: Int = 0,
    val deleteSurroundingCount: Int = 0,
    val replaceTextCount: Int = 0,
    val commitCorrectionCount: Int = 0,
    val commitContentCount: Int = 0,
    val editorActionCount: Int = 0,
    val keyEventCount: Int = 0,
    val requestCursorUpdatesCount: Int = 0,
    val contextMenuActionCount: Int = 0,
    val privateCommandCount: Int = 0,
    val textChangedCount: Int = 0,
    val selectionChangedCount: Int = 0,
    val triggerFiredCount: Int = 0,
) {
    val contextReadCount: Int
        get() = getTextBeforeCursorCount +
            getTextAfterCursorCount +
            getSelectedTextCount +
            getSurroundingTextCount +
            getExtractedTextCount

    val hasAny: Boolean
        get() = contextReadCount > 0 ||
            setSelectionCount > 0 ||
            batchEditCount > 0 ||
            commitTextCount > 0 ||
            setComposingCount > 0 ||
            setComposingRegionCount > 0 ||
            finishComposingCount > 0 ||
            deleteSurroundingCount > 0 ||
            replaceTextCount > 0 ||
            commitCorrectionCount > 0 ||
            commitContentCount > 0 ||
            editorActionCount > 0 ||
            keyEventCount > 0 ||
            requestCursorUpdatesCount > 0 ||
            contextMenuActionCount > 0 ||
            privateCommandCount > 0 ||
            textChangedCount > 0 ||
            selectionChangedCount > 0 ||
            triggerFiredCount > 0

    fun toJson(): JSONObject = JSONObject().apply {
        put("contextReadCount", contextReadCount)
        put("getTextBeforeCursorCount", getTextBeforeCursorCount)
        put("getTextAfterCursorCount", getTextAfterCursorCount)
        put("getSelectedTextCount", getSelectedTextCount)
        put("getSurroundingTextCount", getSurroundingTextCount)
        put("getExtractedTextCount", getExtractedTextCount)
        put("setSelectionCount", setSelectionCount)
        put("batchEditCount", batchEditCount)
        put("commitTextCount", commitTextCount)
        put("setComposingCount", setComposingCount)
        put("setComposingRegionCount", setComposingRegionCount)
        put("finishComposingCount", finishComposingCount)
        put("deleteSurroundingCount", deleteSurroundingCount)
        put("replaceTextCount", replaceTextCount)
        put("commitCorrectionCount", commitCorrectionCount)
        put("commitContentCount", commitContentCount)
        put("editorActionCount", editorActionCount)
        put("keyEventCount", keyEventCount)
        put("requestCursorUpdatesCount", requestCursorUpdatesCount)
        put("contextMenuActionCount", contextMenuActionCount)
        put("privateCommandCount", privateCommandCount)
        put("textChangedCount", textChangedCount)
        put("selectionChangedCount", selectionChangedCount)
        put("triggerFiredCount", triggerFiredCount)
    }
}

data class ImeEventRecord(
    val seq: Long,
    val timestampMs: Long,
    val type: String,
    val detail: String,
    val intArg: Int = 0,
    val intArg2: Int = 0,
    val textArg: String? = null,
    val textArgOriginalLength: Int = textArg?.length ?: 0,
) {
    fun toJson(maxTextArgChars: Int = DEFAULT_MAX_EVENT_TEXT_CHARS): JSONObject = JSONObject().apply {
        val safeMax = maxTextArgChars.coerceAtLeast(0)
        val emittedDetail = if (detail.length > MAX_DETAIL_CHARS) {
            TextTruncation.truncateUtf16Safe(detail, MAX_DETAIL_CHARS) + "…"
        } else {
            detail
        }
        put("seq", seq)
        put("timestampMs", timestampMs)
        put("type", type)
        put("detail", emittedDetail)
        put("intArg", intArg)
        put("intArg2", intArg2)
        if (textArg == null) {
            put("textArg", JSONObject.NULL)
        } else {
            val origLen = textArgOriginalLength.coerceAtLeast(textArg.length)
            if (origLen > safeMax) {
                put("textArg", TextTruncation.truncateUtf16Safe(textArg, safeMax))
                put("textArgTruncated", true)
                put("textArgLength", origLen)
            } else {
                put("textArg", textArg)
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_EVENT_TEXT_CHARS = 256
        const val MAX_STORED_EVENT_TEXT_CHARS = 512
        const val MAX_DETAIL_CHARS = 512
    }
}

/**
 * Atomic, immutable snapshot of an editor's protocol state and telemetry.
 */
data class EditorStateSnapshot(
    val fieldId: String,
    val fieldTitle: String,
    val specLabel: String,
    val quirks: Set<EditorQuirk>,
    val icPolicy: InputConnectionPolicy = InputConnectionPolicy.NONE,
    val activeTriggerCount: Int = 0,
    val slot: String? = null,
    val viewId: Int = 0,
    val callerNote: String?,
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
    val composingStart: Int,
    val composingEnd: Int,
    val composingText: String,
    val isFocused: Boolean,
    val isCursorVisible: Boolean,
    val inputConnectionCount: Int,
    val actualEditorInfo: ActualEditorInfoSnapshot?,
    val decodedEditorInfo: DecodedEditorInfo,
    val metrics: InputConnectionMetricsSnapshot,
    val latestSeq: Long,
    val totalBufferedEvents: Int,
    val events: List<ImeEventRecord>,
    val eventsTruncated: Boolean = false,
) {
    val textLength: Int get() = text.length
    val isEmpty: Boolean get() = text.isEmpty()
    val hasComposing: Boolean get() = composingStart >= 0 && composingEnd >= composingStart
    val lastEvent: ImeEventRecord? get() = events.lastOrNull()

    fun effectiveInputTypeHex(notConnectedLabel: String = "No IC"): String =
        actualEditorInfo?.inputTypeHex ?: notConnectedLabel
    fun effectiveImeOptionsHex(notConnectedLabel: String = "No IC"): String =
        actualEditorInfo?.imeOptionsHex ?: notConnectedLabel

    /**
     * Serializes the editor state with bounded text & event budgets to prevent Android
     * Binder `TransactionTooLargeException` on large paste payloads.
     */
    fun toJson(
        maxTextChars: Int = DEFAULT_MAX_TEXT_CHARS,
        includeEvents: Boolean = true,
        maxEventTextChars: Int = ImeEventRecord.DEFAULT_MAX_EVENT_TEXT_CHARS,
    ): JSONObject {
        val safeMaxText = maxTextChars.coerceAtLeast(0)
        val textTruncated = text.length > safeMaxText
        val emittedText = if (textTruncated) TextTruncation.truncateUtf16Safe(text, safeMaxText) else text
        val composingTruncated = composingText.length > safeMaxText
        val emittedComposing = if (composingTruncated) TextTruncation.truncateUtf16Safe(composingText, safeMaxText) else composingText

        return JSONObject().apply {
            put("fieldId", fieldId)
            put("fieldTitle", fieldTitle)
            put("specLabel", specLabel)
            put("quirks", JSONArray(quirks.map { it.key }))
            put("icPolicy", if (icPolicy.isEmpty) JSONObject.NULL else icPolicy.toJson())
            put("activeTriggerCount", activeTriggerCount)
            put("slot", slot ?: JSONObject.NULL)
            put("viewId", viewId)
            put("viewIdHex", EditorInfoCodec.formatHex(viewId))
            put("callerNote", callerNote ?: JSONObject.NULL)
            put("text", emittedText)
            put("textLength", textLength)
            put("textTruncated", textTruncated)
            put("textSha256", sha256Hex(text))
            put("isEmpty", isEmpty)
            put("selectionStart", selectionStart)
            put("selectionEnd", selectionEnd)
            put("composingStart", composingStart)
            put("composingEnd", composingEnd)
            put("composingText", emittedComposing)
            if (composingTruncated) {
                put("composingTextTruncated", true)
            }
            put("hasComposing", hasComposing)
            put("isFocused", isFocused)
            put("isCursorVisible", isCursorVisible)
            put("inputConnectionCount", inputConnectionCount)
            put("actualEditorInfo", actualEditorInfo?.toJson() ?: JSONObject.NULL)
            put("decodedEditorInfo", decodedEditorInfo.toJson())
            put("metrics", metrics.toJson())
            put("latestSeq", latestSeq)
            put("totalBufferedEvents", totalBufferedEvents)
            put("eventsTruncated", eventsTruncated)
            if (includeEvents) {
                val arr = JSONArray()
                events.forEach { arr.put(it.toJson(maxEventTextChars)) }
                put("events", arr)
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_TEXT_CHARS = 4096
        const val MAX_ALLOWED_TEXT_CHARS = 65_536

        fun sha256Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
            val chars = CharArray(digest.size * 2)
            val hex = "0123456789abcdef"
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                chars[i * 2] = hex[v ushr 4]
                chars[i * 2 + 1] = hex[v and 0x0F]
            }
            return String(chars)
        }
    }
}
