package com.copydeep.keyslate.automation

import android.net.Uri
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.EditorStateSnapshot
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.InputCategory
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.session.StageId
import org.json.JSONArray
import org.json.JSONObject

/**
 * Clean IME-agnostic IPC contract for cross-process `androidTest`,
 * ADB/Python automation, and AI Agent testing.
 */
object HarnessContract {
    const val AUTHORITY = "com.copydeep.keyslate.test"
    const val PROTOCOL_VERSION = "1.0"

    val CONTENT_URI: Uri
        get() = Uri.parse("content://$AUTHORITY")

    // Canonical RPC methods
    const val METHOD_DESCRIBE = "describe"
    const val METHOD_PING = "ping"
    const val METHOD_LIST_FIELDS = "list_fields"
    const val METHOD_MANAGE_GROUPS = "manage_groups"
    const val METHOD_GET_STATE = "get_state"
    const val METHOD_WAIT_FOR = "wait_for"
    const val METHOD_PREPARE_CASE = "prepare_case"
    const val METHOD_EDIT_ACTION = "edit_action"
    const val METHOD_HOST_ACTION = "host_action"
    const val METHOD_UI_ACTION = "ui_action"
    const val METHOD_SET_APPEARANCE = "set_appearance"
    const val METHOD_SET_CLIPBOARD = "set_clipboard"
    const val METHOD_RESET_SESSION = "reset_session"
    const val METHOD_BATCH = "batch"
    const val METHOD_SESSION_BRIDGE = "session_bridge"

    // Request envelope / Launch Intent extras
    const val EXTRA_PAYLOAD = "payload"
    const val EXTRA_PAYLOAD_B64 = "payloadB64"
    const val EXTRA_STAGE = "stage"
    const val EXTRA_FIELD_ID = "fieldId"
    const val EXTRA_FOCUS = "focus"
    const val EXTRA_SHOW_IME = "showIme"
    const val EXTRA_TEXT = "text"
    const val EXTRA_RESET_SESSION = "resetSession"

    // Minimal Bundle response headers (full structured payload lives in KEY_JSON / optional KEY_JSON_B64)
    const val KEY_OK = "ok"
    const val KEY_PROTOCOL_VERSION = "protocolVersion"
    const val KEY_ERROR_CODE = "errorCode"
    const val KEY_ERROR_MESSAGE = "errorMessage"
    const val KEY_SEQ = "seq"
    const val KEY_JSON = "json"
    const val KEY_JSON_B64 = "jsonB64"

    enum class ErrorCode(val code: String) {
        OK("OK"),
        UNKNOWN_METHOD("UNKNOWN_METHOD"),
        INVALID_JSON("INVALID_JSON"),
        INVALID_ARGUMENT("INVALID_ARGUMENT"),
        FIELD_NOT_FOUND("FIELD_NOT_FOUND"),
        HOST_NOT_ATTACHED("HOST_NOT_ATTACHED"),
        HOST_RECREATING("HOST_RECREATING"),
        MAIN_THREAD_TIMEOUT("MAIN_THREAD_TIMEOUT"),
        CLIPBOARD_ERROR("CLIPBOARD_ERROR"),
        PERMISSION_DENIED("PERMISSION_DENIED"),
        INTERNAL_ERROR("INTERNAL_ERROR"),
    }

