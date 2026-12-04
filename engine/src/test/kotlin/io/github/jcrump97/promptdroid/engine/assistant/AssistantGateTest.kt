package io.github.jcrump97.promptdroid.engine.assistant

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** documentation/ASSISTANT.md §1: off by default, on only after consent, and nothing sent before that. */
class AssistantGateTest {
    private val url = "http://127.0.0.1:1/v1"

    @Test fun aNewInstallIsOffAndSendsNothing() {
        val s = AssistantSettings()
        assertFalse(s.enabled)
        assertEquals(Readiness.OFF, AssistantGate.readiness(s))
        assertTrue(runCatching { AssistantGate.assistant(s.copy(baseUrl = url, model = "m"), null) }.isFailure)
        assertTrue(runCatching { AssistantGate.setupClient(s, url, null) }.isFailure)
    }

    @Test fun settingsSavedBeforeTheAssistantExistedReadAsOff() {
        assertEquals(AssistantSettings(), Json.decodeFromString(AssistantSettings.serializer(), "{}"))
    }

    @Test fun enabledWithoutTheCurrentConsentStillSendsNothing() {
        val s = AssistantSettings(enabled = true, consentVersion = AssistantSettings.CONSENT_VERSION - 1, baseUrl = url, model = "m")
        assertEquals(Readiness.NEEDS_CONSENT, AssistantGate.readiness(s))
        assertTrue(runCatching { AssistantGate.assistant(s, null) }.isFailure)
        assertTrue(runCatching { AssistantGate.setupClient(s, url, null) }.isFailure)
    }

    @Test fun agreeingTurnsItOnAndThenItNeedsAnAddressAndAModel() {
        val s = AssistantSettings().agreed()
        assertEquals(Readiness.NEEDS_ENDPOINT, AssistantGate.readiness(s))
        assertEquals(Readiness.NEEDS_ENDPOINT, AssistantGate.readiness(s.copy(baseUrl = "http://api.example.com/v1")))
        assertEquals(Readiness.NEEDS_MODEL, AssistantGate.readiness(s.copy(baseUrl = url)))
        assertEquals(Readiness.READY, AssistantGate.readiness(s.copy(baseUrl = url, model = "m")))
        AssistantGate.setupClient(s, url, null) // consent is enough to fetch models
        AssistantGate.assistant(s.copy(baseUrl = url, model = "m"), null)
    }

    @Test fun turningItOffWithdrawsConsent() {
        val off = AssistantSettings(baseUrl = url, model = "m").agreed().turnedOff()
        assertEquals(0, off.consentVersion)
        assertEquals(Readiness.OFF, AssistantGate.readiness(off))
        assertEquals(Readiness.NEEDS_CONSENT, AssistantGate.readiness(off.copy(enabled = true)))
    }

    @Test fun noRequestReachesTheServerWithoutConsent(): Unit = MockOpenAiServer { 200 to MockOpenAiServer.MODELS }.use { server ->
        val s = AssistantSettings(enabled = true, baseUrl = server.endpoint.baseUrl, model = "m")
        runCatching { AssistantGate.setupClient(s, server.endpoint.baseUrl, null).listModels() }
        runCatching { AssistantGate.assistant(s, null).propose(SnippetDraft(",a", "", listOf("a")), "x") }
        assertTrue(server.requests.isEmpty())
        AssistantGate.setupClient(s.agreed(), server.endpoint.baseUrl, null).listModels()
        assertEquals(1, server.requests.size)
    }

    @Test fun aSavedKeyGoesOnlyToTheAddressItWasSavedWith() {
        assertTrue(AssistantGate.keyFollows("http://192.168.1.50:1234/v1", "192.168.1.50:1234"))
        assertTrue(AssistantGate.keyFollows("https://api.example.com/v1", "https://API.example.com/v1/"))
        assertFalse(AssistantGate.keyFollows("https://api.example.com/v1", "https://api.example.org/v1"))
        assertFalse(AssistantGate.keyFollows("http://192.168.1.50:1234/v1", "http://192.168.1.51:1234/v1"))
        assertFalse(AssistantGate.keyFollows("http://192.168.1.50:1234/v1", "http://192.168.1.50:1234/api/v1"))
        assertFalse(AssistantGate.keyFollows("", "http://192.168.1.50:1234/v1"))
        assertFalse(AssistantGate.keyFollows("http://192.168.1.50:1234/v1", "http://example.com"))
    }

    @Test fun aCancelledAssistantNeitherReadsTheKeyNorSends(): Unit = MockOpenAiServer {
        200 to MockOpenAiServer.chatReply("""{"keyword":",a","name":"","templates":["b"],"note":""}""")
    }.use { server ->
        val settings = AssistantSettings(baseUrl = server.endpoint.baseUrl, model = "m").agreed()
        var reads = 0
        val cancelled = AssistantGate.assistant(settings) { reads++; "sk-test" }
        cancelled.cancel()
        val e = runCatching { cancelled.propose(SnippetDraft(",a", "", listOf("a")), "x") }.exceptionOrNull()
        assertTrue("$e", e is AssistantException && e.kind == AssistantException.Kind.CANCELLED)
        assertEquals(0, reads)
        assertTrue(server.requests.isEmpty())

        AssistantGate.assistant(settings) { reads++; "sk-test" }.propose(SnippetDraft(",a", "", listOf("a")), "x")
        assertEquals(1, reads)
        assertEquals("Bearer sk-test", server.requests.single().authorization)
    }
}
