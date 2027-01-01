package com.copydeep.keyslate.automation

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.Settings
import android.view.inputmethod.EditorInfo
import com.copydeep.keyslate.RotationRecreateActivity
import com.copydeep.keyslate.design.UiMetrics
import com.copydeep.keyslate.i18n.CatalogL10n
import com.copydeep.keyslate.i18n.LanguageResolver
import com.copydeep.keyslate.i18n.ResolvedLanguage
import com.copydeep.keyslate.protocol.EditorQuirk
import com.copydeep.keyslate.protocol.FieldSpec
import com.copydeep.keyslate.protocol.InputCatalog
import com.copydeep.keyslate.protocol.InputCategory
import com.copydeep.keyslate.session.ConfigRepository
import com.copydeep.keyslate.session.CustomFieldGroup
import com.copydeep.keyslate.session.StageId
import com.copydeep.keyslate.session.SystemNightModeController
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Unified Protocol v1.0 RPC router handling schema discovery, atomic test case preparation,
 * event-driven waiting, host actions, and defensive main-thread dispatch.
 */
object HarnessRouter {
    const val MAX_BATCH_STEPS = 128
    private const val EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE"
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val groupMutationLock = Any()

    fun handleCall(
        context: Context,
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle {
        var encodeB64 = ParamValidator.wantsBase64Response(extras, null)
        return try {
            val req = ParamValidator.parseRequestObject(arg, extras)
            encodeB64 = ParamValidator.wantsBase64Response(extras, req)
            dispatchRequest(
                context = context,
                method = method,
                req = req,
                arg = arg,
                encodeB64 = encodeB64,
                allowBatch = true,
                allowBridgeStart = true,
            )
        } catch (ve: ValidationException) {
            errorBundle(ve.errorCode, ve.message, encodeB64 = encodeB64)
        } catch (t: Throwable) {
            errorBundle(
                HarnessContract.ErrorCode.INTERNAL_ERROR,
                "${t.javaClass.simpleName}: ${t.message ?: "unexpected error"}",
                encodeB64 = encodeB64,
            )
        }
    }

    internal fun dispatchRequest(
        context: Context,
        method: String,
        req: JSONObject,
        arg: String? = null,
        encodeB64: Boolean = false,
        allowBatch: Boolean = true,
        allowBridgeStart: Boolean = true,
    ): Bundle = try {
        when (method) {
            HarnessContract.METHOD_DESCRIBE -> handleDescribe(context, encodeB64)
            HarnessContract.METHOD_PING -> handlePing(context, encodeB64)
            HarnessContract.METHOD_LIST_FIELDS -> handleListFields(context, arg, req, encodeB64)
            HarnessContract.METHOD_MANAGE_GROUPS -> handleManageGroups(context, arg, req, encodeB64)
            HarnessContract.METHOD_SET_CLIPBOARD -> handleSetClipboard(context, arg, req, encodeB64)
            HarnessContract.METHOD_WAIT_FOR -> handleWaitFor(context, req, encodeB64)
            HarnessContract.METHOD_GET_STATE -> handleGetState(context, arg, req, encodeB64)
            HarnessContract.METHOD_PREPARE_CASE -> handlePrepareCase(context, arg, req, encodeB64)
            HarnessContract.METHOD_EDIT_ACTION -> handleEditAction(context, arg, req, encodeB64)
            HarnessContract.METHOD_HOST_ACTION -> handleHostAction(context, arg, req, encodeB64)
            HarnessContract.METHOD_UI_ACTION -> handleUiAction(context, arg, req, encodeB64)
            HarnessContract.METHOD_SET_APPEARANCE -> handleSetAppearance(context, req, encodeB64)
            HarnessContract.METHOD_RESET_SESSION -> handleResetSession(context, encodeB64)
            HarnessContract.METHOD_BATCH -> {
                if (!allowBatch) {
                    errorBundle(
                        HarnessContract.ErrorCode.INVALID_ARGUMENT,
                        "Nested 'batch' calls are not allowed.",
                        encodeB64 = encodeB64,
                    )
                } else {
                    handleBatch(context, req, encodeB64)
                }
            }
            HarnessContract.METHOD_SESSION_BRIDGE -> handleSessionBridge(context, req, allowBridgeStart, encodeB64)
            else -> errorBundle(
                HarnessContract.ErrorCode.UNKNOWN_METHOD,
                "Unknown method: $method",
                encodeB64 = encodeB64,
            )
        }
    } catch (ve: ValidationException) {
        errorBundle(ve.errorCode, ve.message, encodeB64 = encodeB64)
    } catch (t: Throwable) {
        errorBundle(
            HarnessContract.ErrorCode.INTERNAL_ERROR,
            "${t.javaClass.simpleName}: ${t.message ?: "unexpected error"}",
            encodeB64 = encodeB64,
        )
    }

    private fun handleSessionBridge(
        context: Context,
        req: JSONObject,
        allowBridgeStart: Boolean,
        encodeB64: Boolean,
    ): Bundle {
        val action = ParamValidator.optString(req, "action")?.lowercase() ?: "status"
        val json = when (action) {
            "start" -> {
                if (!allowBridgeStart) {
                    return errorBundle(
                        HarnessContract.ErrorCode.INVALID_ARGUMENT,
                        "session_bridge 'start' must be invoked via ContentProvider.",
                        encodeB64 = encodeB64,
                    )
                }
                val idleMs = ParamValidator.optLong(req, "idleTimeoutMs")
                    ?: FastSessionBridge.DEFAULT_IDLE_TIMEOUT_MS
                FastSessionBridge.start(context, idleMs)
            }
            "status" -> FastSessionBridge.status()
            "stop" -> FastSessionBridge.stop()
            else -> return errorBundle(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "Unknown session_bridge action: $action (expected start|status|stop)",
                encodeB64 = encodeB64,
            )
        }
        return okBundle(json, encodeB64 = encodeB64)
    }

    private fun handleBatch(
        context: Context,
        req: JSONObject,
        encodeB64: Boolean,
    ): Bundle {
        val steps = req.optJSONArray("steps")
            ?: return errorBundle(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "batch requires a 'steps' JSON array.",
                encodeB64 = encodeB64,
            )
        if (steps.length() == 0 || steps.length() > MAX_BATCH_STEPS) {
            return errorBundle(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "batch 'steps' count must be in 1..$MAX_BATCH_STEPS (got ${steps.length()}).",
                encodeB64 = encodeB64,
            )
        }
        val stopOnError = ParamValidator.optBoolean(req, "stopOnError") ?: true
        val defaultCompact = ParamValidator.optBoolean(req, "compact") ?: false
        val startMs = android.os.SystemClock.elapsedRealtime()
        val results = JSONArray()
        var completed = 0
        var failedIndex = -1
        var lastSeq = 0L

        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i)
                ?: return errorBundle(
                    HarnessContract.ErrorCode.INVALID_ARGUMENT,
                    "batch step[$i] must be a JSON object.",
                    encodeB64 = encodeB64,
                )
            val method = ParamValidator.optString(step, "method")
                ?: return errorBundle(
                    HarnessContract.ErrorCode.INVALID_ARGUMENT,
                    "batch step[$i] missing 'method'.",
                    encodeB64 = encodeB64,
                )
            val stepPayload = step.optJSONObject("payload") ?: JSONObject()
            val stepCompact = ParamValidator.optBoolean(step, "compact") ?: defaultCompact
            val stepBundle = dispatchRequest(
                context = context,
                method = method,
                req = stepPayload,
                arg = null,
                encodeB64 = false,
                allowBatch = false,
                allowBridgeStart = false,
            )
            lastSeq = stepBundle.getLong(HarnessContract.KEY_SEQ, lastSeq)
            val stepOk = stepBundle.getBoolean(HarnessContract.KEY_OK, false)
            val rawJson = stepBundle.getString(HarnessContract.KEY_JSON)
            val parsed = runCatching { if (rawJson != null) JSONObject(rawJson) else JSONObject() }
                .getOrElse { JSONObject() }
            results.put(if (stepCompact) compactBatchStepResult(parsed) else parsed)
            completed++
            if (!stepOk && failedIndex < 0) {
                failedIndex = i
                if (stopOnError) break
            }
        }

