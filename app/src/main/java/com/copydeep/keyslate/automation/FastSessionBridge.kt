package com.copydeep.keyslate.automation

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * On-demand high-throughput local RPC bridge (`LocalServerSocket` over an abstract
 * Unix domain socket forwarded via `adb forward tcp:0 localabstract:<socketName>`).
 *
 * Eliminates the ~1s per-call ART boot cost of `/system/bin/content` while keeping
 * strict Release security parity with [KeySlateTestProvider]:
 * - Disabled by default; starts only via an already-authenticated `session_bridge` RPC.
 * - Verifies `LocalSocket.peerCredentials.uid` (`SO_PEERCRED`) via [CallerAuthGate] on
 *   every accepted connection (ADB `adbd` connects as `SHELL_UID`).
 * - Requires a per-session 128-bit random bearer token (constant-time comparison) on
 *   every JSON-line request.
 * - Automatically shuts down after [idleTimeoutMs] of inactivity or explicit `stop`.
 */
internal object FastSessionBridge {
    const val DEFAULT_IDLE_TIMEOUT_MS = 120_000L
    const val MIN_IDLE_TIMEOUT_MS = 10_000L
    const val MAX_IDLE_TIMEOUT_MS = 600_000L
    private const val MAX_REQUEST_LINE_BYTES = 512 * 1024
    private const val MAX_CONCURRENT_CLIENTS = 4

    private val random = SecureRandom()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val lock = Any()

    private var activeSession: BridgeSession? = null

    private class BridgeSession(
        val sessionId: Long,
        val appContext: Context,
        val socketName: String,
        val token: String,
        val idleTimeoutMs: Long,
        val server: LocalServerSocket,
    ) {
        @Volatile
        var closed: Boolean = false
        val lastActivityMs = AtomicLong(SystemClock.elapsedRealtime())
        val requestsServed = AtomicLong(0L)
        val activeClients = AtomicInteger(0)
        val openSockets = LinkedHashSet<LocalSocket>()
        var acceptThread: Thread? = null
        var watchdogRunnable: Runnable? = null
    }

    fun start(context: Context, idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS): JSONObject {
        val clampedTimeout = idleTimeoutMs.coerceIn(MIN_IDLE_TIMEOUT_MS, MAX_IDLE_TIMEOUT_MS)
        val appContext = context.applicationContext
        synchronized(lock) {
            val existing = activeSession
            if (existing != null && !existing.closed) {
                existing.lastActivityMs.set(SystemClock.elapsedRealtime())
                scheduleWatchdogLocked(existing)
                return sessionStatusJson(existing, includeToken = true)
            }
            val socketName = "keyslate_rpc_${randomHex(6)}"
            val token = randomHex(16)
            val server = LocalServerSocket(socketName)
            val session = BridgeSession(
                sessionId = SystemClock.elapsedRealtimeNanos(),
                appContext = appContext,
                socketName = socketName,
                token = token,
                idleTimeoutMs = clampedTimeout,
                server = server,
            )
            activeSession = session
            scheduleWatchdogLocked(session)
            val thread = Thread({ acceptLoop(session) }, "KeySlate-FastBridge").apply {
                isDaemon = true
                start()
            }
            session.acceptThread = thread
            return sessionStatusJson(session, includeToken = true)
        }
    }

    fun status(): JSONObject = synchronized(lock) {
        val session = activeSession
        if (session == null || session.closed) {
            JSONObject().apply {
                put("ok", true)
                put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
                put("active", false)
                put("requestsServed", 0L)
            }
        } else {
            sessionStatusJson(session, includeToken = false)
        }
    }

