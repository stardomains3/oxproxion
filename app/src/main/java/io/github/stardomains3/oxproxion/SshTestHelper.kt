package io.github.stardomains3.oxproxion

import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import org.connectbot.sshlib.SshClient
import org.connectbot.sshlib.SshClientConfig
import java.security.MessageDigest
import kotlin.time.Duration.Companion.milliseconds

/**
 * Dedicated SSH helper — completely separate from the app's HTTP clients (OkHttp / Ktor HTTP).
 * cbssh manages its own TCP transport and SSH protocol state machine.
 */
object SshTestHelper {

    private const val MAX_OUTPUT_CHARS = 12_000
    private const val IDLE_TIMEOUT_MS = 3 * 60_000L // 3 minutes

    private val poolScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val poolMutex = Mutex()
    private var cachedClient: SshClient? = null
    private var cachedProfileKey: String? = null
    private var disconnectObserverJob: Job? = null
    private var idleDisconnectJob: Job? = null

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
            try {
                client.disconnect()
            } catch (_: Exception) {
                // Ignore disconnect cleanup errors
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

        val verifier = object : HostKeyVerifier {
            override suspend fun verify(key: PublicKey): Boolean {
                val info = toHostKeyInfo(key)
                capturedHostKey = info

                return when {
                    savedFingerprint.isNullOrBlank() -> {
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

        val client = SshClient(
            host = host,
            port = port,
            hostKeyVerifier = verifier
        )

        try {
            val connectResult = withTimeoutOrNull(timeoutMs.milliseconds) {
                client.connect()
            } ?: return@withContext TestOutcome.Failure(
                stage = "Connect",
                detail = "Timed out after ${timeoutMs / 1000}s connecting to $host:$port."
            )

            if (connectResult !is ConnectResult.Success) {
                mismatchDetected?.let { actual ->
                    return@withContext TestOutcome.HostKeyMismatch(
                        expectedFingerprint = savedFingerprint.orEmpty(),
                        actual = actual
                    )
                }
                if (capturedHostKey != null && savedFingerprint.isNullOrBlank() && !newlyTrusted) {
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
        } catch (e: Exception) {
            TestOutcome.Failure(
                stage = "Error",
                detail = "${e::class.simpleName}: ${e.message ?: "Unknown error"}"
            )
        } finally {
            try {
                client.disconnect()
            } catch (_: Exception) {
                // Ignore disconnect cleanup errors
            }
        }
    }

    /**
     * Executes a single remote command on a verified [profile] using strict host-key pinning.
     * Reuses a cached authenticated connection for up to 3 minutes of inactivity so chained
     * tool calls don't repeat the SSH handshake on every command.
     */
    suspend fun execCommand(
        profile: SshProfile,
        privateKeyData: ByteArray,
        passphrase: String?,
        command: String,
        timeoutMs: Long = 30_000L
    ): String = withContext(Dispatchers.IO) {
        val expectedFingerprint = profile.hostKeyFingerprint
        if (!profile.verified || expectedFingerprint.isNullOrBlank()) {
            return@withContext "SSH error: Selected host '${profile.displayName()}' is not verified."
        }

        val targetKey = profileCacheKey(profile)

        poolMutex.withLock {
            // Pause the idle timer while a command is actively running
            idleDisconnectJob?.cancel()
            idleDisconnectJob = null

            val result = withTimeoutOrNull(timeoutMs.milliseconds) {
                var client: SshClient? = cachedClient?.takeIf { cachedProfileKey == targetKey }
                var reused = client != null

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

                // Open a session channel; if a cached connection silently died, reconnect once
                var session = try {
                    client!!.openSession()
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
                        return@withTimeoutOrNull connectError ?: "SSH reconnection failed."
                    }
                    client = freshClient
                    cacheClientLocked(freshClient, targetKey)
                    session = try {
                        freshClient.openSession()
                    } catch (e: Exception) {
                        disconnectCachedLocked()
                        return@withTimeoutOrNull "SSH error: Failed to open remote session (${e.message})."
                    }
                }

                if (session == null) {
                    disconnectCachedLocked()
                    return@withTimeoutOrNull "SSH error: Failed to open remote session."
                }

                try {
                    val execAccepted = session.requestExec(command)
                    if (!execAccepted) {
                        return@withTimeoutOrNull "SSH error: Server rejected exec request."
                    }

                    val stdoutBuf = StringBuilder()
                    val stderrBuf = StringBuilder()
                    var stdoutTruncated = false
                    var stderrTruncated = false

                    coroutineScope {
                        val errJob = launch {
                            for (chunk in session.stderr) {
                                if (stderrBuf.length < MAX_OUTPUT_CHARS) {
                                    val remaining = MAX_OUTPUT_CHARS - stderrBuf.length
                                    val text = chunk.toString(Charsets.UTF_8)
                                    stderrBuf.append(text.take(remaining))
                                    if (text.length > remaining) stderrTruncated = true
                                } else {
                                    stderrTruncated = true
                                }
                            }
                        }

                        for (chunk in session.stdout) {
                            if (stdoutBuf.length < MAX_OUTPUT_CHARS) {
                                val remaining = MAX_OUTPUT_CHARS - stdoutBuf.length
                                val text = chunk.toString(Charsets.UTF_8)
                                stdoutBuf.append(text.take(remaining))
                                if (text.length > remaining) stdoutTruncated = true
                            } else {
                                stdoutTruncated = true
                            }
                        }
                        errJob.join()
                    }

                    val exitInfo = session.exitInfo.await()
                    buildString {
                        append("host: ").append(profile.displayName()).append('\n')
                        if (exitInfo != null) {
                            append("exit: ").append(exitInfo).append('\n')
                        }
                        append("stdout:\n")
                        append(if (stdoutBuf.isEmpty()) "(empty)" else stdoutBuf.toString())
                        if (stdoutTruncated) append("\n...[stdout truncated at $MAX_OUTPUT_CHARS chars]")
                        if (stderrBuf.isNotEmpty()) {
                            append("\nstderr:\n").append(stderrBuf.toString())
                            if (stderrTruncated) append("\n...[stderr truncated at $MAX_OUTPUT_CHARS chars]")
                        }
                    }
                } catch (e: Exception) {
                    disconnectCachedLocked()
                    "SSH error (${e::class.simpleName}): ${e.message ?: "Unknown error"}"
                } finally {
                    try {
                        session.close()
                    } catch (_: Exception) {
                        // Ignore channel close errors
                    }
                }
            }

            if (result == null) {
                // Command timed out — drop the connection so nothing hangs in a bad state
                disconnectCachedLocked()
                "SSH error: Command timed out after ${timeoutMs / 1000}s."
            } else {
                // Reset the 3-minute idle disconnect timer if the connection is still cached
                cachedClient?.let { scheduleIdleDisconnectLocked(it) }
                result
            }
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
        }
        val client = SshClient(config)

        return try {
            val connectResult = client.connect()
            if (connectResult !is ConnectResult.Success) {
                client.disconnect()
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
                client.disconnect()
                return null to "SSH authentication failed: $authResult"
            }

            client to null
        } catch (e: Exception) {
            try {
                client.disconnect()
            } catch (_: Exception) {
                // Ignore disconnect cleanup errors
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
