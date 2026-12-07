package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionsTest {
    @Test fun `an action keyword with a space on each side matches when the space after it is typed`() {
        val match = Actions.match("pick up milk ,ns ")
        assertNotNull(match)
        assertEquals(ActionKind.NEW_SNIPPET, match!!.action.kind)
        // The match covers the keyword and the space typed after it, which both leave the field.
        assertEquals(13, match.start)
        assertEquals(17, match.end)
        // At the start of the field nothing comes before the keyword, which counts as a space.
        assertNotNull(Actions.match(",ns "))
        // Any whitespace counts on either side: a new line before, a tab after.
        assertNotNull(Actions.match("pick up milk\n,ns\t"))
    }

    @Test fun `an action keyword with no space on either side doesn't match`() {
        // Not yet: the space after it hasn't been typed.
        assertNull(Actions.match("pick up milk ,ns"))
        // Inside other text: Sydney,NSW no longer fires at ,NS, nor milk,ns when a space follows.
        assertNull(Actions.match("Sydney,NS"))
        assertNull(Actions.match("Sydney,NSW "))
        assertNull(Actions.match("milk,ns "))
        assertNull(Actions.match("a ,nst "))
    }

    @Test fun `an action keyword only matches where its space ends at the cursor`() {
        assertNull(Actions.match("pick up milk ,ns ", cursor = 10))
        assertNull(Actions.match(",n "))
        assertNull(Actions.match(" "))
        assertNull(Actions.match(""))
    }

    @Test fun `action matching is case insensitive`() {
        assertEquals(ActionKind.NEW_SNIPPET, Actions.match(" ,NS ")?.action?.kind)
        assertEquals(ActionKind.NEW_SNIPPET, Actions.match(" ,Ns ")?.action?.kind)
    }

    @Test fun `a new snippet plan takes the field's text without the keyword as the template`() {
        val plan = Actions.planNewSnippet("pick up milk ,ns ", Actions.match("pick up milk ,ns ")!!) as NewSnippetPlan
        // The template is trimmed, so the space typed before the keyword stays out of the snippet.
        assertEquals("pick up milk", plan.template)
        // The field keeps everything but the keyword and the space after it; the cursor goes where it began.
        assertEquals("pick up milk ", plan.fieldText)
        assertEquals(13, plan.caret)
    }

    @Test fun `a field holding only the keyword has no text for a snippet, so no plan`() {
        assertEquals(NewSnippetRefusal.NO_TEXT, Actions.planNewSnippet(",ns ", Actions.match(",ns ")!!))
        assertEquals(NewSnippetRefusal.NO_TEXT, Actions.planNewSnippet("  ,ns ", Actions.match("  ,ns ")!!))
    }

    @Test fun `a field holding more than the draft limit is refused before anything is removed`() {
        val atLimit = "a".repeat(Actions.MAX_DRAFT_CHARS - 1) + " ,ns "
        assertTrue(Actions.planNewSnippet(atLimit, Actions.match(atLimit)!!) is NewSnippetPlan)
        val over = "a".repeat(Actions.MAX_DRAFT_CHARS) + " ,ns "
        assertEquals(NewSnippetRefusal.TOO_LONG, Actions.planNewSnippet(over, Actions.match(over)!!))
    }

    @Test fun `an action keyword is reserved for the action, ignoring case`() {
        assertTrue(Actions.isReservedKeyword(",ns"))
        assertTrue(Actions.isReservedKeyword(",NS"))
        assertFalse(Actions.isReservedKeyword(",n"))
    }

    @Test fun `with the editor already open, ,ns is refused before anything is removed`() {
        // The open editor would come forward and drop the new draft, after ,ns was already gone.
        val text = "pick up milk ,ns "
        assertEquals(NewSnippetRefusal.EDITOR_OPEN, Actions.planNewSnippet(text, Actions.match(text)!!, editorOpen = true))
        assertTrue(Actions.planNewSnippet(text, Actions.match(text)!!, editorOpen = false) is NewSnippetPlan)
    }

    @Test fun `each action says what it does, for Help to show beside its keyword`() {
        val ns = Actions.all.single { it.kind == ActionKind.NEW_SNIPPET }
        assertEquals(",ns", ns.keyword)
        assertEquals("Typed after some text with a space before and after it, opens the editor to save that text as a new snippet", ns.name)
    }

    @Test fun `a keyword merely ending in an action keyword is free, since typing it never runs the action`() {
        // ,ns needs a space before it, so typing x,ns isn't ,ns: a snippet keyed x,ns expands as usual.
        assertNull(Actions.match("x,ns "))
        assertFalse(Actions.isReservedKeyword("x,ns"))
        assertFalse(Actions.isReservedKeyword("addr,NS"))
        assertFalse(Actions.isReservedKeyword(",nsx"))
        assertFalse(Actions.isReservedKeyword("ns"))
    }
}
