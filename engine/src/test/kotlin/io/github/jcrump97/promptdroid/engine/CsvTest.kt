package io.github.jcrump97.promptdroid.engine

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

    @Test fun severalVersionsWithNoModeAskWhichToUse() {
        // No mode column, a blank mode or one this app doesn't know: First would make versions 2+ unreachable.
        val noColumn = CsvCodec.import("keyword,template\nthx,Thanks!\nthx,Thank you!\nhi,Hi\n").snippets
        assertEquals(SelectionMode.PICK, noColumn.single { it.keyword == "thx" }.mode)
        assertEquals(SelectionMode.FIRST, noColumn.single { it.keyword == "hi" }.mode)
        val blank = CsvCodec.import("keyword,template,mode\nthx,Thanks!,\nthx,Thank you!,\n").snippets.single()
        assertEquals(SelectionMode.PICK, blank.mode)
        val unknown = CsvCodec.import("keyword,template,mode\nthx,Thanks!,sometimes\nthx,Thank you!,sometimes\n").snippets.single()
        assertEquals(SelectionMode.PICK, unknown.mode)
        val headerless = CsvCodec.import("thx,Thanks!\nthx,Thank you!\n").snippets.single()
        assertEquals(SelectionMode.PICK, headerless.mode)
    }

    @Test fun aModeTheFileGivesIsKept() {
        val first = CsvCodec.import("keyword,template,mode\nthx,Thanks!,first\nthx,Thank you!,first\n").snippets.single()
        assertEquals(SelectionMode.FIRST, first.mode)
        val random = CsvCodec.import("keyword,template,mode\nthx,Thanks!,random\nthx,Thank you!,random\n").snippets.single()
        assertEquals(SelectionMode.RANDOM, random.mode)
    }

    @Test fun importsHeaderlessTwoColumnCsv() {
        val s = CsvCodec.import("\",thx\",Thanks!\n").snippets.single()
        assertEquals(",thx", s.keyword)
        assertEquals("Thanks!", s.templates.single())
    }

    @Test fun skipsRowsWithoutKeywordOrTemplate() {
        val r = CsvCodec.import("keyword,template\n,lonely\nhas space,x\nok\nfine,yes\ngood,1\nalso,2\n")
        assertEquals(listOf("fine", "good", "also"), r.snippets.map { it.keyword })
        // A keyword with a space isn't skipped any more: it waits for the hyphen offer (issue #93, PR 107).
        assertEquals(2, r.skippedRows)
        assertEquals(listOf("has space"), r.spaced.map { it.keyword })
    }

    @Test fun skipsRowsWithAReservedActionKeyword() {
        val r = CsvCodec.import("keyword,template\n\",ns\",no\n\",ok\",yes\n\"x,ns\",no\n\",ok2\",yes\n\",ok3\",yes\n")
        // x,ns is an ordinary keyword: only ,ns itself belongs to the action.
        assertEquals(listOf(",ok", "x,ns", ",ok2", ",ok3"), r.snippets.map { it.keyword })
        assertEquals(1, r.skippedRows)
    }

    @Test fun stripsByteOrderMark() {
        val s = CsvCodec.import("﻿keyword,text\nk,v\n").snippets.single()
        assertEquals("k", s.keyword)
    }

    @Test fun roundTripKeepsEnabledWordBoundaryAndTransforms() {
        val lib = Library(
            snippets = listOf(
                Snippet(id = "1", keyword = ",off", templates = listOf("x"), enabled = false, wordBoundary = false,
                    transforms = listOf("trim", "upper")),
                Snippet(id = "2", keyword = ",on", templates = listOf("y")),
            ),
        )
        val imported = CsvCodec.import(CsvCodec.export(lib)).snippets
        assertEquals(false, imported[0].enabled)
        assertEquals(false, imported[0].wordBoundary)
        assertEquals(listOf("trim", "upper"), imported[0].transforms)
        assertEquals(true, imported[1].enabled)
        assertEquals(true, imported[1].wordBoundary)
        assertEquals(emptyList<String>(), imported[1].transforms)

        // Merged back into the library, the imported values replace the old ones.
        val merged = LibraryOps.mergeImport(
            Library(snippets = listOf(Snippet(id = "1", keyword = ",off", templates = listOf("old")))),
            imported,
        ).library.snippets.first { it.keyword == ",off" }
        assertEquals(false, merged.enabled)
        assertEquals(false, merged.wordBoundary)
        assertEquals(listOf("trim", "upper"), merged.transforms)
    }

    @Test fun olderCsvWithoutTheNewColumnsKeepsExistingValues() {
        val imported = CsvCodec.import("keyword,template\n\",off\",new\n").snippets
        val merged = LibraryOps.mergeImport(
            Library(snippets = listOf(Snippet(id = "1", keyword = ",off", enabled = false, transforms = listOf("upper")))),
            imported,
        ).library.snippets.single()
        assertEquals(listOf("new"), merged.templates)
        assertEquals(false, merged.enabled)
        assertEquals(listOf("upper"), merged.transforms)
    }

    @Test fun aBackupImportedAsCsvAddsNothing() {
        val backup = BackupCodec.encode(
            Library(
                folders = listOf(Folder("f", "Work")),
                snippets = listOf(
                    Snippet(id = "1", keyword = ",a", name = "A", templates = listOf("one", "two")),
                    Snippet(id = "2", keyword = ",b", templates = listOf("three")),
                ),
            ),
        )
        val r = CsvCodec.import(backup)
        assertEquals(true, r.refused)
        assertEquals(emptyList<ImportedSnippet>(), r.snippets)
    }

    @Test fun mostlyUnreadableFileIsRefused() {
        val r = CsvCodec.import("keyword,template\nok,fine\n,x\n,y\n")
        assertEquals(true, r.refused)
        assertEquals(emptyList<ImportedSnippet>(), r.snippets)
        assertEquals(false, CsvCodec.import("keyword,template\nok,fine\nalso,good\n,x\n").refused)
    }

    @Test fun anImportIsPreviewedForWhatItWouldOpenToTheAi() {
        val lib = Library(
            folders = listOf(Folder("v", "Shown", visibility = Visibility.VISIBLE), Folder("h", "Private")),
            snippets = listOf(Snippet(id = "1", keyword = ",a", folderId = "h", templates = listOf("x"))),
        )
        fun preview(csv: String) = ExposureDiff.ofImport(lib, CsvCodec.import("keyword,template,folder\n$csv").snippets)

        assertEquals(
            "This widens what the AI can see or do:\n\n2 prompts get more AI access:\n• ,a in Shown\n• ,b in Shown",
            preview("\",a\",x,shown\n\",b\",y,Shown"),
        )
        // A Hidden folder, no folder and a folder the import creates open nothing.
        assertEquals("", preview("\",a\",x,Private\n\",b\",y,\n\",c\",z,Fresh"))
    }

    @Test fun duplicateKeywordsAreReportedOnExport() {
        val lib = Library(
            snippets = listOf(
                Snippet(id = "1", keyword = ",d", templates = listOf("a")),
                Snippet(id = "2", keyword = ",d", templates = listOf("b")),
                Snippet(id = "3", keyword = ",e", templates = listOf("c")),
            ),
        )
        assertEquals(setOf(",d"), CsvCodec.mergedOnImport(lib))
    }
}
