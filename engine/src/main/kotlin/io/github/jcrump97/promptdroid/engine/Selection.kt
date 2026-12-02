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
}
