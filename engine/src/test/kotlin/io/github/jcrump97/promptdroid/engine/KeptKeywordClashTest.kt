package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * PR 107 review round 1: a keyword with whitespace that the startup load keeps (issue #93) expands once what is
 * typed ends with it, so after that whitespace. The clash checks typed every keyword after a space only, so
 * `\n,n`, `\t,` or `x ,n` blocked `,ns` (or a longer keyword) without the list or the editor saying so.
 */
class KeptKeywordClashTest {
    // A space, tab, line feed, carriage return, vertical tab, form feed, no-break space and em space.
    private val whitespace = listOf(' ', '\t', '\n', '\r', '\u000B', '\u000C', ' ', ' ')

    private fun snippet(keyword: String) = Snippet(id = keyword, keyword = keyword, templates = listOf("t"))

    private fun label(keyword: String) = keyword.map { if (it.isWhitespace()) "U+%04X".format(it.code) else "$it" }.joinToString("")

    /** Types [before] and then [word] one character at a time; true when [keyword] expands before [word] is done. */
    private fun firesWhileTyping(keyword: String, before: String, word: String): Boolean {
        val index = KeywordIndex(listOf(snippet(keyword)))
        val typed = before + word
        return (before.length + 1 until typed.length).any { index.match(typed, it) != null }
    }

    @Test fun aKeptKeywordThatBlocksNsIsMarked() {
        for (ws in whitespace) {
            for (keyword in listOf("$ws,n", "$ws,", "x$ws,n", "a$ws$ws,")) {
                val before = keyword.substring(0, keyword.indexOfLast { it.isWhitespace() } + 1)
                // It really does block ,ns when ,ns is typed after that whitespace...
                assertEquals(label(keyword), true, firesWhileTyping(keyword, before, ",ns"))
                // ...so the list marker and the editor hint say so.
                assertEquals(label(keyword), true, LibraryOps.clashesWithAction(snippet(keyword)))
            }
            // One that never expands inside ,ns stays unmarked.
            assertFalse(label("a${ws}b"), LibraryOps.clashesWithAction(snippet("a${ws}b")))
        }
    }

    @Test fun aKeptKeywordHoldingNsAfterWhitespaceIsMarked() {
        // PR 107 review round 2, finding 3: typing `go ,ns` reaches `,ns` after whitespace, which the keyword index
        // never lets a snippet end on, and a space after it runs the action, so the snippet never expands.
        for (ws in whitespace) {
            val ends = "go$ws,ns"
            assertEquals(label(ends), null, KeywordIndex(listOf(snippet(ends))).match(" $ends"))
            for (keyword in listOf(ends, "x$ws,ns${ws}y", "go$ws,NS")) {
                assertEquals(label(keyword), true, LibraryOps.clashesWithAction(snippet(keyword)))
            }
        }
        // Without whitespace before it, `,ns` is just part of the keyword (`x,ns` is fine).
        assertFalse(LibraryOps.clashesWithAction(snippet("x,ns")))
        assertFalse(LibraryOps.clashesWithAction(snippet("a b,nsx")))
    }

    @Test fun aKeptKeywordThatCutsOffAnotherIsAClash() {
        for (ws in whitespace) {
            val short = "$ws,n"
            val lib = Library(snippets = listOf(snippet(short)))
            assertEquals(label(short), true, firesWhileTyping(short, "$ws", ",nxyz"))
            assertEquals(label(short), listOf(short), LibraryOps.keywordClashes(lib, snippet(",nxyz"), excludeId = null))
            // The same length as the keyword it cuts off still cuts it off.
            assertNotNull(label(short), LibraryOps.keywordClashes(lib, snippet(",nq"), excludeId = null).singleOrNull())
        }
    }
}
