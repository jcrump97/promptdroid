package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.random.Random

class RendererTest {
    // Tuesday 2026-12-01 14:05:09 UTC
    private val now = ZonedDateTime.of(2026, 12, 1, 14, 5, 9, 0, ZoneId.of("UTC"))
    private val env = RenderEnv(now = now, locale = Locale.US)

    private fun r(t: String, e: RenderEnv = env) = Renderer.renderTemplate(t, e).text

    @Test fun plainTextUnchanged() = assertEquals("Hello, world", r("Hello, world"))

    @Test fun literalBraces() = assertEquals("{x} and }", r("{{x}} and }}"))

    @Test fun unknownVariableLeftAsTyped() = assertEquals("hi {nope} {not a var}", r("hi {nope} {not a var}"))

    @Test fun unclosedBraceIsText() = assertEquals("a {date", r("a {date"))

    @Test fun defaultDateTimeFormats() {
        assertEquals("Dec 1, 2026", r("{date}"))
        assertEquals("2:05 PM", r("{time}"))
        assertEquals("Dec 1, 2026 2:05 PM", r("{datetime}"))
    }

    @Test fun datePatternWithColons() = assertEquals("14:05:09", r("{time:HH:mm:ss}"))

    @Test fun dateShiftsFutureAndPast() {
        assertEquals("2026-12-04", r("{date:+3d:yyyy-MM-dd}"))
        assertEquals("2026-11-17", r("{date:-2w:yyyy-MM-dd}"))
        assertEquals("2027-01-01", r("{date:+1M:yyyy-MM-dd}"))
        assertEquals("2025-12-01", r("{date:-1y:yyyy-MM-dd}"))
        assertEquals("15:35", r("{time:+1h +30m:HH:mm}"))
    }

    @Test fun dateShiftWithoutPatternUsesDefault() = assertEquals("Dec 2, 2026", r("{date:+1d}"))

    @Test fun dateAnchors() {
        assertEquals("2026-11-29", r("{date:sow:yyyy-MM-dd}")) // US week starts Sunday
        assertEquals("2026-12-05", r("{date:eow:yyyy-MM-dd}"))
        assertEquals("2026-12-31", r("{date:eom:yyyy-MM-dd}"))
        assertEquals("2027-01-01", r("{date:+1M som:yyyy-MM-dd}"))
        assertEquals("Friday", r("{date:next-fri:EEEE}"))
        assertEquals("2026-12-04", r("{date:next-fri:yyyy-MM-dd}"))
        assertEquals("2026-11-24", r("{date:last-tue:yyyy-MM-dd}"))
    }

    @Test fun badDatePatternLeftAsTyped() = assertEquals("{date:qqqqqqq}", r("{date:qqqqqqq}"))

    @Test fun outOfRangeDateShiftLeftAsTyped() {
        assertEquals("{date:+1000000000y}", r("{date:+1000000000y}"))
        assertEquals("{date:+99999999999999999999d}", r("{date:+99999999999999999999d}"))
        assertEquals("{daterange:today..+1000000000y}", r("{daterange:today..+1000000000y}"))
    }

    @Test fun deeplyNestedMathIsAnErrorNotACrash() {
        val deep = "(".repeat(5000) + "1" + ")".repeat(5000)
        assertEquals("#ERR", r("{math:$deep}"))
        assertEquals("#ERR", r("{math:" + "-".repeat(5000) + "1}"))
        assertEquals("#ERR", r("{math:" + "2^".repeat(5000) + "1}"))
    }

    @Test fun deeplyNestedVariablesDoNotCrash() {
        val deep = "{math:".repeat(3000) + "1" + "}".repeat(3000)
        r(deep) // must return, whatever it renders
    }

    @Test fun dateRange() = assertEquals("Dec 1 – Dec 7", r("{daterange:today..+6d:MMM d}"))

    @Test fun clipboard() {
        assertEquals("[copied]", r("[{clipboard}]", env.copy(clipboard = "copied")))
        assertEquals("[]", r("[{clipboard}]"))
    }

