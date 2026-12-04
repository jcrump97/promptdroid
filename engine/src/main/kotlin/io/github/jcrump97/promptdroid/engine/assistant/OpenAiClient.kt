package io.github.jcrump97.promptdroid.engine.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URI

/** Why a request failed. The message is meant for the user and never holds the API key. */
class AssistantException(val kind: Kind, message: String, val status: Int? = null) : Exception(message) {
    enum class Kind { NETWORK, TIMEOUT, HTTP, BAD_REPLY, CANCELLED, BAD_KEY }
}

/** What an API key may hold: what an HTTP header can carry. */
object ApiKeyRule {
    const val PROBLEM =
        "An API key can only hold letters, digits and symbols, with no spaces or line breaks. Paste it again."

    /** Why [key] can't be used, or null. Ends are trimmed first, as when it's sent. */
    fun problem(key: String): String? = if (key.trim().all { it in '!'..'~' }) null else PROBLEM
}

data class ChatMessage(val role: String, val content: String)

/**
 * A minimal client for an OpenAI-compatible API (`GET /models`, `POST /chat/completions`) built on
 * `HttpURLConnection`, so it needs no library. One instance serves one dialog: after [cancel] every call fails.
 *
 * Only [AssistantGate] makes one, after checking the user turned the assistant on and agreed.
 *
 * Redirects are not followed, so a request can't be moved to another host or to plain HTTP, and replies over
 * [MAX_REPLY_BYTES] are refused.
 */
