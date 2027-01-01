package com.copydeep.keyslate

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.keyslate.automation.AppearancePatchRequest
import com.copydeep.keyslate.automation.EditActionRequest
import com.copydeep.keyslate.automation.FastSessionBridge
import com.copydeep.keyslate.automation.HarnessContract
import com.copydeep.keyslate.automation.HarnessRouter
import com.copydeep.keyslate.automation.HostActionRequest
import com.copydeep.keyslate.automation.HostLifecycleState
import com.copydeep.keyslate.automation.HostRegistry
import com.copydeep.keyslate.automation.HostStateEnvelope
import com.copydeep.keyslate.automation.PayloadBudget
import com.copydeep.keyslate.automation.PrepareCaseRequest
import com.copydeep.keyslate.automation.StageHost
import com.copydeep.keyslate.automation.ValidationException
import com.copydeep.keyslate.automation.WaitConditionEngine
import com.copydeep.keyslate.editor.CursorRenderer
import com.copydeep.keyslate.protocol.EditorInfoCodec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.TelemetryEventType
import com.copydeep.keyslate.protocol.TelemetryStore
import com.copydeep.keyslate.session.ProfileField
import com.copydeep.keyslate.session.SessionOverlay
import com.copydeep.keyslate.session.StageId
import com.copydeep.keyslate.session.ThemeStyleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationAndSessionTest {

    private class FakeStageHost(
        override val hostStageId: StageId,
        override var isFinishingOrDestroyed: Boolean = false,
    ) : StageHost {
        override val isResumedHost: Boolean = true
        override val recreateCount: Int = 0
        override fun captureStateEnvelope(context: Context, fieldId: String?, budget: PayloadBudget, slot: String?): HostStateEnvelope =
            error("unused in unit test")
        override fun activeTelemetryStore(fieldId: String?, slot: String?): TelemetryStore? = null
        override fun applyPrepareCase(request: PrepareCaseRequest) = Unit
        override fun applyEditAction(request: EditActionRequest) = Unit
        override fun applyHostAction(request: HostActionRequest) = Unit
        override fun applyAppearancePatch(request: AppearancePatchRequest) = Unit
        override fun applyResetSession() = Unit
    }

    @Test
    fun hostRegistryGuardsStaleOverlayDetachAndSkipsFinishingHosts() {
        val prevClock = HostRegistry.uptimeClockMs
        var nowMs = 10_000L
        HostRegistry.uptimeClockMs = { nowMs }
        val primary = FakeStageHost(StageId.DEMO)
        val overlay1 = FakeStageHost(StageId.ROTATION_RECREATE)
        val overlay2 = FakeStageHost(StageId.ROTATION_RECREATE)
        try {
            HostRegistry.attachPrimary(primary)
            HostRegistry.attachOverlay(overlay1)
            assertSame(overlay1, HostRegistry.resolveActiveHost().host)

            // Replace overlay1 with overlay2, then fire stale overlay1.onDestroy(isRecreating=true).
            // Must NOT clear overlay2 or enter RECREATING window.
            HostRegistry.attachOverlay(overlay2)
            HostRegistry.detachOverlay(overlay1, isRecreating = true)
            val afterStale = HostRegistry.resolveActiveHost()
            assertEquals(HostLifecycleState.ATTACHED, afterStale.state)
            assertSame(overlay2, afterStale.host)

            // Legitimate overlay2 recreate enters RECREATING window until clock passes 6000ms.
            HostRegistry.detachOverlay(overlay2, isRecreating = true)
            assertEquals(HostLifecycleState.RECREATING, HostRegistry.resolveActiveHost().state)
            nowMs += 7_000L
            val afterExpiry = HostRegistry.resolveActiveHost()
            assertEquals(HostLifecycleState.ATTACHED, afterExpiry.state)
            assertSame(primary, afterExpiry.host)

            // Finishing overlay falls back to live primary host cleanly.
            HostRegistry.attachOverlay(overlay2)
            overlay2.isFinishingOrDestroyed = true
            val afterFinishing = HostRegistry.resolveActiveHost()
            assertEquals(HostLifecycleState.ATTACHED, afterFinishing.state)
            assertSame(primary, afterFinishing.host)

            primary.isFinishingOrDestroyed = true
            assertNull(HostRegistry.resolvePrimaryHost())
            assertEquals(HostLifecycleState.DETACHED, HostRegistry.resolveActiveHost().state)
        } finally {
            HostRegistry.detachOverlay(overlay2, isRecreating = false)
            HostRegistry.detachPrimary(primary)
            HostRegistry.uptimeClockMs = prevClock
        }
    }

    @Test
    fun waitConditionValidatorRejectsUnknownEventTypesAndAcceptsKnown() {
        val valid = WaitConditionEngine.validateEventTypes(listOf(TelemetryEventType.COMMIT_TEXT, TelemetryEventType.KEY_EVENT))
        assertEquals(setOf(TelemetryEventType.COMMIT_TEXT, TelemetryEventType.KEY_EVENT), valid)

        var threw = false
        try {
            WaitConditionEngine.validateEventTypes(listOf("nonexistent_event_type"))
        } catch (_: ValidationException) {
            threw = true
        }
        assertTrue("Unknown eventType in wait_for must throw ValidationException", threw)
    }

    @Test
    fun sessionOverlayAppliesSessionPalettesAndClearsSelectively() {
        val base = ThemeStyleProfile.defaultLight()
        val customPal = listOf(1, 2, 3, 4, 5, 6, 7).map { 0xFF000000.toInt() or it }
        val overlay = SessionOverlay(
            textColor = 0xFF123456.toInt(),
            textPalette = customPal,
            backgroundColor = 0xFFABCDEF.toInt(),
        )
        val eff = overlay.applyTo(base)
        assertEquals(customPal, eff.textPalette)
        assertEquals(0xFF123456.toInt(), eff.textColor)

        val clearedText = overlay.clearFields(setOf(ProfileField.TEXT_COLOR))
        assertNull(clearedText.textColor)
        assertNull(clearedText.textPalette)
        assertEquals(0xFFABCDEF.toInt(), clearedText.backgroundColor)
    }

    @Test
    fun editorInfoCodecSurfacesUnknownFlagBitsAndCustomSpecGatesMultiLineOnClass() {
        val unknownInputFlag = 0x00800000
        val unknownImeFlag = 0x00400000
        val decoded = EditorInfoCodec.decode(
            inputType = InputType.TYPE_CLASS_TEXT or unknownInputFlag,
            imeOptions = EditorInfo.IME_ACTION_SEND or unknownImeFlag,
        )
        assertTrue(decoded.inputFlags.any { it.startsWith("UNKNOWN_FLAGS_") })
        assertTrue(decoded.imeFlags.any { it.startsWith("UNKNOWN_IME_FLAGS_") })

        // NUMBER class with dirty TYPE_TEXT_FLAG_MULTI_LINE bit must NOT default multiLine=true
        val dirtyNum = InputCatalog.customSpec(
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        )
        assertFalse("CLASS_NUMBER should not default multiLine=true on dirty flag", dirtyNum.multiLine)

        val textMulti = InputCatalog.customSpec(
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        )
        assertTrue(textMulti.multiLine)
    }

    @Test
    fun cursorGraphemeBoundaryAndTelemetryKeyEventSignatureDedupWork() {
        val family = "a👨‍👩‍👧‍👦b"
        assertEquals(family.length - 1, CursorRenderer.nextGraphemeBoundary(family, 1))
        val flag = "🇨🇳x"
        assertEquals(flag.length - 1, CursorRenderer.nextGraphemeBoundary(flag, 0))

        val store = TelemetryStore(maxCapacity = 8)
        store.markKeyEventSignature(downTime = 100L, eventTime = 105L, keyCode = 66, action = 0, repeatCount = 0)
        assertTrue(store.hasRecordedKeyEventSignature(100L, 105L, 66, 0, 0))
        // Rapid second tap 10ms later has distinct eventTime and must NOT be deduplicated
        assertFalse(store.hasRecordedKeyEventSignature(115L, 115L, 66, 0, 0))
        store.reset()
        assertFalse(store.hasRecordedKeyEventSignature(100L, 105L, 66, 0, 0))
    }

    @Test
    fun fastSessionBridgeTokenValidationAndBatchContractConstantsWork() {
        assertTrue(FastSessionBridge.validateToken("abc123def456", "abc123def456"))
        assertFalse(FastSessionBridge.validateToken("abc123def456", "abc123def457"))
        assertFalse(FastSessionBridge.validateToken("abc123def456", "abc123def4567"))
        assertFalse(FastSessionBridge.validateToken("", ""))
        assertFalse(FastSessionBridge.validateToken("abc", ""))
        assertEquals("batch", HarnessContract.METHOD_BATCH)
        assertEquals("session_bridge", HarnessContract.METHOD_SESSION_BRIDGE)
        assertTrue(HarnessRouter.MAX_BATCH_STEPS >= 84)
        assertTrue(FastSessionBridge.DEFAULT_IDLE_TIMEOUT_MS in FastSessionBridge.MIN_IDLE_TIMEOUT_MS..FastSessionBridge.MAX_IDLE_TIMEOUT_MS)
    }
}