    @Test fun cursorPosition() {
        val res = Renderer.renderTemplate("Hi {cursor}, bye", env)
        assertEquals("Hi , bye", res.text)
        assertEquals(3, res.cursor)
        assertNull(Renderer.renderTemplate("no cursor", env).cursor)
    }

    @Test fun onlyFirstCursorCounts() {
        val res = Renderer.renderTemplate("a{cursor}b{cursor}c", env)
        assertEquals("abc", res.text)
        assertEquals(1, res.cursor)
    }

    @Test fun contact() {
        val e = env.copy(contact = ContactInfo("Ada King Lovelace", "+1 555 0100"))
        assertEquals("Ada King Lovelace / Ada / Lovelace / +1 555 0100",
            r("{contact} / {contact:first} / {contact:last} / {contact:phone}", e))
        assertEquals("", r("{contact}"))
    }

    @Test fun math() {
        assertEquals("14", r("{math:2+3*4}"))
        assertEquals("20", r("{math:(2+3)*4}"))
        assertEquals("2.5", r("{math:5/2}"))
        assertEquals("0.33", r("{math:1/3:2}"))
        assertEquals("-1", r("{math:-3+2}"))
        assertEquals("1024", r("{math:2^10}"))
        assertEquals("1", r("{math:10%3}"))
        assertEquals("2000", r("{math:1,000*2}"))
        assertEquals("#ERR", r("{math:1/0}"))
        assertEquals("#ERR", r("{math:2+}"))
    }

    @Test fun mathWithNestedInput() {
        val e = env.copy(form = mapOf("Qty" to "3"))
        assertEquals("Total: 12", r("Total: {math:{input:Qty}*4}", e))
    }

    @Test fun inputUsesFormValueOrDefault() {
        assertEquals("Hi Sam", r("Hi {input:Name=Sam}"))
        assertEquals("Hi Jo", r("Hi {input:Name=Sam}", env.copy(form = mapOf("Name" to "Jo"))))
        assertEquals("Hi ", r("Hi {input:Name}"))
    }

    @Test fun sameLabelSharesValue() {
        val e = env.copy(form = mapOf("Name" to "Jo"))
        assertEquals("Jo, Jo", r("{input:Name}, {input:Name}", e))
    }

    @Test fun choiceAndToggle() {
        assertEquals("S", r("{choice:Size=S;M;L}"))
        assertEquals("L", r("{choice:Size=S;M;L}", env.copy(form = mapOf("Size" to "L"))))
        assertEquals("ok", r("ok{toggle:PS=\n\nP.S. call me}"))
        assertEquals("ok\n\nP.S. call me", r("ok{toggle:PS=\n\nP.S. call me}", env.copy(form = mapOf("PS" to "true"))))
    }

    @Test fun escapedSeparatorsInOptions() {
        assertEquals("a;b", r("{choice:X=a\\;b;c}"))
    }

    @Test fun everyReadmeEscapeKeepsItsCharacter() {
        assertEquals("10:30", r("{input:Time=10\\:30}"))
        assertEquals("a|b", r("{choice:X=a\\|b;c}"))
        assertEquals("a}b", r("{input:X=a\\}b}"))
    }

    @Test fun lowerAndCapitalizeTransforms() {
        val e = env.copy(clipboard = "hello WORLD")
        assertEquals("hello world", r("{clipboard|lower}", e))
        assertEquals("Hello WORLD", r("{clipboard|capitalize}", e))
    }

    @Test fun readmeDateExamplesAsWritten() {
        assertEquals("Nov 17", r("{date:-2w:MMM d}"))
        assertEquals("2026-01-01", r("{date:soy:yyyy-MM-dd}"))
        assertEquals("2026-12-31", r("{date:eoy:yyyy-MM-dd}"))
        assertEquals("2026-12-01", r("{date:som:yyyy-MM-dd}"))
    }

    @Test fun randomPicksAnOption() {
        val out = r("{random:a;b;c}", env.copy(random = Random(7)))
        assertTrue(out in setOf("a", "b", "c"))
    }