        val elapsedMs = (android.os.SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        val out = JSONObject().apply {
            put("ok", failedIndex < 0)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            if (failedIndex >= 0) {
                put("errorCode", results.optJSONObject(failedIndex)?.optString("errorCode") ?: HarnessContract.ErrorCode.INTERNAL_ERROR.code)
                put("errorMessage", results.optJSONObject(failedIndex)?.optString("errorMessage") ?: "batch step[$failedIndex] failed")
            }
            put("totalSteps", steps.length())
            put("completedSteps", completed)
            put("failedIndex", failedIndex)
            put("elapsedMs", elapsedMs)
            put("results", results)
        }
        return if (failedIndex < 0) {
            okBundle(out, seq = lastSeq, encodeB64 = encodeB64)
        } else {
            val jsonText = out.toString()
            Bundle().apply {
                putBoolean(HarnessContract.KEY_OK, false)
                putString(HarnessContract.KEY_PROTOCOL_VERSION, HarnessContract.PROTOCOL_VERSION)
                putString(HarnessContract.KEY_ERROR_CODE, out.optString("errorCode"))
                putString(HarnessContract.KEY_ERROR_MESSAGE, out.optString("errorMessage"))
                putLong(HarnessContract.KEY_SEQ, lastSeq)
                if (encodeB64) {
                    putString(HarnessContract.KEY_JSON_B64, ParamValidator.encodeBase64Utf8(jsonText))
                } else {
                    putString(HarnessContract.KEY_JSON, jsonText)
                }
            }
        }
    }

    internal fun compactBatchStepResult(stepResult: JSONObject): JSONObject {
        val copy = JSONObject(stepResult.toString())
        copy.remove("appearance")
        copy.optJSONObject("editor")?.let { ed ->
            ed.remove("events")
            ed.remove("actualEditorInfo")
        }
        return copy
    }

    private fun resolveActiveLanguage(context: Context): ResolvedLanguage {
        val activeHost = HostRegistry.resolveActiveHost().host ?: HostRegistry.resolvePrimaryHost()
        if (activeHost != null) {
            return activeHost.currentResolvedLanguage
        }
        val pref = ConfigRepository(context).loadConfig().language
        return LanguageResolver.resolve(context, pref)
    }

    private fun handleDescribe(context: Context, encodeB64: Boolean): Bundle {
        val (verName, verCode) = readPackageVersion(context)
        val lang = resolveActiveLanguage(context)
        val json = HarnessContract.buildDescribeJson(verName, verCode, lang)
        return okBundle(json, encodeB64 = encodeB64)
    }

    private fun handlePing(context: Context, encodeB64: Boolean): Bundle {
        val (verName, verCode) = readPackageVersion(context)
        val resolved = HostRegistry.resolveActiveHost()
        val metrics = UiMetrics.fromContext(context)
        val currentIme = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()

        val json = JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("appVersionName", verName)
            put("appVersionCode", verCode)
            put("hostState", resolved.state.key)
            put("currentIme", currentIme ?: JSONObject.NULL)
            put("screenWidthPx", metrics.displayWidthPx)
            put("screenHeightPx", metrics.displayHeightPx)
            put("densityDpi", metrics.systemDensityDpi)
            put("fontScale", metrics.systemFontScale.toDouble())
            put("effectiveScale", metrics.scale.toDouble())
        }

