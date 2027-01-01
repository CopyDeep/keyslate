package com.copydeep.keyslate.automation

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.i18n.AppLanguage
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.EditorStateSnapshot
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.session.CustomFieldGroup
import com.copydeep.keyslate.session.StageId
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

enum class HostLifecycleState(val key: String) {
    DETACHED("DETACHED"),
    ATTACHED("ATTACHED"),
    RECREATING("RECREATING"),
}

data class HostGeometrySnapshot(
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val usableWidthPx: Int,
    val usableHeightPx: Int,
    val rotationDegrees: Int,
    val densityDpi: Int,
    val fontScale: Float,
    val effectiveScale: Float,
    val imeVisible: Boolean,
    val imeBottomInsetPx: Int,
    val editorBoundsPx: Rect?,
    val cursorScreenRectPx: Rect?,
    val canvasVisibleRectPx: Rect?,
    val currentIme: String?,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("screenWidthPx", screenWidthPx)
        put("screenHeightPx", screenHeightPx)
        put("usableWidthPx", usableWidthPx)
        put("usableHeightPx", usableHeightPx)
        put("rotationDegrees", rotationDegrees)
        put("densityDpi", densityDpi)
        put("fontScale", fontScale.toDouble())
        put("effectiveScale", effectiveScale.toDouble())
        put("imeVisible", imeVisible)
        put("imeBottomInsetPx", imeBottomInsetPx)
        put("editorBoundsPx", editorBoundsPx?.let(::rectToJson) ?: JSONObject.NULL)
        put("cursorScreenRectPx", cursorScreenRectPx?.let(::rectToJson) ?: JSONObject.NULL)
        put("canvasVisibleRectPx", canvasVisibleRectPx?.let(::rectToJson) ?: JSONObject.NULL)
        put("currentIme", currentIme ?: JSONObject.NULL)
    }

    companion object {
        private fun rectToJson(r: Rect): JSONObject = JSONObject().apply {
            put("left", r.left)
            put("top", r.top)
            put("right", r.right)
            put("bottom", r.bottom)
            put("width", r.width())
            put("height", r.height())
        }
    }
}

data class HostStateEnvelope(
    val hostState: HostLifecycleState,
    val isResumed: Boolean,
    val activeStage: StageId,
    val deckOpen: Boolean,
    val deckTab: String?,
    val expandedColorRow: String? = null,
    val benchFilter: String? = null,
    val benchVisibleCount: Int = 0,
    val benchFocusedIndex: Int = -1,
    val inspectorExpanded: Boolean = false,
    val pickerOpen: Boolean = false,
    val openModalCount: Int = 0,
    val requestedOrientation: String = "unspecified",
    val customGroupCount: Int = 0,
    val recreateCount: Int,
    val lastEventFieldId: String?,
    val dualSlotActive: Boolean = false,
    val activeSlot: String? = null,
    val geometry: HostGeometrySnapshot,
    val appearanceJson: JSONObject,
    val editor: EditorStateSnapshot,
) {
    fun toJson(budget: PayloadBudget): JSONObject = JSONObject().apply {
        put("ok", true)
        put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
        put(
            "host",
            JSONObject().apply {
                put("state", hostState.key)
                put("isResumed", isResumed)
                put("stage", activeStage.key)
                put("deckOpen", deckOpen)
                put("deckTab", deckTab ?: JSONObject.NULL)
                put("expandedColorRow", expandedColorRow ?: JSONObject.NULL)
                put("benchFilter", benchFilter ?: JSONObject.NULL)
                put("benchVisibleCount", benchVisibleCount)
                put("benchFocusedIndex", benchFocusedIndex)
                put("inspectorExpanded", inspectorExpanded)
                put("pickerOpen", pickerOpen)
                put("openModalCount", openModalCount)
                put("requestedOrientation", requestedOrientation)
                put("customGroupCount", customGroupCount)
                put("recreateCount", recreateCount)
                put("lastEventFieldId", lastEventFieldId ?: JSONObject.NULL)
                put("dualSlotActive", dualSlotActive)
                put("activeSlot", activeSlot ?: JSONObject.NULL)
            },
        )
        put("geometry", geometry.toJson())
        put("appearance", appearanceJson)
        put(
            "editor",
            editor.toJson(
                maxTextChars = budget.maxTextChars,
                includeEvents = budget.includeEvents,
            ),
        )
    }
}

