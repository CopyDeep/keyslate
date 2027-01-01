package com.copydeep.keyslate

import android.os.Process
import com.copydeep.keyslate.automation.CallerAuthGate
import com.copydeep.keyslate.automation.HarnessContract
import com.copydeep.keyslate.automation.ParamValidator
import com.copydeep.keyslate.automation.ValidationException
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.HostTriggerRule
import com.copydeep.keyslate.protocol.InputConnectionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ParamValidatorTest {

    @Test
    fun flexibleIntParsingSupportsHexAndDecimal() {
        assertEquals(0x20000, ParamValidator.parseFlexibleInt("0x20000"))
        assertEquals(0x00080090, ParamValidator.parseFlexibleInt("0x00080090"))
        assertEquals(42, ParamValidator.parseFlexibleInt("42"))
    }

    @Test
    fun editorQuirkParsingSupportsMultipleComposableQuirks() {
        val parsed = EditorQuirk.parseSet(listOf("raw_strict", "uppercase_strip_space", "password_rebind"))
        assertEquals(
            setOf(EditorQuirk.RAW_STRICT, EditorQuirk.UPPERCASE_STRIP_SPACE, EditorQuirk.PASSWORD_REBIND),
            parsed,
        )
    }

    @Test
    fun protocolV1ErrorCodesAreWellDefined() {
        val codes = HarnessContract.ErrorCode.entries.map { it.code }.toSet()
        assertTrue("INVALID_JSON" in codes)
        assertTrue("INVALID_ARGUMENT" in codes)
        assertTrue("HOST_RECREATING" in codes)
        assertTrue("MAIN_THREAD_TIMEOUT" in codes)
        assertTrue("PERMISSION_DENIED" in codes)
    }

    @Test
    fun validationExceptionCarriesStructuredErrorCode() {
        try {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "bad value")
        } catch (ve: ValidationException) {
            assertEquals(HarnessContract.ErrorCode.INVALID_ARGUMENT, ve.errorCode)
            assertEquals("bad value", ve.message)
            return
        }
        fail("Expected ValidationException")
    }

    @Test
    fun inputConnectionPolicyAndTriggerModelNormalizationWorks() {
        assertEquals(
            InputConnectionPolicy.METHOD_GET_SURROUNDING_TEXT,
            InputConnectionPolicy.normalizeContextMethod("getsurroundingtext"),
        )
        assertEquals(
            InputConnectionPolicy.METHOD_TAKE_SNAPSHOT,
            InputConnectionPolicy.normalizeContextMethod("takeSnapshot"),
        )
        assertEquals(
            InputConnectionPolicy.METHOD_GET_CURSOR_CAPS_MODE,
            InputConnectionPolicy.normalizeContextMethod("getCursorCapsMode"),
        )
        assertNull(InputConnectionPolicy.normalizeContextMethod("unknownMethod"))
        assertEquals(
            InputConnectionPolicy.METHOD_SET_SELECTION,
            InputConnectionPolicy.normalizeRejectableMethod("SETSELECTION"),
        )
        assertNull(InputConnectionPolicy.normalizeRejectableMethod("notRejectable"))
        assertTrue(HostTriggerRule.ACTION_CANCEL_COMPOSING in HostTriggerRule.ALLOWED_ACTIONS)
        assertTrue(HostTriggerRule.ACTION_FOCUS_OTHER_SLOT in HostTriggerRule.ALLOWED_ACTIONS)
        assertNotNull(InputConnectionPolicy.NONE)
    }

    @Test
    fun base64Utf8RoundTripPreservesChineseAndQuotesWithoutEscaping() {
        val raw = """{"text":"你好 \"KeySlate\" & \$100","action":"set_text"}"""
        val encoded = ParamValidator.encodeBase64Utf8(raw)
        assertTrue(encoded.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '=' })
        assertEquals(raw, ParamValidator.decodeBase64Utf8(encoded, "payloadB64"))
    }

    @Test
    fun strictBase64AndIntegerBoundsRejectMalformedInputs() {
        var b64Threw = false
        try {
            ParamValidator.decodeBase64Utf8("not!valid@base64###", "payloadB64")
        } catch (ve: ValidationException) {
            b64Threw = ve.errorCode == HarnessContract.ErrorCode.INVALID_ARGUMENT
        }
        assertTrue("Malformed Base64 must fail strictly", b64Threw)

        assertEquals(0x80000000.toInt(), ParamValidator.parseFlexibleInt("0x80000000"))
        assertNull("9-digit hex overflows 32-bit int", ParamValidator.parseFlexibleInt("0x100000000"))
        assertNull("Non-hex digits must fail", ParamValidator.parseFlexibleInt("0x123Z"))

        var fracThrew = false
        try {
            ParamValidator.parseIntOrHexValue(12.5, "frac")
        } catch (_: ValidationException) {
            fracThrew = true
        }
        assertTrue("Fractional float must not silently truncate to int", fracThrew)

        var overflowThrew = false
        try {
            ParamValidator.parseIntOrHexValue(0x1_0000_0000L, "big")
        } catch (_: ValidationException) {
            overflowThrew = true
        }
        assertTrue("Long exceeding unsigned 32-bit must throw ValidationException", overflowThrew)

        var budgetThrew = false
        try {
            ParamValidator.buildValidatedPayloadBudget(maxEvents = -1)
        } catch (_: ValidationException) {
            budgetThrew = true
        }
        assertTrue("Negative maxEvents must throw ValidationException", budgetThrew)

        var seqThrew = false
        try {
            ParamValidator.buildValidatedPayloadBudget(sinceSeq = -5L)
        } catch (_: ValidationException) {
            seqThrew = true
        }
        assertTrue("Negative sinceSeq must throw ValidationException", seqThrew)
    }

    @Test
    fun callerAuthGateEnforcesReleaseSchemeAPolicy() {
        val myUid = 10200
        val foreignUid = 10333
        // Debug builds always allow
        assertTrue(CallerAuthGate.isCallerAllowed(isDebuggable = true, callingUid = foreignUid, myUid = myUid) { false })
        // Release allows shell, root, self, and same-signature
        assertTrue(CallerAuthGate.isCallerAllowed(isDebuggable = false, callingUid = Process.SHELL_UID, myUid = myUid) { false })
        assertTrue(CallerAuthGate.isCallerAllowed(isDebuggable = false, callingUid = Process.ROOT_UID, myUid = myUid) { false })
        assertTrue(CallerAuthGate.isCallerAllowed(isDebuggable = false, callingUid = myUid, myUid = myUid) { false })
        assertTrue(CallerAuthGate.isCallerAllowed(isDebuggable = false, callingUid = foreignUid, myUid = myUid) { true })
        // Release rejects untrusted third-party callers
        assertFalse(CallerAuthGate.isCallerAllowed(isDebuggable = false, callingUid = foreignUid, myUid = myUid) { false })
    }
}
