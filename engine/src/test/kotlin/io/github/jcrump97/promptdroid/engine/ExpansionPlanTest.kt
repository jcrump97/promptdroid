package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ExpansionPlanTest {
    private val none: (String) -> Snippet? = { null }

    @Test fun plainTextGoesStraightIn() {
        val s = Snippet(id = "1", keyword = ",hi", templates = listOf("hello"))
        assertEquals(ExpansionPlan.Now(0, null), ExpansionPlan.of(s, none))
    }

    @Test fun roundRobinCarriesTheMovedPosition() {
        val s = Snippet(id = "1", keyword = ",rr", templates = listOf("a", "b"), mode = SelectionMode.ROUND_ROBIN, nextIndex = 1)
        assertEquals(ExpansionPlan.Now(1, s.copy(nextIndex = 0)), ExpansionPlan.of(s, none))
    }

    @Test fun pickFillInsContactAndClipboardOpenTheDialog() {
        val pick = Snippet(id = "1", keyword = ",p", templates = listOf("a", "b"), mode = SelectionMode.PICK)
        assertEquals(ExpansionPlan.Ask(null, null), ExpansionPlan.of(pick, none))
        for (template in listOf("Dear {input:Name}", "Call {contact}", "Copied: {clipboard}")) {
            val s = Snippet(id = "2", keyword = ",x", templates = listOf(template))
            assertEquals(template, ExpansionPlan.Ask(0, null), ExpansionPlan.of(s, none))
        }
    }

    @Test fun anIncludedSnippetsNeedsCount() {
        val inner = Snippet(id = "i", keyword = ",in", templates = listOf("{clipboard}"))
        val outer = Snippet(id = "o", keyword = ",out", templates = listOf("x {snippet:,in}"))
        assertEquals(ExpansionPlan.Ask(0, null), ExpansionPlan.of(outer) { if (it == ",in") inner else null })
    }
}