data class AppearancePatchRequest(
    val targetMode: String? = null,
    val fontSizePt: Float? = null,
    val textColor: Int? = null,
    val cursorShape: CursorShape? = null,
    val cursorColor: Int? = null,
    val backgroundColor: Int? = null,
    val backgroundPattern: CanvasPattern? = null,
    val textPalette: List<Int>? = null,
    val cursorPalette: List<Int>? = null,
    val backgroundPalette: List<Int>? = null,
    val replaceSwatchRow: String? = null,
    val replaceSwatchIndex: Int? = null,
    val replaceSwatchColor: Int? = null,
    val resetProfile: Boolean = false,
    val resetDemoField: Boolean = false,
    val cursorVisible: Boolean? = null,
    val centered: Boolean? = null,
    val hideStatusBar: Boolean? = null,
    val reclaimStatusBarSpace: Boolean? = null,
    val twoFingerSwipeUpUnfocus: Boolean? = null,
    val autoFocusOnLaunch: Boolean? = null,
    val language: AppLanguage? = null,
    val clearOverrides: Boolean = false,
    val persist: Boolean = false,
)

data class SecondarySlotSetup(
    val spec: FieldSpec? = null,
    val note: String? = null,
    val icPolicy: InputConnectionPolicy? = null,
    val triggers: List<HostTriggerRule>? = null,
    val text: String? = null,
    val selectionStart: Int? = null,
    val selectionEnd: Int? = null,
    val useSample: Boolean = false,
    val clear: Boolean = true,
    val resetEvents: Boolean = true,
)

data class PrepareCaseRequest(
    val stage: StageId? = null,
    val slot: String? = null,
    val dualSlot: Boolean? = null,
    val category: String? = null,
    val spec: FieldSpec? = null,
    val note: String? = null,
    val icPolicy: InputConnectionPolicy? = null,
    val triggers: List<HostTriggerRule>? = null,
    val secondary: SecondarySlotSetup? = null,
    val appearance: AppearancePatchRequest? = null,
    val text: String? = null,
    val selectionStart: Int? = null,
    val selectionEnd: Int? = null,
    val useSample: Boolean = false,
    val clear: Boolean = true,
    val resetEvents: Boolean = true,
    val focus: Boolean = true,
    val showIme: Boolean = true,
)

data class EditActionRequest(
    val action: String,
    val fieldId: String? = null,
    val slot: String? = null,
    val scope: String = "active",
    val text: String? = null,
    val selectionStart: Int? = null,
    val selectionEnd: Int? = null,
    val start: Int? = null,
    val end: Int? = null,
    val offset: Int? = null,
    val resetEvents: Boolean = false,
    val keepFocus: Boolean = true,
    val restartIme: Boolean = true,
    val showIme: Boolean = true,
)

data class HostActionRequest(
    val action: String,
    val fieldId: String? = null,
    val slot: String? = null,
    val visible: Boolean? = null,
    val stage: StageId? = null,
    val category: String? = null,
    val orientation: String? = null,
    val text: String? = null,
    val start: Int? = null,
    val end: Int? = null,
)

data class UiActionRequest(
    val action: String,
    val tab: String? = null,
    val row: String? = null,
    val direction: String? = null,
    val index: Int? = null,
    val expanded: Boolean? = null,
    val open: Boolean? = null,
    val groupId: String? = null,
    val showIme: Boolean = false,
)

/**
 * Clean, unified contract implemented by both `CanvasActivity` and `RotationRecreateActivity`.
 */
interface StageHost {
    val hostStageId: StageId
    val isResumedHost: Boolean
    val isFinishingOrDestroyed: Boolean get() = false
    val recreateCount: Int
    val currentResolvedLanguage: ResolvedLanguage get() = ResolvedLanguage.ZH_CN

