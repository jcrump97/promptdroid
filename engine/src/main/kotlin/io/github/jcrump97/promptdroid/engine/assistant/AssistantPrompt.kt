package io.github.jcrump97.promptdroid.engine.assistant

import io.github.jcrump97.promptdroid.engine.Snippet
import io.github.jcrump97.promptdroid.engine.VariableDocs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The part of a snippet the assistant may see: its keyword, name and text versions as they stand in the editor.
 * Nothing else about the library leaves the phone (documentation/ASSISTANT.md §2).
 */
@Serializable
data class SnippetDraft(val keyword: String, val name: String, val templates: List<String>) {
    val isBlank: Boolean get() = keyword.isBlank() && name.isBlank() && templates.all { it.isBlank() }

    companion object {
        fun of(snippet: Snippet) = SnippetDraft(snippet.keyword, snippet.name, snippet.templates)
    }
}

object AssistantPrompt {
    /** The system prompt until the user writes their own; Settings can restore it. */
    val DEFAULT_SYSTEM_PROMPT = """
        You are PromptDroid's snippet assistant. You help the user write text-expansion snippets: short keywords that expand into longer text when typed on their Android phone.
        - Write in the user's voice: clear, natural and concise, ready to send as is.
        - Use template variables where they save typing: dates, fill-in fields for the parts that change, {cursor} where the user will keep typing. Use only the variables in the guide below, written exactly as shown.
        - When editing, keep everything the user didn't ask to change.
        - For a new snippet, pick a short keyword that starts with a comma or another symbol, like ,addr, so it never fires inside ordinary words.
        - Never put passwords, card numbers or other secrets in a snippet.
    """.trimIndent()

    /** How the reply must look, so the app can read it. Always sent; not part of the editable prompt. */
    val REPLY_FORMAT = """
        # Reply format
        Reply with one JSON object and nothing else:
        {"keyword": "...", "name": "...", "templates": ["..."], "note": "..."}
        - keyword: what the user types to expand it, with no spaces.
        - name: a short label; may be empty.
        - templates: the snippet's text. Give more than one only for a snippet with several versions; keep existing versions unless asked to change them.
        - note: one short sentence saying what you wrote or changed.
        Inside JSON strings, write a line break as \n and a quote as \".
    """.trimIndent()

    /** Asks servers that support structured output for exactly the reply format. */
    val RESPONSE_FORMAT: JsonObject = buildJsonObject {
        put("type", "json_schema")
        putJsonObject("json_schema") {
            put("name", "snippet_proposal")
            put("strict", true)
            putJsonObject("schema") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("keyword") { put("type", "string") }
                    putJsonObject("name") { put("type", "string") }
                    putJsonObject("templates") {
                        put("type", "array")
                        putJsonObject("items") { put("type", "string") }
                    }
                    putJsonObject("note") { put("type", "string") }
                }
                put("required", JsonArray(listOf("keyword", "name", "templates", "note").map { JsonPrimitive(it) }))
                put("additionalProperties", false)
            }
        }
    }

    const val MAX_INSTRUCTION = 4_000
}

/** Builds the messages for one request. Its inputs are everything a request can carry. */
object AssistantRequest {
    private val json = Json { prettyPrint = false }

    /** The system message: the user's (or the default) prompt, the reply format and the generated variable guide. */
    fun systemMessage(systemPrompt: String): String =
        systemPrompt.trim() + "\n\n" + AssistantPrompt.REPLY_FORMAT + "\n\n# PromptDroid template variables\n\n" +
            VariableDocs.markdown().trim()

    fun userMessage(current: SnippetDraft, instruction: String): String {
        val ask = instruction.trim()
        require(ask.isNotEmpty()) { "Say what the assistant should do" }
        require(ask.length <= AssistantPrompt.MAX_INSTRUCTION) { "Keep the instruction under ${AssistantPrompt.MAX_INSTRUCTION} characters" }
        return if (current.isBlank) {
            "Write a new snippet.\n\nInstruction:\n$ask"
        } else {
            "Edit this snippet:\n${json.encodeToString(SnippetDraft.serializer(), current)}\n\nInstruction:\n$ask"
        }
    }

    fun messages(systemPrompt: String, current: SnippetDraft, instruction: String): List<ChatMessage> = listOf(
        ChatMessage("system", systemMessage(systemPrompt)),
        ChatMessage("user", userMessage(current, instruction)),
    )
}
