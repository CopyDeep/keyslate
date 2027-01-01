package com.copydeep.keyslate.session

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.util.concurrent.TimeUnit

/**
 * Pure-Kotlin generation-guarded single-flight state machine ensuring cancelled or superseded
 * system night-mode switches can never mutate busy state, leak processes, or invoke stale callbacks.
 */
internal class NightModeFlightGate {
    data class CancelledHandles(
        val process: Process?,
        val verify: Runnable?,
    )

    private val lock = Any()
    private var activeGen: Long = 0L
    private var busy: Boolean = false
    private var activeProcess: Process? = null
    private var pendingVerify: Runnable? = null

    fun isBusy(): Boolean = synchronized(lock) { busy }

    fun tryBegin(): Long? = synchronized(lock) {
        if (busy) return@synchronized null
        busy = true
        activeGen += 1L
        activeGen
    }

    fun isCurrent(gen: Long): Boolean = synchronized(lock) { activeGen == gen }

    fun attachProcess(gen: Long, process: Process): Boolean {
        val accepted = synchronized(lock) {
            if (activeGen == gen) {
                activeProcess = process
                true
            } else {
                false
            }
        }
        if (!accepted) {
            runCatching { process.destroyForcibly() }
        }
        return accepted
    }

    fun detachProcess(process: Process) {
        synchronized(lock) {
            if (activeProcess === process) {
                activeProcess = null
            }
        }
    }

    fun attachVerify(gen: Long, verify: Runnable): Boolean = synchronized(lock) {
        if (activeGen == gen) {
            pendingVerify = verify
            true
        } else {
            false
        }
    }

    fun completeIfCurrent(gen: Long): Boolean = synchronized(lock) {
        if (activeGen == gen) {
            busy = false
            pendingVerify = null
            true
        } else {
            false
        }
    }

    fun cancelActive(): CancelledHandles = synchronized(lock) {
        activeGen += 1L
        busy = false
        val handles = CancelledHandles(activeProcess, pendingVerify)
        activeProcess = null
        pendingVerify = null
        handles
    }
}

/**
 * Switches Android system dark/light mode with generation-guarded single-flight protection,
 * cancellation safety (process + delayed verification runnable), and deterministic fallback guidance:
 * 1. Prefer Root (`su -c cmd uimode night yes|no`) — instant & universal across OEM skins.
 * 2. If Root is unavailable and ADB `WRITE_SECURE_SETTINGS` has been granted, write
 *    `Settings.Secure.ui_night_mode` and verify within a short window whether `uiMode` applied.
 * 3. Otherwise return [NightModeResult.NeedsAdbGuidance] with exact copyable ADB commands.
 */
object SystemNightModeController {

    enum class Channel { ROOT, SECURE_SETTINGS }

    enum class GuidanceReason {
        SECURE_SETTINGS_NOT_APPLIED,
        ROOT_TIMEOUT,
        ROOT_DENIED,
        ROOT_NOT_FOUND,
        ROOT_ERROR,
        RAW_OUTPUT,
    }

    sealed interface NightModeResult {
        data class Success(val channel: Channel) : NightModeResult
        data class NeedsAdbGuidance(
            val targetDark: Boolean,
            val hasSecureSettings: Boolean,
            val reason: String,
            val grantCommand: String,
            val directSwitchCommand: String,
            val reasonCode: GuidanceReason = GuidanceReason.ROOT_ERROR,
            val rawDetail: String? = null,
        ) : NightModeResult
    }

    private const val ROOT_TIMEOUT_SECONDS = 4L
    private const val VERIFY_SECURE_SETTINGS_DELAY_MS = 350L
    private const val SETTING_UI_NIGHT_MODE = "ui_night_mode"
    private const val MODE_NIGHT_NO = 1
    private const val MODE_NIGHT_YES = 2

    private val mainHandler: Handler by lazy {
        Handler(Looper.getMainLooper())
    }
    private val gate = NightModeFlightGate()

    fun isBusy(): Boolean = gate.isBusy()