    /**
     * Self-describing protocol schema so AI Agents and automation clients can discover
     * capabilities, parameter names, quirks, stages, and event enums directly at runtime.
     */
    fun buildDescribeJson(
        versionName: String,
        versionCode: Long,
        language: ResolvedLanguage = ResolvedLanguage.ZH_CN,
    ): JSONObject = JSONObject().apply {
        put("ok", true)
        put("protocolVersion", PROTOCOL_VERSION)
        put("appVersionName", versionName)
        put("appVersionCode", versionCode)
        put("authority", AUTHORITY)
        put("resolvedLanguage", language.key)
        put(
            "limits",
            JSONObject().apply {
                put("defaultMaxTextChars", EditorStateSnapshot.DEFAULT_MAX_TEXT_CHARS)
                put("maxAllowedTextChars", EditorStateSnapshot.MAX_ALLOWED_TEXT_CHARS)
                put("defaultMaxEvents", TelemetryStore.DEFAULT_MAX_RETURNED_EVENTS)
                put("maxAllowedEvents", TelemetryStore.MAX_RETURNED_EVENTS)
                put("eventRingCapacity", TelemetryStore.DEFAULT_CAPACITY)
                put("defaultWaitTimeoutMs", ParamValidator.DEFAULT_WAIT_TIMEOUT_MS)
                put("maxWaitTimeoutMs", ParamValidator.MAX_WAIT_TIMEOUT_MS)
                put("maxBatchSteps", HarnessRouter.MAX_BATCH_STEPS)
                put("defaultBridgeIdleTimeoutMs", FastSessionBridge.DEFAULT_IDLE_TIMEOUT_MS)
            },
        )
        put("stages", JSONArray(StageId.entries.map { it.key }))
        put("categories", JSONArray(InputCategory.entries.map { it.key }))
        put("cursorShapes", JSONArray(CursorShape.entries.map { it.key }))
        put("canvasPatterns", JSONArray(CanvasPattern.entries.map { it.key }))
        put("languages", JSONArray(AppLanguage.entries.map { it.key }))
        put("quirks", JSONArray().apply { EditorQuirk.entries.forEach { put(it.toJson(language)) } })
        put(
            "icPolicy",
            JSONObject().apply {
                put("contextMethods", JSONArray(InputConnectionPolicy.CONTEXT_METHODS.toList()))
                put("rejectableMethods", JSONArray(InputConnectionPolicy.REJECTABLE_METHODS.toList()))
            },
        )
        put("triggerActions", JSONArray(HostTriggerRule.ALLOWED_ACTIONS.toList()))
        put("eventTypes", JSONArray(TelemetryEventType.ALL))
        put("errorCodes", JSONArray(ErrorCode.entries.map { it.code }))
        put(
            "transport",
            JSONObject().apply {
                put("payloadB64", "Optional UTF-8 Base64 JSON request extra (or arg prefixed with 'b64:') avoiding shell quoting.")
                put("responseEncoding", "Pass 'base64' to return pure Base64 'jsonB64' in the response Bundle (omitting duplicate plaintext 'json' to minimize Binder payload).")
                put("fastBridge", "Call session_bridge(action='start') then forward LocalServerSocket via 'adb forward tcp:0 localabstract:<socketName>' for low-latency persistent JSON-line RPC.")
            },
        )
        put(
            "methods",
            JSONObject().apply {
                put(METHOD_DESCRIBE, "Returns protocol schema, methods, quirks, icPolicy, triggers, event types, transport options, and payload limits.")
                put(METHOD_PING, "Returns version, host lifecycle state (ATTACHED/RECREATING/DETACHED), active stage, recreateCount, and device metrics.")
                put(METHOD_LIST_FIELDS, "Lists catalog specs. Params: scope (all|core), category, group (custom group id/name or category), quirk.")
                put(METHOD_MANAGE_GROUPS, "Lists and manages built-in categories & user custom field groups. Params: action (list|create|update|rename|delete), groupId, name, fieldIds[].")
                put(METHOD_GET_STATE, "Atomic snapshot of host (including full UI chrome state), geometry, appearance (with palettes), editor state, metrics, and incremental events. Params: fieldId, slot (primary|secondary), sinceSeq, maxEvents, maxTextChars, includeEvents.")
                put(METHOD_WAIT_FOR, "Event-driven synchronous wait on Binder thread. Params: fieldId, slot, sinceSeq, eventTypes[], textEquals, textContains, composingEmpty, imeVisible, focused, minInputConnectionCount, minRecreateCount, hostReady, expectedStage, timeoutMs, maxEvents, maxTextChars.")
                put(METHOD_PREPARE_CASE, "Atomic test-case setup: stage, slot (primary|secondary), dualSlot, secondary{}, fieldId OR custom editorInfo, quirks[], icPolicy{}, triggers[], note, appearance{}, clipboard{text|textB64,sensitive,clear}, text|textB64, selectionStart, selectionEnd, useSample, clear, resetEvents, focus, showIme, waitForInputConnection, timeoutMs.")
                put(METHOD_EDIT_ACTION, "Editor mutation: action (set_text|insert_text|delete_range|clear|set_selection|reset_events|focus|unfocus), fieldId, slot, scope (active|all), text|textB64, offset, start, end, selectionStart, selectionEnd, resetEvents, keepFocus, restartIme, showIme.")
                put(METHOD_HOST_ACTION, "Host-side test triggers: action (toggle_password|restart_input|fill_sample|select_all|replace_text|cancel_composing|finish_composing|clear_clipboard|recreate|set_orientation|close_rotation|reset_demo_field|launch_stage|set_bench_filter), fieldId, slot, visible, stage, category, orientation, waitForReady, text|textB64, start, end.")
                put(METHOD_UI_ACTION, "Full App UI control: action (open_deck|close_deck|deck_tab|expand_color_row|bench_step|bench_fill_samples|bench_inspector|bench_picker|open_tools|dismiss_modals|back|set_system_night_mode), tab, row, direction, index, expanded, open, groupId, dark, showIme, timeoutMs.")
                put(METHOD_SET_APPEARANCE, "Session-scoped or persisted appearance, language & palette control: targetMode (current|light|dark), backgroundColor, backgroundPattern, textColor, fontSize, cursorShape, cursorColor, cursorVisible, centered, hideStatusBar, reclaimStatusBarSpace, twoFingerSwipeUpUnfocus, autoFocusOnLaunch, language (system|zh_cn|en), replaceSwatch{row,index,color}, textPalette[], cursorPalette[], backgroundPalette[], resetProfile, resetDemoField, clearOverrides, persist.")
                put(METHOD_SET_CLIPBOARD, "Writes, clears, or reads clipboard. Params: text|textB64, sensitive, clear, read.")
                put(METHOD_RESET_SESSION, "Idempotently resets all session overlays, dual-slot, editors, simulation overrides, telemetry, and returns to clean DEMO stage.")
                put(METHOD_BATCH, "Executes up to 128 sequential RPC steps in one call. Params: steps[{method,payload,compact}], stopOnError (default true), compact (default false).")
                put(METHOD_SESSION_BRIDGE, "Manages on-demand SO_PEERCRED + token-authenticated LocalServerSocket fast RPC bridge. Params: action (start|status|stop), idleTimeoutMs.")
            },
        )
    }
}
