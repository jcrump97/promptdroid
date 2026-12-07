package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatcherTest {
    private fun s(kw: String, vararg t: String, cs: Boolean = false, wb: Boolean = true, uses: Int = 0, enabled: Boolean = true) =
        Snippet(id = kw, keyword = kw, templates = t.toList().ifEmpty { listOf("x") }, caseSensitive = cs, wordBoundary = wb, useCount = uses, enabled = enabled)

    @Test fun aSnippetKeyedLikeAnActionNeverExpands() {
        // ,ns waits for the space after it, so a snippet keyed ,ns would expand on the s first and the
        // action could never run. An old or restored one stays in the library but isn't indexed.
        val index = KeywordIndex(listOf(Snippet(id = "a", keyword = ",NS", templates = listOf("x")), Snippet(id = "b", keyword = ",sig", templates = listOf("y"))))
        assertNull(index.match(" ,ns"))
        assertEquals("b", index.match(" ,sig")?.snippet?.id)
    }

    @Test fun aSnippetEndingInsideAnActionKeywordWaitsForTheAction() {
        // ,ns runs on the space typed after it, so a snippet keyed ns or s would expand on the s
        // first and the action could never run. Where ,ns ends at the cursor, no snippet matches.
        val index = KeywordIndex(listOf(Snippet(id = "ns", keyword = "ns", templates = listOf("x"), wordBoundary = false)))
        assertNull(index.match(" ,ns"))
        assertNull(index.match(",NS"))
        assertEquals("ns", index.match(" ns")?.snippet?.id)
        // Only an action keyword with whitespace or the field's start before it holds a snippet back.
        assertEquals("ns", index.match("x,ns")?.snippet?.id)
        val s = KeywordIndex(listOf(Snippet(id = "s", keyword = "s", templates = listOf("y"), wordBoundary = false)))
        assertNull(s.match("milk ,ns"))
        assertEquals("s", s.match("milk s")?.snippet?.id)
    }

    @Test fun matchesKeywordAtCursor() {
        val idx = KeywordIndex(listOf(s(",thx", "Thanks!")))
        val m = idx.match("ok ,thx")!!
        assertEquals(3, m.start)
        assertEquals(7, m.end)
        assertEquals(",thx", m.typed)
        assertEquals(CaseStyle.AS_IS, m.caseStyle)
    }

    @Test fun matchesAtCursorInMiddleOfText() {
        val idx = KeywordIndex(listOf(s(",thx")))
        val m = idx.match("a ,thx tail", cursor = 6)!!
        assertEquals(2, m.start)
    }

    @Test fun noMatchWhenKeywordNotAtCursor() {
        val idx = KeywordIndex(listOf(s(",thx")))
        assertNull(idx.match(",thx more"))
        assertNull(idx.match(""))
    }

    @Test fun longestKeywordWins() {
        val idx = KeywordIndex(listOf(s("@@"), s("x@@")))
        assertEquals("x@@", idx.match("x@@")!!.snippet.keyword)
    }

    @Test fun wordBoundaryBlocksMidWordForLetterKeywords() {
        val idx = KeywordIndex(listOf(s("brb")))
        assertNull(idx.match("abrb"))
        assertEquals("brb", idx.match("ok brb")!!.snippet.keyword)
        assertEquals("brb", idx.match("brb")!!.snippet.keyword)
    }

    @Test fun wordBoundaryOffAllowsMidWord() {
        val idx = KeywordIndex(listOf(s("brb", wb = false)))
        assertEquals("brb", idx.match("abrb")!!.snippet.keyword)
    }

    @Test fun symbolKeywordsTriggerAnywhere() {
        val idx = KeywordIndex(listOf(s(",thx")))
        assertEquals(",thx", idx.match("hi,thx")!!.snippet.keyword)
    }

    @Test fun caseInsensitiveAdaptsCase() {
        val idx = KeywordIndex(listOf(s(",thx")))
        assertEquals(CaseStyle.UPPER, idx.match(",THX")!!.caseStyle)
        assertEquals(CaseStyle.CAPITALIZED, idx.match(",Thx")!!.caseStyle)
    }

    @Test fun caseSensitiveRequiresExactCase() {
        val idx = KeywordIndex(listOf(s(",Thx", cs = true)))
        assertNull(idx.match(",thx"))
        assertEquals(CaseStyle.AS_IS, idx.match(",Thx")!!.caseStyle)
    }

    @Test fun disabledAndEmptyKeywordsIgnored() {
        val idx = KeywordIndex(listOf(s(",a", enabled = false), Snippet(id = "e", keyword = "")))
        assertNull(idx.match(",a"))
        assertTrue(idx.isEmpty)
    }

    @Test fun suggestsByPrefixOfTailMostUsedFirst() {
        val idx = KeywordIndex(listOf(s(",thanks", uses = 1), s(",thx", uses = 5), s(",bye")))
        val sug = idx.suggest("hello,th")
        assertEquals(listOf(",thx", ",thanks"), sug.map { it.snippet.keyword })
        assertEquals(5, sug.first().start)
    }

    @Test fun completeKeywordNotSuggested() {
        val idx = KeywordIndex(listOf(s(",thx")))
        assertTrue(idx.suggest(",thx").isEmpty())
    }

    @Test fun suggestionNeedsMinChars() {
        val idx = KeywordIndex(listOf(s(",thx")))
        assertTrue(idx.suggest(",", minChars = 2).isEmpty())
        assertEquals(1, idx.suggest(",t", minChars = 2).size)
    }

    @Test fun searchRanksKeywordThenNameThenContent() {
        val a = s("addr", "123 Main St").copy(name = "Home")
        val b = Snippet(id = "b", keyword = ",home", templates = listOf("x"))
        val c = Snippet(id = "c", keyword = ",z", templates = listOf("my home phone"))
        val r = SnippetSearch.filter(listOf(c, a, b), "home")
        assertEquals(listOf(",home", "addr", ",z"), r.map { it.keyword })
    }

    @Test fun typedKeywordExpands() {
        val idx = KeywordIndex(listOf(s(",thx")))
        // The user typed "x" at index 6 of "ok ,thx".
        assertEquals(3, idx.matchTyped("ok ,thx", fromIndex = 6, addedCount = 1)!!.start)
        // A keyboard that commits the whole keyword at once.
        assertEquals(0, idx.matchTyped(",thx", fromIndex = 0, addedCount = 4)!!.start)
    }

    @Test fun deletingDownToAKeywordDoesNotExpand() {
        val idx = KeywordIndex(listOf(s("btw")))
        // "btw." with the "." deleted: nothing was added.
        assertNull(idx.matchTyped("btw", fromIndex = 3, addedCount = 0))
    }

    @Test fun keywordMustEndWhereTheAddedTextEnds() {
        val idx = KeywordIndex(listOf(s(",thx")))
        // "!" typed after an existing ",thx": the keyword ends before the new text ends.
        assertNull(idx.matchTyped(",thx!", fromIndex = 4, addedCount = 1))
    }

    @Test fun longInsertionsDoNotExpand() {
        val idx = KeywordIndex(listOf(s(",thx")))
        val draft = "a".repeat(KeywordIndex.MAX_ADDED) + " ,thx"
        assertNull(idx.matchTyped(draft, fromIndex = 0, addedCount = draft.length))
    }

    @Test fun badEventRangeDoesNotExpand() {
        val idx = KeywordIndex(listOf(s(",thx")))
        assertNull(idx.matchTyped(",thx", fromIndex = -1, addedCount = 4))
        assertNull(idx.matchTyped(",thx", fromIndex = 2, addedCount = 4))
    }
}