    fun cancelActive() {
        val cancelled = gate.cancelActive()
        cancelled.verify?.let { mainHandler.removeCallbacks(it) }
        cancelled.process?.let { runCatching { it.destroyForcibly() } }
    }

    fun buildGrantCommand(packageName: String): String =
        "adb shell pm grant $packageName ${Manifest.permission.WRITE_SECURE_SETTINGS}"

    fun buildDirectCommand(targetDark: Boolean): String =
        "adb shell cmd uimode night ${if (targetDark) "yes" else "no"}"

    /**
     * Initiates a single-flight system night-mode switch.
     * @return `true` if started, `false` if another switch is already in flight (callback not invoked).
     */
    fun switchSystemNightMode(
        context: Context,
        enableDark: Boolean,
        onResult: (NightModeResult) -> Unit,
    ): Boolean {
        val gen = gate.tryBegin() ?: return false
        val appContext = context.applicationContext
        val pkg = appContext.packageName
        val modeArg = if (enableDark) "yes" else "no"

        Thread(
            {
                try {
                    if (!gate.isCurrent(gen)) return@Thread

                    // 1. Try Root first
                    val rootAttempt = tryRootSwitch(modeArg, gen)
                    if (!gate.isCurrent(gen)) return@Thread
                    if (rootAttempt.succeeded) {
                        finish(gen, NightModeResult.Success(Channel.ROOT), onResult)
                        return@Thread
                    }

                    // 2. Try ADB-granted WRITE_SECURE_SETTINGS if available
                    val hasSecurePerm = appContext.checkSelfPermission(
                        Manifest.permission.WRITE_SECURE_SETTINGS,
                    ) == PackageManager.PERMISSION_GRANTED

                    if (hasSecurePerm && gate.isCurrent(gen)) {
                        val previousNightMode = runCatching {
                            Settings.Secure.getInt(appContext.contentResolver, SETTING_UI_NIGHT_MODE)
                        }.getOrNull()
                        val wrote = runCatching {
                            Settings.Secure.putInt(
                                appContext.contentResolver,
                                SETTING_UI_NIGHT_MODE,
                                if (enableDark) MODE_NIGHT_YES else MODE_NIGHT_NO,
                            )
                        }.getOrDefault(false)

                        if (wrote) {
                            val verifyRunnable = Runnable {
                                if (!gate.isCurrent(gen)) return@Runnable
                                val nowDark = isSystemDark(appContext)
                                val result = if (nowDark == enableDark) {
                                    NightModeResult.Success(Channel.SECURE_SETTINGS)
                                } else {
                                    // Restore prior ui_night_mode value when the ROM ignores live writes.
                                    if (previousNightMode != null) {
                                        runCatching {
                                            Settings.Secure.putInt(
                                                appContext.contentResolver,
                                                SETTING_UI_NIGHT_MODE,
                                                previousNightMode,
                                            )
                                        }
                                    }
                                    NightModeResult.NeedsAdbGuidance(
                                        targetDark = enableDark,
                                        hasSecureSettings = true,
                                        reason = "已通过 ADB 授予 WRITE_SECURE_SETTINGS，但当前系统 ROM 未即时重绘 ui_night_mode 变更；请使用下方直接切换命令或 Root 权限。",
                                        grantCommand = buildGrantCommand(pkg),
                                        directSwitchCommand = buildDirectCommand(enableDark),
                                        reasonCode = GuidanceReason.SECURE_SETTINGS_NOT_APPLIED,
                                    )
                                }
                                deliverOnMain(gen, result, onResult)
                            }
                            if (gate.attachVerify(gen, verifyRunnable)) {
                                mainHandler.postDelayed(verifyRunnable, VERIFY_SECURE_SETTINGS_DELAY_MS)
                            }
                            return@Thread
                        }
                    }

                    if (!gate.isCurrent(gen)) return@Thread

                    // 3. Guide user to grant via ADB (or run direct ADB command)
                    finish(
                        gen,
                        NightModeResult.NeedsAdbGuidance(
                            targetDark = enableDark,
                            hasSecureSettings = hasSecurePerm,
                            reason = rootAttempt.reason,
                            grantCommand = buildGrantCommand(pkg),
                            directSwitchCommand = buildDirectCommand(enableDark),
                            reasonCode = rootAttempt.reasonCode,
                            rawDetail = rootAttempt.rawDetail,
                        ),
                        onResult,
                    )
                } catch (_: Exception) {
                    finish(
                        gen,
                        NightModeResult.NeedsAdbGuidance(
                            targetDark = enableDark,
                            hasSecureSettings = false,
                            reason = "未检测到可用 Root 权限，请通过 ADB 授权或执行切换命令。",
                            grantCommand = buildGrantCommand(pkg),
                            directSwitchCommand = buildDirectCommand(enableDark),
                            reasonCode = GuidanceReason.ROOT_ERROR,
                        ),
                        onResult,
                    )
                }
            },
            "keyslate-night-mode-switch",
        ).start()
        return true
    }