    fun stop(): JSONObject {
        val toClose: BridgeSession?
        synchronized(lock) {
            toClose = activeSession
            activeSession = null
        }
        val served = toClose?.requestsServed?.get() ?: 0L
        if (toClose != null) {
            closeSession(toClose)
        }
        return JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("active", false)
            put("requestsServed", served)
        }
    }

    private fun sessionStatusJson(session: BridgeSession, includeToken: Boolean): JSONObject =
        JSONObject().apply {
            put("ok", true)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("active", !session.closed)
            put("socketName", session.socketName)
            if (includeToken) {
                put("token", session.token)
            }
            put("idleTimeoutMs", session.idleTimeoutMs)
            put("requestsServed", session.requestsServed.get())
        }

    private fun scheduleWatchdogLocked(session: BridgeSession) {
        session.watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = object : Runnable {
            override fun run() {
                var expired = false
                synchronized(lock) {
                    if (activeSession !== session || session.closed) return
                    val idleMs = SystemClock.elapsedRealtime() - session.lastActivityMs.get()
                    if (idleMs >= session.idleTimeoutMs) {
                        activeSession = null
                        expired = true
                    } else {
                        val remaining = (session.idleTimeoutMs - idleMs).coerceAtLeast(1_000L)
                        mainHandler.postDelayed(this, remaining)
                    }
                }
                if (expired) {
                    closeSession(session)
                }
            }
        }
        session.watchdogRunnable = runnable
        mainHandler.postDelayed(runnable, session.idleTimeoutMs)
    }

    private fun closeSession(session: BridgeSession) {
        session.closed = true
        session.watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        val clients: List<LocalSocket>
        synchronized(session.openSockets) {
            clients = session.openSockets.toList()
            session.openSockets.clear()
        }
        for (client in clients) {
            runCatching { client.shutdownInput() }
            runCatching { client.shutdownOutput() }
            runCatching { client.close() }
        }
        runCatching { session.server.close() }
    }

    private fun acceptLoop(session: BridgeSession) {
        while (!session.closed) {
            val client = try {
                session.server.accept()
            } catch (_: IOException) {
                break
            } catch (_: Throwable) {
                break
            }
            if (session.closed) {
                runCatching { client.close() }
                break
            }
            if (!isPeerAuthorized(session.appContext, client)) {
                runCatching { client.close() }
                continue
            }
            if (session.activeClients.incrementAndGet() > MAX_CONCURRENT_CLIENTS) {
                session.activeClients.decrementAndGet()
                runCatching { client.close() }
                continue
            }
            synchronized(session.openSockets) {
                if (session.closed) {
                    session.activeClients.decrementAndGet()
                    runCatching { client.close() }
                    return
                }
                session.openSockets.add(client)
            }
            Thread({ handleClient(session, client) }, "KeySlate-FastClient").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun isPeerAuthorized(context: Context, client: LocalSocket): Boolean {
        val peerUid = runCatching { client.peerCredentials.uid }.getOrNull() ?: return false
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val myUid = Process.myUid()
        return CallerAuthGate.isCallerAllowed(
            isDebuggable = isDebuggable,
            callingUid = peerUid,
            myUid = myUid,
            signatureMatches = {
                runCatching {
                    context.packageManager.checkSignatures(myUid, peerUid) == PackageManager.SIGNATURE_MATCH
                }.getOrDefault(false)
            },
        )
    }

    private fun handleClient(session: BridgeSession, client: LocalSocket) {
        try {
            val input = BufferedInputStream(client.inputStream, 8192)
            val output = BufferedOutputStream(client.outputStream, 8192)
            while (!session.closed) {
                val line = readUtf8Line(input, MAX_REQUEST_LINE_BYTES) ?: break
                if (line.isBlank()) continue
                session.lastActivityMs.set(SystemClock.elapsedRealtime())
                val response = processJsonLine(session, line)
                val bytes = (response + "\n").toByteArray(Charsets.UTF_8)
                output.write(bytes)
                output.flush()
            }
        } catch (_: IOException) {
            // Normal client disconnect or bridge shutdown.
        } catch (_: Throwable) {
            // Defensive guard; never crash host process.
        } finally {
            synchronized(session.openSockets) {
                session.openSockets.remove(client)
            }
            session.activeClients.decrementAndGet()
            runCatching { client.close() }
        }
    }

    private fun processJsonLine(session: BridgeSession, line: String): String {
        val envelope = try {
            JSONObject(line)
        } catch (t: Throwable) {
            return errorJsonString(HarnessContract.ErrorCode.INVALID_JSON, "Malformed bridge request JSON: ${t.message}")
        }
        val token = envelope.optString("token", "")
        if (!validateToken(session.token, token)) {
            return errorJsonString(HarnessContract.ErrorCode.PERMISSION_DENIED, "Invalid session bridge token.")
        }
        val method = envelope.optString("method", "").trim()
        if (method.isEmpty()) {
            return errorJsonString(HarnessContract.ErrorCode.INVALID_ARGUMENT, "Missing 'method' in bridge request.")
        }
        val payload = envelope.optJSONObject("payload") ?: JSONObject()
        session.requestsServed.incrementAndGet()
        val bundle = HarnessRouter.dispatchRequest(
            context = session.appContext,
            method = method,
            req = payload,
            arg = null,
            encodeB64 = false,
            allowBatch = true,
            allowBridgeStart = false,
        )
        return bundle.getString(HarnessContract.KEY_JSON)
            ?: errorJsonString(HarnessContract.ErrorCode.INTERNAL_ERROR, "Empty router response.")
    }

    private fun readUtf8Line(input: BufferedInputStream, maxBytes: Int): String? {
        val buf = ByteArrayOutputStream(256)
        while (true) {
            val b = input.read()
            if (b < 0) {
                return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                return buf.toString(Charsets.UTF_8.name())
            }
            if (b != '\r'.code) {
                if (buf.size() >= maxBytes) {
                    throw IOException("Request line exceeds $maxBytes bytes")
                }
                buf.write(b)
            }
        }
    }

    internal fun validateToken(expected: String, provided: String): Boolean {
        if (expected.isEmpty() || provided.isEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        val sb = StringBuilder(byteCount * 2)
        for (b in bytes) {
            sb.append(Character.forDigit((b.toInt() ushr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
    }

    private fun errorJsonString(code: HarnessContract.ErrorCode, message: String): String =
        JSONObject().apply {
            put("ok", false)
            put("protocolVersion", HarnessContract.PROTOCOL_VERSION)
            put("errorCode", code.code)
            put("errorMessage", message)
        }.toString()
}