class OpenAiClient internal constructor(
    private val endpoint: Endpoint,
    private val apiKey: () -> String?,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 120_000,
) {
    /** A client with a key already in hand. The other constructor reads the key only when a request is sent. */
    internal constructor(endpoint: Endpoint, apiKey: String?, connectTimeoutMs: Int = 10_000, readTimeoutMs: Int = 120_000) :
        this(endpoint, { apiKey }, connectTimeoutMs, readTimeoutMs)

    private val lock = Any()
    @Volatile private var current: HttpURLConnection? = null
    @Volatile private var cancelled = false

    /** Stops the request in flight, from any thread. Once it returns, nothing more is sent. */
    fun cancel() {
        val running = synchronized(lock) {
            cancelled = true
            current
        }
        running?.disconnect()
    }

    /** The model ids the server offers, sorted. */
    fun listModels(): List<String> {
        val reply = parse(send("GET", endpoint.modelsUrl, null))
        val data = (reply as? JsonObject)?.get("data") as? JsonArray ?: throw badReply("has no model list")
        return data.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
            .distinct()
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    /**
     * Sends [messages] to [model] and returns the reply text, without any `<think>` section.
     * With [responseFormat] the server is asked for structured output; a server that refuses it with 400
     * is asked once more without it.
     */
    fun chat(model: String, messages: List<ChatMessage>, responseFormat: JsonObject? = null): String {
        val text = try {
            send("POST", endpoint.chatUrl, chatBody(model, messages, responseFormat))
        } catch (e: AssistantException) {
            if (responseFormat == null || e.status != 400) throw e
            send("POST", endpoint.chatUrl, chatBody(model, messages, null))
        }
        val reply = parse(text) as? JsonObject ?: throw badReply("isn't a chat reply")
        val choice = (reply["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: throw badReply("has no answer")
        val content = ((choice["message"] as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull
        val answer = content?.let(::withoutThinking)?.trim()
        if (answer.isNullOrEmpty()) {
            throw AssistantException(AssistantException.Kind.BAD_REPLY, "The model returned no text. Try again or pick another model.")
        }
        return answer
    }

    private fun chatBody(model: String, messages: List<ChatMessage>, responseFormat: JsonObject?): String =
        buildJsonObject {
            put("model", model)
            put(
                "messages",
                JsonArray(messages.map { m -> buildJsonObject { put("role", m.role); put("content", m.content) } }),
            )
            put("temperature", 0.2)
            put("stream", false)
            if (responseFormat != null) put("response_format", responseFormat)
        }.toString()

    private fun send(method: String, url: String, body: String?): String {
        if (cancelled) throw cancelledError()
        // Read first: reading a saved key can be slow, and Cancel may come meanwhile.
        val key = try {
            apiKey()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (e: AssistantException) {
            throw if (cancelled) cancelledError() else e
        }
        if (cancelled) throw cancelledError()
        // Checked before any header is set: a header the connection refuses would put the key in its error message.
        if (key != null && ApiKeyRule.problem(key) != null) throw AssistantException(AssistantException.Kind.BAD_KEY, ApiKeyRule.PROBLEM)
        val conn = try {
            // Plain HTTP goes only to local addresses, so it goes straight there: a system proxy could be off
            // the network and would see the key and the text in clear.
            val target = URI(url).toURL()
            (if (endpoint.cleartext) target.openConnection(Proxy.NO_PROXY) else target.openConnection()) as HttpURLConnection
        } catch (e: Exception) {
            throw AssistantException(AssistantException.Kind.NETWORK, "That address can't be opened.")
        }
        synchronized(lock) {
            if (cancelled) throw cancelledError()
            current = conn
        }
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.requestMethod = method
            conn.setRequestProperty("Accept", "application/json")
            if (key != null) conn.setRequestProperty("Authorization", "Bearer $key")
            val bytes = body?.toByteArray(Charsets.UTF_8)
            if (bytes != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
            }
            // Neither the key nor the snippet leaves the phone before the request is written: the body here, or for a
            // GET the read of the response (Android may buffer the headers on connect; connecting sends only the host).
            // A Cancel before this point is caught here; one after it closes the connection, so the write or read
            // below fails.
            conn.connect()
            if (cancelled) throw cancelledError()
            if (bytes != null) conn.outputStream.use { it.write(bytes) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use(::readCapped).orEmpty()
            if (status in 300..399) {
                throw AssistantException(
                    AssistantException.Kind.HTTP,
                    "The server redirected the request ($status). Enter the address it redirects to.",
                    status,
                )
            }
            if (status !in 200..299) throw httpError(status, text)
            return text
        } catch (e: AssistantException) {
            throw if (cancelled) cancelledError() else e
        } catch (e: SocketTimeoutException) {
            throw if (cancelled) cancelledError() else AssistantException(
                AssistantException.Kind.TIMEOUT,
                "The server took too long to answer. A large model can be slow; try again or pick a smaller one.",
            )
        } catch (e: IOException) {
            throw if (cancelled) cancelledError() else AssistantException(
                AssistantException.Kind.NETWORK,
                "Can't reach the server (${e.javaClass.simpleName}). Check the address and that the server is running.",
            )
        } finally {
            conn.disconnect()
            synchronized(lock) { if (current === conn) current = null }
        }
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_REPLY_BYTES) {
                throw AssistantException(AssistantException.Kind.BAD_REPLY, "The server's reply is too large.")
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun httpError(status: Int, text: String): AssistantException {
        val detail = errorDetail(text)?.take(300)
        val base = when (status) {
            401, 403 -> "The server refused the API key ($status)."
            404 -> "Nothing at this address ($status). Check the base URL; most servers end it with /v1."
            else -> "The server answered with error $status."
        }
        return AssistantException(AssistantException.Kind.HTTP, if (detail.isNullOrBlank()) base else "$base $detail", status)
    }

    /** OpenAI's `{"error":{"message":...}}`, or a bare `{"error":"..."}`. */
    private fun errorDetail(text: String): String? {
        val error = (runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject)?.get("error") ?: return null
        val message = (error as? JsonObject)?.get("message") ?: error
        return (message as? JsonPrimitive)?.contentOrNull
    }

    private fun parse(text: String): JsonElement = try {
        Json.parseToJsonElement(text)
    } catch (e: Exception) {
        throw badReply("isn't JSON")
    }

    private fun badReply(what: String) =
        AssistantException(AssistantException.Kind.BAD_REPLY, "The server's reply $what. Is this an OpenAI-compatible address?")

    private fun cancelledError() = AssistantException(AssistantException.Kind.CANCELLED, "Cancelled.")

    companion object {
        const val MAX_REPLY_BYTES = 2_000_000

        private val THINKING = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)

        /** Removes reasoning some models put before the answer. */
        fun withoutThinking(text: String): String = THINKING.replace(text, "")
    }
}
