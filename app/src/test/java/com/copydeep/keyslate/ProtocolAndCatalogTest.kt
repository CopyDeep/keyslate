package com.copydeep.keyslate

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.keyslate.design.CanvasPattern
import com.copydeep.keyslate.design.CursorShape
import com.copydeep.keyslate.editor.ProtocolEditText
import com.copydeep.keyslate.protocol.EditorInfoCodec
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.EditorStateSnapshot
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputCategory
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.protocol.TextTruncation
import com.copydeep.keyslate.session.CanvasConfig
import com.copydeep.keyslate.session.CustomFieldGroup
import com.copydeep.keyslate.session.NightModeFlightGate
import com.copydeep.keyslate.session.ProfileField
import com.copydeep.keyslate.session.SessionOverlay
import com.copydeep.keyslate.session.SessionState
import com.copydeep.keyslate.session.ThemeStyleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ProtocolAndCatalogTest {

    @Test
    fun allFieldIdsAreUniqueCompleteAndCategorized() {
        val ids = InputCatalog.all.map { it.id }
        assertEquals("Field IDs must be unique", ids.size, ids.toSet().size)
        assertTrue("Expected comprehensive catalog (>= 80)", ids.size >= 80)
        assertTrue("Expected compact core subset (20..40)", InputCatalog.coreSpecs().size in 20..40)
        assertNotNull(InputCatalog.byId(InputCatalog.DEFAULT_FIELD_ID))
        InputCategory.entries.forEach { cat ->
            assertTrue("Category ${cat.key} must not be empty", InputCatalog.all.any { it.category == cat })
        }
    }

    @Test
    fun multilineActionSpecsStripNoEnterActionWhilePlainMultilineKeepsIt() {
        val sendMultiline = InputCatalog.byId("action_send_multiline")!!
        assertTrue(sendMultiline.clearNoEnterAction)
        assertEquals(0, sendMultiline.effectiveImeOptions() and EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        val decodedSend = sendMultiline.decodedEditorInfo()
        assertEquals("SEND", decodedSend.imeActionName)
        assertFalse(decodedSend.noEnterAction)
        assertTrue(decodedSend.isMultiLineBitSet)

        val noEnter = InputCatalog.byId("action_no_enter_action")!!
        assertFalse(noEnter.clearNoEnterAction)
        assertTrue(noEnter.decodedEditorInfo().noEnterAction)
    }

    @Test
    fun codecAccuratelyDecodesStandardAndEcosystemEdgeBitmasks() {
        val classlessMultiline = InputCatalog.byId("edge_classless_multiline_send")!!.decodedEditorInfo()
        assertEquals("TYPE_NULL", classlessMultiline.inputClassName)
        assertTrue(classlessMultiline.isClassless)
        assertTrue(classlessMultiline.hasTextExclusiveFlags)
        assertTrue(classlessMultiline.isMultiLineBitSet)
        assertEquals("SEND", classlessMultiline.imeActionName)
        assertFalse(classlessMultiline.noEnterAction)

        val termux = InputCatalog.byId("edge_classless_visible_password")!!.decodedEditorInfo()
        assertEquals(0x00080090, termux.inputType)
        assertTrue(termux.isClassless)
        assertTrue(termux.isVisiblePasswordVariation)
        assertFalse(termux.isHiddenPasswordVariation)
        assertEquals("VISIBLE_PW", termux.variationName)
        assertTrue("NO_SUGGEST" in termux.inputFlags)

        val unknown = InputCatalog.byId("edge_unknown_class")!!.decodedEditorInfo()
        assertEquals(0xF, unknown.inputClass)
        assertTrue(unknown.inputClassName.startsWith("UNKNOWN_CLASS"))

        val signedNum = InputCatalog.byId("number_signed")!!.decodedEditorInfo()
        assertEquals("CLASS_NUMBER", signedNum.inputClassName)
        assertTrue("SIGNED" in signedNum.inputFlags)
        assertFalse("CAP_CHARS" in signedNum.inputFlags)

        val dirtyNum = InputCatalog.byId("number_dirty_multiline")!!.decodedEditorInfo()
        assertTrue("DIRTY_MULTI_LINE" in dirtyNum.inputFlags)

        val reserved = InputCatalog.byId("action_reserved_code")!!.decodedEditorInfo()
        assertEquals("RESERVED(8)", reserved.imeActionName)
    }

    @Test
    fun passwordToggleMutationAndComposableQuirksWorkCleanly() {
        val textPw = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        assertEquals(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfoCodec.computeToggledPasswordInputType(textPw, visible = true),
        )
        assertEquals(textPw, EditorInfoCodec.computeToggledPasswordInputType(textPw, visible = false))

        val numPw = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        assertEquals(
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_NORMAL,
            EditorInfoCodec.computeToggledPasswordInputType(numPw, visible = true),
        )

        val combined = InputCatalog.customSpec(
            inputType = textPw,
            quirks = setOf(EditorQuirk.PASSWORD_REBIND, EditorQuirk.UPPERCASE_STRIP_SPACE),
        )
        assertTrue(combined.hasQuirk(EditorQuirk.PASSWORD_REBIND))
        assertTrue(combined.hasQuirk(EditorQuirk.UPPERCASE_STRIP_SPACE))
        assertEquals(listOf(EditorQuirk.UPPERCASE_STRIP_SPACE), combined.displayQuirks())
    }

    @Test
    fun telemetryStoreSupportsIncrementalSeqCursorsTruncationAndListeners() {
        val store = TelemetryStore(maxCapacity = 5)
        val notifications = AtomicInteger(0)
        store.addListener { notifications.incrementAndGet() }

        for (i in 1..7) {
            store.incCommitText()
            store.record(TelemetryEventType.COMMIT_TEXT, "commit-$i", intArg = i, textArg = "t$i")
        }

        assertEquals(7, notifications.get())
        assertEquals(7L, store.latestSeq())
        assertEquals(5, store.bufferedEventCount())

        val incremental = store.readSnapshot(sinceSeq = 5L, maxEvents = 10)
        assertEquals(2, incremental.events.size)
        assertEquals(6L, incremental.events[0].seq)
        assertEquals(7L, incremental.events[1].seq)
        assertFalse(incremental.eventsTruncated)
        assertEquals(7, incremental.metrics.commitTextCount)

        val limited = store.readSnapshot(sinceSeq = 0L, maxEvents = 2)
        assertEquals(2, limited.events.size)
        assertTrue(limited.eventsTruncated)
        assertEquals(6L, limited.events[0].seq)
        assertEquals(7L, limited.events[1].seq)

        store.reset()
        assertEquals(0L, store.latestSeq())
        assertEquals(0, store.bufferedEventCount())
        assertFalse(store.hasAny())
    }

    @Test
    fun sessionOverlaySanitizesNonFiniteFontSizeAndCoversAllTransientFields() {
        assertEquals(16f, ThemeStyleProfile.MIN_FONT_SIZE_PT, 1e-5f)
        assertEquals(60f, ThemeStyleProfile.MAX_FONT_SIZE_PT, 1e-5f)
        assertEquals(
            ThemeStyleProfile.DEFAULT_FONT_SIZE_PT,
            ThemeStyleProfile.sanitizeFontSize(Float.NaN),
            1e-5f,
        )
        assertEquals(
            ThemeStyleProfile.DEFAULT_FONT_SIZE_PT,
            ThemeStyleProfile.sanitizeFontSize(Float.POSITIVE_INFINITY),
            1e-5f,
        )
        assertEquals(
            16f,
            ThemeStyleProfile.sanitizeFontSize(8f),
            1e-5f,
        )
        assertEquals(
            16f,
            ThemeStyleProfile.sanitizeFontSize(16f),
            1e-5f,
        )
        assertEquals(
            60f,
            ThemeStyleProfile.sanitizeFontSize(60f),
            1e-5f,
        )
        assertEquals(
            ThemeStyleProfile.MAX_FONT_SIZE_PT,
            ThemeStyleProfile.sanitizeFontSize(120f),
            1e-5f,
        )

        val state = SessionState(
            persistedConfig = CanvasConfig(),
            overlay = SessionOverlay(
                fontSizePt = 34f,
                backgroundPattern = CanvasPattern.RULED,
                cursorShape = CursorShape.TERMINAL_BLOCK,
                cursorVisible = false,
                hideStatusBar = true,
                reclaimStatusBarSpace = true,
                twoFingerSwipeUpUnfocus = false,
                autoFocusOnLaunch = false,
                centered = true,
            ),
        )
        val effective = state.effectiveDemoProfile(systemIsDark = false)
        assertEquals(34f, effective.fontSizePt, 1e-5f)
        assertEquals(CanvasPattern.RULED, effective.backgroundPattern)
        assertEquals(CursorShape.TERMINAL_BLOCK, effective.cursorShape)
        assertTrue(state.effectiveCursorHidden())
        assertTrue(state.effectiveStatusBarHidden())
        assertTrue(state.effectiveReclaimStatusBarSpace())
        assertTrue(state.isStatusBarSpaceReclaimed())
        assertFalse(state.effectiveTwoFingerSwipeUpUnfocus())
        assertFalse(state.effectiveAutoFocusOnLaunch())
        assertTrue(state.effectiveCentered())

        // Base persisted config must remain untouched
        assertEquals(ThemeStyleProfile.DEFAULT_FONT_SIZE_PT, state.persistedConfig.lightProfile.fontSizePt, 1e-5f)
        assertEquals(CanvasPattern.NONE, state.persistedConfig.lightProfile.backgroundPattern)
        assertTrue(state.persistedConfig.twoFingerSwipeUpUnfocus)
        assertTrue(state.persistedConfig.autoFocusOnLaunch)
        assertFalse(state.persistedConfig.hideStatusBar)
        assertFalse(state.persistedConfig.reclaimStatusBarSpace)

        // Status bar reclaim must only activate when status bar is actually hidden
        val reclaimOnly = SessionState(
            persistedConfig = CanvasConfig(hideStatusBar = false, reclaimStatusBarSpace = true),
        )
        assertFalse(reclaimOnly.effectiveStatusBarHidden())
        assertTrue(reclaimOnly.effectiveReclaimStatusBarSpace())
        assertFalse(reclaimOnly.isStatusBarSpaceReclaimed())

        val hideOnly = SessionState(
            persistedConfig = CanvasConfig(hideStatusBar = true, reclaimStatusBarSpace = false),
        )
        assertTrue(hideOnly.effectiveStatusBarHidden())
        assertFalse(hideOnly.isStatusBarSpaceReclaimed())
    }

    @Test
    fun snapshotSha256AndCustomGroupDefaultNameWorkDeterministically() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            EditorStateSnapshot.sha256Hex(""),
        )
        assertEquals("#1", CustomFieldGroup.suggestDefaultName(emptyList()))
        val g1 = CustomFieldGroup("a", "#1", listOf("text_email"))
        val g3 = CustomFieldGroup("c", "#3", listOf("text_password"))
        assertEquals("#2", CustomFieldGroup.suggestDefaultName(listOf(g1, g3)))
    }

    @Test
    fun fieldSpecSerializationRoundTripsCatalogAndCustomOverrides() {
        for (spec in InputCatalog.all) {
            val restored = FieldSpec.fromSerializedMap(spec.toSerializedMap())
            assertEquals("Round-trip mismatch for ${spec.id}", spec, restored)
        }

        val custom = InputCatalog.customSpec(
            inputType = 0x00080090,
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI,
            title = "自定义 Termux",
            hint = "raw hint",
            multiLine = true,
            isPassword = true,
            maxLength = 32,
            customActionLabel = "执行",
            customActionId = 99,
            privateImeOptions = "nm",
            clearNoEnterAction = true,
            exactRawEditorInfo = true,
            quirks = setOf(EditorQuirk.EMPTY_ECHO_RAW, EditorQuirk.UPPERCASE_STRIP_SPACE, EditorQuirk.PASSWORD_REBIND),
            sampleText = "echo hi",
        )
        assertEquals(custom, FieldSpec.fromSerializedMap(custom.toSerializedMap()))
    }

    @Test
    fun sessionOverlayClearFieldsOnlyClearsTargetedProfileFields() {
        val overlay = SessionOverlay(
            fontSizePt = 34f,
            textColor = 0xFF112233.toInt(),
            cursorShape = CursorShape.TERMINAL_BLOCK,
            cursorColor = 0xFF445566.toInt(),
            backgroundColor = 0xFF111214.toInt(),
            backgroundPattern = CanvasPattern.RULED,
            cursorVisible = false,
            centered = true,
        )

        val clearedFont = overlay.clearFields(setOf(ProfileField.FONT_SIZE))
        assertNull(clearedFont.fontSizePt)
        assertEquals(0xFF111214.toInt(), clearedFont.backgroundColor)
        assertEquals(CanvasPattern.RULED, clearedFont.backgroundPattern)
        assertEquals(false, clearedFont.cursorVisible)
        assertEquals(true, clearedFont.centered)

        val clearedAllProfile = overlay.clearFields(ProfileField.ALL)
        assertNull(clearedAllProfile.fontSizePt)
        assertNull(clearedAllProfile.textColor)
        assertNull(clearedAllProfile.cursorShape)
        assertNull(clearedAllProfile.cursorColor)
        assertNull(clearedAllProfile.backgroundColor)
        assertNull(clearedAllProfile.backgroundPattern)
        assertEquals(false, clearedAllProfile.cursorVisible)
        assertEquals(true, clearedAllProfile.centered)
    }

    @Test
    fun nightModeFlightGateRejectsStaleCancelledGenerations() {
        val gate = NightModeFlightGate()
        assertFalse(gate.isBusy())

        val gen1 = gate.tryBegin()
        assertNotNull(gen1)
        assertTrue(gate.isBusy())
        assertNull("Single-flight gate must reject concurrent request", gate.tryBegin())

        val verify1 = Runnable {}
        assertTrue(gate.attachVerify(gen1!!, verify1))

        val cancelled = gate.cancelActive()
        assertFalse(gate.isBusy())
        assertSame(verify1, cancelled.verify)
        assertFalse(gate.isCurrent(gen1))
        assertFalse("Cancelled generation must not complete", gate.completeIfCurrent(gen1))

        val gen2 = gate.tryBegin()
        assertNotNull(gen2)
        assertTrue(gate.isBusy())
        assertFalse("Stale gen1 must never clear gen2 busy state", gate.completeIfCurrent(gen1))
        assertTrue(gate.isBusy())
        assertFalse("Stale gen1 must never attach verify to gen2", gate.attachVerify(gen1, Runnable {}))

        assertTrue(gate.completeIfCurrent(gen2!!))
        assertFalse(gate.isBusy())
    }

    @Test
    fun surrogateSafeTruncationAndGraphemeSteppingNeverSplitEmojis() {
        val sample = "a😀b"
        // Index 2 falls inside the surrogate pair of 😀 (indices 1..2); must back up to 1.
        assertEquals("a", TextTruncation.truncateUtf16Safe(sample, 2))
        assertEquals("a😀", TextTruncation.truncateUtf16Safe(sample, 3))
        assertEquals(3, ProtocolEditText.stepForwardGrapheme(sample, 1))
        assertEquals(1, ProtocolEditText.stepBackwardGrapheme(sample, 3))

        val family = "x👨‍👩‍👧‍👦y"
        val afterFamily = ProtocolEditText.stepForwardGrapheme(family, 1)
        assertEquals(family.length - 1, afterFamily)
        assertEquals(1, ProtocolEditText.stepBackwardGrapheme(family, afterFamily))
    }

    @Test
    fun telemetryStorePreTruncatesLongTextArgMatchesFullBufferAndRejectsZeroCapacity() {
        val store = TelemetryStore(maxCapacity = 5)
        val huge = "a".repeat(2000)
        store.recordAndInc(
            counter = TelemetryStore.Counter.COMMIT_TEXT,
            type = TelemetryEventType.COMMIT_TEXT,
            detail = "huge",
            textArg = huge,
        )
        store.recordAndInc(
            counter = TelemetryStore.Counter.SET_SELECTION,
            type = TelemetryEventType.SET_SELECTION,
            detail = "sel",
        )
        val snap = store.readSnapshot(sinceSeq = 0L, maxEvents = 1)
        assertEquals(1, snap.events.size)
        assertTrue(snap.eventsTruncated)
        assertEquals(1, snap.metrics.commitTextCount)
        assertTrue(store.hasEventMatching(0L, setOf(TelemetryEventType.COMMIT_TEXT)))
        assertFalse(store.hasEventMatching(1L, setOf(TelemetryEventType.COMMIT_TEXT)))

        val fullSnap = store.readSnapshot(sinceSeq = 0L, maxEvents = 5)
        val firstRec = fullSnap.events.first()
        assertEquals(2000, firstRec.textArgOriginalLength)
        assertTrue((firstRec.textArg?.length ?: 0) <= com.copydeep.keyslate.protocol.ImeEventRecord.MAX_STORED_EVENT_TEXT_CHARS)

        val genBefore = store.resetGeneration()
        store.reset()
        assertEquals(genBefore + 1L, store.resetGeneration())

        var threw = false
        try {
            TelemetryStore(maxCapacity = 0)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("maxCapacity = 0 must throw IllegalArgumentException", threw)
    }
}