        val host = resolved.host
        if (host != null) {
            val hostMeta = runOnMainSyncCancellable {
                JSONObject().apply {
                    put("isResumed", host.isResumedHost)
                    put("stage", host.hostStageId.key)
                    put("recreateCount", host.recreateCount)
                }
            }
            if (hostMeta != null) {
                json.put("isResumed", hostMeta.optBoolean("isResumed"))
                json.put("stage", hostMeta.optString("stage"))
                json.put("recreateCount", hostMeta.optInt("recreateCount"))
            }
        } else {
            json.put("isResumed", false)
            json.put("stage", JSONObject.NULL)
            json.put("recreateCount", 0)
        }
        return okBundle(json, encodeB64 = encodeB64)
    }

    private fun extractRawArg(arg: String?): String? =
        arg?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("{") && !it.startsWith("b64:", ignoreCase = true) }

    private fun validateOptionalFieldId(fieldId: String?) {
        if (fieldId != null && fieldId != InputCatalog.CUSTOM_FIELD_ID && InputCatalog.byId(fieldId) == null) {
            throw ValidationException(HarnessContract.ErrorCode.FIELD_NOT_FOUND, "Unknown fieldId: $fieldId")
        }
    }

    private fun validateBenchFilterKey(context: Context, filterKey: String?) {
        if (filterKey == null) return
        if (filterKey.equals("all", ignoreCase = true) ||
            filterKey.equals("core", ignoreCase = true) ||
            filterKey == "全部" ||
            filterKey == "核心" ||
            InputCategory.fromKey(filterKey) != null
        ) {
            return
        }
        val groups = ConfigRepository(context).loadCustomGroups()
        val matched = groups.any { it.id.equals(filterKey, ignoreCase = true) || it.name.equals(filterKey, ignoreCase = true) }
        if (!matched) {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown bench filter/category/group: $filterKey")
        }
    }

    private fun closeOverlayIfActiveAndAwaitPrimary(
        context: Context,
        timeoutMs: Long,
        encodeB64: Boolean,
    ): Bundle? {
        val resolved = HostRegistry.resolveActiveHost()
        val overlay = resolved.host?.takeIf { it.hostStageId == StageId.ROTATION_RECREATE } ?: return null
        val closed = runOnMainSyncCancellable {
            overlay.applyHostAction(HostActionRequest(action = "close_rotation"))
            true
        }
        if (closed == null) {
            return errorBundle(HarnessContract.ErrorCode.MAIN_THREAD_TIMEOUT, "Timed out closing RotationRecreateActivity", encodeB64 = encodeB64)
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val waited = WaitConditionEngine.awaitCondition(
                context = context,
                spec = WaitConditionSpec(
                    hostReady = true,
                    excludedStage = StageId.ROTATION_RECREATE,
                    timeoutMs = timeoutMs,
                ),
                runOnMain = { block -> runOnMainSyncCancellable { block() } },
            )
            if (!waited.matched && HostRegistry.resolvePrimaryHost() == null) {
                return errorBundle(
                    HarnessContract.ErrorCode.HOST_NOT_ATTACHED,
                    "Timed out returning to primary host after closing RotationRecreateActivity",
                    encodeB64 = encodeB64,
                )
            }
        }
        return null
    }

    private fun handleListFields(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle {
        val rawArg = extractRawArg(arg)
        val groupKey = ParamValidator.optNonBlankString(req, "group")
        val scope = ParamValidator.optNonBlankString(req, "scope") ?: if (groupKey == null) rawArg else null
        val categoryKey = ParamValidator.optNonBlankString(req, "category")
        val quirkKey = ParamValidator.optNonBlankString(req, "quirk")
        val quirk = quirkKey?.let {
            EditorQuirk.fromKey(it)
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown quirk: $it")
        }

        val specs: List<FieldSpec> = if (groupKey != null) {
            val customGroups = ConfigRepository(context).loadCustomGroups()
            val matchedCustom = customGroups.firstOrNull {
                it.id.equals(groupKey, ignoreCase = true) || it.name.equals(groupKey, ignoreCase = true)
            }
            when {
                matchedCustom != null -> matchedCustom.fieldIds
                    .mapNotNull { InputCatalog.byId(it) }
                    .filter { quirk == null || it.hasQuirk(quirk) }
                groupKey.equals("core", ignoreCase = true) || groupKey == "核心" ->
                    InputCatalog.filter(coreOnly = true, quirk = quirk)
                groupKey.equals("all", ignoreCase = true) || groupKey == "全部" ->
                    InputCatalog.filter(quirk = quirk)
                else -> {
                    val cat = InputCategory.fromKey(groupKey)
                        ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown group/category: $groupKey")
                    InputCatalog.filter(category = cat, quirk = quirk)
                }
            }
        } else {
            val coreOnly = scope.equals("core", ignoreCase = true) || scope == "核心"
            val category = when {
                categoryKey != null -> InputCategory.fromKey(categoryKey)
                    ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown category: $categoryKey")
                !coreOnly && scope != null && !scope.equals("all", ignoreCase = true) ->
                    InputCategory.fromKey(scope)
                        ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown scope/category: $scope")
                else -> null
            }
            InputCatalog.filter(category = category, coreOnly = coreOnly, quirk = quirk)
        }

        val lang = resolveActiveLanguage(context)
        val arr = JSONArray()
        specs.forEach { arr.put(it.toCatalogJson(lang)) }
        val json = JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("resolvedLanguage", lang.key)
            put("count", specs.size)
            put("fields", arr)
        }
        return okBundle(json, encodeB64 = encodeB64)
    }

    private fun handleManageGroups(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle =
        synchronized(groupMutationLock) {
            val rawArg = extractRawArg(arg)
            val action = (ParamValidator.optNonBlankString(req, "action") ?: rawArg ?: "list").lowercase()
            val repo = ConfigRepository(context)
            val current = repo.loadCustomGroups().toMutableList()

            fun persistGroups(updated: List<CustomFieldGroup>) {
                val primary = HostRegistry.resolvePrimaryHost()
                if (primary != null) {
                    val synced = runOnMainSyncCancellable {
                        primary.applyCustomGroupsUpdate(updated)
                        true
                    }
                    if (synced != null) return
                    throw ValidationException(
                        HarnessContract.ErrorCode.MAIN_THREAD_TIMEOUT,
                        "Timed out synchronizing custom groups with active host",
                    )
                }
                repo.saveCustomGroups(updated)
            }

        fun parseValidatedFieldIds(required: Boolean): List<String>? {
            val rawIds = ParamValidator.optStringList(req, "fieldIds")
            if (rawIds == null) {
                if (required) {
                    throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'fieldIds' is required")
                }
                return null
            }
            val dedup = LinkedHashSet<String>()
            rawIds.forEach { fid ->
                if (InputCatalog.byId(fid) == null) {
                    throw ValidationException(HarnessContract.ErrorCode.FIELD_NOT_FOUND, "Unknown fieldId in fieldIds: $fid")
                }
                dedup += fid
            }
            if (dedup.isEmpty()) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'fieldIds' must not be empty")
            }
            return dedup.toList()
        }

        fun findGroupIndex(key: String?): Int {
            if (key.isNullOrBlank()) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'groupId' is required")
            }
            return current.indexOfFirst { it.id.equals(key, ignoreCase = true) || it.name.equals(key, ignoreCase = true) }
        }

        var affectedGroup: CustomFieldGroup? = null
        when (action) {
            "list" -> Unit
            "create" -> {
                val fieldIds = parseValidatedFieldIds(required = true)!!
                val rawName = ParamValidator.optNonBlankString(req, "name")
                    ?: CustomFieldGroup.suggestDefaultName(current)
                val created = CustomFieldGroup(
                    id = "grp_${UUID.randomUUID().toString().take(8)}",
                    name = rawName.take(CustomFieldGroup.MAX_NAME_LENGTH),
                    fieldIds = fieldIds,
                )
                current += created
                persistGroups(current)
                affectedGroup = created
            }
            "update" -> {
                val key = ParamValidator.optNonBlankString(req, "groupId")
                    ?: ParamValidator.optNonBlankString(req, "id")
                val idx = findGroupIndex(key)
                if (idx < 0) {
                    throw ValidationException(HarnessContract.ErrorCode.FIELD_NOT_FOUND, "Custom group not found: $key")
                }
                val existing = current[idx]
                val nextName = ParamValidator.optNonBlankString(req, "name")?.take(CustomFieldGroup.MAX_NAME_LENGTH)
                    ?: existing.name
                val nextIds = parseValidatedFieldIds(required = false) ?: existing.fieldIds
                val updated = existing.copy(name = nextName, fieldIds = nextIds)
                current[idx] = updated
                persistGroups(current)
                affectedGroup = updated
            }
            "rename" -> {
                val key = ParamValidator.optNonBlankString(req, "groupId")
                    ?: ParamValidator.optNonBlankString(req, "id")
                val idx = findGroupIndex(key)
                if (idx < 0) {
                    throw ValidationException(HarnessContract.ErrorCode.FIELD_NOT_FOUND, "Custom group not found: $key")
                }
                val nextName = ParamValidator.optNonBlankString(req, "name")?.take(CustomFieldGroup.MAX_NAME_LENGTH)
                    ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'name' is required for rename")
                val updated = current[idx].copy(name = nextName)
                current[idx] = updated
                persistGroups(current)
                affectedGroup = updated
            }
            "delete" -> {
                val key = ParamValidator.optNonBlankString(req, "groupId")
                    ?: ParamValidator.optNonBlankString(req, "id")
                    ?: ParamValidator.optNonBlankString(req, "name")
                val idx = findGroupIndex(key)
                if (idx < 0) {
                    throw ValidationException(HarnessContract.ErrorCode.FIELD_NOT_FOUND, "Custom group not found: $key")
                }
                affectedGroup = current.removeAt(idx)
                persistGroups(current)
            }
            else -> throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown manage_groups action: $action")
        }

        val customArr = JSONArray()
        current.forEach { g ->
            customArr.put(
                g.toJson().apply { put("count", g.fieldIds.size) },
            )
        }
        val lang = resolveActiveLanguage(context)
        val categoriesArr = JSONArray()
        InputCategory.entries.forEach { cat ->
            val catSpecs = InputCatalog.filter(category = cat)
            categoriesArr.put(
                JSONObject().apply {
                    put("key", cat.key)
                    put("title", CatalogL10n.categoryTitle(cat, lang))
                    put("shortTitle", CatalogL10n.categoryShortTitle(cat, lang))
                    put("count", catSpecs.size)
                    put("fieldIds", JSONArray(catSpecs.map { it.id }))
                },
            )
        }

        val json = JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("action", action)
            if (affectedGroup != null) {
                put("group", affectedGroup.toJson().apply { put("count", affectedGroup.fieldIds.size) })
            }
            put("customGroups", customArr)
            put("builtIn", JSONObject().apply {
                put("coreFieldIds", JSONArray(InputCatalog.coreSpecs().map { it.id }))
                put("coreCount", InputCatalog.coreSpecs().size)
                put("allCount", InputCatalog.all.size)
                put("categories", categoriesArr)
            })
        }
        okBundle(json, encodeB64 = encodeB64)
    }

    private fun handleGetState(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle {
        val fieldId = ParamValidator.optNonBlankString(req, "fieldId") ?: extractRawArg(arg)
        validateOptionalFieldId(fieldId)
        val slot = ParamValidator.optSlot(req, "slot")
        val budget = ParamValidator.parsePayloadBudget(req)
        return withActiveHost(encodeB64) { host ->
            val envelope = host.captureStateEnvelope(context, fieldId, budget, slot)
            okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
        }
    }

    private fun handleWaitFor(context: Context, req: JSONObject, encodeB64: Boolean): Bundle {
        val spec = WaitConditionEngine.parseWaitSpec(req)
        val outcome = WaitConditionEngine.awaitCondition(
            context = context,
            spec = spec,
            runOnMain = { block -> runOnMainSyncCancellable { block() } },
        )
        val json = outcome.envelope?.toJson(spec.budget) ?: JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("host", JSONObject().put("state", outcome.hostState.key))
        }
        json.put("matched", outcome.matched)
        json.put("waitedMs", outcome.waitedMs)
        return okBundle(json, seq = outcome.envelope?.editor?.latestSeq ?: 0L, encodeB64 = encodeB64)
    }

    private fun handlePrepareCase(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle {
        val targetStage = ParamValidator.optStageId(req, "stage")
        val slot = ParamValidator.optSlot(req, "slot")
        val dualSlot = ParamValidator.optBoolean(req, "dualSlot")
        val fieldIdArg = extractRawArg(arg)
        val spec = parseOptionalFieldSpec(req, fieldIdArg)
        if (targetStage == StageId.BENCH && spec != null && spec.id == InputCatalog.CUSTOM_FIELD_ID) {
            throw ValidationException(
                HarnessContract.ErrorCode.INVALID_ARGUMENT,
                "Bench stage requires a catalog fieldId; custom inputType without fieldId is only supported on demo or rotation_recreate",
            )
        }
        val note = ParamValidator.optString(req, "note")
        val icPolicy = ParamValidator.optInputConnectionPolicy(req, "icPolicy")
        val triggers = ParamValidator.optTriggers(req, "triggers")
        val secondarySetup = req.optJSONObject("secondary")?.let { secObj ->
            SecondarySlotSetup(
                spec = parseOptionalFieldSpec(secObj, null),
                note = ParamValidator.optString(secObj, "note"),
                icPolicy = ParamValidator.optInputConnectionPolicy(secObj, "icPolicy"),
                triggers = ParamValidator.optTriggers(secObj, "triggers"),
                text = ParamValidator.decodeOptionalText(secObj),
                selectionStart = ParamValidator.optIntOrHex(secObj, "selectionStart"),
                selectionEnd = ParamValidator.optIntOrHex(secObj, "selectionEnd"),
                useSample = ParamValidator.optBoolean(secObj, "useSample") ?: false,
                clear = ParamValidator.optBoolean(secObj, "clear") ?: true,
                resetEvents = ParamValidator.optBoolean(secObj, "resetEvents") ?: true,
            )
        }
        val category = ParamValidator.optNonBlankString(req, "category")
        if (targetStage == StageId.BENCH) {
            validateBenchFilterKey(context, category)
        }
        val appearanceObj = req.optJSONObject("appearance")
        val appearance = appearanceObj?.let(::parseAppearancePatch)
        val clipboardObj = req.optJSONObject("clipboard")
        val text = ParamValidator.decodeOptionalText(req)
        val selStart = ParamValidator.optIntOrHex(req, "selectionStart")
        val selEnd = ParamValidator.optIntOrHex(req, "selectionEnd")
        val useSample = ParamValidator.optBoolean(req, "useSample") ?: false
        val clear = ParamValidator.optBoolean(req, "clear") ?: true
        val resetEvents = ParamValidator.optBoolean(req, "resetEvents") ?: true
        val focus = ParamValidator.optBoolean(req, "focus") ?: true
        val showIme = ParamValidator.optBoolean(req, "showIme") ?: true
        val waitForIc = ParamValidator.optBoolean(req, "waitForInputConnection") ?: false
        val timeoutMs = ParamValidator.parseTimeoutMs(req)
        val budget = ParamValidator.parsePayloadBudget(req)

        if (clipboardObj != null) {
            if (ParamValidator.optBoolean(clipboardObj, "clear") == true) {
                val clipErr = clearClipboardSync(context, encodeB64)
                if (clipErr != null) return clipErr
            } else {
                val clipText = ParamValidator.decodeOptionalText(clipboardObj)
                    ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "clipboard.text or clipboard.textB64 required")
                val sensitive = ParamValidator.optBoolean(clipboardObj, "sensitive") ?: false
                val clipResult = writeClipboardSync(context, clipText, sensitive, encodeB64)
                if (clipResult != null) return clipResult
            }
        }

        // Coordinate dual-host transitions cleanly before applying PrepareCaseRequest.
        if (targetStage == StageId.ROTATION_RECREATE) {
            val resolved = HostRegistry.resolveActiveHost()
            if (resolved.host?.hostStageId != StageId.ROTATION_RECREATE) {
                launchRotationRecreateActivity(context, spec?.id, focus = false, showIme = false)
                val waitAttach = WaitConditionEngine.awaitCondition(
                    context = context,
                    spec = WaitConditionSpec(
                        hostReady = true,
                        expectedStage = StageId.ROTATION_RECREATE,
                        timeoutMs = timeoutMs,
                    ),
                    runOnMain = { block -> runOnMainSyncCancellable { block() } },
                )
                if (!waitAttach.matched) {
                    return errorBundle(
                        HarnessContract.ErrorCode.HOST_NOT_ATTACHED,
                        "Timed out launching RotationRecreateActivity",
                        encodeB64 = encodeB64,
                    )
                }
            }
        } else if (targetStage != null) {
            val closeErr = closeOverlayIfActiveAndAwaitPrimary(context, timeoutMs, encodeB64)
            if (closeErr != null) return closeErr
        }

        val request = PrepareCaseRequest(
            stage = targetStage,
            slot = slot,
            dualSlot = dualSlot,
            category = category,
            spec = spec,
            note = note,
            icPolicy = icPolicy,
            triggers = triggers,
            secondary = secondarySetup,
            appearance = appearance,
            text = text,
            selectionStart = selStart,
            selectionEnd = selEnd,
            useSample = useSample,
            clear = clear,
            resetEvents = resetEvents,
            focus = focus,
            showIme = showIme,
        )

        var icCountBefore = 0
        var resolvedTargetFieldId: String? = null
        var setupJson: JSONObject? = null
        val setupBundle = withActiveHost(encodeB64) { host ->
            val effectiveStage = targetStage ?: host.hostStageId
            val targetFieldId = if (effectiveStage == StageId.BENCH) spec?.id else null
            resolvedTargetFieldId = targetFieldId
            icCountBefore = host.captureStateEnvelope(context, targetFieldId, PayloadBudget(includeEvents = false), slot)
                .editor.inputConnectionCount
            host.applyPrepareCase(request)
            val envelope = host.captureStateEnvelope(context, targetFieldId, budget, slot)
            val serialized = envelope.toJson(budget)
            setupJson = serialized
            okBundle(serialized, seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
        }
        if (!setupBundle.getBoolean(HarnessContract.KEY_OK) || !waitForIc) {
            return setupBundle
        }

        val waitOutcome = WaitConditionEngine.awaitCondition(
            context = context,
            spec = WaitConditionSpec(
                fieldId = resolvedTargetFieldId,
                slot = slot,
                minInputConnectionCount = icCountBefore + 1,
                timeoutMs = timeoutMs,
                budget = budget,
            ),
            runOnMain = { block -> runOnMainSyncCancellable { block() } },
        )
        val finalJson = waitOutcome.envelope?.toJson(budget) ?: setupJson ?: JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
        }
        finalJson.put("inputConnectionReady", waitOutcome.matched)
        finalJson.put("waitedMs", waitOutcome.waitedMs)
        return okBundle(finalJson, seq = waitOutcome.envelope?.editor?.latestSeq ?: 0L, encodeB64 = encodeB64)
    }

    private fun handleEditAction(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle {
        val action = (ParamValidator.optNonBlankString(req, "action") ?: extractRawArg(arg))
            ?.lowercase()
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Missing 'action'")

        val allowed = setOf("set_text", "clear", "set_selection", "reset_events", "focus", "unfocus", "insert_text", "delete_range")
        if (action !in allowed) {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown edit_action: $action")
        }

        val fieldId = ParamValidator.optNonBlankString(req, "fieldId")
        validateOptionalFieldId(fieldId)
        val slot = ParamValidator.optSlot(req, "slot")
        val scope = (ParamValidator.optNonBlankString(req, "scope") ?: "active").lowercase()
        if (scope != "active" && scope != "all") {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown scope: $scope (expected active|all)")
        }
        val text = ParamValidator.decodeOptionalText(req)
        val selStart = ParamValidator.optIntOrHex(req, "selectionStart")
        val selEnd = ParamValidator.optIntOrHex(req, "selectionEnd")
        val start = ParamValidator.optIntOrHex(req, "start")
        val end = ParamValidator.optIntOrHex(req, "end")
        val offset = ParamValidator.optIntOrHex(req, "offset")
        val resetEvents = ParamValidator.optBoolean(req, "resetEvents") ?: false
        val keepFocus = ParamValidator.optBoolean(req, "keepFocus") ?: true
        val restartIme = ParamValidator.optBoolean(req, "restartIme") ?: true
        val showIme = ParamValidator.optBoolean(req, "showIme") ?: true
        val budget = ParamValidator.parsePayloadBudget(req)

        val request = EditActionRequest(
            action = action,
            fieldId = fieldId,
            slot = slot,
            scope = scope,
            text = text,
            selectionStart = selStart,
            selectionEnd = selEnd,
            start = start,
            end = end,
            offset = offset,
            resetEvents = resetEvents,
            keepFocus = keepFocus,
            restartIme = restartIme,
            showIme = showIme,
        )

        return withActiveHost(encodeB64) { host ->
            host.applyEditAction(request)
            val envelope = host.captureStateEnvelope(context, fieldId, budget, slot)
            okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
        }
    }

    private fun handleHostAction(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle {
        val action = (ParamValidator.optNonBlankString(req, "action") ?: extractRawArg(arg))
            ?.lowercase()
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Missing 'action'")

        val allowed = setOf(
            "toggle_password",
            "restart_input",
            "fill_sample",
            "select_all",
            "replace_text",
            "cancel_composing",
            "finish_composing",
            "clear_clipboard",
            "recreate",
            "set_orientation",
            "close_rotation",
            "reset_demo_field",
            "launch_stage",
            "set_bench_filter",
        )
        if (action !in allowed) {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown host_action: $action")
        }

        val fieldId = ParamValidator.optNonBlankString(req, "fieldId")
        validateOptionalFieldId(fieldId)
        val slot = ParamValidator.optSlot(req, "slot")
        val visible = ParamValidator.optBoolean(req, "visible")
        val stage = ParamValidator.optStageId(req, "stage")
        val category = ParamValidator.optNonBlankString(req, "category")
        if (action == "set_bench_filter" || (action == "launch_stage" && stage == StageId.BENCH)) {
            validateBenchFilterKey(context, category)
        }
        val orientation = ParamValidator.optOrientation(req, "orientation")
        val waitForReady = ParamValidator.optBoolean(req, "waitForReady") ?: false
        val timeoutMs = ParamValidator.parseTimeoutMs(req)
        val text = ParamValidator.decodeOptionalText(req)
        val start = ParamValidator.optIntOrHex(req, "start")
        val end = ParamValidator.optIntOrHex(req, "end")
        val budget = ParamValidator.parsePayloadBudget(req)

        if (action == "clear_clipboard") {
            val err = clearClipboardSync(context, encodeB64)
            if (err != null) return err
            return withActiveHost(encodeB64) { host ->
                val envelope = host.captureStateEnvelope(context, fieldId, budget, slot)
                okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
            }
        }

        if (action == "set_orientation" && orientation == null) {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'orientation' is required for set_orientation")
        }

        if (action == "recreate") {
            var prevRecreate = 0
            val triggerBundle = withActiveHost(encodeB64) { host ->
                if (host.hostStageId != StageId.ROTATION_RECREATE) {
                    return@withActiveHost errorBundle(
                        HarnessContract.ErrorCode.INVALID_ARGUMENT,
                        "recreate requires active stage 'rotation_recreate'",
                        encodeB64 = encodeB64,
                    )
                }
                prevRecreate = host.recreateCount
                host.applyHostAction(HostActionRequest(action = "recreate"))
                val ack = JSONObject().apply {
                    put("ok", true)
                    put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
                    put("recreating", true)
                    put("previousRecreateCount", prevRecreate)
                }
                okBundle(ack, encodeB64 = encodeB64)
            }
            if (!triggerBundle.getBoolean(HarnessContract.KEY_OK) || !waitForReady) {
                return triggerBundle
            }
            val waited = WaitConditionEngine.awaitCondition(
                context = context,
                spec = WaitConditionSpec(
                    hostReady = true,
                    expectedStage = StageId.ROTATION_RECREATE,
                    minRecreateCount = prevRecreate + 1,
                    timeoutMs = timeoutMs,
                    budget = budget,
                ),
                runOnMain = { block -> runOnMainSyncCancellable { block() } },
            )
            val json = waited.envelope?.toJson(budget) ?: JSONObject().apply {
                put("ok", true)
                put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            }
            json.put("matched", waited.matched)
            json.put("waitedMs", waited.waitedMs)
            return okBundle(json, seq = waited.envelope?.editor?.latestSeq ?: 0L, encodeB64 = encodeB64)
        }

        if (action == "close_rotation") {
            val closeBundle = withActiveHost(encodeB64) { host ->
                host.applyHostAction(HostActionRequest(action = "close_rotation"))
                val ack = JSONObject().apply {
                    put("ok", true)
                    put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
                    put("closingRotation", true)
                }
                okBundle(ack, encodeB64 = encodeB64)
            }
            if (!closeBundle.getBoolean(HarnessContract.KEY_OK) || !waitForReady) {
                return closeBundle
            }
            val waited = WaitConditionEngine.awaitCondition(
                context = context,
                spec = WaitConditionSpec(
                    hostReady = true,
                    expectedStage = stage,
                    excludedStage = if (stage == null) StageId.ROTATION_RECREATE else null,
                    timeoutMs = timeoutMs,
                    budget = budget,
                ),
                runOnMain = { block -> runOnMainSyncCancellable { block() } },
            )
            val json = waited.envelope?.toJson(budget) ?: JSONObject().apply {
                put("ok", true)
                put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            }
            json.put("matched", waited.matched)
            json.put("waitedMs", waited.waitedMs)
            return okBundle(json, seq = waited.envelope?.editor?.latestSeq ?: 0L, encodeB64 = encodeB64)
        }

        if (action == "launch_stage" && stage == StageId.ROTATION_RECREATE) {
            val active = HostRegistry.resolveActiveHost().host
            if (active != null && active.hostStageId == StageId.ROTATION_RECREATE) {
                return withActiveHost(encodeB64) { host ->
                    val spec = fieldId?.let { InputCatalog.byId(it) }
                    if (spec != null) {
                        host.applyPrepareCase(
                            PrepareCaseRequest(
                                stage = StageId.ROTATION_RECREATE,
                                spec = spec,
                                clear = false,
                                resetEvents = false,
                                focus = true,
                                showIme = true,
                            ),
                        )
                    }
                    val envelope = host.captureStateEnvelope(context, fieldId, budget, slot)
                    okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
                }
            }
            launchRotationRecreateActivity(context, fieldId, focus = true, showIme = true)
            val waited = WaitConditionEngine.awaitCondition(
                context = context,
                spec = WaitConditionSpec(
                    hostReady = true,
                    expectedStage = StageId.ROTATION_RECREATE,
                    timeoutMs = timeoutMs,
                    budget = budget,
                ),
                runOnMain = { block -> runOnMainSyncCancellable { block() } },
            )
            val env = waited.envelope ?: return errorBundle(
                HarnessContract.ErrorCode.HOST_NOT_ATTACHED,
                "Timed out launching RotationRecreateActivity",
                encodeB64 = encodeB64,
            )
            return okBundle(env.toJson(budget), seq = env.editor.latestSeq, encodeB64 = encodeB64)
        }

        if (action == "launch_stage" && stage != null && stage != StageId.ROTATION_RECREATE) {
            val closeErr = closeOverlayIfActiveAndAwaitPrimary(context, timeoutMs, encodeB64)
            if (closeErr != null) return closeErr
        }

        val request = HostActionRequest(
            action = action,
            fieldId = fieldId,
            slot = slot,
            visible = visible,
            stage = stage,
            category = category,
            orientation = orientation,
            text = text,
            start = start,
            end = end,
        )

        return withActiveHost(encodeB64) { host ->
            host.applyHostAction(request)
            val envelope = host.captureStateEnvelope(context, fieldId, budget, slot)
            okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
        }
    }

    private fun handleUiAction(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle {
        val action = (ParamValidator.optNonBlankString(req, "action") ?: extractRawArg(arg))
            ?.lowercase()
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Missing 'action'")

        val allowed = setOf(
            "open_deck",
            "close_deck",
            "deck_tab",
            "expand_color_row",
            "bench_step",
            "bench_fill_samples",
            "bench_inspector",
            "bench_picker",
            "open_tools",
            "dismiss_modals",
            "back",
            "set_system_night_mode",
        )
        if (action !in allowed) {
            throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown ui_action: $action")
        }

        if (action == "set_system_night_mode") {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                throw ValidationException(
                    HarnessContract.ErrorCode.INVALID_ARGUMENT,
                    "set_system_night_mode cannot block on the Android main thread",
                )
            }
            val targetDark = ParamValidator.optBoolean(req, "dark")
                ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "'dark' (boolean) is required for set_system_night_mode")
            val timeoutMs = ParamValidator.parseTimeoutMs(req, defaultMs = 5000L)
            val latch = CountDownLatch(1)
            val resultRef = AtomicReference<SystemNightModeController.NightModeResult?>()
            val started = SystemNightModeController.switchSystemNightMode(context, targetDark) { res ->
                resultRef.set(res)
                latch.countDown()
            }
            val completed = if (started) {
                try {
                    latch.await(timeoutMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
            } else {
                false
            }
            val res = resultRef.get()
            val json = JSONObject().apply {
                put("ok", true)
                put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
                put("targetDark", targetDark)
                put("completed", completed)
                when (res) {
                    is SystemNightModeController.NightModeResult.Success -> {
                        put("switched", true)
                        put("channel", res.channel.name.lowercase())
                        put("needsAdbGuidance", false)
                    }
                    is SystemNightModeController.NightModeResult.NeedsAdbGuidance -> {
                        put("switched", false)
                        put("needsAdbGuidance", true)
                        put("hasSecureSettings", res.hasSecureSettings)
                        put("reason", res.reason)
                        put("grantCommand", res.grantCommand)
                        put("directSwitchCommand", res.directSwitchCommand)
                    }
                    null -> {
                        put("switched", false)
                        put("needsAdbGuidance", false)
                        put(
                            "reason",
                            if (!started) "Another night-mode switch is already in flight" else "Timed out waiting for night-mode switch",
                        )
                    }
                }
            }
            return okBundle(json, encodeB64 = encodeB64)
        }

        val tab = ParamValidator.optNonBlankString(req, "tab")?.lowercase()?.also {
            if (it !in setOf("appearance", "tools", "options", "about")) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown deck tab: $it (expected appearance|tools|options|about)")
            }
        }
        val row = ParamValidator.optNonBlankString(req, "row")?.lowercase()?.also {
            if (it !in setOf("text", "char", "cursor", "background", "bg", "none")) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown color row: $it")
            }
        }
        val direction = ParamValidator.optNonBlankString(req, "direction")?.lowercase()?.also {
            if (it !in setOf("next", "prev", "previous")) {
                throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Unknown direction: $it (expected next|prev)")
            }
        }
        val index = ParamValidator.optIntOrHex(req, "index")
        val expanded = ParamValidator.optBoolean(req, "expanded")
        val open = ParamValidator.optBoolean(req, "open")
        val groupId = ParamValidator.optNonBlankString(req, "groupId")
        if (action == "bench_picker" && groupId != null) {
            val groups = ConfigRepository(context).loadCustomGroups()
            if (groups.none { it.id == groupId || it.name == groupId }) {
                throw ValidationException(HarnessContract.ErrorCode.FIELD_NOT_FOUND, "Custom group not found: $groupId")
            }
        }
        val showIme = ParamValidator.optBoolean(req, "showIme") ?: false
        val budget = ParamValidator.parsePayloadBudget(req)

        val request = UiActionRequest(
            action = action,
            tab = tab,
            row = row,
            direction = direction,
            index = index,
            expanded = expanded,
            open = open,
            groupId = groupId,
            showIme = showIme,
        )

        return withActiveHost(encodeB64) { host ->
            host.applyUiAction(request)
            val envelope = host.captureStateEnvelope(context, null, budget)
            okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
        }
    }

    private fun handleSetAppearance(context: Context, req: JSONObject, encodeB64: Boolean): Bundle {
        val patch = parseAppearancePatch(req)
        val budget = ParamValidator.parsePayloadBudget(req)
        return withActiveHost(encodeB64) { host ->
            host.applyAppearancePatch(patch)
            val envelope = host.captureStateEnvelope(context, null, budget)
            okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
        }
    }

    private fun handleSetClipboard(context: Context, arg: String?, req: JSONObject, encodeB64: Boolean): Bundle {
        if (ParamValidator.optBoolean(req, "clear") == true) {
            val err = clearClipboardSync(context, encodeB64)
            if (err != null) return err
            val json = JSONObject().apply {
                put("ok", true)
                put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
                put("cleared", true)
            }
            return okBundle(json, encodeB64 = encodeB64)
        }
        if (ParamValidator.optBoolean(req, "read") == true) {
            return readClipboardSync(context, encodeB64)
        }
        val text = ParamValidator.decodeOptionalText(req, fallbackArg = arg)
            ?: throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "text or textB64 required (or set clear=true / read=true)")
        val sensitive = ParamValidator.optBoolean(req, "sensitive") ?: false
        val err = writeClipboardSync(context, text, sensitive, encodeB64)
        if (err != null) return err
        val json = JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("textLength", text.length)
            put("sensitive", sensitive)
        }
        return okBundle(json, encodeB64 = encodeB64)
    }

    private fun handleResetSession(context: Context, encodeB64: Boolean): Bundle {
        val budget = PayloadBudget()
        val resolved = HostRegistry.resolveActiveHost()
        if (resolved.host?.hostStageId == StageId.ROTATION_RECREATE) {
            val primary = HostRegistry.resolvePrimaryHost()
            val closeErr = closeOverlayIfActiveAndAwaitPrimary(context, ParamValidator.DEFAULT_WAIT_TIMEOUT_MS, encodeB64)
            if (closeErr != null && primary == null) return closeErr
            val targetPrimary = HostRegistry.resolvePrimaryHost() ?: primary
            if (targetPrimary != null) {
                return runOnMainSyncCancellable {
                    targetPrimary.applyResetSession()
                    val envelope = targetPrimary.captureStateEnvelope(context, null, budget)
                    okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
                } ?: errorBundle(
                    HarnessContract.ErrorCode.MAIN_THREAD_TIMEOUT,
                    "Timed out resetting primary session",
                    encodeB64 = encodeB64,
                )
            }
        }
        return withActiveHost(encodeB64) { host ->
            host.applyResetSession()
            val envelope = host.captureStateEnvelope(context, null, budget)
            okBundle(envelope.toJson(budget), seq = envelope.editor.latestSeq, encodeB64 = encodeB64)
        }
    }

    private fun writeClipboardSync(context: Context, text: String, sensitive: Boolean, encodeB64: Boolean): Bundle? {
        var failure: Bundle? = null
        val done = runOnMainSyncCancellable {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                if (cm == null) {
                    failure = errorBundle(HarnessContract.ErrorCode.CLIPBOARD_ERROR, "ClipboardManager unavailable", encodeB64 = encodeB64)
                    return@runOnMainSyncCancellable false
                }
                val clip = ClipData.newPlainText("keyslate_test_clip", text)
                if (sensitive) {
                    clip.description.extras = PersistableBundle().apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                        } else {
                            putBoolean(EXTRA_IS_SENSITIVE_COMPAT, true)
                        }
                    }
                }
                cm.setPrimaryClip(clip)
                true
            } catch (t: Throwable) {
                failure = errorBundle(
                    HarnessContract.ErrorCode.CLIPBOARD_ERROR,
                    "${t.javaClass.simpleName}: ${t.message ?: "clipboard write failed"}",
                    encodeB64 = encodeB64,
                )
                false
            }
        }
        if (done == null) {
            return errorBundle(HarnessContract.ErrorCode.MAIN_THREAD_TIMEOUT, "Timed out writing clipboard", encodeB64 = encodeB64)
        }
        return failure
    }

    private fun clearClipboardSync(context: Context, encodeB64: Boolean): Bundle? {
        var failure: Bundle? = null
        val done = runOnMainSyncCancellable {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                if (cm == null) {
                    failure = errorBundle(HarnessContract.ErrorCode.CLIPBOARD_ERROR, "ClipboardManager unavailable", encodeB64 = encodeB64)
                    return@runOnMainSyncCancellable false
                }
                cm.clearPrimaryClip()
                true
            } catch (t: Throwable) {
                failure = errorBundle(
                    HarnessContract.ErrorCode.CLIPBOARD_ERROR,
                    "${t.javaClass.simpleName}: ${t.message ?: "clipboard clear failed"}",
                    encodeB64 = encodeB64,
                )
                false
            }
        }
        if (done == null) {
            return errorBundle(HarnessContract.ErrorCode.MAIN_THREAD_TIMEOUT, "Timed out clearing clipboard", encodeB64 = encodeB64)
        }
        return failure
    }

    private fun readClipboardSync(context: Context, encodeB64: Boolean): Bundle {
        var failure: Bundle? = null
        val json = runOnMainSyncCancellable {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                if (cm == null) {
                    failure = errorBundle(HarnessContract.ErrorCode.CLIPBOARD_ERROR, "ClipboardManager unavailable", encodeB64 = encodeB64)
                    return@runOnMainSyncCancellable null
                }
                val hasClip = cm.hasPrimaryClip()
                val clip = if (hasClip) cm.primaryClip else null
                val desc = clip?.description ?: cm.primaryClipDescription
                val extras = desc?.extras
                val isSensitive = extras?.let {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        it.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)
                    } else {
                        it.getBoolean(EXTRA_IS_SENSITIVE_COMPAT, false)
                    }
                } ?: false
                val mimeTypes = JSONArray().apply {
                    if (desc != null) {
                        for (i in 0 until desc.mimeTypeCount) put(desc.getMimeType(i))
                    }
                }
                val text = if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0).coerceToText(context)?.toString()
                } else {
                    null
                }
                JSONObject().apply {
                    put("ok", true)
                    put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
                    put("hasPrimaryClip", hasClip)
                    put("text", text ?: JSONObject.NULL)
                    put("sensitive", isSensitive)
                    put("mimeTypes", mimeTypes)
                }
            } catch (t: Throwable) {
                failure = errorBundle(
                    HarnessContract.ErrorCode.CLIPBOARD_ERROR,
                    "${t.javaClass.simpleName}: ${t.message ?: "clipboard read failed"}",
                    encodeB64 = encodeB64,
                )
                null
            }
        }
        failure?.let { return it }
        if (json == null) {
            return errorBundle(HarnessContract.ErrorCode.MAIN_THREAD_TIMEOUT, "Timed out reading clipboard", encodeB64 = encodeB64)
        }
        return okBundle(json, encodeB64 = encodeB64)
    }

    private fun launchRotationRecreateActivity(
        context: Context,
        fieldId: String?,
        focus: Boolean,
        showIme: Boolean,
    ) {
        val intent = Intent(context, RotationRecreateActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (!fieldId.isNullOrBlank()) {
                putExtra(HarnessContract.EXTRA_FIELD_ID, fieldId)
            }
            putExtra(HarnessContract.EXTRA_FOCUS, focus)
            putExtra(HarnessContract.EXTRA_SHOW_IME, showIme)
        }
        context.startActivity(intent)
    }

    private fun parseOptionalFieldSpec(req: JSONObject, argFieldId: String?): FieldSpec? {
        val fieldId = ParamValidator.optNonBlankString(req, "fieldId") ?: argFieldId
        val quirksOverride = ParamValidator.optQuirks(req, "quirks")
        val rawInputType = ParamValidator.optIntOrHex(req, "inputType")

        return when {
            fieldId != null -> {
                val base = InputCatalog.byId(fieldId)
                    ?: throw ValidationException(HarnessContract.ErrorCode.FIELD_NOT_FOUND, "Unknown fieldId: $fieldId")
                if (quirksOverride != null) base.copy(quirks = quirksOverride) else base
            }
            rawInputType != null -> {
                val rawImeOptions = ParamValidator.optIntOrHex(req, "imeOptions") ?: EditorInfo.IME_FLAG_NO_EXTRACT_UI
                val multiLine = ParamValidator.optBoolean(req, "multiLine")
                    ?: ((rawInputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0)
                val isPassword = ParamValidator.optBoolean(req, "isPassword")
                val clearNoEnter = ParamValidator.optBoolean(req, "clearNoEnterAction") ?: false
                val exactRaw = ParamValidator.optBoolean(req, "exactRaw") ?: true
                val maxLength = ParamValidator.optIntOrHex(req, "maxLength")?.also {
                    if (it <= 0) throw ValidationException(HarnessContract.ErrorCode.INVALID_ARGUMENT, "maxLength must be > 0")
                }
                val actionId = ParamValidator.optIntOrHex(req, "actionId") ?: EditorInfo.IME_ACTION_UNSPECIFIED
                val actionLabel = ParamValidator.optString(req, "actionLabel")
                val privateOpts = ParamValidator.optString(req, "privateImeOptions")
                val title = ParamValidator.optNonBlankString(req, "title") ?: CatalogL10n.DEFAULT_CUSTOM_TITLE_ZH
                val hint = ParamValidator.optString(req, "hint") ?: CatalogL10n.DEFAULT_CUSTOM_HINT_ZH
                InputCatalog.customSpec(
                    inputType = rawInputType,
                    imeOptions = rawImeOptions,
                    title = title,
                    hint = hint,
                    multiLine = multiLine,
                    isPassword = isPassword ?: com.copydeep.keyslate.protocol.EditorInfoCodec.isHiddenPasswordInputType(rawInputType),
                    maxLength = maxLength,
                    customActionLabel = actionLabel,
                    customActionId = actionId,
                    privateImeOptions = privateOpts,
                    clearNoEnterAction = clearNoEnter,
                    exactRawEditorInfo = exactRaw,
                    quirks = quirksOverride,
                )
            }
            else -> null
        }
    }

    private fun parseAppearancePatch(obj: JSONObject): AppearancePatchRequest {
        val swatch = ParamValidator.optReplaceSwatch(obj, "replaceSwatch")
        return AppearancePatchRequest(
            targetMode = ParamValidator.optTargetMode(obj, "targetMode"),
            fontSizePt = ParamValidator.parseFontSizePt(obj, "fontSize"),
            textColor = ParamValidator.optColor(obj, "textColor"),
            cursorShape = ParamValidator.optCursorShape(obj, "cursorShape"),
            cursorColor = ParamValidator.optColor(obj, "cursorColor"),
            backgroundColor = ParamValidator.optColor(obj, "backgroundColor"),
            backgroundPattern = ParamValidator.optCanvasPattern(obj, "backgroundPattern"),
            textPalette = ParamValidator.optColorPalette(obj, "textPalette"),
            cursorPalette = ParamValidator.optColorPalette(obj, "cursorPalette"),
            backgroundPalette = ParamValidator.optColorPalette(obj, "backgroundPalette"),
            replaceSwatchRow = swatch?.first,
            replaceSwatchIndex = swatch?.second,
            replaceSwatchColor = swatch?.third,
            resetProfile = ParamValidator.optBoolean(obj, "resetProfile") ?: false,
            resetDemoField = ParamValidator.optBoolean(obj, "resetDemoField") ?: false,
            cursorVisible = ParamValidator.optBoolean(obj, "cursorVisible"),
            centered = ParamValidator.optBoolean(obj, "centered"),
            hideStatusBar = ParamValidator.optBoolean(obj, "hideStatusBar"),
            reclaimStatusBarSpace = ParamValidator.optBoolean(obj, "reclaimStatusBarSpace"),
            twoFingerSwipeUpUnfocus = ParamValidator.optBoolean(obj, "twoFingerSwipeUpUnfocus"),
            autoFocusOnLaunch = ParamValidator.optBoolean(obj, "autoFocusOnLaunch"),
            language = ParamValidator.optAppLanguage(obj, "language"),
            clearOverrides = ParamValidator.optBoolean(obj, "clearOverrides") ?: false,
            persist = ParamValidator.optBoolean(obj, "persist") ?: false,
        )
    }

    private fun withActiveHost(encodeB64: Boolean = false, block: (StageHost) -> Bundle): Bundle {
        val resolved = HostRegistry.resolveActiveHost()
        return when (resolved.state) {
            HostLifecycleState.DETACHED ->
                errorBundle(HarnessContract.ErrorCode.HOST_NOT_ATTACHED, "No KeySlate Activity is currently attached.", encodeB64 = encodeB64)
            HostLifecycleState.RECREATING ->
                errorBundle(HarnessContract.ErrorCode.HOST_RECREATING, "Overlay rotation host is currently recreating; retry or call wait_for(hostReady=true).", encodeB64 = encodeB64)
            HostLifecycleState.ATTACHED -> {
                val host = resolved.host
                    ?: return errorBundle(HarnessContract.ErrorCode.HOST_NOT_ATTACHED, "Host reference cleared.", encodeB64 = encodeB64)
                runOnMainSyncCancellable { block(host) }
                    ?: errorBundle(HarnessContract.ErrorCode.MAIN_THREAD_TIMEOUT, "Timed out waiting for main thread.", encodeB64 = encodeB64)
            }
        }
    }

    /**
     * Posts [block] to the main thread with an [AtomicBoolean] cancellation guard so
     * timed-out tasks never execute late as "ghost mutations".
     */
    private fun <T> runOnMainSyncCancellable(
        timeoutMs: Long = ParamValidator.DEFAULT_MAIN_THREAD_TIMEOUT_MS,
        block: () -> T,
    ): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return block()
        }
        val cancelled = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        var result: T? = null
        var failure: Throwable? = null
        mainHandler.post {
            if (cancelled.get()) {
                latch.countDown()
                return@post
            }
            try {
                result = block()
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }
        val completed = try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            cancelled.set(true)
            Thread.currentThread().interrupt()
            return null
        }
        if (!completed) {
            cancelled.set(true)
            return null
        }
        failure?.let { throw it }
        return result
    }

    private fun readPackageVersion(context: Context): Pair<String, Long> {
        val pkgInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        return (pkgInfo?.versionName ?: "unknown") to (pkgInfo?.longVersionCode ?: 0L)
    }

    private fun okBundle(json: JSONObject, seq: Long = 0L, encodeB64: Boolean = false): Bundle {
        val jsonText = json.toString()
        return Bundle().apply {
            putBoolean(HarnessContract.KEY_OK, true)
            putString(HarnessContract.KEY_PROTOCOL_VERSION, HarnessContract.PROTOCOL_VERSION)
            putString(HarnessContract.KEY_ERROR_CODE, HarnessContract.ErrorCode.OK.code)
            putLong(HarnessContract.KEY_SEQ, seq)
            if (encodeB64) {
                putString(HarnessContract.KEY_JSON_B64, ParamValidator.encodeBase64Utf8(jsonText))
            } else {
                putString(HarnessContract.KEY_JSON, jsonText)
            }
        }
    }

    fun errorBundle(code: HarnessContract.ErrorCode, message: String, encodeB64: Boolean = false): Bundle {
        val json = JSONObject().apply {
            put("ok", false)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("errorCode", code.code)
            put("errorMessage", message)
        }
        val jsonText = json.toString()
        return Bundle().apply {
            putBoolean(HarnessContract.KEY_OK, false)
            putString(HarnessContract.KEY_PROTOCOL_VERSION, HarnessContract.PROTOCOL_VERSION)
            putString(HarnessContract.KEY_ERROR_CODE, code.code)
            putString(HarnessContract.KEY_ERROR_MESSAGE, message)
            if (encodeB64) {
                putString(HarnessContract.KEY_JSON_B64, ParamValidator.encodeBase64Utf8(jsonText))
            } else {
                putString(HarnessContract.KEY_JSON, jsonText)
            }
        }
    }
}
