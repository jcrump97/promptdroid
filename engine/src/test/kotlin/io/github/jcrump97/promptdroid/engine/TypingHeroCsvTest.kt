package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Typing Hero exports, using the files in `src/test/resources/typinghero`. */
class TypingHeroCsvTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/typinghero/$name")) { "missing fixture $name" }.readText()

    @Test fun manualStrategyAsksWhichVersion() {
        val s = CsvCodec.import(fixture("versions.csv")).snippets.single()
        assertEquals("snippet1", s.keyword)
        assertEquals(listOf("test prompt 1", "test prompt 2"), s.templates)
        assertEquals(SelectionMode.PICK, s.mode)
    }

    @Test fun noneStrategyAndFolderPathImport() {
        val varsnip = CsvCodec.import(fixture("date-and-folder.csv")).snippets.single { it.keyword == "varsnip" }
        assertEquals(SelectionMode.FIRST, varsnip.mode)
        assertEquals("Test folder", varsnip.folder)
    }

    @Test fun versionsFollowPosition() {
        val csv = "Keyword,Text,Replace after Typing Space,Position,Multiple Templates Selection Strategy,Folder Path\r\n" +
            "k,third,false,3,MANUAL,\r\nk,first,false,1,MANUAL,\r\nk,no position,false,,MANUAL,\r\nk,second,false,2,MANUAL,\r\n"
        assertEquals(listOf("first", "second", "third", "no position"), CsvCodec.import(csv).snippets.single().templates)
    }

    @Test fun fileOrderStaysWithoutPositions() {
        val s = CsvCodec.import("keyword,template\nk,b\nk,a\n").snippets.single()
        assertEquals(listOf("b", "a"), s.templates)
    }

    @Test fun defaultDateAndTimeBecomePromptDroidVariables() {
        assertEquals("on {date} at {time}", TypingHeroSyntax.translate("on {datetime:date:default} at {datetime:time:default}").template)
    }

    @Test fun formFieldBecomesInputAndKeepsItsLabel() {
        val t = TypingHeroSyntax.translate("hi {form:name = first|last}").template
        val field = Renderer.requirementsOf(t) { null }.fields.single()
        assertEquals(FormField.Text("name = first|last", ""), field)
    }

    @Test fun sendIsRemovedAndCounted() {
        val r = CsvCodec.import(fixture("variables.csv"))
        assertEquals(1, r.sendRemoved)
        r.snippets.flatMap { it.templates }.forEach { assertFalse(it, "{send}" in it) }
    }

    @Test fun variablesNotConvertedAreCountedAndTypedAsWritten() {
        val csv = "Keyword,Text,Replace after Typing Space,Position,Multiple Templates Selection Strategy,Folder Path\r\n" +
            "custom,on {datetime:date:d MMMM} at {datetime:time:HH:mm},false,1,NONE,\r\n" +
            "custom,again {datetime:date:EEEE},false,2,NONE,\r\n" +
            "plain,\"{\"\"k\"\": 1} {topic} {datetime:date:default}\",false,1,NONE,\r\n"
        val r = CsvCodec.import(csv)
        assertEquals(1, r.unconverted)
        val custom = r.snippets.single { it.keyword == "custom" }
        assertEquals("on {datetime:date:d MMMM} at {datetime:time:HH:mm}", Renderer.renderTemplate(custom.templates[0], env).text)
    }

    @Test fun braceTextThatIsNotATypingHeroVariableIsNotCounted() {
        val csv = "Keyword,Text,Replace after Typing Space,Position,Multiple Templates Selection Strategy,Folder Path\r\n" +
            "note,{note: x},false,1,NONE,\r\n" +
            "price,Format as {price:.2f},false,1,NONE,\r\n" +
            "css,body{margin:0},false,1,NONE,\r\n" +
            "js,{a: 1},false,1,NONE,\r\n"
        assertEquals(0, CsvCodec.import(csv).unconverted)
    }

    @Test fun samplesHaveNothingLeftToConvert() {
        for (name in listOf("versions.csv", "date-and-folder.csv", "variables.csv")) {
            assertEquals(name, 0, CsvCodec.import(fixture(name)).unconverted)
        }
    }

    @Test fun otherCsvsAreNotRewritten() {
        val r = CsvCodec.import("keyword,template\nk,{send} {form:x} {datetime:date:default}\n")
        assertEquals(listOf("{send} {form:x} {datetime:date:default}"), r.snippets.single().templates)
        assertEquals(0, r.sendRemoved)
        assertEquals(0, r.unconverted)
    }

    private val env = RenderEnv(
        now = java.time.ZonedDateTime.of(2026, 12, 3, 14, 8, 0, 0, java.time.ZoneId.of("America/Chicago")),
        locale = java.util.Locale.US,
        form = mapOf("Name" to "Jo"),
    )

    private fun expand(typingHeroText: String): String =
        Renderer.renderTemplate(TypingHeroSyntax.translate(typingHeroText).template, env).text

    @Test fun formFieldInsideLiteralBracesIsStillAsked() {
        val t = TypingHeroSyntax.translate("{\"name\": \"{form:Name}\"}").template
        assertEquals(listOf(FormField.Text("Name", "")), Renderer.requirementsOf(t) { null }.fields)
        assertEquals("{\"name\": \"Jo\"}", expand("{\"name\": \"{form:Name}\"}"))
    }

    @Test fun literalBracesAreTypedAsWritten() {
        assertEquals("Use {{name}} here", expand("Use {{name}} here"))
        assertEquals("literal {date} and {upper} }{", expand("literal {date} and {upper} }{"))
    }
}
