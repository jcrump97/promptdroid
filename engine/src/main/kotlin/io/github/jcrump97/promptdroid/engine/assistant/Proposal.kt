package io.github.jcrump97.promptdroid.engine.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What the model proposes. It is only shown until the user approves it (documentation/ASSISTANT.md §3). */
data class SnippetProposal(val keyword: String, val name: String, val templates: List<String>, val note: String) {
    /** The proposal as a draft; a blank keyword or name keeps the current one. */
    fun toDraft(current: SnippetDraft) = SnippetDraft(
        keyword = keyword.trim().ifEmpty { current.keyword },
        name = name.trim().ifEmpty { current.name },
        templates = templates,
    )
}

/** Reads the model's reply, tolerating code fences and text around the JSON object. */
object ProposalParser {
    const val MAX_TEMPLATES = 20
    const val MAX_TEMPLATE_CHARS = 20_000

    private val lenient = Json { isLenient = true }

    fun parse(reply: String): SnippetProposal {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) throw bad("The model didn't answer in the snippet format. Try again or pick another model.")
        val obj = try {
            lenient.parseToJsonElement(reply.substring(start, end + 1)) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw bad("The model's answer isn't valid JSON. Try again or pick another model.")

        fun text(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()
        val templates = when (val t = obj["templates"]) {
            is JsonArray -> t.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            is JsonPrimitive -> listOfNotNull(t.contentOrNull)
            else -> listOfNotNull((obj["text"] as? JsonPrimitive)?.contentOrNull)
        }.filter { it.isNotEmpty() }

        if (templates.isEmpty()) throw bad("The model's answer has no snippet text. Try again with a clearer instruction.")
        if (templates.size > MAX_TEMPLATES || templates.any { it.length > MAX_TEMPLATE_CHARS }) {
            throw bad("The model's answer is too long to be a snippet.")
        }
        return SnippetProposal(text("keyword"), text("name"), templates, text("note"))
    }

    private fun bad(message: String) = AssistantException(AssistantException.Kind.BAD_REPLY, message)
}

data class DiffLine(val kind: Kind, val text: String) {
    enum class Kind { SAME, REMOVED, ADDED }
}

/** One field of the snippet, before and after. */
data class FieldDiff(val label: String, val lines: List<DiffLine>) {
    val changed: Boolean get() = lines.any { it.kind != DiffLine.Kind.SAME }
}

object ProposalDiff {
    /** Above this many line pairs the diff shows the whole old text removed and the new text added. */
    private const val MAX_CELLS = 250_000

    fun of(current: SnippetDraft, proposed: SnippetDraft): List<FieldDiff> {
        val out = mutableListOf(
            FieldDiff("Keyword", lines(current.keyword, proposed.keyword)),
            FieldDiff("Name", lines(current.name, proposed.name)),
        )
        val count = maxOf(current.templates.size, proposed.templates.size)
        for (i in 0 until count) {
            val label = if (count == 1) "Text" else "Version ${i + 1}"
            out += FieldDiff(label, lines(current.templates.getOrNull(i), proposed.templates.getOrNull(i)))
        }
        return out
    }

    /** A line diff; null means the field doesn't exist on that side. */
    fun lines(before: String?, after: String?): List<DiffLine> {
        val a = before?.split('\n') ?: emptyList()
        val b = after?.split('\n') ?: emptyList()
        if (a.size.toLong() * b.size > MAX_CELLS) {
            return a.map { DiffLine(DiffLine.Kind.REMOVED, it) } + b.map { DiffLine(DiffLine.Kind.ADDED, it) }
        }
        // Longest common subsequence, then walk it.
        val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        val out = ArrayList<DiffLine>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> { out += DiffLine(DiffLine.Kind.SAME, a[i]); i++; j++ }
                lcs[i + 1][j] >= lcs[i][j + 1] -> { out += DiffLine(DiffLine.Kind.REMOVED, a[i]); i++ }
                else -> { out += DiffLine(DiffLine.Kind.ADDED, b[j]); j++ }
            }
        }
        while (i < a.size) out += DiffLine(DiffLine.Kind.REMOVED, a[i++])
        while (j < b.size) out += DiffLine(DiffLine.Kind.ADDED, b[j++])
        return out
    }
}

/**
 * A proposal waiting for the user. The editor shows [diff]; [result] is what its fields hold after the user
 * decides: the proposal only when approved. Saving is still the editor's own Save.
 */
class ProposalReview internal constructor(val current: SnippetDraft, val proposed: SnippetDraft, val note: String) {
    val diff: List<FieldDiff> = ProposalDiff.of(current, proposed)
    val changesAnything: Boolean get() = diff.any { it.changed }

    fun result(approved: Boolean): SnippetDraft = if (approved) proposed else current
}

/** Drafts one proposal per request. Made only by [AssistantGate.assistant]. */
class SnippetAssistant internal constructor(private val client: OpenAiClient, private val settings: AssistantSettings) {
    /** Sends [current] and [instruction] (and nothing else from the library) and returns the proposal to review. */
    fun propose(current: SnippetDraft, instruction: String): ProposalReview {
        val messages = AssistantRequest.messages(settings.effectivePrompt, current, instruction)
        val proposal = ProposalParser.parse(client.chat(settings.model, messages, AssistantPrompt.RESPONSE_FORMAT))
        return ProposalReview(current, proposal.toDraft(current), proposal.note)
    }

    fun cancel() = client.cancel()
}