    private data class RootAttempt(
        val succeeded: Boolean,
        val reason: String,
        val reasonCode: GuidanceReason = GuidanceReason.ROOT_ERROR,
        val rawDetail: String? = null,
    )

    private fun tryRootSwitch(modeArg: String, gen: Long): RootAttempt {
        var process: Process? = null
        var drainThread: Thread? = null
        return try {
            val started = ProcessBuilder("su", "-c", "cmd uimode night $modeArg")
                .redirectErrorStream(true)
                .start()
            process = started
            runCatching { started.outputStream.close() }
            if (!gate.attachProcess(gen, started)) {
                started.destroyForcibly()
                return RootAttempt(false, "")
            }
            val outputBuf = StringBuilder()
            drainThread = Thread(
                {
                    runCatching {
                        started.inputStream.bufferedReader().use { reader ->
                            val buf = CharArray(512)
                            var remaining = 4096
                            while (true) {
                                val read = reader.read(buf)
                                if (read < 0) break
                                if (remaining > 0) {
                                    val take = minOf(read, remaining)
                                    outputBuf.append(buf, 0, take)
                                    remaining -= take
                                }
                            }
                        }
                    }
                },
                "keyslate-su-drain",
            ).apply {
                isDaemon = true
                start()
            }
            val finished = started.waitFor(ROOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                started.destroyForcibly()
                return RootAttempt(
                    succeeded = false,
                    reason = "Root 切换超时，请检查授权弹窗或改用 ADB 授权。",
                    reasonCode = GuidanceReason.ROOT_TIMEOUT,
                )
            }
            runCatching { drainThread.join(250L) }
            val output = outputBuf.toString().trim()
            if (started.exitValue() == 0) {
                RootAttempt(true, "")
            } else if (output.isNotEmpty()) {
                RootAttempt(
                    succeeded = false,
                    reason = output,
                    reasonCode = GuidanceReason.RAW_OUTPUT,
                    rawDetail = output,
                )
            } else {
                RootAttempt(
                    succeeded = false,
                    reason = "未获得 Root 权限，请使用 ADB 授权或直接执行切换命令。",
                    reasonCode = GuidanceReason.ROOT_DENIED,
                )
            }
        } catch (_: Exception) {
            RootAttempt(
                succeeded = false,
                reason = "当前设备未检测到 Root，请使用 ADB 授权或直接执行切换命令。",
                reasonCode = GuidanceReason.ROOT_NOT_FOUND,
            )
        } finally {
            process?.let { p ->
                runCatching { p.outputStream.close() }
                runCatching { p.inputStream.close() }
                runCatching { p.errorStream.close() }
                gate.detachProcess(p)
            }
        }
    }

    private fun isSystemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun finish(gen: Long, result: NightModeResult, onResult: (NightModeResult) -> Unit) {
        if (!gate.isCurrent(gen)) return
        mainHandler.post { deliverOnMain(gen, result, onResult) }
    }

    private fun deliverOnMain(gen: Long, result: NightModeResult, onResult: (NightModeResult) -> Unit) {
        if (gate.completeIfCurrent(gen)) {
            onResult(result)
        }
    }
}
