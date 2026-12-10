package io.github.stardomains3.oxproxion

import android.util.Log
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.Locale

enum class AppProxyMode {
    HTTP,
    SOCKS5
}

data class AppProxyConfig(
    val enabled: Boolean = false,
    val mode: AppProxyMode = AppProxyMode.HTTP,
    val host: String = "",
    val port: Int = 0,
    val bypassRules: List<String> = emptyList()
) {
    /** Returns null when valid, or a user-readable error. Only meaningful when enabled. */
    fun validationError(): String? {
        val trimmed = host.trim()
        if (trimmed.isBlank()) return "Proxy host is required"

        if (trimmed.contains("://") || trimmed.any {
                it == '/' || it == '?' || it == '#' || it == '@' || it.isWhitespace()
            }
        ) {
            return "Enter only the proxy host — no scheme, credentials, slash, or spaces"
        }

        if (trimmed.startsWith("[")) {
            if (!trimmed.endsWith("]") || trimmed.length <= 2) {
                return "Invalid IPv6 host — use [::1] format and put the port in the Port field"
            }
        } else if (':' in trimmed) {
            return "Enter only the proxy host — put the port in the Port field (wrap IPv6 in brackets, e.g. [::1])"
        }

        if (port !in 1..65535) return "Proxy port must be between 1 and 65535"

        return null
    }


}

/**
 * Routes public traffic through the configured proxy, with a bypass list.
 *
 * Deliberately returns ONLY the proxy (no Proxy.NO_PROXY fallback) for non-bypassed
 * hosts: if the proxy is down, requests must FAIL, not silently go direct and
 * leak the user's real IP.
 */
class AppProxySelector(config: AppProxyConfig) : ProxySelector() {

    private val direct = listOf(Proxy.NO_PROXY)

    private val proxied = listOf(
        Proxy(
            if (config.mode == AppProxyMode.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS,
            // Unresolved: lets a SOCKS5 proxy do remote DNS resolution (SOCKS5h-style)
            // where the platform supports it, instead of forcing local resolution.
            InetSocketAddress.createUnresolved(config.host.trim(), config.port)
        )
    )

    private val bypassRules = config.bypassRules.mapNotNull { raw ->
        raw.trim()
            .lowercase(Locale.ROOT)
            .removePrefix("*.")
            .removePrefix(".")
            .trimEnd('.')
            .takeIf { it.isNotBlank() && it != "*" && "://" !in it }
    }

    override fun select(uri: URI): List<Proxy> {
        // Malformed/unknown destination: prefer the proxy over accidental bypass.
        val host = uri.host?.normalizeHost() ?: return proxied

        if (isAlwaysDirect(host)) return direct

        val bypassed = bypassRules.any { rule ->
            host == rule || host.endsWith(".$rule")
        }
        return if (bypassed) direct else proxied
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) {
        // Log only — never fall back to a direct connection here.
        Log.w("AppProxy", "Proxy connect failed for $uri via $sa: ${ioe.message}")
    }

    /** Local names go direct. No DNS lookup here, so this can't leak queries. */
    private fun isAlwaysDirect(host: String): Boolean =
        host == "localhost" ||
                host.endsWith(".localhost") ||
                host.endsWith(".local") ||
                host == "::1" ||
                host == "0:0:0:0:0:0:0:1" ||
                host.startsWith("127.")

    private fun String.normalizeHost(): String =
        trim().trimEnd('.').removeSurrounding("[", "]").lowercase(Locale.ROOT)
}
