package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class VariableDocsTest {
    // Friday 2026-12-04 15:05, the date the examples are written for.
    private val env = RenderEnv(
        now = ZonedDateTime.of(2026, 12, 4, 15, 5, 0, 0, ZoneId.of("UTC")),
        locale = Locale.US,
        clipboard = "copied",
        contact = ContactInfo("Ada Lovelace", "+1 555 0100"),
        lookup = { if (it == ",sig") Snippet(id = "s", keyword = ",sig", templates = listOf("Best, Ada")) else null },
    )

    @Test fun everyExampleIsValidSyntaxAndEveryExactOneIsRight() {
        for (v in Variables.ALL) {
            assertTrue("${v.name} has no example", v.examples.isNotEmpty())
            for ((template, output) in v.examples) {
                val rendered = Renderer.renderTemplate(template, env).text
                assertFalse("$template was left as typed: $rendered", '{' in rendered)
                // Outputs with a note in parentheses depend on the user; the rest must match exactly.
                if ('(' !in output) assertEquals(template, output, rendered)
            }
        }
    }

    @Test fun anUnregisteredNameIsNotAVariable() {
        assertFalse(Variables.isKnown("nope"))
        assertEquals("{nope:x}", Renderer.renderTemplate("{nope:x}", env).text)
    }

    @Test fun theGuideNamesEveryVariableAndTransform() {
        val md = VariableDocs.markdown()
        Variables.ALL.forEach { v ->
            assertTrue(v.name, md.contains("### ${v.name}\n"))
            v.syntax.forEach { assertTrue(it, md.contains("`$it`")) }
        }
        Transforms.NAMES.forEach { assertTrue(it, md.contains("`$it`")) }
    }

    @Test fun registeringAVariableAddsItToTheGuide() {
        val names = Regex("(?m)^### (\\w+)$").findAll(VariableDocs.markdown()).map { it.groupValues[1] }.toList()
        assertEquals(Variables.ALL.map { it.name }, names)
    }

    /** documentation/VARIABLES.md must be what the registry generates. */
    @Test fun checkedInGuideIsCurrent() {
        val file = File("../documentation/VARIABLES.md")
        val expected = VariableDocs.document()
        if (System.getProperty("promptdroid.writeDocs") == "true") file.writeText(expected)
        assertTrue("documentation/VARIABLES.md is missing", file.exists())
        assertEquals(
            "documentation/VARIABLES.md is stale: run ./gradlew :engine:test -Dpromptdroid.writeDocs=true",
            expected,
            file.readText(),
        )
    }
}
