package io.github.stardomains3.oxproxion

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.connectbot.sshlib.AuthResult
import org.connectbot.sshlib.ConnectResult
import org.connectbot.sshlib.HostKeyVerifier
import org.connectbot.sshlib.PublicKey
import org.connectbot.sshlib.SftpClient
import org.connectbot.sshlib.SftpFileHandle
import org.connectbot.sshlib.SftpOpenFlag
import org.connectbot.sshlib.SftpResult
import org.connectbot.sshlib.SftpStatusCode
import org.connectbot.sshlib.SshClient
import org.connectbot.sshlib.SshClientConfig
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

/**
 * Dedicated SSH helper — completely separate from the app's HTTP clients (OkHttp / Ktor HTTP).
 * cbssh manages its own TCP transport and SSH protocol state machine.
 */
object SshTestHelper {

    private const val MAX_OUTPUT_CHARS = 12_000
    private const val MAX_OUTPUT_BYTES = MAX_OUTPUT_CHARS * 4 + 4 // Worst-case UTF-8 byte ceiling
    private const val IDLE_TIMEOUT_MS = 2 * 60_000L // 2 minutes
    private const val MAX_SUDO_PROMPTS = 3
    private const val SFTP_CHUNK_SIZE = 64 * 1024 // 64 KiB chunks
    private const val SFTP_PIPELINE_DEPTH = 8 // 8 x 64 KiB = 512 KiB in flight
    private const val POSIX_FILE_TYPE_MASK = 0xF000
    private const val POSIX_DIR_TYPE = 0x4000

    const val DEFAULT_SFTP_TIMEOUT_MS = 5 * 60_000L // 5 minutes
    const val DEFAULT_MAX_SFTP_BYTES = 100L * 1024L * 1024L // 100 MiB (raise to 250 MiB if needed)

    private val poolScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val poolMutex = Mutex()
    private var cachedClient: SshClient? = null
    private var cachedProfileKey: String? = null
    private var disconnectObserverJob: Job? = null
    private var idleDisconnectJob: Job? = null

    private class PendingWrite(
        val offset: Long,
        val deferred: Deferred<SftpResult<*>>
    )

    private class PendingRead(
        val offset: Long,
        val requestedLength: Int,
        val deferred: Deferred<SftpResult<ByteArray?>>
    )

    private fun profileCacheKey(profile: SshProfile): String =
        "${profile.id}|${profile.host}|${profile.port}|${profile.username}|${profile.hostKeyFingerprint}"

    /** Immediately closes any cached idle SSH session (call on profile delete/edit/key clear). */
    fun disconnectCached() {
        poolScope.launch {
            poolMutex.withLock {
                disconnectCachedLocked()
            }
        }
    }

    private suspend fun disconnectCachedLocked() {
        idleDisconnectJob?.cancel()
        idleDisconnectJob = null
        disconnectObserverJob?.cancel()
        disconnectObserverJob = null
        val client = cachedClient
        cachedClient = null
        cachedProfileKey = null
        if (client != null) {
            withContext(NonCancellable) {
                try {
                    client.disconnect()
                } catch (_: Exception) {
                    // Ignore disconnect cleanup errors
                }
            }
        }
    }

    private fun scheduleIdleDisconnectLocked(expectedClient: SshClient) {
        idleDisconnectJob?.cancel()
        idleDisconnectJob = poolScope.launch {
            delay(IDLE_TIMEOUT_MS.milliseconds)
            poolMutex.withLock {
                if (cachedClient === expectedClient) {
                    disconnectCachedLocked()
                }
            }
        }
    }

    data class HostKeyInfo(
        val algorithm: String,
        val sha256Fingerprint: String
    )

    sealed class TestOutcome {
        data class Success(
            val hostKey: HostKeyInfo,
            val newlyTrusted: Boolean,
            val message: String
        ) : TestOutcome()

        data class HostKeyRejected(val hostKey: HostKeyInfo) : TestOutcome()

        data class HostKeyMismatch(
            val expectedFingerprint: String,
            val actual: HostKeyInfo
        ) : TestOutcome()

        data class Failure(
            val stage: String,
            val detail: String
        ) : TestOutcome()
    }

