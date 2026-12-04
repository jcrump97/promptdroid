package io.github.jcrump97.promptdroid.engine.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket

class OpenAiClientTest {
    private val schema = buildJsonObject { put("type", "json_schema") }
    private val messages = listOf(ChatMessage("system", "Be brief."), ChatMessage("user", "Hi"))

    private fun expectFailure(kind: AssistantException.Kind, block: () -> Unit): AssistantException {
        try {
            block()
        } catch (e: AssistantException) {
            assertEquals(e.message, kind, e.kind)
            return e
        }
        fail("expected $kind")
        throw AssertionError()
    }

    @Test fun listsModelsSortedWithTheKey(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        val models = OpenAiClient(server.endpoint, "sk-test").listModels()
        assertEquals(listOf("google/gemma-4-e4b", "qwen3-8b", "text-embedding-nomic"), models)
        val req = server.requests.single()
        assertEquals("GET", req.method)
        assertEquals("/v1/models", req.path)
        assertEquals("Bearer sk-test", req.authorization)
    }

    @Test fun noKeyMeansNoAuthorizationHeader(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        OpenAiClient(server.endpoint, "  ").listModels()
        OpenAiClient(server.endpoint, null).listModels()
        server.requests.forEach { assertNull(it.authorization) }
    }

    @Test fun aServerWithoutAModelListIsABadReply(): Unit = MockOpenAiServer { 200 to """{"models":[]}""" }.use { server ->
        expectFailure(AssistantException.Kind.BAD_REPLY) { OpenAiClient(server.endpoint, null).listModels() }
    }

