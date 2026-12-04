package io.github.jcrump97.promptdroid.engine.assistant

import io.github.jcrump97.promptdroid.engine.assistant.DiffLine.Kind.ADDED
import io.github.jcrump97.promptdroid.engine.assistant.DiffLine.Kind.REMOVED
import io.github.jcrump97.promptdroid.engine.assistant.DiffLine.Kind.SAME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposalTest {
    private val current = SnippetDraft(",thx", "Thanks", listOf("Thanks!\nBest"))

    private fun failsAsBadReply(reply: String) {
        val e = runCatching { ProposalParser.parse(reply) }.exceptionOrNull()
        assertTrue("$reply: $e", e is AssistantException && e.kind == AssistantException.Kind.BAD_REPLY)
    }

    @Test fun readsTheReplyFormat() {
        val p = ProposalParser.parse("""{"keyword":",ty","name":"Thank you","templates":["Thank you, {input:Name}!"],"note":"Added a name."}""")
        assertEquals(SnippetProposal(",ty", "Thank you", listOf("Thank you, {input:Name}!"), "Added a name."), p)
    }

    @Test fun toleratesFencesAndTextAroundTheObject() {
        val p = ProposalParser.parse("Sure! Here it is:\n```json\n{\"keyword\":\",a\",\"templates\":[\"Line 1\\nLine 2\"]}\n```")
        assertEquals(listOf("Line 1\nLine 2"), p.templates)
        assertEquals("", p.note)
    }

    @Test fun acceptsASingleTextFromSmallModels() {
        assertEquals(listOf("hi"), ProposalParser.parse("""{"keyword":",a","text":"hi"}""").templates)
        assertEquals(listOf("hi"), ProposalParser.parse("""{"keyword":",a","templates":"hi"}""").templates)
    }

    @Test fun refusesWhatIsNotASnippet() {
        failsAsBadReply("I can't help with that.")
        failsAsBadReply("{not json at all}")
        failsAsBadReply("""{"keyword":",a","templates":[]}""")
        failsAsBadReply("""{"keyword":",a","templates":[""]}""")
        failsAsBadReply("""{"keyword":",a","templates":${(1..21).map { "\"t$it\"" }}}""")
        failsAsBadReply("""{"keyword":",a","templates":["${"x".repeat(ProposalParser.MAX_TEMPLATE_CHARS + 1)}"]}""")
    }

    @Test fun aBlankKeywordOrNameKeepsTheCurrentOne() {
        val draft = SnippetProposal(" ", "", listOf("New"), "").toDraft(current)
        assertEquals(SnippetDraft(",thx", "Thanks", listOf("New")), draft)
    }

    @Test fun diffShowsChangedLinesInEachField() {
        val diff = ProposalDiff.of(current, SnippetDraft(",thx", "Thank you", listOf("Thanks so much!\nBest")))
        assertEquals(listOf("Keyword", "Name", "Text"), diff.map { it.label })
        assertFalse(diff[0].changed)
        assertEquals(listOf(DiffLine(REMOVED, "Thanks"), DiffLine(ADDED, "Thank you")), diff[1].lines)
        assertEquals(
            listOf(DiffLine(REMOVED, "Thanks!"), DiffLine(ADDED, "Thanks so much!"), DiffLine(SAME, "Best")),
            diff[2].lines,
        )
    }

    @Test fun diffNumbersVersionsAndShowsAddedOnes() {
        val diff = ProposalDiff.of(current, SnippetDraft(",thx", "Thanks", listOf("Thanks!\nBest", "Cheers!")))
        assertEquals(listOf("Version 1", "Version 2"), diff.drop(2).map { it.label })
        assertFalse(diff[2].changed)
        assertEquals(listOf(DiffLine(ADDED, "Cheers!")), diff[3].lines)
    }

    @Test fun aHugeTextIsShownAsReplacedInsteadOfDiffed() {
        val big = (1..1000).joinToString("\n") { "line $it" }
        val lines = ProposalDiff.lines(big, big + "\nmore")
        assertEquals(2001, lines.size)
        assertTrue(lines.take(1000).all { it.kind == REMOVED })
    }

    @Test fun nothingChangesUntilTheUserApproves() {
        val proposed = SnippetDraft(",thx", "Thanks", listOf("Cheers!"))
        val review = ProposalReview(current, proposed, "Shorter.")
        assertTrue(review.changesAnything)
        assertEquals(current, review.result(approved = false))
        assertEquals(proposed, review.result(approved = true))
        assertFalse(ProposalReview(current, current, "").changesAnything)
    }

    @Test fun aProposalFromTheServerIsOnlyAReviewToApprove(): Unit = MockOpenAiServer {
        200 to MockOpenAiServer.chatReply("""{"keyword":"","name":"","templates":["Thanks a lot!\nBest"],"note":"Warmer."}""")
    }.use { server ->
        val settings = AssistantSettings(baseUrl = server.endpoint.baseUrl, model = "m").agreed()
        val review = AssistantGate.assistant(settings, null).propose(current, "Make it warmer")
        assertEquals("Warmer.", review.note)
        assertEquals(SnippetDraft(",thx", "Thanks", listOf("Thanks a lot!\nBest")), review.proposed)
        assertEquals(current, review.result(approved = false))
        // The request asked for the reply format.
        assertTrue(server.requests.single().body.contains("\"snippet_proposal\""))
    }
}
