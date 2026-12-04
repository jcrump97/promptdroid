package io.github.jcrump97.promptdroid.engine.assistant

import io.github.jcrump97.promptdroid.engine.Library
import io.github.jcrump97.promptdroid.engine.RenderEnv
import io.github.jcrump97.promptdroid.engine.Renderer
import io.github.jcrump97.promptdroid.engine.Snippet
import io.github.jcrump97.promptdroid.engine.VariableDocs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** documentation/ASSISTANT.md §2: a request carries only the edited snippet, the instruction, the prompt and the guide. */
class AssistantBoundaryTest {
    private val reply = MockOpenAiServer.chatReply(
        """{"keyword":",thx","name":"Thanks","templates":["Thanks, {input:Name}!"],"note":"Added a name field."}""",
    )

    @Test fun aRequestCarriesOnlyTheEditedSnippetTheInstructionThePromptAndTheGuide(): Unit = MockOpenAiServer { 200 to reply }.use { server ->
        // Everything else the phone knows, which must never be sent.
        val edited = Snippet(id = "id-1", keyword = ",thx", name = "Thanks", folderId = "folder-SECRET", templates = listOf("Thanks!"), useCount = 42)
        val library = Library(snippets = listOf(edited, Snippet(id = "id-2", keyword = ",home", templates = listOf("CANARY-OTHER-SNIPPET 1 Main St"))))
        val typedElsewhere = RenderEnv(clipboard = "CANARY-CLIPBOARD")
        Renderer.renderTemplate("{clipboard}", typedElsewhere) // the clipboard is in reach, and still not sent

        val settings = AssistantSettings(baseUrl = server.endpoint.baseUrl, model = "google/gemma-4-e4b", systemPrompt = "Be warm.").agreed()
        AssistantGate.assistant(settings, "sk-test").propose(SnippetDraft.of(library.snippets[0]), "Add the person's name")

        val body = Json.parseToJsonElement(server.requests.single().body).jsonObject
        assertEquals(setOf("model", "messages", "temperature", "stream", "response_format"), body.keys)
        val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user"), messages.map { it["role"]!!.jsonPrimitive.content })
        assertEquals(
            "Be warm.\n\n" + AssistantPrompt.REPLY_FORMAT + "\n\n# PromptDroid template variables\n\n" + VariableDocs.markdown().trim(),
            messages[0]["content"]!!.jsonPrimitive.content,
        )
        assertEquals(
            "Edit this snippet:\n{\"keyword\":\",thx\",\"name\":\"Thanks\",\"templates\":[\"Thanks!\"]}\n\nInstruction:\nAdd the person's name",
            messages[1]["content"]!!.jsonPrimitive.content,
        )
        val raw = server.requests.single().body
        listOf("CANARY", "folder-SECRET", "id-1", "useCount", "42", "sk-test").forEach { assertFalse(it, raw.contains(it)) }
    }

    @Test fun aNewSnippetSendsOnlyTheInstruction() {
        val user = AssistantRequest.userMessage(SnippetDraft("", "", listOf("")), "  A polite out-of-office reply  ")
        assertEquals("Write a new snippet.\n\nInstruction:\nA polite out-of-office reply", user)
    }

    @Test fun anEmptyOrOverlongInstructionIsRefusedBeforeSending() {
        val draft = SnippetDraft(",a", "", listOf("x"))
        assertTrue(runCatching { AssistantRequest.userMessage(draft, "   ") }.isFailure)
        assertTrue(runCatching { AssistantRequest.userMessage(draft, "x".repeat(AssistantPrompt.MAX_INSTRUCTION + 1)) }.isFailure)
    }

    @Test fun theDefaultPromptIsUsedUntilTheUserWritesOneAndComesBackWhenCleared() {
        val s = AssistantSettings()
        assertEquals(AssistantPrompt.DEFAULT_SYSTEM_PROMPT, s.effectivePrompt)
        assertEquals("Mine", s.copy(systemPrompt = "Mine").effectivePrompt)
        assertEquals(AssistantPrompt.DEFAULT_SYSTEM_PROMPT, s.copy(systemPrompt = "  ").effectivePrompt)
        assertTrue(AssistantRequest.systemMessage("Mine").startsWith("Mine\n\n# Reply format"))
    }

    @Test fun theGuideSentToTheModelIsGeneratedFromTheRegistry() {
        // A variable added to the registry reaches the model with no other change.
        assertTrue(AssistantRequest.systemMessage("p").endsWith(VariableDocs.markdown().trim()))
    }
}
