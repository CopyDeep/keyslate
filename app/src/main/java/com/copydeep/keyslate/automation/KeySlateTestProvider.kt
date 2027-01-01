package com.copydeep.keyslate.automation

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process

/**
 * Release-safe caller authorization policy (Scheme A):
 * - Debug builds (`FLAG_DEBUGGABLE`) remain open to all callers for local inter-app development.
 * - Release builds allow ADB shell (`SHELL_UID`), root (`ROOT_UID`), self (`myUid`), and
 *   same-signature apps (`SIGNATURE_MATCH`), rejecting arbitrary third-party apps.
 */
internal object CallerAuthGate {
    fun isCallerAllowed(
        isDebuggable: Boolean,
        callingUid: Int,
        myUid: Int,
        signatureMatches: () -> Boolean,
    ): Boolean {
        if (isDebuggable) return true
        if (callingUid == Process.SHELL_UID || callingUid == Process.ROOT_UID || callingUid == myUid) {
            return true
        }
        return signatureMatches()
    }
}

/**
 * Thin exported synchronous RPC `ContentProvider` delegating to [HarnessRouter].
 * Every exception is caught and mapped into a structured Protocol v1.0 error response.
 */
class KeySlateTestProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return HarnessRouter.errorBundle(
            HarnessContract.ErrorCode.INTERNAL_ERROR,
            "ContentProvider context unavailable",
        )
        val isDebuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val callingUid = Binder.getCallingUid()
        val myUid = Process.myUid()
        val allowed = CallerAuthGate.isCallerAllowed(
            isDebuggable = isDebuggable,
            callingUid = callingUid,
            myUid = myUid,
            signatureMatches = {
                runCatching {
                    ctx.packageManager.checkSignatures(myUid, callingUid) == PackageManager.SIGNATURE_MATCH
                }.getOrDefault(false)
            },
        )
        if (!allowed) {
            return HarnessRouter.errorBundle(
                HarnessContract.ErrorCode.PERMISSION_DENIED,
                "Release build restricts KeySlateTestProvider to ADB shell, root, self, or same-signature callers (callingUid=$callingUid).",
                encodeB64 = ParamValidator.wantsBase64Response(extras, null),
            )
        }
        return HarnessRouter.handleCall(ctx, method, arg, extras)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
