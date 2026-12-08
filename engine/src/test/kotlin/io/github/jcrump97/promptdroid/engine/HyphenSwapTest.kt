package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * PR 107 review round 1, findings 1, 4 and 5. A keyword with whitespace kept by the startup load (issue #93) made
 * the app's own backup of that library impossible to restore, and damaged-file recovery dropped such snippets as
 * unreadable. Jonathan's decision (2026-12-07): restore and CSV import offer to replace each run of whitespace with
 * one hyphen, and cancel if that is declined; a hyphenated keyword that clashes comes back anyway, flagged by the
 * list's own markers (duplicate, or "clashes with built-in ,ns"). The startup load and recovery keep them as they are.
 */
class HyphenSwapTest {
    private fun snippet(id: String, keyword: String, template: String = "t") =
        Snippet(id = id, keyword = keyword, templates = listOf(template))

    @Test fun theAppsOwnBackupOfAKeptKeywordRestoresWithHyphens() {
        val lib = Library(snippets = listOf(snippet("x", "\n,n"), snippet("y", ",ok")))
        val text = BackupCodec.encode(lib)
        val offer = try {
            BackupCodec.decode(text, strictKeywords = true)
            fail("restored a keyword with whitespace without offering hyphens")
            return
        } catch (e: BackupCodec.SpacedKeywordsException) {
            e
        }
        // The refusal names the keyword, with its whitespace made visible.
        assertEquals(listOf("\n,n"), offer.keywords)
        assertTrue(offer.message, offer.message!!.contains("\"↵,n\""))
        // Accepting the offer restores every snippet, the kept one with a hyphen.
        val restored = Keywords.withHyphens(offer.library)
        assertEquals(listOf("-,n", ",ok"), restored.snippets.map { it.keyword })
        assertEquals(lib.snippets.map { it.id }, restored.snippets.map { it.id })
        // The startup load and damaged-file recovery keep it as it is.
        assertEquals(lib.snippets, BackupCodec.decode(text, strictKeywords = false).snippets)
        val salvaged = BackupCodec.salvage(text)
        assertEquals(lib.snippets, salvaged.library.snippets)
        assertEquals(0, salvaged.droppedSnippets)
    }

    @Test fun eachRunOfWhitespaceBecomesOneHyphen() {
        assertEquals("my-sig", Keywords.hyphenated("my  sig"))
        assertEquals("-,", Keywords.hyphenated("\t,"))
        assertEquals("a-b-c", Keywords.hyphenated("a b\r\nc"))
        assertEquals("-a-", Keywords.hyphenated(" a "))
        assertEquals(",ok", Keywords.hyphenated(",ok"))
        assertEquals("a␣b⇥↵<U+00A0>", Keywords.visible("a b\t\n "))
    }

    @Test fun aRestoredKeywordThatClashesComesBackFlagged() {
        val backup = Library(snippets = listOf(snippet("x", "a b"), snippet("y", "a-b")))
        val restored = Keywords.withHyphens(backup)
        assertEquals(setOf("a-b"), LibraryOps.duplicateKeywords(restored))
    }

    @Test fun csvImportHoldsBackSpacedRowsUntilTheOfferIsAccepted() {
        val parsed = CsvCodec.import("keyword,template\n\"a b\",new\n\"a b\",newer\n\",ok\",fine\n")
        // Left out until accepted, and not counted as skipped.
        assertEquals(listOf(",ok"), parsed.snippets.map { it.keyword })
        assertEquals(listOf("a b"), parsed.spaced.map { it.keyword })
        assertEquals(0, parsed.skippedRows)
        val accepted = parsed.withHyphens()
        assertEquals(listOf(",ok", "a-b"), accepted.snippets.map { it.keyword })
        assertEquals(listOf("new", "newer"), accepted.snippets.last().templates)
        assertEquals(emptyList<ImportedSnippet>(), accepted.spaced)
        // A CSV whose keywords all have spaces is offered, with a header or without one (PR 107 review round 2).
        assertEquals(false, CsvCodec.import("keyword,template\n\"a b\",x\n\"c d\",y\n").refused)
        val headerless = CsvCodec.import("my sig,Best\n")
        assertEquals(false, headerless.refused)
        assertEquals(listOf("my-sig"), headerless.withHyphens().snippets.map { it.keyword })
        // A backup picked by mistake is still refused, however its lines read as rows.
        val backup = BackupCodec.encode(Library(snippets = listOf(snippet("x", "a b"), snippet("y", ",ok"))))
        assertEquals(true, CsvCodec.import(backup).refused)
        assertEquals(true, CsvCodec.import("﻿  \n" + backup).refused)
    }

    @Test fun anImportedKeywordThatClashesIsAddedAndFlaggedRatherThanReplacingOne() {
        val lib = Library(snippets = listOf(snippet("old", "a-b", "mine")))
        val accepted = CsvCodec.import("keyword,template\n\"a b\",theirs\n").withHyphens()
        val merged = LibraryOps.mergeImport(lib, accepted.snippets, now = 1)
        assertEquals(1, merged.added)
        assertEquals(0, merged.updated)
        assertEquals(listOf("mine"), merged.library.snippets.first { it.id == "old" }.templates)
        assertEquals(setOf("a-b"), LibraryOps.duplicateKeywords(merged.library))
        // A row that was already a valid keyword still updates the snippet it matches.
        val plain = LibraryOps.mergeImport(lib, CsvCodec.import("keyword,template\na-b,theirs\n").snippets, now = 1)
        assertEquals(1, plain.updated)
    }

    @Test fun importingTheSameCsvTwiceGivesTheSameLibraryAsOnce() {
        // PR 107 review round 2, finding 2 (Jonathan's decision, 2026-12-08: skip exact duplicates).
        val csv = "keyword,template\n\"a b\",one\n\"a b\",two\n\"c d\",x\n\",ok\",fine\n"
        val import = { lib: Library -> LibraryOps.mergeImport(lib, CsvCodec.import(csv).withHyphens().snippets, now = 1) }
        val once = import(Library()).library
        val again = import(once)
        assertEquals(once, again.library)
        assertEquals(0, again.added)
        // Only the same keyword with the same versions is skipped: other text under that keyword is still added.
        val changed = CsvCodec.import("keyword,template\n\"a b\",one\n").withHyphens().snippets
        assertEquals(1, LibraryOps.mergeImport(once, changed, now = 1).added)
    }

    @Test fun theOfferListsAFewKeywordsAndCountsTheRest() {
        assertEquals("\"a␣b\" becomes \"a-b\"", Keywords.offer(listOf("a b")))
        assertEquals(
            "\"a␣b\" becomes \"a-b\", \"c⇥d\" becomes \"c-d\", \"e␣f\" becomes \"e-f\" and 2 more",
            Keywords.offer(listOf("a b", "c\td", "e f", "g h", "i j")),
        )
    }
}
