package io.github.jcrump97.promptdroid.engine.assistant

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** A request the mock server received. */
data class Recorded(val method: String, val path: String, val authorization: String?, val body: String)

/**
 * An OpenAI-compatible server on 127.0.0.1 for tests, built on the JDK's own HTTP server.
 * [handler] answers each request with a status and a body; every request is kept in [requests].
 */
class MockOpenAiServer(var handler: (Recorded) -> Pair<Int, String>) : AutoCloseable {
    val requests = CopyOnWriteArrayList<Recorded>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { ex -> answer(ex) }
        start()
    }

    val endpoint: Endpoint get() = Endpoint("http://127.0.0.1:${server.address.port}/v1", cleartext = true)

    private fun answer(ex: HttpExchange) {
        val rec = Recorded(
            ex.requestMethod,
            ex.requestURI.path,
            ex.requestHeaders.getFirst("Authorization"),
            ex.requestBody.readBytes().toString(Charsets.UTF_8),
        )
        requests += rec
        try {
            val (status, body) = handler(rec)
            val bytes = body.toByteArray(Charsets.UTF_8)
            if (status in 300..399) ex.responseHeaders.add("Location", "/elsewhere")
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
        } catch (e: Exception) {
            // The client went away (timeout or cancel tests).
        } finally {
            ex.close()
        }
    }

    override fun close() = server.stop(0)

    companion object {
        fun chatReply(content: String) =
            """{"id":"c1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":${
                kotlinx.serialization.json.JsonPrimitive(content)
            }},"finish_reason":"stop"}]}"""

        const val MODELS = """{"object":"list","data":[{"id":"qwen3-8b","object":"model"},{"id":"google/gemma-4-e4b","object":"model"},{"id":"text-embedding-nomic","object":"model"}]}"""
    }
}
