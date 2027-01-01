package com.copydeep.keyslate.automation

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.session.StageId
import org.json.JSONObject

data class WaitConditionSpec(
    val fieldId: String? = null,
    val slot: String? = null,
    val sinceSeq: Long = 0L,
    val eventTypes: Set<String> = emptySet(),
    val textEquals: String? = null,
    val textContains: String? = null,
    val composingEmpty: Boolean? = null,
    val imeVisible: Boolean? = null,
    val focused: Boolean? = null,
    val minInputConnectionCount: Int? = null,
    val minRecreateCount: Int? = null,
    val hostReady: Boolean? = null,
    val expectedStage: StageId? = null,
    val excludedStage: StageId? = null,
    val timeoutMs: Long = ParamValidator.DEFAULT_WAIT_TIMEOUT_MS,
    val budget: PayloadBudget = PayloadBudget(),
)

data class WaitFastCheck(
    val matched: Boolean,
    val telemetryStore: TelemetryStore?,
)

data class WaitPollCapture(
    val matched: Boolean,
    val envelope: HostStateEnvelope?,
    val telemetryStore: TelemetryStore?,
)

internal fun evaluateWaitFastOnEditor(
    hostStage: StageId,
    recreateCount: Int,
    imeVisible: Boolean,
    editor: com.copydeep.keyslate.editor.ProtocolEditText,
    spec: WaitConditionSpec,
): Boolean {
    if (spec.hostReady == false) return false
    if (spec.expectedStage != null && hostStage != spec.expectedStage) return false
    if (spec.excludedStage != null && hostStage == spec.excludedStage) return false
    if (spec.minRecreateCount != null && recreateCount < spec.minRecreateCount) return false
    if (spec.imeVisible != null && imeVisible != spec.imeVisible) return false
    if (spec.focused != null && editor.isFocused != spec.focused) return false
    if (spec.minInputConnectionCount != null && editor.inputConnectionCount < spec.minInputConnectionCount) return false
    if (spec.textEquals != null || spec.textContains != null) {
        val currentText = editor.text?.toString().orEmpty()
        if (spec.textEquals != null && currentText != spec.textEquals) return false
        if (spec.textContains != null && !currentText.contains(spec.textContains)) return false
    }
    if (spec.composingEmpty != null) {
        val editable = editor.text
        val compStart = if (editable != null) android.view.inputmethod.BaseInputConnection.getComposingSpanStart(editable) else -1
        val compEnd = if (editable != null) android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(editable) else -1
        val isEmptyComp = !(compStart >= 0 && compEnd >= compStart)
        if (isEmptyComp != spec.composingEmpty) return false
    }
    if (spec.eventTypes.isNotEmpty()) {
        if (!editor.telemetry.hasEventMatching(spec.sinceSeq, spec.eventTypes)) return false
    } else if (spec.sinceSeq > 0L &&
        spec.textEquals == null &&
        spec.textContains == null &&
        spec.composingEmpty == null &&
        spec.imeVisible == null &&
        spec.focused == null &&
        spec.minInputConnectionCount == null &&
        spec.minRecreateCount == null &&
        spec.expectedStage == null &&
        spec.excludedStage == null &&
        spec.hostReady == null
    ) {
        if (editor.telemetry.latestSeq() <= spec.sinceSeq) return false
    }
    return true
}

data class WaitOutcome(
    val matched: Boolean,
    val waitedMs: Long,
    val envelope: HostStateEnvelope?,
    val hostState: HostLifecycleState,
)

/**
 * Event-driven synchronous wait engine running strictly on Binder worker threads.
 * Subscribes to [HostRegistry] and the active editor's [TelemetryStore] to wake up
 * immediately on protocol events without blocking the main thread or spinning CPU.
 */
object WaitConditionEngine {
    private const val FALLBACK_WAKEUP_MS = 120L

    private fun isRunningOnMainThread(): Boolean = runCatching {
        val my = Looper.myLooper()
        my != null && my == Looper.getMainLooper()
    }.getOrDefault(false)

