package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionsTest {
    @Test fun `an action keyword ending at the cursor matches, whatever came before it`() {
        val match = Actions.match("pick up milk ,ns")
        assertNotNull(match)
        assertEquals(ActionKind.NEW_SNIPPET, match!!.action.kind)
        assertEquals(13, match.start)
        assertEquals(16, match.end)
        // No space needed: an action keyword starts with a comma, so it isn't a word character.
        assertNotNull(Actions.match("milk,ns"))
    }

    @Test fun `an action keyword only matches where it ends at the cursor`() {
        assertNull(Actions.match("pick up milk ,ns", cursor = 10))
        assertNull(Actions.match("a,nst"))
        assertNull(Actions.match(",n"))
        assertNull(Actions.match(""))
    }

    @Test fun `an action keyword fires inside other text, as the README warns`() {
        // No word boundary and any case: Sydney,NS matches before the W of Sydney,NSW is typed.
        assertEquals(6, Actions.match("Sydney,NS")?.start)
        assertNull(Actions.match("Sydney, NS"))
    }

    @Test fun `action matching is case insensitive`() {
        assertEquals(ActionKind.NEW_SNIPPET, Actions.match(",NS")?.action?.kind)
        assertEquals(ActionKind.NEW_SNIPPET, Actions.match(",Ns")?.action?.kind)
    }

    @Test fun `a new snippet plan takes the field's text without the keyword as the template`() {
        val plan = Actions.planNewSnippet("pick up milk ,ns", Actions.match("pick up milk ,ns")!!) as NewSnippetPlan
        // The template is trimmed, so the space typed before the keyword stays out of the snippet.
        assertEquals("pick up milk", plan.template)
        // The field itself keeps everything but the keyword, and the cursor goes where it began.
        assertEquals("pick up milk ", plan.fieldText)
        assertEquals(13, plan.caret)
    }

    @Test fun `a field holding only the keyword has no text for a snippet, so no plan`() {
        assertEquals(NewSnippetRefusal.NO_TEXT, Actions.planNewSnippet(",ns", Actions.match(",ns")!!))
        assertEquals(NewSnippetRefusal.NO_TEXT, Actions.planNewSnippet("  ,ns", Actions.match("  ,ns")!!))
    }

    @Test fun `a field holding more than the draft limit is refused before anything is removed`() {
        val atLimit = "a".repeat(Actions.MAX_DRAFT_CHARS) + ",ns"
        assertTrue(Actions.planNewSnippet(atLimit, Actions.match(atLimit)!!) is NewSnippetPlan)
        val over = "a".repeat(Actions.MAX_DRAFT_CHARS + 1) + ",ns"
        assertEquals(NewSnippetRefusal.TOO_LONG, Actions.planNewSnippet(over, Actions.match(over)!!))
    }

    @Test fun `an action keyword is reserved for the action, ignoring case`() {
        assertTrue(Actions.isReservedKeyword(",ns"))
        assertTrue(Actions.isReservedKeyword(",NS"))
        assertFalse(Actions.isReservedKeyword(",n"))
    }

    @Test fun `with the editor already open, ,ns is refused before anything is removed`() {
        // The open editor would come forward and drop the new draft, after ,ns was already gone.
        val text = "pick up milk ,ns"
        assertEquals(NewSnippetRefusal.EDITOR_OPEN, Actions.planNewSnippet(text, Actions.match(text)!!, editorOpen = true))
        assertTrue(Actions.planNewSnippet(text, Actions.match(text)!!, editorOpen = false) is NewSnippetPlan)
    }

    @Test fun `each action says what it does, for Help to show beside its keyword`() {
        val ns = Actions.all.single { it.kind == ActionKind.NEW_SNIPPET }
        assertEquals(",ns", ns.keyword)
        assertEquals("Typed after some text, opens the editor to save that text as a new snippet", ns.name)
    }

    @Test fun `a keyword ending in an action keyword is reserved too, since the action would always win`() {
        // Typing x,ns ends with ,ns, so the action runs and a snippet keyed x,ns could never expand.
        assertNotNull(Actions.match("x,ns"))
        assertTrue(Actions.isReservedKeyword("x,ns"))
        assertTrue(Actions.isReservedKeyword("addr,NS"))
        assertFalse(Actions.isReservedKeyword(",nsx"))
        assertFalse(Actions.isReservedKeyword("ns"))
    }
}
