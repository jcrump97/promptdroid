package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Issue #93: one keyword rule (not empty, no whitespace) for every way a snippet enters the library: the editor
 * (through [Keywords.problem]), CSV import, backup restore and damaged-file recovery. Before it, restore and
 * recovery kept keywords the editor and CSV import refuse, such as a new line or tab followed by `,n`, which then
 * expand while `,ns` is typed after that character. The library file the app loads at startup keeps them, so an
 * update never takes away a snippet someone already has; the editor makes them fix it before saving again.
 */
class KeywordRuleTest {
    // A space, a new line, a tab and a no-break space, each inside a keyword that blocks ,ns.
    private val bad = listOf(",n s", "\n,n", "\t,", "\u00A0,n")

    private fun json(keyword: String) =
        """{"version":1,"snippets":[{"id":"x","keyword":"${escape(keyword)}","templates":["t"]},""" +
            """{"id":"y","keyword":",ok","templates":["fine"]}]}"""

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t")

    @Test fun everyEntryPointRefusesAKeywordWithWhitespace() {
        for (keyword in bad) {
            val label = keyword.map { if (it.isWhitespace()) "U+%04X".format(it.code) else "$it" }.joinToString("")
            // The editor.
            assertEquals(label, "A keyword can't contain spaces.", Keywords.problem(keyword))
            // CSV import (the keyword cell is trimmed first, so the whitespace is inside it).
            val csv = CsvCodec.import("keyword,template\n\"x${keyword}y\",t\n\",ok\",fine\n")
            assertEquals(label, listOf(",ok"), csv.snippets.map { it.keyword })
            // Backup restore refuses the whole file and says why.
            try {
                BackupCodec.decode(json(keyword), strictKeywords = true)
                fail("restored $label")
            } catch (e: BackupCodec.BackupException) {
                assertTrue(label, e.message!!.contains("space"))
            }
            // Damaged-file recovery drops that snippet, as it drops one with no keyword.
            val salvaged = BackupCodec.salvage(json(keyword))
            assertEquals(label, listOf(",ok"), salvaged.library.snippets.map { it.keyword })
            assertEquals(label, 1, salvaged.droppedSnippets)
        }
    }

    @Test fun theLibraryFileLoadedAtStartupKeepsTheSnippetsSomeoneAlreadyHas() {
        for (keyword in bad) {
            val lib = BackupCodec.decode(json(keyword), strictKeywords = false)
            assertEquals(listOf(keyword, ",ok"), lib.snippets.map { it.keyword })
        }
        // Still not a keyword it can't read at all.
        try {
            BackupCodec.decode("""{"snippets":[{"id":"x","keyword":"","templates":["t"]}]}""", strictKeywords = false)
            fail("loaded a blank keyword")
        } catch (e: BackupCodec.BackupException) {
            // expected
        }
    }

    @Test fun theRuleItself() {
        assertEquals("Enter a keyword.", Keywords.problem(""))
        for (ok in listOf(",ns2", "sig", ";addr", "é", ",")) assertNull(ok, Keywords.problem(ok))
        for (keyword in bad + listOf(" ", "a b", "a\u2003b", "a\u000Bb")) assertNotNull(keyword, Keywords.problem(keyword))
    }
}