    /** Formats a server host key using standard OpenSSH SHA-256 fingerprint notation. */
    fun toHostKeyInfo(key: PublicKey): HostKeyInfo {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encoded)
        val b64 = Base64.encodeToString(digest, Base64.NO_WRAP or Base64.NO_PADDING)
        return HostKeyInfo(
            algorithm = key.type,
            sha256Fingerprint = "SHA256:$b64"
        )
    }

    /**
     * Connects to [host]:[port], verifies the server host key via TOFU, and authenticates
     * with [privateKeyData] (+ optional [passphrase]).
     *
     * @param savedFingerprint Existing pinned fingerprint (`SHA256:...`), or null on first connect.
     * @param onPromptTrustHost Suspend callback invoked on the caller's UI when [savedFingerprint] is null.
     *                          Return true if the user trusts and wants to save this host key.
     * @param onHostKeyMismatch Callback invoked if the server's key changed from [savedFingerprint].
     */
    suspend fun testConnectAndAuth(
        host: String,
        port: Int,
        username: String,
        privateKeyData: ByteArray,
        passphrase: String?,
        savedFingerprint: String?,
        timeoutMs: Long = 20_000L,
        onPromptTrustHost: suspend (HostKeyInfo) -> Boolean,
        onHostKeyMismatch: suspend (expected: String, actual: HostKeyInfo) -> Unit
    ): TestOutcome = withContext(Dispatchers.IO) {
        var capturedHostKey: HostKeyInfo? = null
        var newlyTrusted = false
        var mismatchDetected: HostKeyInfo? = null
        val isTofu = savedFingerprint.isNullOrBlank()

        val verifier = object : HostKeyVerifier {
            override suspend fun verify(key: PublicKey): Boolean {
                val info = toHostKeyInfo(key)
                capturedHostKey = info

                return when {
                    isTofu -> {
                        val trusted = onPromptTrustHost(info)
                        if (trusted) newlyTrusted = true
                        trusted
                    }
                    savedFingerprint == info.sha256Fingerprint -> true
                    else -> {
                        mismatchDetected = info
                        onHostKeyMismatch(savedFingerprint, info)
                        false
                    }
                }
            }
        }

        val client = SshClient(SshClientConfig {
            this.host = host
            this.port = port
            hostKeyVerifier = verifier
            handshakeTimeoutMs = if (isTofu) 0 else 30_000
            disconnectTimeoutMs = 3_000
        })

        // Give the user up to 2 minutes to inspect/approve a first-time TOFU fingerprint
        val connectTimeoutMs = if (isTofu) maxOf(timeoutMs, 120_000L) else timeoutMs

        try {
            val connectResult = withTimeoutOrNull(connectTimeoutMs.milliseconds) {
                client.connect()
            } ?: return@withContext TestOutcome.Failure(
                stage = "Connect",
                detail = "Timed out after ${connectTimeoutMs / 1000}s connecting to $host:$port."
            )

            if (connectResult !is ConnectResult.Success) {
                mismatchDetected?.let { actual ->
                    return@withContext TestOutcome.HostKeyMismatch(
                        expectedFingerprint = savedFingerprint.orEmpty(),
                        actual = actual
                    )
                }
                if (capturedHostKey != null && isTofu && !newlyTrusted) {
                    return@withContext TestOutcome.HostKeyRejected(capturedHostKey)
                }
                return@withContext TestOutcome.Failure(
                    stage = "Connect",
                    detail = connectResult.toString()
                )
            }

            val hostKey = capturedHostKey ?: return@withContext TestOutcome.Failure(
                stage = "Host Verify",
                detail = "Connected, but no host key was captured."
            )

            val authResult = withTimeoutOrNull(timeoutMs.milliseconds) {
                client.authenticatePublicKey(
                    username = username,
                    privateKeyData = privateKeyData,
                    passphrase = passphrase?.takeIf { it.isNotEmpty() }
                )
            } ?: return@withContext TestOutcome.Failure(
                stage = "Auth",
                detail = "Timed out during public-key authentication."
            )

            if (authResult is AuthResult.Success) {
                TestOutcome.Success(
                    hostKey = hostKey,
                    newlyTrusted = newlyTrusted,
                    message = "Connected & authenticated as $username@$host:$port\n" +
                            "Host key: ${hostKey.algorithm}\n" +
                            "Fingerprint: ${hostKey.sha256Fingerprint}"
                )
            } else {
                TestOutcome.Failure(
                    stage = "Auth",
                    detail = "$authResult\n\n" +
                            "Note: If using an ssh-mldsa44-ed25519 key and it wasn't offered/supported, " +
                            "Android may need BouncyCastle (bcprov-jdk18on 1.84+) registered as a fallback JCA provider."
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TestOutcome.Failure(
                stage = "Error",
                detail = "${e::class.simpleName}: ${e.message ?: "Unknown error"}"
            )
        } finally {
            withContext(NonCancellable) {
                try {
                    client.disconnect()
                } catch (_: Exception) {
                    // Ignore disconnect cleanup errors
                }
            }
        }
    }

    private class SudoCancelledException : Exception("Cancelled at sudo password prompt")
    private class ExecTimeoutException : Exception("Command timed out")

    private val sudoOptionsWithArg = setOf('u', 'g', 'C', 'D', 'R', 'T', 'U', 'h', 'p', 'r', 't')
    private val envAssignRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*=.*")

    /**
     * Rewrites eligible `sudo` invocations at shell command boundaries to use `-S -p '<token>'`
     * so sudo reads the password from SSH stdin and emits a unique unforgeable marker on stderr.
     *
     * Intentionally skips:
     * - `sudo` inside single/double quotes
     * - `sudo` immediately after a single pipe `|` (so piped stdin is never stolen)
     * - `sudo` with explicit `-n` (non-interactive) or `-p` (custom prompt)
     */
    internal fun rewriteSudoForStdinPrompt(command: String, promptToken: String): Pair<String, Boolean> {
        val sb = StringBuilder(command.length + 64)
        var rewritten = false
        var i = 0
        val n = command.length
        var inSingle = false
        var inDouble = false
        var escaped = false
        var atCommandStart = true
        var afterSinglePipe = false

        while (i < n) {
            val c = command[i]

            if (escaped) {
                sb.append(c)
                escaped = false
                i++
                continue
            }

            if (inSingle) {
                sb.append(c)
                if (c == '\'') inSingle = false
                i++
                continue
            }

            if (inDouble) {
                sb.append(c)
                if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inDouble = false
                }
                i++
                continue
            }

            when {
                c == '\\' -> {
                    sb.append(c)
                    escaped = true
                    i++
                }
                c == '\'' -> {
                    sb.append(c)
                    inSingle = true
                    atCommandStart = false
                    i++
                }
                c == '"' -> {
                    sb.append(c)
                    inDouble = true
                    atCommandStart = false
                    i++
                }
                c == ';' || c == '\n' || c == '(' || c == '`' -> {
                    sb.append(c)
                    atCommandStart = true
                    afterSinglePipe = false
                    i++
                }
                c == '$' && i + 1 < n && command[i + 1] == '(' -> {
                    sb.append("$(")
                    atCommandStart = true
                    afterSinglePipe = false
                    i += 2
                }
                c == '|' -> {
                    if (i + 1 < n && command[i + 1] == '|') {
                        sb.append("||")
                        atCommandStart = true
                        afterSinglePipe = false
                        i += 2
                    } else {
                        sb.append('|')
                        atCommandStart = true
                        afterSinglePipe = true
                        i++
                    }
                }
                c == '&' -> {
                    if (i + 1 < n && command[i + 1] == '&') {
                        sb.append("&&")
                        i += 2
                    } else {
                        sb.append('&')
                        i++
                    }
                    atCommandStart = true
                    afterSinglePipe = false
                }
                c.isWhitespace() -> {
                    sb.append(c)
                    i++
                }
                atCommandStart -> {
                    val start = i
                    while (i < n && !command[i].isWhitespace() &&
                        command[i] !in charArrayOf(';', '|', '&', '(', ')', '`', '\'', '"')
                    ) {
                        i++
                    }
                    val token = command.substring(start, i)
                    sb.append(token)

                    if (!afterSinglePipe && (token == "sudo" || token == "/usr/bin/sudo")) {
                        val [hasS, hasP, hasN] = inspectSudoFlags(command, i)
                        if (!hasN && !hasP) {
                            if (hasS) {
                                sb.append(" -p '").append(promptToken).append('\'')
                            } else {
                                sb.append(" -S -p '").append(promptToken).append('\'')
                            }
                            rewritten = true
                        }
                        atCommandStart = false
                    } else if (envAssignRegex.matches(token)) {
                        // Keep atCommandStart = true for `FOO=bar sudo ...`
                    } else {
                        atCommandStart = false
                    }
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }

        return sb.toString() to rewritten
    }

    private fun inspectSudoFlags(command: String, startIndex: Int): Triple<Boolean, Boolean, Boolean> {
        var hasS = false
        var hasP = false
        var hasN = false
        var i = startIndex
        val n = command.length

        while (i < n) {
            while (i < n && (command[i] == ' ' || command[i] == '\t')) i++
            if (i >= n) break
            if (command[i] in charArrayOf(';', '|', '&', '\n', ')', '`')) break
            if (command[i] != '-') break

            // Read flag token
            val flagStart = i
            while (i < n && !command[i].isWhitespace() && command[i] !in charArrayOf(';', '|', '&', ')', '`')) {
                i++
            }
            val flag = command.substring(flagStart, i)
            if (flag == "--") break

            if (flag.startsWith("--")) {
                when {
                    flag == "--stdin" -> hasS = true
                    flag == "--non-interactive" -> hasN = true
                    flag == "--prompt" || flag.startsWith("--prompt=") -> hasP = true
                    flag in setOf("--user", "--group", "--chdir", "--chroot", "--command-timeout", "--other-user", "--host", "--role", "--type", "--close-from") -> {
                        // Skip separate argument word
                        while (i < n && (command[i] == ' ' || command[i] == '\t')) i++
                        i = skipShellWord(command, i)
                    }
                }
                continue
            }

            // Short option bundle (e.g., -u, -nE, -Sp)
            var consumeNextWord = false
            for (k in 1 until flag.length) {
                val ch = flag[k]
                when (ch) {
                    'S' -> hasS = true
                    'n' -> hasN = true
                    'p' -> hasP = true
                }
                if (ch in sudoOptionsWithArg) {
                    // If nothing remains in this bundle, the next word is the option's argument
                    if (k == flag.lastIndex) consumeNextWord = true
                    break
                }
            }
            if (consumeNextWord) {
                while (i < n && (command[i] == ' ' || command[i] == '\t')) i++
                i = skipShellWord(command, i)
            }
        }

        return Triple(hasS, hasP, hasN)
    }

    private fun skipShellWord(s: String, startIndex: Int): Int {
        var i = startIndex
        val n = s.length
        var inSingle = false
        var inDouble = false
        var escaped = false
        while (i < n) {
            val c = s[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (inSingle) {
                if (c == '\'') inSingle = false
                i++
                continue
            }
            if (inDouble) {
                if (c == '\\') escaped = true
                else if (c == '"') inDouble = false
                i++
                continue
            }
            when {
                c == '\\' -> escaped = true
                c == '\'' -> inSingle = true
                c == '"' -> inDouble = true
                c.isWhitespace() || c in charArrayOf(';', '|', '&', ')', '`') -> break
            }
            i++
        }
        return i
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        val maxStart = haystack.size - needle.size
        outer@ for (i in 0..maxStart) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /** Length of the longest suffix of [data] that equals a proper prefix of [needle]. */
    private fun matchingPrefixTailLength(data: ByteArray, needle: ByteArray): Int {
        val maxLen = minOf(data.size, needle.size - 1)
        for (len in maxLen downTo 1) {
            var match = true
            val offset = data.size - len
            for (j in 0 until len) {
                if (data[offset + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return len
        }
        return 0
    }

    /**
     * Executes a single remote command on a verified [profile] using strict host-key pinning.
     * Reuses a cached authenticated connection for up to 2 minutes of inactivity so chained
     * tool calls don't repeat the SSH handshake on every command.
     *
     * When [profile.allowSudoPasswordPrompt] is enabled and [onPromptSudoPassword] is supplied,
     * eligible `sudo` commands are rewritten with `-S -p '<random_token>'` so password prompts
     * are answered directly by the user via Android UI without ever exposing the password to the AI.
     */
    suspend fun execCommand(
        profile: SshProfile,
        privateKeyData: ByteArray,
        passphrase: String?,
        command: String,
        timeoutMs: Long = 30_000L,
        disconnectAfter: Boolean = false,
        onPromptSudoPassword: (suspend (hostDisplayName: String, command: String, attempt: Int, isRetry: Boolean) -> String?)? = null
    ): String = withContext(Dispatchers.IO) {
        val expectedFingerprint = profile.hostKeyFingerprint
        if (!profile.verified || expectedFingerprint.isNullOrBlank()) {
            return@withContext "SSH error: Selected host '${profile.displayName()}' is not verified."
        }

        val targetKey = profileCacheKey(profile)
        val sudoCallback = if (profile.allowSudoPasswordPrompt) onPromptSudoPassword else null
        val [execCommandLine, sudoPromptToken] = if (sudoCallback != null) {
            val token = "__OPENCHAT_SUDO_${UUID.randomUUID().toString().replace("-", "")}__:"
            val [rewritten, didRewrite] = rewriteSudoForStdinPrompt(command, token)
            if (didRewrite) rewritten to token else command to null
        } else {
            command to null
        }

        poolMutex.withLock {
            // Pause the idle timer while a command is actively running
            idleDisconnectJob?.cancel()
            idleDisconnectJob = null

            val result = try {
                // Phase 1: connect, auth, open session, and start exec (standard timeout)
                val openResult: Pair<org.connectbot.sshlib.SshSession?, String?>? =
                    withTimeoutOrNull(timeoutMs.milliseconds) {
                        var client: SshClient? = cachedClient?.takeIf { cachedProfileKey == targetKey }
                        val reused = client != null

                        if (!reused) {
                            disconnectCachedLocked()
                            val [freshClient, connectError] = connectAndAuthPinned(
                                profile = profile,
                                expectedFingerprint = expectedFingerprint,
                                privateKeyData = privateKeyData,
                                passphrase = passphrase
                            )
                            if (freshClient == null) {
                                return@withTimeoutOrNull null to (connectError ?: "SSH connection failed.")
                            }
                            client = freshClient
                            cacheClientLocked(freshClient, targetKey)
                        }

                        // Open a session channel; if a cached connection silently died, reconnect once
                        var session = try {
                            client.openSession()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }

                        if (session == null && reused) {
                            disconnectCachedLocked()
                            val [freshClient, connectError] = connectAndAuthPinned(
                                profile = profile,
                                expectedFingerprint = expectedFingerprint,
                                privateKeyData = privateKeyData,
                                passphrase = passphrase
                            )
                            if (freshClient == null) {
                                return@withTimeoutOrNull null to (connectError ?: "SSH reconnection failed.")
                            }
                            cacheClientLocked(freshClient, targetKey)
                            session = try {
                                freshClient.openSession()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                disconnectCachedLocked()
                                return@withTimeoutOrNull null to "SSH error: Failed to open remote session (${e.message})."
                            }
                        }

                        if (session == null) {
                            disconnectCachedLocked()
                            return@withTimeoutOrNull null to "SSH error: Failed to open remote session."
                        }

                        val execAccepted = try {
                            session.requestExec(execCommandLine)
                        } catch (e: CancellationException) {
                            withContext(NonCancellable) {
                                try { session.close() } catch (_: Exception) {}
                            }
                            throw e
                        } catch (e: Exception) {
                            withContext(NonCancellable) {
                                try { session.close() } catch (_: Exception) {}
                            }
                            disconnectCachedLocked()
                            return@withTimeoutOrNull null to "SSH error (${e::class.simpleName}): ${e.message ?: "Unknown error"}"
                        }

                        if (!execAccepted) {
                            withContext(NonCancellable) {
                                try { session.close() } catch (_: Exception) {}
                            }
                            return@withTimeoutOrNull null to "SSH error: Server rejected exec request."
                        }

                        session to null
                    }

                if (openResult == null) {
                    disconnectCachedLocked()
                    return@withLock "SSH error: Command timed out after ${timeoutMs / 1000}s."
                }

                val [session, openError] = openResult
                if (session == null) {
                    if (disconnectAfter) disconnectCachedLocked()
                    else cachedClient?.let { scheduleIdleDisconnectLocked(it) }
                    return@withLock openError ?: "SSH connection failed."
                }

                // Phase 2: stream stdout/stderr with a pausable watchdog (paused while user types sudo password)
                val waitingForSudo = AtomicBoolean(false)
                try {
                    val stdoutBytes = ByteArrayOutputStream()
                    val stderrBytes = ByteArrayOutputStream()
                    var stdoutTruncated = false
                    var stderrTruncated = false

                    fun writeCapped(target: ByteArrayOutputStream, data: ByteArray, offset: Int, length: Int): Boolean {
                        if (length <= 0) return false
                        return if (target.size() < MAX_OUTPUT_BYTES) {
                            val remaining = MAX_OUTPUT_BYTES - target.size()
                            val toWrite = minOf(length, remaining)
                            target.write(data, offset, toWrite)
                            length > remaining
                        } else {
                            true
                        }
                    }

                    val promptBytes = sudoPromptToken?.toByteArray(Charsets.US_ASCII)

                    coroutineScope {
                        val watchdogJob = launch {
                            var activeElapsedMs = 0L
                            var lastTick = System.currentTimeMillis()
                            while (activeElapsedMs < timeoutMs) {
                                delay(250.milliseconds)
                                val now = System.currentTimeMillis()
                                val delta = (now - lastTick).coerceAtLeast(0L)
                                lastTick = now
                                if (!waitingForSudo.get()) {
                                    activeElapsedMs += delta
                                }
                            }
                            throw ExecTimeoutException()
                        }

                        try {
                            val errJob = launch {
                                if (promptBytes == null || sudoCallback == null) {
                                    for (chunk in session.stderr) {
                                        if (writeCapped(stderrBytes, chunk, 0, chunk.size)) {
                                            stderrTruncated = true
                                        }
                                    }
                                } else {
                                    var pendingErr = ByteArray(0)
                                    var sudoAttempts = 0
                                    for (chunk in session.stderr) {
                                        val combined = ByteArray(pendingErr.size + chunk.size)
                                        pendingErr.copyInto(combined, 0)
                                        chunk.copyInto(combined, pendingErr.size)
                                        var buffer = combined

                                        while (true) {
                                            val matchIdx = indexOfBytes(buffer, promptBytes)
                                            if (matchIdx < 0) break

                                            if (writeCapped(stderrBytes, buffer, 0, matchIdx)) {
                                                stderrTruncated = true
                                            }
                                            val isRetry = sudoAttempts > 0 &&
                                                    String(buffer, 0, matchIdx, Charsets.UTF_8)
                                                        .contains("try again", ignoreCase = true)
                                            buffer = buffer.copyOfRange(matchIdx + promptBytes.size, buffer.size)

                                            sudoAttempts++
                                            if (sudoAttempts > MAX_SUDO_PROMPTS) {
                                                withContext(NonCancellable) {
                                                    runCatching { session.sendEof() }
                                                }
                                                throw SudoCancelledException()
                                            }

                                            waitingForSudo.set(true)
                                            val password = try {
                                                sudoCallback(profile.displayName(), command, sudoAttempts, isRetry)
                                            } finally {
                                                waitingForSudo.set(false)
                                            }

                                            if (password == null) {
                                                withContext(NonCancellable) {
                                                    runCatching { session.sendEof() }
                                                }
                                                throw SudoCancelledException()
                                            }

                                            val pwBytes = (password + "\n").toByteArray(Charsets.UTF_8)
                                            try {
                                                session.write(pwBytes)
                                            } finally {
                                                pwBytes.fill(0)
                                            }
                                        }

                                        val keepLen = matchingPrefixTailLength(buffer, promptBytes)
                                        val flushLen = buffer.size - keepLen
                                        if (flushLen > 0) {
                                            if (writeCapped(stderrBytes, buffer, 0, flushLen)) {
                                                stderrTruncated = true
                                            }
                                        }
                                        pendingErr = if (keepLen > 0) {
                                            buffer.copyOfRange(flushLen, buffer.size)
                                        } else {
                                            ByteArray(0)
                                        }
                                    }

                                    if (pendingErr.isNotEmpty()) {
                                        if (writeCapped(stderrBytes, pendingErr, 0, pendingErr.size)) {
                                            stderrTruncated = true
                                        }
                                    }
                                }
                            }

                            for (chunk in session.stdout) {
                                if (writeCapped(stdoutBytes, chunk, 0, chunk.size)) {
                                    stdoutTruncated = true
                                }
                            }
                            errJob.join()
                        } finally {
                            watchdogJob.cancel()
                        }
                    }

                    val rawStdout = stdoutBytes.toByteArray().toString(Charsets.UTF_8)
                    val stdoutText = if (rawStdout.length > MAX_OUTPUT_CHARS) {
                        stdoutTruncated = true
                        rawStdout.take(MAX_OUTPUT_CHARS)
                    } else {
                        rawStdout
                    }

                    val rawStderr = stderrBytes.toByteArray().toString(Charsets.UTF_8)
                    val stderrText = if (rawStderr.length > MAX_OUTPUT_CHARS) {
                        stderrTruncated = true
                        rawStderr.take(MAX_OUTPUT_CHARS)
                    } else {
                        rawStderr
                    }

                    val exitInfo = withTimeoutOrNull(5_000.milliseconds) {
                        session.exitInfo.await()
                    }
                    buildString {
                        append("host: ").append(profile.displayName()).append('\n')
                        if (exitInfo != null) {
                            append("exit: ").append(exitInfo).append('\n')
                        }
                        append("stdout:\n")
                        append(if (stdoutText.isEmpty()) "(empty)" else stdoutText)
                        if (stdoutTruncated) append("\n...[stdout truncated at $MAX_OUTPUT_CHARS chars]")
                        if (stderrText.isNotEmpty()) {
                            append("\nstderr:\n").append(stderrText)
                            if (stderrTruncated) append("\n...[stderr truncated at $MAX_OUTPUT_CHARS chars]")
                        }
                    }
                } catch (_: SudoCancelledException) {
                    "SSH command cancelled by user at sudo password prompt."
                } catch (_: ExecTimeoutException) {
                    disconnectCachedLocked()
                    "SSH error: Command timed out after ${timeoutMs / 1000}s."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    disconnectCachedLocked()
                    "SSH error (${e::class.simpleName}): ${e.message ?: "Unknown error"}"
                } finally {
                    withContext(NonCancellable) {
                        try {
                            session.close()
                        } catch (_: Exception) {
                            // Ignore channel close errors
                        }
                    }
                }
            } catch (e: CancellationException) {
                // External cancellation (e.g. user stopped generation)
                cachedClient?.let { scheduleIdleDisconnectLocked(it) }
                throw e
            }

            if (disconnectAfter) {
                disconnectCachedLocked()
                result
            } else {
                cachedClient?.let { scheduleIdleDisconnectLocked(it) }
                result
            }
        }
    }

    /**
     * Uploads a file from Android via [openSource] to [remotePath] over SFTP on a verified
     * [profile] using strict host-key pinning, pipelined writes, and the shared cached SSH connection.
     *
     * Safety-minded defaults:
     * - Refuses to overwrite an existing remote path (stat check + EXCLUDE flag).
     * - Enforces [maxBytes] cap during streaming.
     * - Attempts best-effort removal of partially uploaded files if transfer fails.
     */
    suspend fun sftpUpload(
        profile: SshProfile,
        privateKeyData: ByteArray,
        passphrase: String?,
        localDisplayPath: String,
        remotePath: String,
        expectedLocalSize: Long? = null,
        maxBytes: Long = DEFAULT_MAX_SFTP_BYTES,
        timeoutMs: Long = DEFAULT_SFTP_TIMEOUT_MS,
        openSource: () -> InputStream?,
        disconnectAfter: Boolean = false
    ): String = withPooledSftp(
        profile = profile,
        privateKeyData = privateKeyData,
        passphrase = passphrase,
        timeoutMs = timeoutMs,
        disconnectAfter = disconnectAfter
    ) { sftp ->
        val resolvedRemote = resolveRemotePath(sftp, remotePath)
            ?: return@withPooledSftp "SFTP error: Invalid remote path '$remotePath'."

        if (expectedLocalSize != null && expectedLocalSize > maxBytes) {
            return@withPooledSftp "SFTP error: Local file '$localDisplayPath' (${formatBytes(expectedLocalSize)}) exceeds the ${formatBytes(maxBytes)} transfer limit."
        }

        // Reject if destination already exists (no overwrites)
        when (val statRes = sftp.stat(resolvedRemote)) {
            is SftpResult.Success -> {
                return@withPooledSftp "SFTP error: Remote path '$resolvedRemote' already exists. Overwriting is disabled; choose a new remote filename."
            }
            is SftpResult.ServerError -> {
                if (statRes.statusCode != SftpStatusCode.NO_SUCH_FILE) {
                    return@withPooledSftp "SFTP error checking remote path '$resolvedRemote': ${formatSftpError(statRes)}"
                }
            }
            else -> {
                return@withPooledSftp "SFTP error checking remote path '$resolvedRemote': ${formatSftpError(statRes)}"
            }
        }

        val inputStream = try {
            openSource()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return@withPooledSftp "SFTP error: Could not open local file '$localDisplayPath' (${e.message ?: "Unknown error"})."
        } ?: return@withPooledSftp "SFTP error: Could not open input stream for local file '$localDisplayPath'."

        var remoteCreated = false
        var transferSucceeded = false
        var handle: SftpFileHandle? = null

        try {
            BufferedInputStream(inputStream, SFTP_CHUNK_SIZE).use { input ->
                val openResult = sftp.open(
                    path = resolvedRemote,
                    flags = setOf(SftpOpenFlag.WRITE, SftpOpenFlag.CREATE, SftpOpenFlag.EXCLUDE)
                )
                val openHandle = when (openResult) {
                    is SftpResult.Success -> {
                        remoteCreated = true
                        handle = openResult.value
                        openResult.value
                    }
                    else -> {
                        return@withPooledSftp "SFTP error opening remote file '$resolvedRemote' for write (it may already exist or parent directory may be missing): ${formatSftpError(openResult)}"
                    }
                }

                val buffer = ByteArray(SFTP_CHUNK_SIZE)
                var offset = 0L

                val uploadError: String? = coroutineScope {
                    val inFlight = ArrayDeque<PendingWrite>(SFTP_PIPELINE_DEPTH)

                    suspend fun awaitOldest(): String? {
                        val pending = inFlight.removeFirst()
                        val writeResult = pending.deferred.await()
                        return if (writeResult is SftpResult.Success) {
                            null
                        } else {
                            "SFTP error writing to '$resolvedRemote' at offset ${pending.offset}: ${formatSftpError(writeResult)}"
                        }
                    }

                    try {
                        while (true) {
                            val bytesRead = input.read(buffer)
                            if (bytesRead <= 0) break

                            if (offset + bytesRead > maxBytes) {
                                return@coroutineScope "SFTP error: Upload aborted because '$localDisplayPath' exceeded the ${formatBytes(maxBytes)} transfer limit."
                            }

                            val chunkOffset = offset
                            val chunk = buffer.copyOf(bytesRead)
                            offset += bytesRead

                            inFlight.addLast(
                                PendingWrite(
                                    offset = chunkOffset,
                                    deferred = async { sftp.write(openHandle, chunkOffset, chunk) }
                                )
                            )

                            if (inFlight.size >= SFTP_PIPELINE_DEPTH) {
                                val err = awaitOldest()
                                if (err != null) return@coroutineScope err
                            }
                        }

                        while (inFlight.isNotEmpty()) {
                            val err = awaitOldest()
                            if (err != null) return@coroutineScope err
                        }

                        null
                    } finally {
                        for (pending in inFlight) {
                            pending.deferred.cancel()
                        }
                    }
                }

                if (uploadError != null) {
                    return@withPooledSftp uploadError
                }

                val closeHandleResult = sftp.close(openHandle)
                handle = null
                if (closeHandleResult !is SftpResult.Success) {
                    return@withPooledSftp "SFTP error finalizing remote file '$resolvedRemote': ${formatSftpError(closeHandleResult)}"
                }

                transferSucceeded = true
                "SFTP upload complete on ${profile.displayName()}:\n" +
                        "from (SAF): $localDisplayPath\n" +
                        "to (remote): $resolvedRemote\n" +
                        "size: ${formatBytes(offset)} ($offset bytes)"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "SFTP upload error (${e::class.simpleName}): ${e.message ?: "Unknown error"}"
        } finally {
            withContext(NonCancellable) {
                handle?.let { openHandle ->
                    try {
                        sftp.close(openHandle)
                    } catch (_: Exception) {
                        // Best-effort handle close
                    }
                }
                if (remoteCreated && !transferSucceeded) {
                    try {
                        sftp.remove(resolvedRemote)
                    } catch (_: Exception) {
                        // Best-effort cleanup of partial remote file
                    }
                }
            }
        }
    }

    /**
     * Downloads [remotePath] over SFTP on a verified [profile] into Android SAF via [openDestination]
     * using pipelined reads with automatic short-read gap recovery.
     *
     * Safety-minded defaults:
     * - Verifies the remote file exists, is not a directory, and is within [maxBytes] BEFORE
     *   calling [openDestination] (so no empty/partial SAF file or folder is created on failure).
     * - Calls [cleanupPartial] if the transfer fails or is cancelled after [openDestination] opens.
     */
    suspend fun sftpDownload(
        profile: SshProfile,
        privateKeyData: ByteArray,
        passphrase: String?,
        remotePath: String,
        localDisplayPath: String,
        maxBytes: Long = DEFAULT_MAX_SFTP_BYTES,
        timeoutMs: Long = DEFAULT_SFTP_TIMEOUT_MS,
        openDestination: () -> OutputStream?,
        cleanupPartial: suspend () -> Unit,
        disconnectAfter: Boolean = false,
        describeSavedPath: () -> String = { localDisplayPath }
    ): String = withPooledSftp(
        profile = profile,
        privateKeyData = privateKeyData,
        passphrase = passphrase,
        timeoutMs = timeoutMs,
        disconnectAfter = disconnectAfter
    ) { sftp ->
        val resolvedRemote = resolveRemotePath(sftp, remotePath)
            ?: return@withPooledSftp "SFTP error: Invalid remote path '$remotePath'."

        val attrs = when (val statRes = sftp.stat(resolvedRemote)) {
            is SftpResult.Success -> statRes.value
            else -> return@withPooledSftp "SFTP error accessing remote path '$resolvedRemote': ${formatSftpError(statRes)}"
        }

        val perms = attrs.permissions
        if (perms != null && (perms and POSIX_FILE_TYPE_MASK) == POSIX_DIR_TYPE) {
            return@withPooledSftp "SFTP error: Remote path '$resolvedRemote' is a directory, not a file."
        }

        val remoteSize = attrs.size
        if (remoteSize != null && remoteSize > maxBytes) {
            return@withPooledSftp "SFTP error: Remote file '$resolvedRemote' (${formatBytes(remoteSize)}) exceeds the ${formatBytes(maxBytes)} transfer limit."
        }

        val handle = when (val openResult = sftp.open(resolvedRemote, setOf(SftpOpenFlag.READ))) {
            is SftpResult.Success -> openResult.value
            else -> return@withPooledSftp "SFTP error opening remote file '$resolvedRemote' for read: ${formatSftpError(openResult)}"
        }

        var destinationOpened = false
        var transferSucceeded = false
        var outputStream: OutputStream? = null

        try {
            val rawStream = try {
                openDestination()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                return@withPooledSftp "SFTP error: Could not create local file '$localDisplayPath' (${e.message ?: "Unknown error"})."
            }

            if (rawStream == null) {
                return@withPooledSftp "SFTP error: Could not open output stream for local file '$localDisplayPath'."
            }
            outputStream = BufferedOutputStream(rawStream, SFTP_CHUNK_SIZE)
            destinationOpened = true

            var totalWritten = 0L
            outputStream.use { output ->
                val downloadError: String? = coroutineScope {
                    val inFlight = ArrayDeque<PendingRead>(SFTP_PIPELINE_DEPTH)
                    var readChunkSize = SFTP_CHUNK_SIZE
                    var nextOffset = 0L

                    fun scheduleToTarget() {
                        while (true) {
                            val targetDepth = when {
                                remoteSize == null -> SFTP_PIPELINE_DEPTH
                                remoteSize <= 0L -> 1
                                nextOffset >= remoteSize -> 1
                                else -> SFTP_PIPELINE_DEPTH
                            }
                            if (inFlight.size >= targetDepth) break

                            val reqOffset = nextOffset
                            val reqLen = readChunkSize
                            nextOffset += reqLen
                            inFlight.addLast(
                                PendingRead(
                                    offset = reqOffset,
                                    requestedLength = reqLen,
                                    deferred = async { sftp.read(handle, reqOffset, reqLen) }
                                )
                            )
                        }
                    }

                    try {
                        scheduleToTarget()

                        while (inFlight.isNotEmpty()) {
                            val pending = inFlight.removeFirst()
                            val data = when (val readRes = pending.deferred.await()) {
                                is SftpResult.Success -> readRes.value
                                else -> {
                                    return@coroutineScope "SFTP error reading '$resolvedRemote' at offset ${pending.offset}: ${formatSftpError(readRes)}"
                                }
                            }

                            if (data == null || data.isEmpty()) {
                                break
                            }

                            if (totalWritten + data.size > maxBytes) {
                                return@coroutineScope "SFTP error: Download aborted because '$resolvedRemote' exceeded the ${formatBytes(maxBytes)} transfer limit."
                            }

                            output.write(data)
                            totalWritten += data.size

                            if (data.size < pending.requestedLength) {
                                // Either EOF or a server-capped short read: fill any remaining gap
                                // before the next pipelined offset so bytes are never skipped.
                                var gapOffset = pending.offset + data.size
                                val chunkEnd = pending.offset + pending.requestedLength
                                var hitEof = false

                                while (gapOffset < chunkEnd) {
                                    val gapLen = (chunkEnd - gapOffset).toInt()
                                    val gapData = when (val gapRes = sftp.read(handle, gapOffset, gapLen)) {
                                        is SftpResult.Success -> gapRes.value
                                        else -> {
                                            return@coroutineScope "SFTP error reading '$resolvedRemote' at offset $gapOffset: ${formatSftpError(gapRes)}"
                                        }
                                    }
                                    if (gapData == null || gapData.isEmpty()) {
                                        hitEof = true
                                        break
                                    }
                                    if (totalWritten + gapData.size > maxBytes) {
                                        return@coroutineScope "SFTP error: Download aborted because '$resolvedRemote' exceeded the ${formatBytes(maxBytes)} transfer limit."
                                    }
                                    output.write(gapData)
                                    totalWritten += gapData.size
                                    gapOffset += gapData.size
                                }

                                if (hitEof) {
                                    break
                                } else {
                                    // Match the server's read cap for future pipelined requests
                                    readChunkSize = data.size.coerceIn(4 * 1024, SFTP_CHUNK_SIZE)
                                }
                            }

                            scheduleToTarget()
                        }

                        null
                    } finally {
                        for (pending in inFlight) {
                            pending.deferred.cancel()
                        }
                    }
                }

                if (downloadError != null) {
                    return@withPooledSftp downloadError
                }
                output.flush()
            }
            outputStream = null

            transferSucceeded = true
            val savedPath = describeSavedPath()
            "SFTP download complete from ${profile.displayName()}:\n" +
                    "from (remote): $resolvedRemote\n" +
                    "to (SAF): $savedPath\n" +
                    "size: ${formatBytes(totalWritten)} ($totalWritten bytes)"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "SFTP download error (${e::class.simpleName}): ${e.message ?: "Unknown error"}"
        } finally {
            withContext(NonCancellable) {
                try {
                    outputStream?.close()
                } catch (_: Exception) {
                    // Best-effort output stream close
                }
                try {
                    sftp.close(handle)
                } catch (_: Exception) {
                    // Best-effort handle close
                }
                if (destinationOpened && !transferSucceeded) {
                    try {
                        cleanupPartial()
                    } catch (_: Exception) {
                        // Best-effort cleanup of partial SAF file
                    }
                }
            }
        }
    }

    private suspend fun withPooledSftp(
        profile: SshProfile,
        privateKeyData: ByteArray,
        passphrase: String?,
        timeoutMs: Long,
        disconnectAfter: Boolean = false,
        block: suspend (SftpClient) -> String,
    ): String = withContext(Dispatchers.IO) {
        val expectedFingerprint = profile.hostKeyFingerprint
        if (!profile.verified || expectedFingerprint.isNullOrBlank()) {
            return@withContext "SSH error: Selected host '${profile.displayName()}' is not verified."
        }

        val targetKey = profileCacheKey(profile)

        poolMutex.withLock {
            idleDisconnectJob?.cancel()
            idleDisconnectJob = null

            val result = try {
                withTimeoutOrNull(timeoutMs.milliseconds) {
                    var client: SshClient? = cachedClient?.takeIf { cachedProfileKey == targetKey }
                    val reused = client != null

                    if (!reused) {
                        disconnectCachedLocked()
                        val [freshClient, connectError] = connectAndAuthPinned(
                            profile = profile,
                            expectedFingerprint = expectedFingerprint,
                            privateKeyData = privateKeyData,
                            passphrase = passphrase
                        )
                        if (freshClient == null) {
                            return@withTimeoutOrNull connectError ?: "SSH connection failed."
                        }
                        client = freshClient
                        cacheClientLocked(freshClient, targetKey)
                    }

                    var sftpResult = try {
                        client.openSftp()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SftpResult.IoError(e)
                    }

                    // If a cached connection silently died, reconnect once (don't retry if server rejected sftp subsystem)
                    val shouldReconnect = reused && sftpResult !is SftpResult.Success &&
                            !(sftpResult is SftpResult.ProtocolError &&
                                    sftpResult.message.contains("rejected SFTP subsystem", ignoreCase = true))

                    if (shouldReconnect) {
                        disconnectCachedLocked()
                        val [freshClient, connectError] = connectAndAuthPinned(
                            profile = profile,
                            expectedFingerprint = expectedFingerprint,
                            privateKeyData = privateKeyData,
                            passphrase = passphrase
                        )
                        if (freshClient == null) {
                            return@withTimeoutOrNull connectError ?: "SSH reconnection failed."
                        }
                        cacheClientLocked(freshClient, targetKey)
                        sftpResult = try {
                            freshClient.openSftp()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            disconnectCachedLocked()
                            return@withTimeoutOrNull "SFTP error: Failed to open SFTP session (${e.message})."
                        }
                    }

                    val sftp = when (sftpResult) {
                        is SftpResult.Success -> sftpResult.value
                        else -> {
                            return@withTimeoutOrNull "SFTP error: Failed to open SFTP session (${formatSftpError(sftpResult)})."
                        }
                    }

                    try {
                        block(sftp)
                    } finally {
                        withContext(NonCancellable) {
                            try {
                                sftp.close()
                            } catch (_: Exception) {
                                // Ignore SFTP channel close errors
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                // External cancellation (e.g. user stopped the request)
                cachedClient?.let { scheduleIdleDisconnectLocked(it) }
                throw e
            }

            if (result == null) {
                disconnectCachedLocked()
                "SFTP error: Transfer timed out after ${timeoutMs / 1000}s."
            } else if (disconnectAfter) {
                disconnectCachedLocked()
                result
            } else {
                cachedClient?.let { scheduleIdleDisconnectLocked(it) }
                result
            }
        }
    }

    private suspend fun resolveRemotePath(sftp: SftpClient, rawPath: String): String? {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed.contains('\u0000')) return null
        return if (trimmed == "~" || trimmed.startsWith("~/")) {
            val home = when (val real = sftp.realpath(".")) {
                is SftpResult.Success -> real.value.trimEnd('/')
                else -> return trimmed
            }
            if (trimmed == "~") home else "$home/${trimmed.removePrefix("~/")}"
        } else {
            trimmed
        }
    }

    private fun formatSftpError(result: SftpResult<*>): String = when (result) {
        is SftpResult.Success -> "OK"
        is SftpResult.ServerError -> "${result.statusCode}: ${result.message}"
        is SftpResult.ProtocolError -> result.message
        is SftpResult.IoError -> result.cause.message ?: result.cause::class.simpleName ?: "I/O error"
    }

    fun formatBytes(bytes: Long): String {
        val abs = if (bytes < 0) 0L else bytes
        return when {
            abs < 1024L -> "$abs B"
            abs < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", abs / 1024.0)
            abs < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", abs / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", abs / (1024.0 * 1024.0 * 1024.0))
        }
    }

    private fun cacheClientLocked(client: SshClient, profileKey: String) {
        cachedClient = client
        cachedProfileKey = profileKey
        disconnectObserverJob?.cancel()
        disconnectObserverJob = poolScope.launch {
            client.disconnectedFlow.collect {
                poolMutex.withLock {
                    if (cachedClient === client) {
                        idleDisconnectJob?.cancel()
                        idleDisconnectJob = null
                        cachedClient = null
                        cachedProfileKey = null
                    }
                }
            }
        }
    }

    private suspend fun connectAndAuthPinned(
        profile: SshProfile,
        expectedFingerprint: String,
        privateKeyData: ByteArray,
        passphrase: String?
    ): Pair<SshClient?, String?> {
        var mismatchDetail: String? = null
        val verifier = object : HostKeyVerifier {
            override suspend fun verify(key: PublicKey): Boolean {
                val info = toHostKeyInfo(key)
                if (info.sha256Fingerprint == expectedFingerprint) {
                    return true
                }
                mismatchDetail = "Expected $expectedFingerprint, received ${info.algorithm} ${info.sha256Fingerprint}"
                return false
            }
        }

        val config = SshClientConfig {
            host = profile.host
            port = profile.port
            hostKeyVerifier = verifier
            autoDisconnectOnLastChannelClose = false
            handshakeTimeoutMs = 20_000
            disconnectTimeoutMs = 3_000
            enableCompression = false
            environment = mapOf("LANG" to "en_US.UTF-8")
            sessionWindowSize = 256 * 1024     // 256 KiB (exec output is capped at 12k chars)
            sftpWindowSize = 2 * 1024 * 1024   // 2 MiB (4x the 512 KiB pipeline in flight)
        }
        val client = SshClient(config)

        return try {
            val connectResult = client.connect()
            if (connectResult !is ConnectResult.Success) {
                withContext(NonCancellable) {
                    try { client.disconnect() } catch (_: Exception) {}
                }
                val msg = mismatchDetail?.let {
                    "SSH error: Host key mismatch — connection aborted. ($it)"
                } ?: "SSH connection failed: $connectResult"
                return null to msg
            }

            val authResult = client.authenticatePublicKey(
                username = profile.username,
                privateKeyData = privateKeyData,
                passphrase = passphrase?.takeIf { it.isNotEmpty() }
            )
            if (authResult !is AuthResult.Success) {
                withContext(NonCancellable) {
                    try { client.disconnect() } catch (_: Exception) {}
                }
                return null to "SSH authentication failed: $authResult"
            }

            client to null
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                try { client.disconnect() } catch (_: Exception) {}
            }
            throw e
        } catch (e: Exception) {
            withContext(NonCancellable) {
                try { client.disconnect() } catch (_: Exception) {}
            }
            null to "SSH error (${e::class.simpleName}): ${e.message ?: "Unknown error"}"
        }
    }

    /** Convenience helper to bridge a MaterialAlertDialog into a suspend Boolean. */
    suspend fun awaitDialogDecision(
        showDialog: (onResult: (Boolean) -> Unit) -> Unit
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            showDialog { result ->
                if (!deferred.isCompleted) deferred.complete(result)
            }
        }
        return deferred.await()
    }
}
