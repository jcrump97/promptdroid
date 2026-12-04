package io.github.jcrump97.promptdroid.engine.assistant

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException

/**
 * An OpenAI-compatible server the assistant may talk to, already checked by [EndpointPolicy]. Only the policy
 * makes one, so no other module can point the assistant at an address the policy refused.
 *
 * @property baseUrl scheme, host, optional port and path, with no trailing slash, e.g. `http://192.168.1.50:1234/v1`.
 * @property cleartext true for plain `http://`, which [EndpointPolicy] allows only to local addresses.
 */
@ConsistentCopyVisibility
data class Endpoint internal constructor(val baseUrl: String, val cleartext: Boolean) {
    val modelsUrl: String get() = "$baseUrl/models"
    val chatUrl: String get() = "$baseUrl/chat/completions"
}

sealed interface EndpointCheck {
    /** Usable; [warning] is shown next to the address when set. */
    data class Ok(val endpoint: Endpoint, val warning: String?) : EndpointCheck

    data class Invalid(val reason: String) : EndpointCheck
}

/**
 * Turns what the user typed into an [Endpoint], or says why it can't be used (documentation/ASSISTANT.md §5):
 * - `https://` anywhere; plain `http://` only to `localhost` and literal private addresses, with a warning;
 * - no scheme typed means `http://` for a local address and `https://` otherwise;
 * - no path means `/v1`; no user name, password, query or fragment.
 *
 * It never looks a name up: a host name other than `localhost` needs HTTPS, because it could resolve anywhere.
 */
object EndpointPolicy {
    const val CLEARTEXT_WARNING =
        "Plain HTTP: anyone on this network can read what's sent, including the API key. Use it only on a network you trust."

    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")
    private val IPV4 = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")

    fun check(input: String): EndpointCheck {
        val typed = input.trim()
        if (typed.isEmpty()) return EndpointCheck.Invalid("Enter the server address, like http://192.168.1.50:1234/v1.")
        if (typed.any { it.isWhitespace() }) return EndpointCheck.Invalid("The address can't contain spaces.")

        val typedScheme = SCHEME.find(typed)?.groupValues?.get(1)?.lowercase()
        if (typedScheme != null && typedScheme != "http" && typedScheme != "https") {
            return EndpointCheck.Invalid("Use an http:// or https:// address.")
        }
        val uri = try {
            URI(if (typedScheme == null) "http://$typed" else typed)
        } catch (e: URISyntaxException) {
            return EndpointCheck.Invalid("That isn't a web address.")
        }
        if (uri.rawUserInfo != null) {
            return EndpointCheck.Invalid("Leave the user name and password out of the address. Put an API key in the key field.")
        }
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return EndpointCheck.Invalid("Leave ? and # parts out of the address.")
        }
        val host = uri.host?.lowercase()
        if (host.isNullOrEmpty()) return EndpointCheck.Invalid("The address needs a server name or IP address.")
        if (uri.port == 0 || uri.port > 65535) return EndpointCheck.Invalid("The port must be between 1 and 65535.")

        val local = isLocal(host)
        val scheme = typedScheme ?: if (local) "http" else "https"
        if (scheme == "http" && !local) {
            return EndpointCheck.Invalid(
                "Use https:// for a server outside your local network. Plain http:// is only for localhost " +
                    "and private addresses like 192.168.x.x.",
            )
        }
        val path = uri.rawPath.orEmpty().trimEnd('/').ifEmpty { "/v1" }
        val port = if (uri.port == -1) "" else ":${uri.port}"
        val endpoint = Endpoint("$scheme://$host$port$path", cleartext = scheme == "http")
        return EndpointCheck.Ok(endpoint, if (endpoint.cleartext) CLEARTEXT_WARNING else null)
    }

    /**
     * True for `localhost` and for literal loopback, private and link-local addresses. The shared 100.64/10 range
     * is not local: on mobile data it is the carrier's network.
     * [host] is as [URI.getHost] gives it: IPv6 in brackets.
     */
    fun isLocal(host: String): Boolean {
        val h = host.lowercase()
        if (h == "localhost") return true
        if (IPV4.matches(h)) return isLocalV4(h.split('.').map { it.toInt() })
        if (h.startsWith("[") && h.endsWith("]") && ':' in h) {
            // A literal with a colon is never looked up, so this does no DNS.
            val address = try {
                InetAddress.getByName(h.substring(1, h.length - 1))
            } catch (e: Exception) {
                return false
            }
            val b = address.address.map { it.toInt() and 0xFF }
            return when (address) {
                is Inet4Address -> isLocalV4(b) // ::ffff:a.b.c.d
                is Inet6Address -> address.isLoopbackAddress || address.isLinkLocalAddress || (b[0] and 0xFE) == 0xFC
                else -> false
            }
        }
        return false
    }

    private fun isLocalV4(b: List<Int>): Boolean = when {
        b[0] == 10 -> true
        b[0] == 127 -> true
        b[0] == 172 && b[1] in 16..31 -> true
        b[0] == 192 && b[1] == 168 -> true
        b[0] == 169 && b[1] == 254 -> true
        else -> false
    }
}
