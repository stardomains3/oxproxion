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
import kotlin.time.Duration.Companion.milliseconds

/**
 * Dedicated SSH helper — completely separate from the app's HTTP clients (OkHttp / Ktor HTTP).
 * cbssh manages its own TCP transport and SSH protocol state machine.
 */
object SshTestHelper {

    private const val MAX_OUTPUT_CHARS = 12_000
    private const val MAX_OUTPUT_BYTES = MAX_OUTPUT_CHARS * 4 + 4 // Worst-case UTF-8 byte ceiling
    private const val IDLE_TIMEOUT_MS = 2 * 60_000L // 2 minutes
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
        timeoutMs: Long = 30_000L,
        disconnectAfter: Boolean = false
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
                            return@withTimeoutOrNull connectError ?: "SSH reconnection failed."
                        }
                        // client = freshClient
                        cacheClientLocked(freshClient, targetKey)
                        session = try {
                            freshClient.openSession()
                        } catch (e: CancellationException) {
                            throw e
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

                        val stdoutBytes = ByteArrayOutputStream()
                        val stderrBytes = ByteArrayOutputStream()
                        var stdoutTruncated = false
                        var stderrTruncated = false

                        coroutineScope {
                            val errJob = launch {
                                for (chunk in session.stderr) {
                                    if (stderrBytes.size() < MAX_OUTPUT_BYTES) {
                                        val remaining = MAX_OUTPUT_BYTES - stderrBytes.size()
                                        val toWrite = minOf(chunk.size, remaining)
                                        stderrBytes.write(chunk, 0, toWrite)
                                        if (chunk.size > remaining) stderrTruncated = true
                                    } else {
                                        stderrTruncated = true
                                    }
                                }
                            }

                            for (chunk in session.stdout) {
                                if (stdoutBytes.size() < MAX_OUTPUT_BYTES) {
                                    val remaining = MAX_OUTPUT_BYTES - stdoutBytes.size()
                                    val toWrite = minOf(chunk.size, remaining)
                                    stdoutBytes.write(chunk, 0, toWrite)
                                    if (chunk.size > remaining) stdoutTruncated = true
                                } else {
                                    stdoutTruncated = true
                                }
                            }
                            errJob.join()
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

                        val exitInfo = session.exitInfo.await()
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
                }
            } catch (e: CancellationException) {
                // External cancellation (e.g. user stopped generation)
                cachedClient?.let { scheduleIdleDisconnectLocked(it) }
                throw e
            }

            if (result == null) {
                disconnectCachedLocked()
                "SSH error: Command timed out after ${timeoutMs / 1000}s."
            } else if (disconnectAfter) {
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