    @Test fun chatSendsTheModelAndMessagesAndReturnsTheAnswer(): Unit =
        MockOpenAiServer { 200 to MockOpenAiServer.chatReply("<think>planning</think>\n{\"ok\":true}") }.use { server ->
            val answer = OpenAiClient(server.endpoint, null).chat("google/gemma-4-e4b", messages, schema)
            assertEquals("{\"ok\":true}", answer)
            val req = server.requests.single()
            assertEquals("POST", req.method)
            assertEquals("/v1/chat/completions", req.path)
            val body = Json.parseToJsonElement(req.body).jsonObject
            assertEquals("google/gemma-4-e4b", body["model"]!!.jsonPrimitive.content)
            assertEquals(listOf("system", "user"), body["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })
            assertEquals("Hi", body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content)
            assertEquals(schema, body["response_format"])
            assertEquals("false", body["stream"]!!.jsonPrimitive.content)
        }

    @Test fun aServerThatRefusesStructuredOutputIsAskedAgainWithout(): Unit = MockOpenAiServer { req ->
        if ("response_format" in req.body) 400 to """{"error":{"message":"response_format not supported"}}"""
        else 200 to MockOpenAiServer.chatReply("plain")
    }.use { server ->
        assertEquals("plain", OpenAiClient(server.endpoint, null).chat("m", messages, schema))
        assertEquals(2, server.requests.size)
        assertFalse("response_format" in (Json.parseToJsonElement(server.requests[1].body) as JsonObject))
    }

    @Test fun aRefusedKeySaysSoWithoutRepeatingIt(): Unit =
        MockOpenAiServer { 401 to """{"error":{"message":"Incorrect API key provided"}}""" }.use { server ->
            val e = expectFailure(AssistantException.Kind.HTTP) { OpenAiClient(server.endpoint, "sk-secret-123").listModels() }
            assertEquals(401, e.status)
            assertTrue(e.message!!.contains("refused the API key"))
            assertFalse(e.message!!.contains("sk-secret-123"))
        }

    @Test fun aWrongPathSuggestsV1(): Unit = MockOpenAiServer { 404 to "" }.use { server ->
        val e = expectFailure(AssistantException.Kind.HTTP) { OpenAiClient(server.endpoint, null).listModels() }
        assertTrue(e.message!!.contains("/v1"))
    }

    @Test fun redirectsAreNotFollowed(): Unit = MockOpenAiServer { req ->
        if (req.path == "/elsewhere") 200 to MockOpenAiServer.MODELS else 302 to ""
    }.use { server ->
        expectFailure(AssistantException.Kind.HTTP) { OpenAiClient(server.endpoint, "sk-test").listModels() }
        assertTrue(server.requests.none { it.path == "/elsewhere" })
    }

    @Test fun aSlowServerTimesOut(): Unit = MockOpenAiServer { Thread.sleep(2_000); 200 to MockOpenAiServer.MODELS }.use { server ->
        expectFailure(AssistantException.Kind.TIMEOUT) {
            OpenAiClient(server.endpoint, null, readTimeoutMs = 300).listModels()
        }
    }

    @Test fun cancelStopsARequestInFlight(): Unit = MockOpenAiServer { Thread.sleep(5_000); 200 to MockOpenAiServer.MODELS }.use { server ->
        val client = OpenAiClient(server.endpoint, null)
        Thread { Thread.sleep(300); client.cancel() }.start()
        val started = System.nanoTime()
        expectFailure(AssistantException.Kind.CANCELLED) { client.chat("m", messages) }
        assertTrue("took too long to cancel", System.nanoTime() - started < 4_000_000_000L)
        // A cancelled client sends nothing more.
        expectFailure(AssistantException.Kind.CANCELLED) { client.listModels() }
        assertEquals(1, server.requests.size)
    }

    @Test fun cancelWhileTheKeyIsReadSendsNothing(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        // Both a GET with no body (Fetch models) and a POST with the snippet: neither the key nor the text goes out.
        lateinit var fetch: OpenAiClient
        fetch = OpenAiClient(server.endpoint, { fetch.cancel(); "sk-test" })
        expectFailure(AssistantException.Kind.CANCELLED) { fetch.listModels() }
        lateinit var draft: OpenAiClient
        draft = OpenAiClient(server.endpoint, { draft.cancel(); "sk-test" })
        expectFailure(AssistantException.Kind.CANCELLED) { draft.chat("m", messages) }
        assertTrue(server.requests.isEmpty())
    }

    @Test fun aCancelDuringTheKeyReadIsReportedAsCancelled(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        lateinit var unreadable: OpenAiClient
        unreadable = OpenAiClient(server.endpoint, { unreadable.cancel(); throw SavedKey.readFailure(java.security.KeyStoreException("busy"))!! })
        expectFailure(AssistantException.Kind.CANCELLED) { unreadable.listModels() }
        lateinit var badKey: OpenAiClient
        badKey = OpenAiClient(server.endpoint, { badKey.cancel(); "sk test" })
        expectFailure(AssistantException.Kind.CANCELLED) { badKey.listModels() }
        assertTrue(server.requests.isEmpty())
    }

    @Test fun aKeyThatCantBeReadStopsTheRequest(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        val client = OpenAiClient(server.endpoint, { throw SavedKey.readFailure(java.security.KeyStoreException("busy"))!! })
        val e = expectFailure(AssistantException.Kind.BAD_KEY) { client.listModels() }
        assertEquals(SavedKey.UNREADABLE, e.message)
        assertTrue(server.requests.isEmpty())
    }

    @Test fun aClosedPortIsANetworkError() {
        val port = ServerSocket(0).use { it.localPort }
        expectFailure(AssistantException.Kind.NETWORK) {
            OpenAiClient(Endpoint("http://127.0.0.1:$port/v1", cleartext = true), null, connectTimeoutMs = 2_000).listModels()
        }
    }

    @Test fun notJsonIsABadReply(): Unit = MockOpenAiServer { 200 to "<html>hello</html>" }.use { server ->
        expectFailure(AssistantException.Kind.BAD_REPLY) { OpenAiClient(server.endpoint, null).chat("m", messages) }
    }

    @Test fun anEmptyAnswerIsABadReply(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.chatReply("<think>only thoughts</think>  ") }.use { server ->
        expectFailure(AssistantException.Kind.BAD_REPLY) { OpenAiClient(server.endpoint, null).chat("m", messages) }
    }

    @Test fun anOversizedReplyIsRefused(): Unit =
        MockOpenAiServer { 200 to "\"" + "x".repeat(OpenAiClient.MAX_REPLY_BYTES + 10) + "\"" }.use { server ->
            expectFailure(AssistantException.Kind.BAD_REPLY) { OpenAiClient(server.endpoint, null).listModels() }
        }

    @Test fun aKeyAServerCantReceiveIsRefusedWithoutShowingIt(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        listOf("sk-SECRET\nmore", "sk-SECRET more", "sk-SECRET\u200b", "sk-\u201cSECRET\u201d").forEach { key ->
            val e = expectFailure(AssistantException.Kind.BAD_KEY) { OpenAiClient(server.endpoint, key).listModels() }
            assertFalse(key, e.message!!.contains("SECRET"))
        }
        assertTrue(server.requests.isEmpty())
        assertNull(ApiKeyRule.problem("  sk-abc_123.XYZ-~  "))
        assertEquals(ApiKeyRule.PROBLEM, ApiKeyRule.problem("sk abc"))
    }

    @Test fun plainHttpNeverGoesThroughASystemProxy(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        val original = java.net.ProxySelector.getDefault()
        var asked = 0
        // A proxy that answers nothing: a request sent to it fails.
        val dead = ServerSocket(0).use { it.localPort }
        java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI): List<java.net.Proxy> {
                asked++
                return listOf(java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", dead)))
            }
            override fun connectFailed(uri: java.net.URI, sa: java.net.SocketAddress, ioe: java.io.IOException) = Unit
        })
        try {
            assertEquals(3, OpenAiClient(server.endpoint, "sk-test", connectTimeoutMs = 2_000).listModels().size)
            assertEquals(0, asked)
            assertEquals("Bearer sk-test", server.requests.single().authorization)
        } finally {
            java.net.ProxySelector.setDefault(original)
        }
    }
}
