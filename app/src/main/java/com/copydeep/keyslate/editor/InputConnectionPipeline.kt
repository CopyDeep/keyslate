package com.copydeep.keyslate.editor

import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.view.KeyEvent
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.HandwritingGesture
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.PreviewableHandwritingGesture
import android.view.inputmethod.SurroundingText
import android.view.inputmethod.TextAttribute
import android.view.inputmethod.TextSnapshot
import androidx.annotation.RequiresApi
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.protocol.TelemetryStore
import java.util.concurrent.Executor
import java.util.function.IntConsumer

/**
 * Composable `InputConnection` interception & observability pipeline.
 *
 * Applies any active combination of [EditorQuirk] behaviors and fine-grained
 * [InputConnectionPolicy] rules while recording objective counters and ordered
 * events into [TelemetryStore].
 */
class InputConnectionPipeline(
    target: InputConnection,
    private val store: TelemetryStore,
    private val activeQuirksProvider: () -> Set<EditorQuirk>,
    private val policyProvider: () -> InputConnectionPolicy = { InputConnectionPolicy.NONE },
    private val selectionProvider: () -> Int,
    private val lengthProvider: () -> Int,
    private val onChatClearRestart: (actionId: Int) -> Unit,
    private val runOnMain: (Runnable) -> Unit,
) : InputConnectionWrapper(target, false) {

    private val batchLock = Any()
    private var batchDepth: Int = 0
    private var opsInBatch: Int = 0

    private fun quirks(): Set<EditorQuirk> = activeQuirksProvider()
    private fun policy(): InputConnectionPolicy = policyProvider()

    private fun noteBatchOp() {
        synchronized(batchLock) {
            if (batchDepth > 0) opsInBatch++
        }
    }

    override fun beginBatchEdit(): Boolean {
        val started = super.beginBatchEdit()
        if (started) {
            synchronized(batchLock) {
                if (batchDepth == 0) opsInBatch = 0
                batchDepth++
            }
        }
        return started
    }

    override fun endBatchEdit(): Boolean {
        val result = super.endBatchEdit()
        var completedOps: Int? = null
        synchronized(batchLock) {
            if (batchDepth > 0) {
                batchDepth--
                if (batchDepth == 0) {
                    completedOps = opsInBatch
                    opsInBatch = 0
                }
            }
        }
        completedOps?.let { ops ->
            store.recordAndInc(
                counter = TelemetryStore.Counter.BATCH_EDIT,
                type = TelemetryEventType.BATCH_EDIT,
                detail = "batchEdit(ops=$ops)",
                intArg = ops,
            )
        }
        return result
    }

    override fun closeConnection() {
        synchronized(batchLock) {
            batchDepth = 0
            opsInBatch = 0
        }
        super.closeConnection()
    }

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? {
        store.incTextBefore()
        val q = quirks()
        val p = policy()
        return when {
            EditorQuirk.RAW_STRICT in q || p.isNullContext(InputConnectionPolicy.METHOD_GET_TEXT_BEFORE_CURSOR) -> null
            EditorQuirk.EMPTY_ECHO_RAW in q || p.isEmptyContext(InputConnectionPolicy.METHOD_GET_TEXT_BEFORE_CURSOR) -> ""
            else -> super.getTextBeforeCursor(n, flags)
        }
    }

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? {
        store.incTextAfter()
        val q = quirks()
        val p = policy()
        return when {
            EditorQuirk.RAW_STRICT in q || p.isNullContext(InputConnectionPolicy.METHOD_GET_TEXT_AFTER_CURSOR) -> null
            EditorQuirk.EMPTY_ECHO_RAW in q || p.isEmptyContext(InputConnectionPolicy.METHOD_GET_TEXT_AFTER_CURSOR) -> ""
            else -> super.getTextAfterCursor(n, flags)
        }
    }

    override fun getSelectedText(flags: Int): CharSequence? {
        store.incSelectedText()
        val q = quirks()
        val p = policy()
        return when {
            EditorQuirk.RAW_STRICT in q || EditorQuirk.EMPTY_ECHO_RAW in q || p.isNullContext(InputConnectionPolicy.METHOD_GET_SELECTED_TEXT) -> null
            p.isEmptyContext(InputConnectionPolicy.METHOD_GET_SELECTED_TEXT) -> ""
            else -> super.getSelectedText(flags)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? {
        store.incSurroundingText()
        val q = quirks()
        val p = policy()
        return when {
            EditorQuirk.RAW_STRICT in q || p.isNullContext(InputConnectionPolicy.METHOD_GET_SURROUNDING_TEXT) -> null
            EditorQuirk.EMPTY_ECHO_RAW in q || p.isEmptyContext(InputConnectionPolicy.METHOD_GET_SURROUNDING_TEXT) -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SurroundingText("", 0, 0, 0)
                } else {
                    null
                }
            }
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                super.getSurroundingText(beforeLength, afterLength, flags)
            } else {
                null
            }
        }
    }

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? {
        store.incExtractedText()
        val q = quirks()
        val p = policy()
        return when {
            EditorQuirk.RAW_STRICT in q || p.isNullContext(InputConnectionPolicy.METHOD_GET_EXTRACTED_TEXT) -> null
            EditorQuirk.EMPTY_ECHO_RAW in q || p.isEmptyContext(InputConnectionPolicy.METHOD_GET_EXTRACTED_TEXT) ->
                ExtractedText().apply {
                    text = ""
                    startOffset = 0
                    partialStartOffset = -1
                    partialEndOffset = -1
                    selectionStart = 0
                    selectionEnd = 0
                }
            else -> super.getExtractedText(request, flags)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun takeSnapshot(): TextSnapshot? {
        store.incSurroundingText()
        val q = quirks()
        val p = policy()
        return when {
            EditorQuirk.RAW_STRICT in q || p.isNullContext(InputConnectionPolicy.METHOD_TAKE_SNAPSHOT) -> null
            EditorQuirk.EMPTY_ECHO_RAW in q || p.isEmptyContext(InputConnectionPolicy.METHOD_TAKE_SNAPSHOT) ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    TextSnapshot(SurroundingText("", 0, 0, 0), -1, -1, 0)
                } else {
                    null
                }
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                super.takeSnapshot()
            } else {
                null
            }
        }
    }

    override fun getCursorCapsMode(reqModes: Int): Int {
        val q = quirks()
        val p = policy()
        if (EditorQuirk.RAW_STRICT in q ||
            EditorQuirk.EMPTY_ECHO_RAW in q ||
            p.isNullContext(InputConnectionPolicy.METHOD_GET_CURSOR_CAPS_MODE) ||
            p.isEmptyContext(InputConnectionPolicy.METHOD_GET_CURSOR_CAPS_MODE)
        ) {
            return 0
        }
        return super.getCursorCapsMode(reqModes)
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        noteBatchOp()
        val q = quirks()
        val p = policy()
        if (EditorQuirk.RAW_STRICT in q || p.isRejected(InputConnectionPolicy.METHOD_SET_SELECTION)) {
            val tag = if (EditorQuirk.RAW_STRICT in q) "RAW_STRICT" else "POLICY_REJECT"
            store.recordAndInc(
                counter = TelemetryStore.Counter.SET_SELECTION,
                type = TelemetryEventType.SET_SELECTION,
                detail = "setSelection($start, $end) -> false [$tag]",
                intArg = start,
                intArg2 = end,
            )
            return false
        }
        val clampMax = p.clampSelectionMax
        val effStart = if (clampMax != null) start.coerceIn(0, clampMax) else start
        val effEnd = if (clampMax != null) end.coerceIn(0, clampMax) else end
        if (effStart != start || effEnd != end) {
            store.record(
                type = TelemetryEventType.QUIRK_TRIGGERED,
                detail = "clamp_selection ($start,$end)->($effStart,$effEnd) max=$clampMax",
                intArg = effStart,
                intArg2 = effEnd,
            )
        }
        val result = super.setSelection(effStart, effEnd)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.SET_SELECTION,
            type = TelemetryEventType.SET_SELECTION,
            detail = "setSelection($effStart, $effEnd)$suffix",
            intArg = effStart,
            intArg2 = effEnd,
        )
        return result
    }

    private fun handleCommitText(
        text: CharSequence?,
        newCursorPosition: Int,
        delegate: () -> Boolean,
    ): Boolean {
        noteBatchOp()
        val committed = text?.toString().orEmpty()
        if (policy().isRejected(InputConnectionPolicy.METHOD_COMMIT_TEXT)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.COMMIT_TEXT,
                type = TelemetryEventType.COMMIT_TEXT,
                detail = "commitText(\"${TextPreviewFormatter.preview(committed)}\") -> false [POLICY_REJECT]",
                intArg = committed.length,
                intArg2 = newCursorPosition,
                textArg = committed,
            )
            return false
        }
        val result = delegate()
        val suffix = if (result) "" else " -> false"
        if (committed == "\n") {
            store.recordAndInc(
                counter = TelemetryStore.Counter.COMMIT_TEXT,
                type = TelemetryEventType.COMMIT_NEWLINE,
                detail = "commitText(\"\\n\")$suffix",
                intArg = newCursorPosition,
                textArg = "\n",
            )
        } else {
            store.recordAndInc(
                counter = TelemetryStore.Counter.COMMIT_TEXT,
                type = TelemetryEventType.COMMIT_TEXT,
                detail = "commitText(\"${TextPreviewFormatter.preview(committed)}\")$suffix",
                intArg = committed.length,
                intArg2 = newCursorPosition,
                textArg = committed,
            )
        }
        return result
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
        handleCommitText(text, newCursorPosition) { super.commitText(text, newCursorPosition) }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun commitText(
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
    ): Boolean = handleCommitText(text, newCursorPosition) {
        super.commitText(text, newCursorPosition, textAttribute)
    }

    private fun handleSetComposingText(
        text: CharSequence?,
        newCursorPosition: Int,
        delegate: () -> Boolean,
    ): Boolean {
        noteBatchOp()
        val composing = text?.toString().orEmpty()
        if (policy().isRejected(InputConnectionPolicy.METHOD_SET_COMPOSING_TEXT)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.SET_COMPOSING,
                type = TelemetryEventType.SET_COMPOSING,
                detail = "composing(\"${TextPreviewFormatter.preview(composing)}\") -> false [POLICY_REJECT]",
                intArg = composing.length,
                intArg2 = newCursorPosition,
                textArg = composing,
            )
            return false
        }
        val result = delegate()
        if (EditorQuirk.WEBVIEW_EMPTY_COMPOSING in quirks() && composing.isEmpty()) {
            val pos = selectionProvider().coerceIn(0, lengthProvider())
            super.setComposingRegion(pos, pos)
        }
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.SET_COMPOSING,
            type = TelemetryEventType.SET_COMPOSING,
            detail = "composing(\"${TextPreviewFormatter.preview(composing)}\")$suffix",
            intArg = composing.length,
            intArg2 = newCursorPosition,
            textArg = composing,
        )
        return result
    }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean =
        handleSetComposingText(text, newCursorPosition) { super.setComposingText(text, newCursorPosition) }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun setComposingText(
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
    ): Boolean = handleSetComposingText(text, newCursorPosition) {
        super.setComposingText(text, newCursorPosition, textAttribute)
    }

    private fun handleSetComposingRegion(
        start: Int,
        end: Int,
        delegate: () -> Boolean,
    ): Boolean {
        noteBatchOp()
        if (policy().isRejected(InputConnectionPolicy.METHOD_SET_COMPOSING_REGION)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.SET_COMPOSING_REGION,
                type = TelemetryEventType.SET_COMPOSING_REGION,
                detail = "setComposingRegion($start, $end) -> false [POLICY_REJECT]",
                intArg = start,
                intArg2 = end,
            )
            return false
        }
        val result = delegate()
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.SET_COMPOSING_REGION,
            type = TelemetryEventType.SET_COMPOSING_REGION,
            detail = "setComposingRegion($start, $end)$suffix",
            intArg = start,
            intArg2 = end,
        )
        return result
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean =
        handleSetComposingRegion(start, end) { super.setComposingRegion(start, end) }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun setComposingRegion(
        start: Int,
        end: Int,
        textAttribute: TextAttribute?,
    ): Boolean = handleSetComposingRegion(start, end) {
        super.setComposingRegion(start, end, textAttribute)
    }

    override fun finishComposingText(): Boolean {
        noteBatchOp()
        if (policy().isRejected(InputConnectionPolicy.METHOD_FINISH_COMPOSING_TEXT)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.FINISH_COMPOSING,
                type = TelemetryEventType.FINISH_COMPOSING,
                detail = "finishComposingText -> false [POLICY_REJECT]",
            )
            return false
        }
        val result = super.finishComposingText()
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.FINISH_COMPOSING,
            type = TelemetryEventType.FINISH_COMPOSING,
            detail = "finishComposingText$suffix",
        )
        return result
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        noteBatchOp()
        val q = quirks()
        if (EditorQuirk.RAW_STRICT in q || policy().isRejected(InputConnectionPolicy.METHOD_DELETE_SURROUNDING_TEXT)) {
            val tag = if (EditorQuirk.RAW_STRICT in q) "RAW_STRICT" else "POLICY_REJECT"
            store.recordAndInc(
                counter = TelemetryStore.Counter.DELETE_SURROUNDING,
                type = TelemetryEventType.DELETE_SURROUNDING,
                detail = "deleteSurrounding($beforeLength, $afterLength) -> false [$tag]",
                intArg = beforeLength,
                intArg2 = afterLength,
            )
            return false
        }
        val result = super.deleteSurroundingText(beforeLength, afterLength)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.DELETE_SURROUNDING,
            type = TelemetryEventType.DELETE_SURROUNDING,
            detail = "deleteSurrounding($beforeLength, $afterLength)$suffix",
            intArg = beforeLength,
            intArg2 = afterLength,
        )
        return result
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        noteBatchOp()
        val q = quirks()
        if (EditorQuirk.RAW_STRICT in q || policy().isRejected(InputConnectionPolicy.METHOD_DELETE_SURROUNDING_TEXT_IN_CODE_POINTS)) {
            val tag = if (EditorQuirk.RAW_STRICT in q) "RAW_STRICT" else "POLICY_REJECT"
            store.recordAndInc(
                counter = TelemetryStore.Counter.DELETE_SURROUNDING,
                type = TelemetryEventType.DELETE_SURROUNDING,
                detail = "deleteSurroundingCP($beforeLength, $afterLength) -> false [$tag]",
                intArg = beforeLength,
                intArg2 = afterLength,
            )
            return false
        }
        val result = super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.DELETE_SURROUNDING,
            type = TelemetryEventType.DELETE_SURROUNDING,
            detail = "deleteSurroundingCP($beforeLength, $afterLength)$suffix",
            intArg = beforeLength,
            intArg2 = afterLength,
        )
        return result
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun replaceText(
        start: Int,
        end: Int,
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
    ): Boolean {
        noteBatchOp()
        val replacement = text.toString()
        val q = quirks()
        if (EditorQuirk.RAW_STRICT in q || policy().isRejected(InputConnectionPolicy.METHOD_REPLACE_TEXT)) {
            val tag = if (EditorQuirk.RAW_STRICT in q) "RAW_STRICT" else "POLICY_REJECT"
            store.recordAndInc(
                counter = TelemetryStore.Counter.REPLACE_TEXT,
                type = TelemetryEventType.REPLACE_TEXT,
                detail = "replaceText($start,$end,\"${TextPreviewFormatter.preview(replacement)}\") -> false [$tag]",
                intArg = start,
                intArg2 = end,
                textArg = replacement,
            )
            return false
        }
        val result = super.replaceText(start, end, text, newCursorPosition, textAttribute)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.REPLACE_TEXT,
            type = TelemetryEventType.REPLACE_TEXT,
            detail = "replaceText($start,$end,\"${TextPreviewFormatter.preview(replacement)}\")$suffix",
            intArg = start,
            intArg2 = end,
            textArg = replacement,
        )
        return result
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun performHandwritingGesture(
        gesture: HandwritingGesture,
        executor: Executor?,
        consumer: IntConsumer?,
    ) {
        if (EditorQuirk.RAW_STRICT in quirks()) {
            if (consumer != null) {
                val notify = Runnable { consumer.accept(InputConnection.HANDWRITING_GESTURE_RESULT_UNSUPPORTED) }
                if (executor != null) executor.execute(notify) else notify.run()
            }
            return
        }
        super.performHandwritingGesture(gesture, executor, consumer)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun previewHandwritingGesture(
        gesture: PreviewableHandwritingGesture,
        cancellationSignal: CancellationSignal?,
    ): Boolean {
        if (EditorQuirk.RAW_STRICT in quirks()) return false
        return super.previewHandwritingGesture(gesture, cancellationSignal)
    }

    override fun commitCorrection(correctionInfo: CorrectionInfo?): Boolean {
        noteBatchOp()
        val result = super.commitCorrection(correctionInfo)
        val oldText = correctionInfo?.oldText?.toString().orEmpty()
        val newText = correctionInfo?.newText?.toString().orEmpty()
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.COMMIT_CORRECTION,
            type = TelemetryEventType.COMMIT_CORRECTION,
            detail = "commitCorrection(\"${TextPreviewFormatter.preview(oldText)}\"->\"${TextPreviewFormatter.preview(newText)}\")$suffix",
            intArg = correctionInfo?.offset ?: 0,
            textArg = newText,
        )
        return result
    }

    override fun commitCompletion(text: CompletionInfo?): Boolean {
        noteBatchOp()
        val result = super.commitCompletion(text)
        val committed = text?.text?.toString().orEmpty()
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.COMMIT_TEXT,
            type = TelemetryEventType.COMMIT_TEXT,
            detail = "commitCompletion(\"${TextPreviewFormatter.preview(committed)}\")$suffix",
            intArg = committed.length,
            textArg = committed,
        )
        return result
    }

    override fun commitContent(
        inputContentInfo: InputContentInfo,
        flags: Int,
        opts: Bundle?,
    ): Boolean {
        val mime = inputContentInfo.description.let { desc ->
            if (desc.mimeTypeCount > 0) desc.getMimeType(0) else "unknown"
        }
        if (policy().isRejected(InputConnectionPolicy.METHOD_COMMIT_CONTENT)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.COMMIT_CONTENT,
                type = TelemetryEventType.COMMIT_CONTENT,
                detail = "commitContent(mime=$mime) -> false [POLICY_REJECT]",
                intArg = flags,
                textArg = inputContentInfo.contentUri.toString(),
            )
            return false
        }
        val result = super.commitContent(inputContentInfo, flags, opts)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.COMMIT_CONTENT,
            type = TelemetryEventType.COMMIT_CONTENT,
            detail = "commitContent(mime=$mime uri=${inputContentInfo.contentUri})$suffix",
            intArg = flags,
            textArg = inputContentInfo.contentUri.toString(),
        )
        return result
    }

    override fun performEditorAction(editorAction: Int): Boolean {
        if (policy().isRejected(InputConnectionPolicy.METHOD_PERFORM_EDITOR_ACTION)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.EDITOR_ACTION,
                type = TelemetryEventType.EDITOR_ACTION,
                detail = "${TelemetryEventType.formatActionDetail(editorAction)} -> false [POLICY_REJECT]",
                intArg = editorAction,
            )
            return false
        }
        val result = super.performEditorAction(editorAction)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.EDITOR_ACTION,
            type = TelemetryEventType.EDITOR_ACTION,
            detail = "${TelemetryEventType.formatActionDetail(editorAction)}$suffix",
            intArg = editorAction,
        )
        if (EditorQuirk.CHAT_CLEAR_RESTART in quirks()) {
            // Run synchronously when already on main thread so callers checking state
            // immediately after performEditorAction never hit an async post race.
            if (Looper.myLooper() == Looper.getMainLooper()) {
                onChatClearRestart(editorAction)
            } else {
                runOnMain(Runnable { onChatClearRestart(editorAction) })
            }
        }
        return result
    }

    override fun performContextMenuAction(id: Int): Boolean {
        val result = super.performContextMenuAction(id)
        val name = when (id) {
            android.R.id.selectAll -> "SELECT_ALL"
            android.R.id.cut -> "CUT"
            android.R.id.copy -> "COPY"
            android.R.id.paste -> "PASTE"
            android.R.id.undo -> "UNDO"
            android.R.id.redo -> "REDO"
            else -> "ID_$id"
        }
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.CONTEXT_MENU_ACTION,
            type = TelemetryEventType.CONTEXT_MENU_ACTION,
            detail = "contextMenu($name)$suffix",
            intArg = id,
        )
        return result
    }

    override fun performPrivateCommand(action: String?, data: Bundle?): Boolean {
        val result = super.performPrivateCommand(action, data)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.PRIVATE_COMMAND,
            type = TelemetryEventType.PRIVATE_COMMAND,
            detail = "privateCommand(${action.orEmpty()})$suffix",
            textArg = action,
        )
        return result
    }

    override fun sendKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        if (policy().isRejected(InputConnectionPolicy.METHOD_SEND_KEY_EVENT)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.KEY_EVENT,
                type = TelemetryEventType.KEY_EVENT,
                detail = "${TelemetryEventType.formatKeyEventDetail(event)} -> false [POLICY_REJECT]",
                intArg = event.keyCode,
                intArg2 = event.action,
            )
            return false
        }
        store.markKeyEventSignature(event.downTime, event.eventTime, event.keyCode, event.action, event.repeatCount)
        store.recordAndInc(
            counter = TelemetryStore.Counter.KEY_EVENT,
            type = TelemetryEventType.KEY_EVENT,
            detail = TelemetryEventType.formatKeyEventDetail(event),
            intArg = event.keyCode,
            intArg2 = event.action,
        )
        return super.sendKeyEvent(event)
    }

    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean {
        if (policy().isRejected(InputConnectionPolicy.METHOD_REQUEST_CURSOR_UPDATES)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.REQUEST_CURSOR_UPDATES,
                type = TelemetryEventType.REQUEST_CURSOR_UPDATES,
                detail = "requestCursorUpdates(mode=0x${Integer.toHexString(cursorUpdateMode)}) -> false [POLICY_REJECT]",
                intArg = cursorUpdateMode,
            )
            return false
        }
        val result = super.requestCursorUpdates(cursorUpdateMode)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.REQUEST_CURSOR_UPDATES,
            type = TelemetryEventType.REQUEST_CURSOR_UPDATES,
            detail = "requestCursorUpdates(mode=0x${Integer.toHexString(cursorUpdateMode)})$suffix",
            intArg = cursorUpdateMode,
        )
        return result
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun requestCursorUpdates(cursorUpdateMode: Int, cursorUpdateFilter: Int): Boolean {
        if (policy().isRejected(InputConnectionPolicy.METHOD_REQUEST_CURSOR_UPDATES)) {
            store.recordAndInc(
                counter = TelemetryStore.Counter.REQUEST_CURSOR_UPDATES,
                type = TelemetryEventType.REQUEST_CURSOR_UPDATES,
                detail = "requestCursorUpdates(mode=0x${Integer.toHexString(cursorUpdateMode)}, filter=0x${Integer.toHexString(cursorUpdateFilter)}) -> false [POLICY_REJECT]",
                intArg = cursorUpdateMode,
                intArg2 = cursorUpdateFilter,
            )
            return false
        }
        val result = super.requestCursorUpdates(cursorUpdateMode, cursorUpdateFilter)
        val suffix = if (result) "" else " -> false"
        store.recordAndInc(
            counter = TelemetryStore.Counter.REQUEST_CURSOR_UPDATES,
            type = TelemetryEventType.REQUEST_CURSOR_UPDATES,
            detail = "requestCursorUpdates(mode=0x${Integer.toHexString(cursorUpdateMode)}, filter=0x${Integer.toHexString(cursorUpdateFilter)})$suffix",
            intArg = cursorUpdateMode,
            intArg2 = cursorUpdateFilter,
        )
        return result
    }
}
