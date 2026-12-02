package io.github.jcrump97.typinghero.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LibraryOpsTest {
    private val base = Library(
        folders = listOf(Folder("f1", "Work")),
        snippets = listOf(Snippet(id = "a", keyword = ",sig", folderId = "f1", templates = listOf("old"), useCount = 4)),
    )

    @Test fun mergeUpdatesExistingAndAddsNew() {
        val imported = listOf(
            ImportedSnippet(",sig", "Sig", "work", listOf("new"), SelectionMode.FIRST, false),
            ImportedSnippet(",hi", "", "Personal", listOf("hello"), SelectionMode.FIRST, false),
        )
        val r = LibraryOps.mergeImport(base, imported, now = 5)
        assertEquals(1, r.added)
        assertEquals(1, r.updated)
        val sig = r.library.snippets.first { it.keyword == ",sig" }
        assertEquals("a", sig.id)
        assertEquals(4, sig.useCount)
        assertEquals(listOf("new"), sig.templates)
        assertEquals("f1", sig.folderId) // "work" matched the existing "Work" folder
        assertEquals(listOf("Work", "Personal"), r.library.folders.map { it.name })
        assertEquals("Personal", r.library.folderName(r.library.snippets.first { it.keyword == ",hi" }.folderId))
    }

    @Test fun deleteFolderKeepsSnippets() {
        val lib = LibraryOps.deleteFolder(base, "f1")
        assertTrue(lib.folders.isEmpty())
        assertNull(lib.snippets.single().folderId)
    }

    @Test fun recordUseCountsAndSavesRoundRobin() {
        val moved = base.snippets[0].copy(nextIndex = 2)
        val lib = LibraryOps.recordUse(base, "a", moved)
        assertEquals(5, lib.snippets[0].useCount)
        assertEquals(2, lib.snippets[0].nextIndex)
    }

    @Test fun duplicateKeywordsDetected() {
        val lib = LibraryOps.upsert(base, Snippet(id = "b", keyword = ",sig"))
        assertEquals(setOf(",sig"), LibraryOps.duplicateKeywords(lib))
    }

    @Test fun backupRoundTrips() {
        val text = BackupCodec.encode(base)
        assertEquals(base, BackupCodec.decode(text))
    }

    @Test fun backupIgnoresUnknownKeysAndFixesMissingFolders() {
        val json = """{"version":1,"extra":true,"folders":[],"snippets":[{"id":"x","keyword":"k","folderId":"gone","templates":["t"]}]}"""
        val lib = BackupCodec.decode(json)
        assertNull(lib.snippets.single().folderId)
    }

    @Test fun backupRejectsGarbageNewerVersionsAndEmptySnippets() {
        for (bad in listOf("not json", """{"version":99}""", """{"snippets":[{"id":"x","keyword":"","templates":["t"]}]}""",
            """{"snippets":[{"id":"x","keyword":"k","templates":[]}]}""")) {
            try {
                BackupCodec.decode(bad)
                fail("accepted: $bad")
            } catch (e: BackupCodec.BackupException) {
                // expected
            }
        }
    }

    @Test fun applyEditKeepsUsageChangedWhileEditing() {
        val opened = Snippet(id = "r", keyword = ",rr", templates = listOf("a", "b", "c"), mode = SelectionMode.ROUND_ROBIN)
        // The service expands the snippet twice while the editor is open.
        val used = LibraryOps.recordUse(
            LibraryOps.recordUse(Library(snippets = listOf(opened)), "r", opened.copy(nextIndex = 1)),
            "r",
            opened.copy(nextIndex = 2),
        )
        val saved = LibraryOps.applyEdit(used, opened.copy(name = "Renamed", templates = listOf("a", "b", "c", "d")))
        val s = saved.snippets.single()
        assertEquals("Renamed", s.name)
        assertEquals(listOf("a", "b", "c", "d"), s.templates)
        assertEquals(2, s.useCount)
        assertEquals(2, s.nextIndex)
    }

    @Test fun applyEditAddsANewSnippet() {
        val added = LibraryOps.applyEdit(base, Snippet(id = "n", keyword = ",new", useCount = 0))
        assertEquals(listOf("a", "n"), added.snippets.map { it.id })
    }

    @Test fun prefixKeywordsAreReported() {
        val lib = Library(
            snippets = listOf(
                Snippet(id = "1", keyword = ",a"),
                Snippet(id = "2", keyword = ",addr"),
                Snippet(id = "3", keyword = ",ADDRESS", caseSensitive = true),
                Snippet(id = "4", keyword = ",add", enabled = false),
                Snippet(id = "5", keyword = ",b"),
            ),
        )
        assertEquals(listOf(",a", ",ADDRESS"), LibraryOps.prefixConflicts(lib, ",addr", caseSensitive = false, excludeId = "2"))
        // Both case-sensitive and differing in case: no conflict.
        assertEquals(listOf(",a"), LibraryOps.prefixConflicts(lib, ",addr", caseSensitive = true, excludeId = "2"))
        assertEquals(listOf(",addr", ",ADDRESS"), LibraryOps.prefixConflicts(lib, ",a", caseSensitive = false, excludeId = "1"))
        assertEquals(emptyList<String>(), LibraryOps.prefixConflicts(lib, ",b", caseSensitive = false, excludeId = "5"))
        assertEquals(emptyList<String>(), LibraryOps.prefixConflicts(lib, "", caseSensitive = false, excludeId = null))
    }
}
