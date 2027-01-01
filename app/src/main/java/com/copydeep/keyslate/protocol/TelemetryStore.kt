package com.copydeep.keyslate.protocol

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Thread-safe bounded ring buffer, comprehensive metric counter store, and
 * lightweight event subscription bus for deterministic event-driven waiting.
 */
class TelemetryStore(
    private val maxCapacity: Int = DEFAULT_CAPACITY,
) {
    init {
        require(maxCapacity > 0) { "maxCapacity must be > 0, got $maxCapacity" }
    }

    enum class Counter {
        TEXT_BEFORE,
        TEXT_AFTER,
        SELECTED_TEXT,
        SURROUNDING_TEXT,
        EXTRACTED_TEXT,
        SET_SELECTION,
        BATCH_EDIT,
        COMMIT_TEXT,
        SET_COMPOSING,
        SET_COMPOSING_REGION,
        FINISH_COMPOSING,
        DELETE_SURROUNDING,
        REPLACE_TEXT,
        COMMIT_CORRECTION,
        COMMIT_CONTENT,
        EDITOR_ACTION,
        KEY_EVENT,
        REQUEST_CURSOR_UPDATES,
        CONTEXT_MENU_ACTION,
        PRIVATE_COMMAND,
        TEXT_CHANGED,
        SELECTION_CHANGED,
        TRIGGER_FIRED,
    }

    fun interface Listener {
        fun onTelemetryChanged(event: ImeEventRecord?)
    }

    private val lock = Any()
    private val events = ArrayDeque<ImeEventRecord>(maxCapacity)
    private val recentKeyEventSignatures = ArrayDeque<String>(KEY_EVENT_DEDUP_CAPACITY)
    private var nextSeq: Long = 1L
    private var latestSeqValue: Long = 0L
    private var resetGenerationValue: Long = 0L

    private var getTextBeforeCursorCount = 0
    private var getTextAfterCursorCount = 0
    private var getSelectedTextCount = 0
    private var getSurroundingTextCount = 0
    private var getExtractedTextCount = 0
    private var setSelectionCount = 0
    private var batchEditCount = 0
    private var commitTextCount = 0
    private var setComposingCount = 0
    private var setComposingRegionCount = 0
    private var finishComposingCount = 0
    private var deleteSurroundingCount = 0
    private var replaceTextCount = 0
    private var commitCorrectionCount = 0
    private var commitContentCount = 0
    private var editorActionCount = 0
    private var keyEventCount = 0
    private var requestCursorUpdatesCount = 0
    private var contextMenuActionCount = 0
    private var privateCommandCount = 0
    private var textChangedCount = 0
    private var selectionChangedCount = 0
    private var triggerFiredCount = 0

    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun incTextBefore() = synchronized(lock) { getTextBeforeCursorCount++ }
    fun incTextAfter() = synchronized(lock) { getTextAfterCursorCount++ }
    fun incSelectedText() = synchronized(lock) { getSelectedTextCount++ }
    fun incSurroundingText() = synchronized(lock) { getSurroundingTextCount++ }
    fun incExtractedText() = synchronized(lock) { getExtractedTextCount++ }
    fun incSetSelection() = synchronized(lock) { setSelectionCount++ }
    fun incBatchEdit() = synchronized(lock) { batchEditCount++ }
    fun incCommitText() = synchronized(lock) { commitTextCount++ }
    fun incSetComposing() = synchronized(lock) { setComposingCount++ }
    fun incSetComposingRegion() = synchronized(lock) { setComposingRegionCount++ }
    fun incFinishComposing() = synchronized(lock) { finishComposingCount++ }
    fun incDeleteSurrounding() = synchronized(lock) { deleteSurroundingCount++ }
    fun incReplaceText() = synchronized(lock) { replaceTextCount++ }
    fun incCommitCorrection() = synchronized(lock) { commitCorrectionCount++ }
    fun incCommitContent() = synchronized(lock) { commitContentCount++ }
    fun incEditorAction() = synchronized(lock) { editorActionCount++ }
    fun incKeyEvent() = synchronized(lock) { keyEventCount++ }
    fun incRequestCursorUpdates() = synchronized(lock) { requestCursorUpdatesCount++ }
    fun incContextMenuAction() = synchronized(lock) { contextMenuActionCount++ }
    fun incPrivateCommand() = synchronized(lock) { privateCommandCount++ }
    fun incTextChanged() = synchronized(lock) { textChangedCount++ }
    fun incSelectionChanged() = synchronized(lock) { selectionChangedCount++ }
    fun incTriggerFired() = synchronized(lock) { triggerFiredCount++ }

    fun record(
        type: String,
        detail: String,
        intArg: Int = 0,
        intArg2: Int = 0,
        textArg: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
        counter: Counter? = null,
        textArgOriginalLength: Int = textArg?.length ?: 0,
    ): ImeEventRecord {
        val boundedDetail = if (detail.length > ImeEventRecord.MAX_DETAIL_CHARS) {
            TextTruncation.truncateUtf16Safe(detail, ImeEventRecord.MAX_DETAIL_CHARS) + "…"
        } else {
            detail
        }
        val origLen = textArgOriginalLength.coerceAtLeast(textArg?.length ?: 0)
        val storedText = if (textArg != null && textArg.length > ImeEventRecord.MAX_STORED_EVENT_TEXT_CHARS) {
            TextTruncation.truncateUtf16Safe(textArg, ImeEventRecord.MAX_STORED_EVENT_TEXT_CHARS)
        } else {
            textArg
        }
        val entry = synchronized(lock) {
            if (counter != null) incrementCounterLocked(counter)
            val seq = nextSeq++
            latestSeqValue = seq
            val rec = ImeEventRecord(
                seq = seq,
                timestampMs = timestampMs,
                type = type,
                detail = boundedDetail,
                intArg = intArg,
                intArg2 = intArg2,
                textArg = storedText,
                textArgOriginalLength = origLen,
            )
            if (events.size >= maxCapacity) {
                events.removeFirst()
            }
            events.addLast(rec)
            rec
        }
        notifyListeners(entry)
        return entry
    }

    fun recordAndInc(
        counter: Counter,
        type: String,
        detail: String,
        intArg: Int = 0,
        intArg2: Int = 0,
        textArg: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
        textArgOriginalLength: Int = textArg?.length ?: 0,
    ): ImeEventRecord = record(
        type = type,
        detail = detail,
        intArg = intArg,
        intArg2 = intArg2,
        textArg = textArg,
        timestampMs = timestampMs,
        counter = counter,
        textArgOriginalLength = textArgOriginalLength,
    )

    private fun incrementCounterLocked(counter: Counter) {
        when (counter) {
            Counter.TEXT_BEFORE -> getTextBeforeCursorCount++
            Counter.TEXT_AFTER -> getTextAfterCursorCount++
            Counter.SELECTED_TEXT -> getSelectedTextCount++
            Counter.SURROUNDING_TEXT -> getSurroundingTextCount++
            Counter.EXTRACTED_TEXT -> getExtractedTextCount++
            Counter.SET_SELECTION -> setSelectionCount++
            Counter.BATCH_EDIT -> batchEditCount++
            Counter.COMMIT_TEXT -> commitTextCount++
            Counter.SET_COMPOSING -> setComposingCount++
            Counter.SET_COMPOSING_REGION -> setComposingRegionCount++
            Counter.FINISH_COMPOSING -> finishComposingCount++
            Counter.DELETE_SURROUNDING -> deleteSurroundingCount++
            Counter.REPLACE_TEXT -> replaceTextCount++
            Counter.COMMIT_CORRECTION -> commitCorrectionCount++
            Counter.COMMIT_CONTENT -> commitContentCount++
            Counter.EDITOR_ACTION -> editorActionCount++
            Counter.KEY_EVENT -> keyEventCount++
            Counter.REQUEST_CURSOR_UPDATES -> requestCursorUpdatesCount++
            Counter.CONTEXT_MENU_ACTION -> contextMenuActionCount++
            Counter.PRIVATE_COMMAND -> privateCommandCount++
            Counter.TEXT_CHANGED -> textChangedCount++
            Counter.SELECTION_CHANGED -> selectionChangedCount++
            Counter.TRIGGER_FIRED -> triggerFiredCount++
        }
    }

    fun notifyStateChanged() {
        notifyListeners(null)
    }

    fun hasAny(): Boolean = synchronized(lock) {
        events.isNotEmpty() || snapshotMetricsLocked().hasAny
    }

    fun latestSeq(): Long = synchronized(lock) { latestSeqValue }

    fun resetGeneration(): Long = synchronized(lock) { resetGenerationValue }

    fun bufferedEventCount(): Int = synchronized(lock) { events.size }

    /**
     * Checks whether the full ring buffer contains any event with `seq > sinceSeq` whose
     * type is in [eventTypes], independent of response `maxEvents` slicing.
     */
    fun hasEventMatching(sinceSeq: Long, eventTypes: Set<String>): Boolean = synchronized(lock) {
        if (eventTypes.isEmpty()) return@synchronized false
        for (i in events.size - 1 downTo 0) {
            val rec = events[i]
            if (sinceSeq > 0L && rec.seq <= sinceSeq) break
            if (rec.type in eventTypes) return@synchronized true
        }
        false
    }

    fun markKeyEventSignature(
        downTime: Long,
        eventTime: Long,
        keyCode: Int,
        action: Int,
        repeatCount: Int,
    ) {
        val sig = "$downTime:$eventTime:$keyCode:$action:$repeatCount"
        synchronized(lock) {
            if (recentKeyEventSignatures.size >= KEY_EVENT_DEDUP_CAPACITY) {
                recentKeyEventSignatures.removeFirst()
            }
            recentKeyEventSignatures.addLast(sig)
        }
    }

    fun hasRecordedKeyEventSignature(
        downTime: Long,
        eventTime: Long,
        keyCode: Int,
        action: Int,
        repeatCount: Int,
    ): Boolean {
        val sig = "$downTime:$eventTime:$keyCode:$action:$repeatCount"
        return synchronized(lock) { sig in recentKeyEventSignatures }
    }

    data class ReadResult(
        val latestSeq: Long,
        val totalBufferedEvents: Int,
        val metrics: InputConnectionMetricsSnapshot,
        val events: List<ImeEventRecord>,
        val eventsTruncated: Boolean,
    )

    /**
     * Atomically snapshots metrics, latest sequence number, and filtered events.
     * When [sinceSeq] > 0, returns only events with `seq > sinceSeq`.
     */
    fun readSnapshot(
        sinceSeq: Long = 0L,
        maxEvents: Int = DEFAULT_MAX_RETURNED_EVENTS,
    ): ReadResult = synchronized(lock) {
        val safeLimit = maxEvents.coerceAtLeast(0)
        var matchCount = 0
        for (i in events.size - 1 downTo 0) {
            if (sinceSeq > 0L && events[i].seq <= sinceSeq) break
            matchCount++
        }
        val truncated = matchCount > safeLimit
        val takeCount = minOf(matchCount, safeLimit)
        val sliced = if (takeCount == 0) {
            emptyList()
        } else {
            val startIdx = events.size - takeCount
            ArrayList<ImeEventRecord>(takeCount).apply {
                for (i in startIdx until events.size) {
                    add(events[i])
                }
            }
        }
        ReadResult(
            latestSeq = latestSeqValue,
            totalBufferedEvents = events.size,
            metrics = snapshotMetricsLocked(),
            events = sliced,
            eventsTruncated = truncated,
        )
    }

    fun reset() {
        synchronized(lock) {
            events.clear()
            recentKeyEventSignatures.clear()
            nextSeq = 1L
            latestSeqValue = 0L
            resetGenerationValue++
            getTextBeforeCursorCount = 0
            getTextAfterCursorCount = 0
            getSelectedTextCount = 0
            getSurroundingTextCount = 0
            getExtractedTextCount = 0
            setSelectionCount = 0
            batchEditCount = 0
            commitTextCount = 0
            setComposingCount = 0
            setComposingRegionCount = 0
            finishComposingCount = 0
            deleteSurroundingCount = 0
            replaceTextCount = 0
            commitCorrectionCount = 0
            commitContentCount = 0
            editorActionCount = 0
            keyEventCount = 0
            requestCursorUpdatesCount = 0
            contextMenuActionCount = 0
            privateCommandCount = 0
            textChangedCount = 0
            selectionChangedCount = 0
            triggerFiredCount = 0
        }
        notifyListeners(null)
    }

    private fun snapshotMetricsLocked(): InputConnectionMetricsSnapshot =
        InputConnectionMetricsSnapshot(
            getTextBeforeCursorCount = getTextBeforeCursorCount,
            getTextAfterCursorCount = getTextAfterCursorCount,
            getSelectedTextCount = getSelectedTextCount,
            getSurroundingTextCount = getSurroundingTextCount,
            getExtractedTextCount = getExtractedTextCount,
            setSelectionCount = setSelectionCount,
            batchEditCount = batchEditCount,
            commitTextCount = commitTextCount,
            setComposingCount = setComposingCount,
            setComposingRegionCount = setComposingRegionCount,
            finishComposingCount = finishComposingCount,
            deleteSurroundingCount = deleteSurroundingCount,
            replaceTextCount = replaceTextCount,
            commitCorrectionCount = commitCorrectionCount,
            commitContentCount = commitContentCount,
            editorActionCount = editorActionCount,
            keyEventCount = keyEventCount,
            requestCursorUpdatesCount = requestCursorUpdatesCount,
            contextMenuActionCount = contextMenuActionCount,
            privateCommandCount = privateCommandCount,
            textChangedCount = textChangedCount,
            selectionChangedCount = selectionChangedCount,
            triggerFiredCount = triggerFiredCount,
        )

    private fun notifyListeners(event: ImeEventRecord?) {
        for (listener in listeners) {
            listener.onTelemetryChanged(event)
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 256
        const val DEFAULT_MAX_RETURNED_EVENTS = 64
        const val MAX_RETURNED_EVENTS = 256
        private const val KEY_EVENT_DEDUP_CAPACITY = 16
    }
}
