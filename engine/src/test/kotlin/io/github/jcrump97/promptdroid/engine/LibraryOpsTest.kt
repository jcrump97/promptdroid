package io.github.jcrump97.promptdroid.engine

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

    @Test fun snippetsAnActionShadowsAreFound() {
        // Saved before ,ns existed, or restored from such a backup: they stay, but can never expand.
        val lib = Library(
            snippets = listOf(
                Snippet(id = "a", keyword = ",ns", templates = listOf("x")),
                Snippet(id = "b", keyword = "addr,NS", templates = listOf("x")),
                Snippet(id = "c", keyword = ",nsx", templates = listOf("x")),
                Snippet(id = "d", keyword = ",sig", templates = listOf("x")),
                Snippet(id = "e", keyword = ",N", templates = listOf("x")),
                Snippet(id = "f", keyword = ",", templates = listOf("x")),
                Snippet(id = "g", keyword = "ns", templates = listOf("x")),
                Snippet(id = "h", keyword = "n", templates = listOf("x")),
                Snippet(id = "i", keyword = "n", templates = listOf("x"), enabled = false),
            ),
        )
        // ,ns itself never expands. ,n and , expand while ,ns is typed, before it is complete, and so
        // does n, since the comma before it counts as a word boundary: the action can't run. addr,NS
        // has no space before its comma, so typing it never runs the action, ns waits for ,ns
        // (KeywordIndex), and a turned-off n never expands, so none of those clashes.
        assertEquals(setOf("a", "e", "f", "h"), LibraryOps.shadowedByActions(lib))
        assertEquals(emptySet<String>(), LibraryOps.shadowedByActions(base))
    }

    @Test fun clashesWithActionAgreesWithTypingEveryKeyThatCouldBlockAnAction() {
        // Every key of 1 to 3 characters drawn from the action keywords' characters in both cases,
        // with each case, whole-word and enabled setting, against a key-by-key typing of every case
        // form of every action keyword after a space, a new line, a tab and at the field's start,
        // checked as ExpanderService does: the action first, then the snippet index.
        val chars = Actions.all.flatMap { a -> a.keyword.flatMap { listOf(it.lowercaseChar(), it.uppercaseChar()) } }.distinct()
        var keys = chars.map { it.toString() }
        val allKeys = keys.toMutableList()
        repeat(2) { keys = keys.flatMap { k -> chars.map { k + it } }; allKeys += keys }
        val forms = Actions.all.flatMap { a ->
            a.keyword.fold(listOf("")) { acc, c -> acc.flatMap { p -> listOf(c.lowercaseChar(), c.uppercaseChar()).distinct().map { p + it } } }
        }
        val prefixes = listOf("", "x ", "x\n", "x\t")
        val wrong = mutableListOf<String>()
        for (key in allKeys) for (caseSensitive in listOf(false, true)) for (wordBoundary in listOf(false, true)) for (enabled in listOf(false, true)) {
            val snippet = Snippet(id = "s", keyword = key, templates = listOf("x"), caseSensitive = caseSensitive, wordBoundary = wordBoundary, enabled = enabled)
            val index = KeywordIndex(listOf(snippet))
            val blocks = forms.any { form ->
                prefixes.any { prefix ->
                    val expandsFirst = (1..form.length).any { typed ->
                        val text = prefix + form.take(typed)
                        Actions.match(text) == null && index.matchTyped(text, text.length - 1, 1) != null
                    }
                    assertTrue("$prefix$form runs the action", Actions.match("$prefix$form ") != null)
                    expandsFirst
                }
            }
            // A snippet keyed like an action never expands (KeywordIndex leaves it out), but is flagged.
            val expected = blocks || Actions.isReservedKeyword(key)
            if (LibraryOps.clashesWithAction(snippet) != expected) {
                wrong += "'$key' case=$caseSensitive word=$wordBoundary on=$enabled: expected $expected"
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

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
        assertEquals(base, BackupCodec.decode(text, strictKeywords = true))
    }

    @Test fun backupIgnoresUnknownKeysAndFixesMissingFolders() {
        val json = """{"version":1,"extra":true,"folders":[],"snippets":[{"id":"x","keyword":"k","folderId":"gone","templates":["t"]}]}"""
        val lib = BackupCodec.decode(json, strictKeywords = true)
        assertNull(lib.snippets.single().folderId)
    }

    @Test fun backupRejectsGarbageNewerVersionsAndEmptySnippets() {
        for (bad in listOf("not json", """{"version":99}""", """{"snippets":[{"id":"x","keyword":"","templates":["t"]}]}""",
            """{"snippets":[{"id":"x","keyword":"k","templates":[]}]}""")) {
            try {
                BackupCodec.decode(bad, strictKeywords = true)
                fail("accepted: $bad")
            } catch (e: BackupCodec.BackupException) {
                // expected
            }
        }
    }

    @Test fun salvageKeepsTheSnippetsThatCanBeRead() {
        val json = """{"version":1,"folders":[{"id":"f","name":"Work"},{"id":3}],"snippets":[""" +
            """{"id":"a","keyword":",a","folderId":"f","templates":["one"]},""" +
            """{"id":"b","keyword":"","templates":["blank keyword"]},""" +
            """{"id":"c","keyword":",c","templates":[]},""" +
            """{"id":"d","keyword":",d","templates":"not a list"},""" +
            """{"id":"e","keyword":",e","templates":["five"],"useCount":4}],""" +
            """"settings":{"suggestionMinChars":"x"}}"""
        val salvaged = BackupCodec.salvage(json)
        assertEquals(listOf(",a", ",e"), salvaged.library.snippets.map { it.keyword })
        assertEquals("f", salvaged.library.snippets.first().folderId)
        assertEquals(4, salvaged.library.snippets.last().useCount)
        assertEquals(listOf(Folder("f", "Work")), salvaged.library.folders)
        assertEquals(Settings(), salvaged.library.settings)
        assertEquals(3, salvaged.droppedSnippets)
    }

    @Test fun salvageStillRefusesWhatCanNotBeRead() {
        for (bad in listOf("""{"version":1,"snippets":[{"id":"a","keyword":",a","temp""", "not json", "[1,2]", """{"version":99}""")) {
            try {
                BackupCodec.salvage(bad)
                fail("salvaged: $bad")
            } catch (e: BackupCodec.BackupException) {
                // expected
            }
        }
    }

    @Test fun aNewerVersionSaysSo() {
        try {
            BackupCodec.salvage("""{"version":99}""")
            fail("salvaged a newer version")
        } catch (e: BackupCodec.BackupException) {
            assertEquals(true, e.newerVersion)
        }
    }

    @Test fun backupErrorsNameTheApp() {
        for (read in listOf<(String) -> Unit>({ BackupCodec.decode(it, strictKeywords = true) }, { BackupCodec.salvage(it) })) {
            try {
                read("not json")
                fail("read a file that is not JSON")
            } catch (e: BackupCodec.BackupException) {
                assertEquals("Not a PromptDroid backup", e.message)
            }
            try {
                read("""{"version":99}""")
                fail("read a newer version")
            } catch (e: BackupCodec.BackupException) {
                assertEquals("This backup is from a newer version of PromptDroid", e.message)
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
        fun clashes(keyword: String, id: String?, caseSensitive: Boolean = false) =
            LibraryOps.keywordClashes(lib, Snippet(id = id ?: "", keyword = keyword, caseSensitive = caseSensitive), excludeId = id)
        // Typing ,ADDRESS exactly types ",ADDR", which expands ,addr unless ,addr is case-sensitive.
        assertEquals(listOf(",a", ",ADDRESS"), clashes(",addr", "2"))
        assertEquals(listOf(",a"), clashes(",addr", "2", caseSensitive = true))
        assertEquals(listOf(",addr", ",ADDRESS"), clashes(",a", "1"))
        assertEquals(emptyList<String>(), clashes(",b", "5"))
        assertEquals(emptyList<String>(), clashes("", null))
    }

    @Test fun clashesFollowTheShorterKeywordsCaseRule() {
        val lib = Library(snippets = listOf(Snippet(id = "1", keyword = ",A", caseSensitive = true)))
        // Typing ",addr" exactly never types ",A".
        assertEquals(emptyList<String>(), LibraryOps.keywordClashes(lib, Snippet(id = "2", keyword = ",addr"), excludeId = "2"))
        assertEquals(listOf(",A"), LibraryOps.keywordClashes(lib, Snippet(id = "2", keyword = ",Addr"), excludeId = "2"))
    }

    @Test fun keywordsInsideAnotherAreReported() {
        val lib = Library(
            snippets = listOf(
                Snippet(id = "1", keyword = ";x"),
                Snippet(id = "2", keyword = "dd", wordBoundary = false),
                Snippet(id = "3", keyword = "dr"),
            ),
        )
        assertEquals(listOf(";x"), LibraryOps.keywordClashes(lib, Snippet(id = "9", keyword = ",a;xy"), excludeId = "9"))
        // "dd" may expand mid-word; "dr" only after a space, and its end is the end of ",addr" anyway.
        assertEquals(listOf("dd"), LibraryOps.keywordClashes(lib, Snippet(id = "9", keyword = ",addr"), excludeId = "9"))
        // The reverse: the edited keyword cuts off a longer one.
        assertEquals(listOf(",a;xy"), LibraryOps.keywordClashes(
            Library(snippets = listOf(Snippet(id = "9", keyword = ",a;xy"))), Snippet(id = "1", keyword = ";x"), excludeId = "1",
        ))
    }
}
