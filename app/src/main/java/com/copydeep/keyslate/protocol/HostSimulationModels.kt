package com.copydeep.keyslate.protocol

import org.json.JSONArray
import org.json.JSONObject

/**
 * Fine-grained, composable per-method `InputConnection` & `InputFilter` fault/behavior policy.
 * Can be combined freely alongside named [EditorQuirk] presets.
 */
data class InputConnectionPolicy(
    val nullContextMethods: Set<String> = emptySet(),
    val emptyContextMethods: Set<String> = emptySet(),
    val rejectMethods: Set<String> = emptySet(),
    val allowRegex: String? = null,
    val rejectRegex: String? = null,
    val clampSelectionMax: Int? = null,
) {
    val isEmpty: Boolean
        get() = nullContextMethods.isEmpty() &&
            emptyContextMethods.isEmpty() &&
            rejectMethods.isEmpty() &&
            allowRegex == null &&
            rejectRegex == null &&
            clampSelectionMax == null

    fun isNullContext(method: String): Boolean = method in nullContextMethods
    fun isEmptyContext(method: String): Boolean = method in emptyContextMethods
    fun isRejected(method: String): Boolean = method in rejectMethods

    fun toJson(): JSONObject = JSONObject().apply {
        put("nullContextMethods", JSONArray(nullContextMethods.toList()))
        put("emptyContextMethods", JSONArray(emptyContextMethods.toList()))
        put("rejectMethods", JSONArray(rejectMethods.toList()))
        put("allowRegex", allowRegex ?: JSONObject.NULL)
        put("rejectRegex", rejectRegex ?: JSONObject.NULL)
        put("clampSelectionMax", clampSelectionMax ?: JSONObject.NULL)
    }

    companion object {
        val NONE = InputConnectionPolicy()

        const val METHOD_GET_TEXT_BEFORE_CURSOR = "getTextBeforeCursor"
        const val METHOD_GET_TEXT_AFTER_CURSOR = "getTextAfterCursor"
        const val METHOD_GET_SELECTED_TEXT = "getSelectedText"
        const val METHOD_GET_SURROUNDING_TEXT = "getSurroundingText"
        const val METHOD_GET_EXTRACTED_TEXT = "getExtractedText"
        const val METHOD_TAKE_SNAPSHOT = "takeSnapshot"
        const val METHOD_GET_CURSOR_CAPS_MODE = "getCursorCapsMode"

        const val METHOD_COMMIT_TEXT = "commitText"
        const val METHOD_SET_COMPOSING_TEXT = "setComposingText"
        const val METHOD_SET_COMPOSING_REGION = "setComposingRegion"
        const val METHOD_FINISH_COMPOSING_TEXT = "finishComposingText"
        const val METHOD_DELETE_SURROUNDING_TEXT = "deleteSurroundingText"
        const val METHOD_DELETE_SURROUNDING_TEXT_IN_CODE_POINTS = "deleteSurroundingTextInCodePoints"
        const val METHOD_REPLACE_TEXT = "replaceText"
        const val METHOD_SET_SELECTION = "setSelection"
        const val METHOD_PERFORM_EDITOR_ACTION = "performEditorAction"
        const val METHOD_SEND_KEY_EVENT = "sendKeyEvent"
        const val METHOD_REQUEST_CURSOR_UPDATES = "requestCursorUpdates"
        const val METHOD_COMMIT_CONTENT = "commitContent"

        val CONTEXT_METHODS: Set<String> = linkedSetOf(
            METHOD_GET_TEXT_BEFORE_CURSOR,
            METHOD_GET_TEXT_AFTER_CURSOR,
            METHOD_GET_SELECTED_TEXT,
            METHOD_GET_SURROUNDING_TEXT,
            METHOD_GET_EXTRACTED_TEXT,
            METHOD_TAKE_SNAPSHOT,
            METHOD_GET_CURSOR_CAPS_MODE,
        )

        val REJECTABLE_METHODS: Set<String> = linkedSetOf(
            METHOD_COMMIT_TEXT,
            METHOD_SET_COMPOSING_TEXT,
            METHOD_SET_COMPOSING_REGION,
            METHOD_FINISH_COMPOSING_TEXT,
            METHOD_DELETE_SURROUNDING_TEXT,
            METHOD_DELETE_SURROUNDING_TEXT_IN_CODE_POINTS,
            METHOD_REPLACE_TEXT,
            METHOD_SET_SELECTION,
            METHOD_PERFORM_EDITOR_ACTION,
            METHOD_SEND_KEY_EVENT,
            METHOD_REQUEST_CURSOR_UPDATES,
            METHOD_COMMIT_CONTENT,
        )

        private val CONTEXT_LOOKUP: Map<String, String> =
            CONTEXT_METHODS.associateBy { it.lowercase() }

        private val REJECTABLE_LOOKUP: Map<String, String> =
            REJECTABLE_METHODS.associateBy { it.lowercase() }

        fun normalizeContextMethod(raw: String): String? =
            CONTEXT_LOOKUP[raw.trim().lowercase()]

        fun normalizeRejectableMethod(raw: String): String? =
            REJECTABLE_LOOKUP[raw.trim().lowercase()]

        fun fromJson(obj: JSONObject?): InputConnectionPolicy {
            if (obj == null) return NONE
            fun readSet(key: String): Set<String> {
                val arr = obj.optJSONArray(key) ?: return emptySet()
                val out = LinkedHashSet<String>(arr.length())
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let { out += it }
                }
                return out
            }
            return InputConnectionPolicy(
                nullContextMethods = readSet("nullContextMethods"),
                emptyContextMethods = readSet("emptyContextMethods"),
                rejectMethods = readSet("rejectMethods"),
                allowRegex = obj.optString("allowRegex").takeIf { it.isNotEmpty() && !obj.isNull("allowRegex") },
                rejectRegex = obj.optString("rejectRegex").takeIf { it.isNotEmpty() && !obj.isNull("rejectRegex") },
                clampSelectionMax = if (obj.has("clampSelectionMax") && !obj.isNull("clampSelectionMax")) {
                    obj.optInt("clampSelectionMax")
                } else {
                    null
                },
            )
        }
    }
}