    fun awaitCondition(
        context: Context,
        spec: WaitConditionSpec,
        runOnMain: (block: () -> WaitPollCapture) -> WaitPollCapture?,
    ): WaitOutcome {
        if (isRunningOnMainThread()) {
            throw ValidationException(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "Blocking wait_for cannot be invoked from the Android main thread",
            )
        }
        val startUptime = SystemClock.uptimeMillis()
        val deadline = startUptime + spec.timeoutMs

        val signal = Object()
        var signalEpoch = 0L
        val wake: () -> Unit = {
            synchronized(signal) {
                signalEpoch++
                signal.notifyAll()
            }
        }

        val hostListener = HostRegistry.StateListener { wake() }
        val telemetryListener = TelemetryStore.Listener { wake() }
        var subscribedStore: TelemetryStore? = null

        fun syncTelemetrySubscription(targetStore: TelemetryStore?) {
            if (targetStore !== subscribedStore) {
                subscribedStore?.removeListener(telemetryListener)
                subscribedStore = targetStore
                subscribedStore?.addListener(telemetryListener)
            }
        }

        HostRegistry.addListener(hostListener)
        try {
            var lastEnvelope: HostStateEnvelope? = null
            var lastHostState = HostLifecycleState.DETACHED

            while (true) {
                val epochBeforeCheck = synchronized(signal) { signalEpoch }
                val resolved = HostRegistry.resolveActiveHost()
                lastHostState = resolved.state

                if (resolved.state == HostLifecycleState.ATTACHED && resolved.host != null) {
                    val capture = runOnMain {
                        val fast = resolved.host.evaluateWaitFast(spec)
                        if (fast != null && !fast.matched) {
                            WaitPollCapture(matched = false, envelope = null, telemetryStore = fast.telemetryStore)
                        } else {
                            val env = resolved.host.captureStateEnvelope(
                                context = context,
                                fieldId = spec.fieldId,
                                budget = spec.budget.copy(sinceSeq = spec.sinceSeq),
                                slot = spec.slot,
                            )
                            val store = fast?.telemetryStore ?: resolved.host.activeTelemetryStore(spec.fieldId, spec.slot)
                            val fullBufferEventMatch = if (spec.eventTypes.isNotEmpty()) {
                                store?.hasEventMatching(spec.sinceSeq, spec.eventTypes)
                                    ?: env.editor.events.any { it.seq > spec.sinceSeq && it.type in spec.eventTypes }
                            } else {
                                true
                            }
                            val isMatched = matches(env, spec, precheckedEventTypes = fullBufferEventMatch)
                            WaitPollCapture(matched = isMatched, envelope = env, telemetryStore = store)
                        }
                    }
                    syncTelemetrySubscription(capture?.telemetryStore)
                    if (capture?.envelope != null) {
                        lastEnvelope = capture.envelope
                    }
                    if (capture != null && capture.matched && capture.envelope != null) {
                        val elapsed = (SystemClock.uptimeMillis() - startUptime).coerceAtLeast(0L)
                        return WaitOutcome(
                            matched = true,
                            waitedMs = elapsed,
                            envelope = capture.envelope,
                            hostState = resolved.state,
                        )
                    }
                } else {
                    syncTelemetrySubscription(null)
                    if (spec.hostReady == false && resolved.state == HostLifecycleState.DETACHED) {
                        val elapsed = (SystemClock.uptimeMillis() - startUptime).coerceAtLeast(0L)
                        return WaitOutcome(true, elapsed, null, resolved.state)
                    }
                }

                val remaining = deadline - SystemClock.uptimeMillis()
                if (remaining <= 0L) {
                    if (lastEnvelope == null && resolved.state == HostLifecycleState.ATTACHED && resolved.host != null) {
                        lastEnvelope = runOnMain {
                            val env = resolved.host.captureStateEnvelope(
                                context = context,
                                fieldId = spec.fieldId,
                                budget = spec.budget.copy(sinceSeq = spec.sinceSeq),
                                slot = spec.slot,
                            )
                            WaitPollCapture(matched = false, envelope = env, telemetryStore = null)
                        }?.envelope
                    }
                    val elapsed = (SystemClock.uptimeMillis() - startUptime).coerceAtLeast(0L)
                    return WaitOutcome(
                        matched = false,
                        waitedMs = elapsed,
                        envelope = lastEnvelope,
                        hostState = lastHostState,
                    )
                }

                val waitSlice = remaining.coerceAtMost(FALLBACK_WAKEUP_MS)
                synchronized(signal) {
                    if (signalEpoch == epochBeforeCheck) {
                        try {
                            signal.wait(waitSlice)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            val elapsed = (SystemClock.uptimeMillis() - startUptime).coerceAtLeast(0L)
                            return WaitOutcome(false, elapsed, lastEnvelope, lastHostState)
                        }
                    }
                }
            }
        } finally {
            subscribedStore?.removeListener(telemetryListener)
            HostRegistry.removeListener(hostListener)
        }
    }

