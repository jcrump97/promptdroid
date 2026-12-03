package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * Imports each Typing Hero export in `src/test/resources/typinghero` into an empty library, then expands
 * every snippet the way the app does (plan, then render), so a variable that imports but does not work
 * fails here.
 */
class TypingHeroExpansionTest {
    private val env = RenderEnv(
        now = ZonedDateTime.of(2026, 12, 3, 14, 8, 0, 0, ZoneId.of("America/Chicago")),
        locale = Locale.US,
        clipboard = "copied text",
        form = mapOf("test field" to "typed answer"),
    )

    private fun library(name: String): Library {
        val csv = requireNotNull(javaClass.getResource("/typinghero/$name")) { "missing fixture $name" }.readText()
        val import = CsvCodec.import(csv)
        assertEquals(0, import.skippedRows)
        assertFalse(import.refused)
        return LibraryOps.mergeImport(Library(), import.snippets).library
    }

    private fun expand(lib: Library, keyword: String, index: Int): RenderResult =
        Renderer.renderSnippet(lib.findByKeyword(keyword)!!, index, env)

    private fun assertNoTypingHeroTokens(text: String) {
        for (token in listOf("{datetime", "{form", "{send", "{clipboard", "{cursor", "{")) {
            assertFalse("\"$text\" still holds $token", token in text)
        }
    }

    @Test fun versionsSampleAsksWhichVersionThenTypesIt() {
        val lib = library("versions.csv")
        val snippet = lib.findByKeyword("snippet1")!!
        assertEquals(ExpansionPlan.Ask(null, null), ExpansionPlan.of(snippet) { lib.findByKeyword(it) })
        assertEquals("test prompt 1", expand(lib, "snippet1", 0).text)
        assertEquals("test prompt 2", expand(lib, "snippet1", 1).text)
    }

    @Test fun dateSampleExpandsTheDateAndKeepsItsFolder() {
        val lib = library("date-and-folder.csv")
        val snippet = lib.findByKeyword("varsnip")!!
        assertEquals("Test folder", lib.folderName(snippet.folderId))
        assertEquals(ExpansionPlan.Now(0, null), ExpansionPlan.of(snippet) { lib.findByKeyword(it) })
        val out = expand(lib, "varsnip", 0)
        assertEquals("today's date Dec 3, 2026", out.text)
        assertEquals(null, out.cursor)
        assertNoTypingHeroTokens(out.text)
    }

    @Test fun variablesSampleFillsClipboardTimeFormAndCursor() {
        val lib = library("variables.csv")
        val snippet = lib.findByKeyword("varsnip2")!!
        assertEquals("Test folder", lib.folderName(snippet.folderId))

        // The clipboard and the form field are gathered by the dialog before the expansion.
        assertEquals(ExpansionPlan.Ask(0, null), ExpansionPlan.of(snippet) { lib.findByKeyword(it) })
        val needs = Renderer.requirements(snippet, 0) { lib.findByKeyword(it) }
        assertTrue(needs.needsClipboard)
        assertEquals(listOf(FormField.Text("test field", "")), needs.fields)

        val out = expand(lib, "varsnip2", 0)
        assertEquals("clip board copied text time 2:08 PM cursor  send  form typed answer", out.text)
        assertEquals("clip board copied text time 2:08 PM cursor ".length, out.cursor)
        assertNoTypingHeroTokens(out.text)
    }

    @Test fun quotedMultilineSnippetExpandsAndOneAnswerFillsARepeatedField() {
        // Typing Hero quotes a Text with line breaks, commas or quotes, and one Form label used twice is asked once.
        val csv = "Keyword,Text,Replace after Typing Space,Position,Multiple Templates Selection Strategy,Folder Path\r\n" +
            "reply,\"Hi {form:test field},\r\nyour \"\"order\"\", {clipboard}, ships {datetime:date:default}.\r\n" +
            "{\"\"to\"\": \"\"{form:test field}\"\"}{cursor}\",false,1,NONE,Mail\r\n"
        val import = CsvCodec.import(csv)
        assertEquals(0, import.skippedRows)
        val lib = LibraryOps.mergeImport(Library(), import.snippets).library
        val snippet = lib.findByKeyword("reply")!!
        assertEquals("Mail", lib.folderName(snippet.folderId))

        val needs = Renderer.requirements(snippet, 0) { lib.findByKeyword(it) }
        assertTrue(needs.needsClipboard)
        assertEquals(listOf(FormField.Text("test field", "")), needs.fields)

        val out = expand(lib, "reply", 0)
        val expected = "Hi typed answer,\r\nyour \"order\", copied text, ships Dec 3, 2026.\r\n{\"to\": \"typed answer\"}"
        assertEquals(expected, out.text)
        assertEquals(expected.length, out.cursor)
    }

    @Test fun everySnippetInEverySampleExpandsCleanly() {
        for (name in listOf("versions.csv", "date-and-folder.csv", "variables.csv")) {
            val lib = library(name)
            for (s in lib.snippets) for (i in s.templates.indices) assertNoTypingHeroTokens(expand(lib, s.keyword, i).text)
        }
    }
}
