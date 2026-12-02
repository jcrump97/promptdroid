package io.github.jcrump97.typinghero.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatcherTest {
    private fun s(kw: String, vararg t: String, cs: Boolean = false, wb: Boolean = true, uses: Int = 0, enabled: Boolean = true) =
        Snippet(id = kw, keyword = kw, templates = t.toList().ifEmpty { listOf("x") }, caseSensitive = cs, wordBoundary = wb, useCount = uses, enabled = enabled)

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
}