    fun captureStateEnvelope(
        context: Context,
        fieldId: String?,
        budget: PayloadBudget,
        slot: String? = null,
    ): HostStateEnvelope

    fun activeTelemetryStore(fieldId: String?, slot: String? = null): TelemetryStore?

    /**
     * Lightweight main-thread wait predicate check avoiding Settings IPC, appearance JSON,
     * and geometry Rect computations until a condition actually matches.
     */
    fun evaluateWaitFast(spec: WaitConditionSpec): WaitFastCheck? = null

    fun applyPrepareCase(request: PrepareCaseRequest)
    fun applyEditAction(request: EditActionRequest)
    fun applyHostAction(request: HostActionRequest)
    fun applyUiAction(request: UiActionRequest) = Unit
    fun applyCustomGroupsUpdate(groups: List<CustomFieldGroup>) = Unit
    fun applyAppearancePatch(request: AppearancePatchRequest)
    fun applyResetSession()
}

/**
 * Explicit lifecycle-aware host registry distinguishing `ATTACHED`, `RECREATING`, and `DETACHED`.
 * Prevents rotation recreation gaps from silently routing calls to the background primary host.
 */
object HostRegistry {
    private const val RECREATING_WINDOW_MS = 6000L

    fun interface StateListener {
        fun onHostStateChanged()
    }

    private val lock = Any()
    internal var uptimeClockMs: () -> Long = { SystemClock.uptimeMillis() }
    private var primaryHostRef: WeakReference<StageHost>? = null
    private var overlayHostRef: WeakReference<StageHost>? = null
    private var overlayRecreatingUntilUptimeMs: Long = 0L

    private val listeners = CopyOnWriteArrayList<StateListener>()

    fun addListener(listener: StateListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: StateListener) {
        listeners.remove(listener)
    }

    fun attachPrimary(host: StageHost) {
        synchronized(lock) {
            primaryHostRef = WeakReference(host)
        }
        notifyListeners()
    }

    fun detachPrimary(host: StageHost) {
        synchronized(lock) {
            if (primaryHostRef?.get() === host) {
                primaryHostRef = null
            }
        }
        notifyListeners()
    }

    fun attachOverlay(host: StageHost) {
        synchronized(lock) {
            overlayHostRef = WeakReference(host)
            overlayRecreatingUntilUptimeMs = 0L
        }
        notifyListeners()
    }

    fun detachOverlay(host: StageHost, isRecreating: Boolean) {
        synchronized(lock) {
            if (overlayHostRef?.get() === host) {
                overlayHostRef = null
                overlayRecreatingUntilUptimeMs = if (isRecreating) {
                    uptimeClockMs() + RECREATING_WINDOW_MS
                } else {
                    0L
                }
            }
        }
        notifyListeners()
    }

    fun notifyHostMutation() {
        notifyListeners()
    }

    data class HostResolution(
        val state: HostLifecycleState,
        val host: StageHost?,
    )

    fun resolvePrimaryHost(): StageHost? = synchronized(lock) {
        primaryHostRef?.get()?.takeUnless { it.isFinishingOrDestroyed }
    }

    fun resolveActiveHost(): HostResolution = synchronized(lock) {
        val overlay = overlayHostRef?.get()
        if (overlay != null && !overlay.isFinishingOrDestroyed) {
            return@synchronized HostResolution(HostLifecycleState.ATTACHED, overlay)
        }
        if (overlayRecreatingUntilUptimeMs > uptimeClockMs()) {
            return@synchronized HostResolution(HostLifecycleState.RECREATING, null)
        }
        overlayRecreatingUntilUptimeMs = 0L
        val primary = primaryHostRef?.get()
        if (primary != null && !primary.isFinishingOrDestroyed) {
            return@synchronized HostResolution(HostLifecycleState.ATTACHED, primary)
        }
        HostResolution(HostLifecycleState.DETACHED, null)
    }

    private fun notifyListeners() {
        for (l in listeners) {
            l.onHostStateChanged()
        }
    }
}