/**
 * Event-driven host-side interference trigger rule for deterministic reproduction of
 * mid-typing host mutations, composing cancellations, and focus races.
 */
data class HostTriggerRule(
    val id: String = "",
    val onEvent: String,
    val afterCount: Int = 1,
    val repeat: Boolean = false,
    val delayMs: Long = 0L,
    val action: String,
    val text: String? = null,
    val start: Int? = null,
    val end: Int? = null,
) {
    fun toStateJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("onEvent", onEvent)
        put("afterCount", afterCount)
        put("repeat", repeat)
        put("delayMs", delayMs)
        put("action", action)
        put("text", text ?: JSONObject.NULL)
        put("start", start ?: JSONObject.NULL)
        put("end", end ?: JSONObject.NULL)
    }

    companion object {
        fun listToJsonString(rules: List<HostTriggerRule>): String {
            val arr = JSONArray()
            rules.forEach { arr.put(it.toStateJson()) }
            return arr.toString()
        }

        fun listFromJsonString(raw: String?): List<HostTriggerRule> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val out = ArrayList<HostTriggerRule>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val onEvent = obj.optString("onEvent").takeIf { it.isNotBlank() } ?: continue
                    val action = obj.optString("action").takeIf { it.isNotBlank() } ?: continue
                    out += HostTriggerRule(
                        id = obj.optString("id"),
                        onEvent = onEvent,
                        afterCount = obj.optInt("afterCount", 1).coerceAtLeast(1),
                        repeat = obj.optBoolean("repeat", false),
                        delayMs = obj.optLong("delayMs", 0L).coerceAtLeast(0L),
                        action = action,
                        text = if (obj.has("text") && !obj.isNull("text")) obj.optString("text") else null,
                        start = if (obj.has("start") && !obj.isNull("start")) obj.optInt("start") else null,
                        end = if (obj.has("end") && !obj.isNull("end")) obj.optInt("end") else null,
                    )
                }
                out
            }.getOrDefault(emptyList())
        }

        const val ACTION_CANCEL_COMPOSING = "cancel_composing"
        const val ACTION_FINISH_COMPOSING = "finish_composing"
        const val ACTION_CLEAR = "clear"
        const val ACTION_CLEAR_AND_RESTART = "clear_and_restart"
        const val ACTION_REPLACE_TEXT = "replace_text"
        const val ACTION_INSERT_TEXT = "insert_text"
        const val ACTION_DELETE_RANGE = "delete_range"
        const val ACTION_SET_SELECTION = "set_selection"
        const val ACTION_RESTART_INPUT = "restart_input"
        const val ACTION_TOGGLE_PASSWORD = "toggle_password"
        const val ACTION_UNFOCUS = "unfocus"
        const val ACTION_FOCUS_OTHER_SLOT = "focus_other_slot"

        val ALLOWED_ACTIONS: Set<String> = linkedSetOf(
            ACTION_CANCEL_COMPOSING,
            ACTION_FINISH_COMPOSING,
            ACTION_CLEAR,
            ACTION_CLEAR_AND_RESTART,
            ACTION_REPLACE_TEXT,
            ACTION_INSERT_TEXT,
            ACTION_DELETE_RANGE,
            ACTION_SET_SELECTION,
            ACTION_RESTART_INPUT,
            ACTION_TOGGLE_PASSWORD,
            ACTION_UNFOCUS,
            ACTION_FOCUS_OTHER_SLOT,
        )
    }
}
