package io.github.jcrump97.promptdroid.engine

import kotlin.random.Random

/** Which template a keyword expands to. */
sealed interface TemplateChoice {
    /** Use template [index]. [updated] carries a moved round-robin position to save, or is null. */
    data class Chosen(val index: Int, val updated: Snippet?) : TemplateChoice

    /** The user picks among the templates. */
    data object AskUser : TemplateChoice
}

object TemplateSelector {
    fun select(snippet: Snippet, random: Random = Random.Default): TemplateChoice {
        val n = snippet.templates.size
        if (n <= 1) return TemplateChoice.Chosen(0, null)
        return when (snippet.mode) {
            SelectionMode.FIRST -> TemplateChoice.Chosen(0, null)
            SelectionMode.PICK -> TemplateChoice.AskUser
            SelectionMode.RANDOM -> TemplateChoice.Chosen(random.nextInt(n), null)
            SelectionMode.ROUND_ROBIN -> {
                val i = Math.floorMod(snippet.nextIndex, n)
                TemplateChoice.Chosen(i, snippet.copy(nextIndex = (i + 1) % n))
            }
        }
    }

    /**
     * The mode a snippet keeps when its version count goes from [before] to [after] in the editor.
     * [SelectionMode.FIRST] is what a one-version snippet starts on, so a snippet that gains a second
     * version while on it switches to [SelectionMode.PICK]; otherwise its new versions could never be
     * used. Any other mode, or First chosen for a snippet that already had several versions, stays.
     */
    fun modeAfterEdit(mode: SelectionMode, before: Int, after: Int): SelectionMode =
        if (mode == SelectionMode.FIRST && before <= 1 && after > 1) SelectionMode.PICK else mode
}