    @Test fun transformsOnVariables() {
        val e = env.copy(clipboard = "  hello World  ")
        assertEquals("HELLO WORLD", r("{clipboard|trim|upper}", e))
        assertEquals("Hello World", r("{clipboard|trim|title}", e))
        assertEquals("hello_world", r("{clipboard|snake}", e))
        assertEquals("hello-world", r("{clipboard|kebab}", e))
        assertEquals("helloWorld", r("{clipboard|camel}", e))
        assertEquals("helloWorld", r("{clipboard|nospace}", e))
        assertEquals("Hello world", r("{clipboard|trim|sentence}", e))
        assertEquals("hello%20World", r("{clipboard|trim|urlencode}", e))
        assertEquals("DCBA", r("{input:X=abcd|reverse|upper}"))
    }

    @Test fun snippetInclude() {
        val sig = Snippet(id = "1", keyword = ",sig", templates = listOf("-- {input:Name=Jo}"))
        val e = env.copy(lookup = { if (it == ",sig") sig else null })
        assertEquals("Thanks\n-- Jo", r("Thanks\n{snippet:,sig}", e))
        assertEquals("{snippet:,nope}", r("{snippet:,nope}", e))
    }

    @Test fun includeCycleStops() {
        val a = Snippet(id = "a", keyword = "a1", templates = listOf("A{snippet:b1}"))
        val b = Snippet(id = "b", keyword = "b1", templates = listOf("B{snippet:a1}"))
        val lib = mapOf("a1" to a, "b1" to b)
        val e = env.copy(lookup = { lib[it] })
        assertEquals("AB", Renderer.renderSnippet(a, 0, e).text)
    }

    @Test fun renderSnippetAppliesTransformsAndCase() {
        val s = Snippet(id = "1", keyword = ",thx", templates = listOf("thanks {cursor}a lot"), transforms = listOf("trim"))
        val upper = Renderer.renderSnippet(s, 0, env, CaseStyle.UPPER)
        assertEquals("THANKS A LOT", upper.text)
        assertEquals(7, upper.cursor)
        assertEquals("Thanks a lot", Renderer.renderSnippet(s, 0, env, CaseStyle.CAPITALIZED).text)
    }

    @Test fun renderSnippetPicksTemplateByIndex() {
        val s = Snippet(id = "1", keyword = "k", templates = listOf("one", "two"))
        assertEquals("two", Renderer.renderSnippet(s, 1, env).text)
        assertEquals("one", Renderer.renderSnippet(s, 9, env).text)
    }

    @Test fun requirementsCollectFieldsInOrderAndFollowIncludes() {
        val sig = Snippet(id = "1", keyword = ",sig", templates = listOf("{input:Sender=Me} {clipboard}"))
        val s = Snippet(
            id = "2", keyword = ",m",
            templates = listOf("{input:Name=Sam} {choice:Size=S;M} {math:{input:Qty}*2} {toggle:PS=x} {input:Name} {snippet:,sig} {contact:phone}"),
        )
        val req = Renderer.requirements(s, 0) { if (it == ",sig") sig else null }
        assertEquals(listOf("Name", "Size", "Qty", "PS", "Sender"), req.fields.map { it.label })
        assertEquals(FormField.Text("Name", "Sam"), req.fields[0])
        assertEquals(FormField.Choice("Size", listOf("S", "M")), req.fields[1])
        assertEquals(FormField.Toggle("PS", "x"), req.fields[3])
        assertTrue(req.needsClipboard)
        assertTrue(req.needsContact)
        assertFalse(req.isSilent)
    }

    @Test fun plainTemplateIsSilent() {
        val req = Renderer.requirementsOf("Hello {date}") { null }
        assertTrue(req.isSilent)
        assertFalse(req.needsClipboard)
    }

    @Test fun clipboardOnlyIsSilentButNeedsClipboard() {
        val req = Renderer.requirementsOf("{clipboard}") { null }
        assertTrue(req.isSilent)
        assertTrue(req.needsClipboard)
    }
}
