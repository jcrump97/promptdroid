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
