package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SelectionTest {
    private val multi = Snippet(id = "1", keyword = "k", templates = listOf("a", "b", "c"))

    @Test fun singleTemplateAlwaysFirst() {
        val s = multi.copy(templates = listOf("only"), mode = SelectionMode.PICK)
        assertEquals(TemplateChoice.Chosen(0, null), TemplateSelector.select(s))
    }

    @Test fun firstMode() = assertEquals(TemplateChoice.Chosen(0, null), TemplateSelector.select(multi))

    @Test fun pickModeAsksUser() =
        assertEquals(TemplateChoice.AskUser, TemplateSelector.select(multi.copy(mode = SelectionMode.PICK)))

    @Test fun randomModeInRange() {
        val c = TemplateSelector.select(multi.copy(mode = SelectionMode.RANDOM), Random(1)) as TemplateChoice.Chosen
        assertTrue(c.index in 0..2)
        assertNull(c.updated)
    }

    @Test fun roundRobinAdvancesAndWraps() {
        var s = multi.copy(mode = SelectionMode.ROUND_ROBIN)
        val seen = ArrayList<Int>()
        repeat(4) {
            val c = TemplateSelector.select(s) as TemplateChoice.Chosen
            seen += c.index
            s = c.updated!!
        }
        assertEquals(listOf(0, 1, 2, 0), seen)
    }

    @Test fun roundRobinSurvivesShrunkTemplateList() {
        val s = multi.copy(mode = SelectionMode.ROUND_ROBIN, nextIndex = 7)
        val c = TemplateSelector.select(s) as TemplateChoice.Chosen
        assertEquals(1, c.index)
    }
}

class VersionModeTest {
    private val one = Snippet(id = "seed,thx", keyword = ",thx", name = "Thanks", templates = listOf("Thanks so much!"))
    private val lookup: (String) -> Snippet? = { null }

    @Test fun gainingVersionsOnFirstSwitchesToAskSoTheyCanBePicked() {
        // The ,thx example: one version on First, then the assistant (or Add version) gives it four.
        val versions = listOf("Thanks so much!", "Thanks!", "Thank you!", "Many thanks!")
        val edited = one.copy(templates = versions, mode = TemplateSelector.modeAfterEdit(one.mode, 1, versions.size))
        assertEquals(SelectionMode.PICK, edited.mode)
        assertEquals(ExpansionPlan.Ask(null, null), ExpansionPlan.of(edited, lookup))
    }

    @Test fun aChosenModeIsKept() {
        for (m in listOf(SelectionMode.PICK, SelectionMode.RANDOM, SelectionMode.ROUND_ROBIN)) {
            assertEquals(m, TemplateSelector.modeAfterEdit(m, 1, 3))
        }
        // First picked on purpose for a snippet that already has several versions stays First.
        assertEquals(SelectionMode.FIRST, TemplateSelector.modeAfterEdit(SelectionMode.FIRST, 2, 3))
        assertEquals(SelectionMode.FIRST, TemplateSelector.modeAfterEdit(SelectionMode.FIRST, 3, 1))
    }

    @Test fun aSingleVersionStillExpandsStraightAway() {
        assertEquals(SelectionMode.FIRST, TemplateSelector.modeAfterEdit(SelectionMode.FIRST, 1, 1))
        assertEquals(ExpansionPlan.Now(0, null), ExpansionPlan.of(one, lookup))
        assertEquals(ExpansionPlan.Now(0, null), ExpansionPlan.of(one.copy(mode = SelectionMode.PICK), lookup))
    }
}
