package io.github.jcrump97.typinghero.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class CsvTest {
    @Test fun parsesQuotedFieldsWithCommasQuotesAndNewlines() {
        val rows = CsvCodec.parse("a,\"b,c\",\"say \"\"hi\"\"\"\r\n\"line1\nline2\",x,\n")
        assertEquals(listOf("a", "b,c", "say \"hi\""), rows[0])
        assertEquals(listOf("line1\nline2", "x", ""), rows[1])
    }

    @Test fun exportThenImportRoundTrips() {
        val folder = Folder("f", "Work")
        val lib = Library(
            folders = listOf(folder),
            snippets = listOf(
                Snippet(id = "1", keyword = ",sig", name = "Signature", folderId = "f",
                    templates = listOf("Best,\nJo", "Cheers, \"Jo\""), mode = SelectionMode.ROUND_ROBIN, caseSensitive = true),
                Snippet(id = "2", keyword = "brb", templates = listOf(" be right back")),
            ),
        )
        val imported = CsvCodec.import(CsvCodec.export(lib))
        assertEquals(0, imported.skippedRows)
        assertEquals(2, imported.snippets.size)
        val sig = imported.snippets[0]
        assertEquals(",sig", sig.keyword)
        assertEquals("Signature", sig.name)
        assertEquals("Work", sig.folder)
        assertEquals(listOf("Best,\nJo", "Cheers, \"Jo\""), sig.templates)
        assertEquals(SelectionMode.ROUND_ROBIN, sig.mode)
        assertEquals(true, sig.caseSensitive)
        assertEquals(listOf(" be right back"), imported.snippets[1].templates)
    }

    @Test fun importsLooseHeadersFromOtherApps() {
        val csv = "Shortcut,Phrase,Description\n;addr,123 Main St,Home address\n"
        val s = CsvCodec.import(csv).snippets.single()
        assertEquals(";addr", s.keyword)
        assertEquals("123 Main St", s.templates.single())
        assertEquals("Home address", s.name)
    }

    @Test fun importsHeaderlessTwoColumnCsv() {
        val s = CsvCodec.import("\",thx\",Thanks!\n").snippets.single()
        assertEquals(",thx", s.keyword)
        assertEquals("Thanks!", s.templates.single())
    }

    @Test fun skipsRowsWithoutKeywordOrTemplate() {
        val r = CsvCodec.import("keyword,template\n,lonely\nhas space,x\nok\nfine,yes\n")
        assertEquals(listOf("fine"), r.snippets.map { it.keyword })
        assertEquals(3, r.skippedRows)
    }

    @Test fun stripsByteOrderMark() {
        val s = CsvCodec.import("﻿keyword,text\nk,v\n").snippets.single()
        assertEquals("k", s.keyword)
    }
}
