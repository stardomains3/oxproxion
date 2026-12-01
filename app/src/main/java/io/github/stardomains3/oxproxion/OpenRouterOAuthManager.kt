package io.github.stardomains3.oxproxion

import android.net.Uri
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import javax.net.ssl.HttpsURLConnection
import androidx.core.net.toUri

object OpenRouterOAuthManager {

    private const val TAG = "OR_OAUTH"
    private const val REDIRECT_SCHEME_URI = "oxproxion://oauth-done"
    private const val FLOW_TIMEOUT_MS = 3 * 60 * 1000L

    @Volatile
    private var serverSocket: ServerSocket? = null

    private fun randomBase64Url(numBytes: Int): String {
        val bytes = ByteArray(numBytes).also { SecureRandom().nextBytes(it) }
        return base64url(bytes)
    }

    private fun base64url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    /**
     * Runs the PKCE flow on [scope].
     * [onLaunchUrl] is invoked on Dispatchers.Main once the loopback port is bound;
     * return false if launching the browser failed so the socket is cleaned up immediately.
     * [onResult] is invoked on Dispatchers.Main with the API key, or null on failure/cancel.
     */
    fun startFlow(
        scope: CoroutineScope,
        onLaunchUrl: (Uri) -> Boolean,
        onResult: (String?) -> Unit
    ) {
        cancelPending()

        val verifier = randomBase64Url(32)
        val challenge = base64url(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8))
        )
        val state = randomBase64Url(16)

        scope.launch(Dispatchers.IO) {
            val server = try {
                ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to bind loopback socket", e)
                withContext(Dispatchers.Main) { onResult(null) }
                return@launch
            }
            serverSocket = server

            val callbackUrl = "http://127.0.0.1:${server.localPort}/callback/$state"
            val authUri = ("https://openrouter.ai/auth" +
                    "?callback_url=${Uri.encode(callbackUrl)}" +
                    "&code_challenge=$challenge" +
                    "&code_challenge_method=S256" +
                    "&key_label=${Uri.encode("oxproxion")}").toUri()

            val launched = withContext(Dispatchers.Main) { onLaunchUrl(authUri) }
            if (!launched) {
                cancelPending()
                withContext(Dispatchers.Main) { onResult(null) }
                return@launch
            }

            val code = try {
                waitForCallback(server, expectedPath = "/callback/$state")
            } catch (e: Exception) {
                Log.w(TAG, "Callback socket failed or cancelled", e)
                null
            } finally {
                runCatching { server.close() }
                if (serverSocket === server) serverSocket = null
            }

            val key = code?.let { exchange(it, verifier) }
            withContext(Dispatchers.Main) { onResult(key) }
        }
    }

    private fun waitForCallback(server: ServerSocket, expectedPath: String): String? {
        val deadline = System.currentTimeMillis() + FLOW_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            server.soTimeout = remaining

            server.accept().use { socket ->
                socket.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val requestLine = reader.readLine() ?: return@use // ignore Chrome preconnect EOF

                // Drain remaining request headers so closing the socket doesn't trigger TCP RST
                while (true) {
                    val line = reader.readLine()
                    if (line.isNullOrEmpty()) break
                }

                val target = requestLine.split(" ").getOrNull(1) ?: ""
                val uri = "http://localhost$target".toUri()

                if (uri.path != expectedPath) {
                    writeSimpleResponse(socket, "404 Not Found")
                    return@use
                }

                val code = uri.getQueryParameter("code")
                if (code.isNullOrBlank()) {
                    writeSimpleResponse(socket, "400 Bad Request")
                    return@use
                }

                respondRedirect(socket)
                return code
            }
        }
        return null
    }

    private fun writeSimpleResponse(socket: Socket, status: String) {
        val resp = "HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(resp.toByteArray(Charsets.UTF_8))
            flush()
        }
    }

    private fun respondRedirect(socket: Socket) {
        val fallbackHtml = """<!DOCTYPE html>
<html>
<head><meta name="viewport" content="width=device-width, initial-scale=1"></head>
<body style="font-family:sans-serif;text-align:center;padding:48px 24px;font-size:18px;">
  <p><strong>Authorized!</strong></p>
  <p><a href="$REDIRECT_SCHEME_URI">Tap here to return to oxproxion</a></p>
</body>
</html>"""
        val htmlBytes = fallbackHtml.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 302 Found\r\n" +
                "Location: $REDIRECT_SCHEME_URI\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${htmlBytes.size}\r\n" +
                "Connection: close\r\n\r\n"

        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.UTF_8))
            write(htmlBytes)
            flush()
        }
    }

    private fun exchange(code: String, verifier: String): String? {
        var conn: HttpsURLConnection? = null
        return try {
            conn = (URL("https://openrouter.ai/api/v1/auth/keys").openConnection() as HttpsURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 15_000
                readTimeout = 15_000
            }

            val payload = JSONObject().apply {
                put("code", code)
                put("code_verifier", verifier)
                put("code_challenge_method", "S256")
            }.toString()

            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

            if (conn.responseCode == 200) {
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                JSONObject(resp).optString("key").takeIf { it.isNotBlank() }
            } else {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                Log.e(TAG, "Exchange failed (${conn.responseCode}): $err")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exchange error", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun cancelPending() {
        val s = serverSocket
        serverSocket = null
        runCatching { s?.close() }
    }
}