    internal fun matches(
        envelope: HostStateEnvelope,
        spec: WaitConditionSpec,
        precheckedEventTypes: Boolean? = null,
    ): Boolean {
        if (spec.hostReady == true && envelope.hostState != HostLifecycleState.ATTACHED) return false
        if (spec.hostReady == false && envelope.hostState != HostLifecycleState.DETACHED) return false
        if (spec.expectedStage != null && envelope.activeStage != spec.expectedStage) return false
        if (spec.excludedStage != null && envelope.activeStage == spec.excludedStage) return false
        if (spec.minRecreateCount != null && envelope.recreateCount < spec.minRecreateCount) return false
        if (spec.imeVisible != null && envelope.geometry.imeVisible != spec.imeVisible) return false

        val ed = envelope.editor
        if (spec.focused != null && ed.isFocused != spec.focused) return false
        if (spec.minInputConnectionCount != null && ed.inputConnectionCount < spec.minInputConnectionCount) return false
        if (spec.textEquals != null && ed.text != spec.textEquals) return false
        if (spec.textContains != null && !ed.text.contains(spec.textContains)) return false
        if (spec.composingEmpty != null) {
            val isEmptyComp = !ed.hasComposing
            if (isEmptyComp != spec.composingEmpty) return false
        }
        if (spec.eventTypes.isNotEmpty()) {
            val hasMatch = precheckedEventTypes
                ?: ed.events.any { it.seq > spec.sinceSeq && it.type in spec.eventTypes }
            if (!hasMatch) return false
        } else if (spec.sinceSeq > 0L &&
            spec.textEquals == null &&
            spec.textContains == null &&
            spec.composingEmpty == null &&
            spec.imeVisible == null &&
            spec.focused == null &&
            spec.minInputConnectionCount == null &&
            spec.minRecreateCount == null &&
            spec.expectedStage == null &&
            spec.excludedStage == null &&
            spec.hostReady == null
        ) {
            if (ed.latestSeq <= spec.sinceSeq) return false
        }
        return true
    }

    internal fun validateEventTypes(rawTypes: Collection<String>): Set<String> {
        val out = LinkedHashSet<String>(rawTypes.size)
        rawTypes.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed !in TelemetryEventType.ALL) {
                throw ValidationException(
                    HarnessContract.ErrorCode.INVALID_ARGUMENT,
                    "Unknown eventType: '$raw'",
                )
            }
            out += trimmed
        }
        return out
    }

    fun parseWaitSpec(obj: JSONObject): WaitConditionSpec {
        val fieldId = ParamValidator.optNonBlankString(obj, "fieldId")
        val slot = ParamValidator.optSlot(obj, "slot")
        val sinceSeq = (ParamValidator.optLong(obj, "sinceSeq") ?: 0L).coerceAtLeast(0L)
        val eventTypes = ParamValidator.optStringList(obj, "eventTypes")?.let(::validateEventTypes).orEmpty()
        val textEquals = ParamValidator.optString(obj, "textEquals")
        val textContains = ParamValidator.optString(obj, "textContains")
        val composingEmpty = ParamValidator.optBoolean(obj, "composingEmpty")
        val imeVisible = ParamValidator.optBoolean(obj, "imeVisible")
        val focused = ParamValidator.optBoolean(obj, "focused")
        val minIc = ParamValidator.optIntOrHex(obj, "minInputConnectionCount")
        val minRecreate = ParamValidator.optIntOrHex(obj, "minRecreateCount")
        val hostReady = ParamValidator.optBoolean(obj, "hostReady")
        val expectedStage = ParamValidator.optStageId(obj, "expectedStage")
        val timeoutMs = ParamValidator.parseTimeoutMs(obj)
        val budget = ParamValidator.parsePayloadBudget(obj)
        return WaitConditionSpec(
            fieldId = fieldId,
            slot = slot,
            sinceSeq = sinceSeq,
            eventTypes = eventTypes,
            textEquals = textEquals,
            textContains = textContains,
            composingEmpty = composingEmpty,
            imeVisible = imeVisible,
            focused = focused,
            minInputConnectionCount = minIc,
            minRecreateCount = minRecreate,
            hostReady = hostReady,
            expectedStage = expectedStage,
            timeoutMs = timeoutMs,
            budget = budget,
        )
    }
}
