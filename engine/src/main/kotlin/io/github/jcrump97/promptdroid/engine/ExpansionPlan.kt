package io.github.jcrump97.promptdroid.engine

/** Whether a snippet can expand straight away or needs the dialog first. Shared by insert and copy. */
sealed interface ExpansionPlan {
    /** Render template [index] now. [updated] carries a moved round-robin position to save, or is null. */
    data class Now(val index: Int, val updated: Snippet?) : ExpansionPlan

    /**
     * Open the dialog: for a version pick ([index] null), or for fill-ins, a contact or the clipboard,
     * which only the dialog may read.
     */
    data class Ask(val index: Int?, val updated: Snippet?) : ExpansionPlan

    companion object {
        fun of(snippet: Snippet, lookup: (String) -> Snippet?): ExpansionPlan {
            val choice = TemplateSelector.select(snippet)
            if (choice !is TemplateChoice.Chosen) return Ask(null, null)
            val req = Renderer.requirements(snippet, choice.index, lookup)
            return if (req.isSilent && !req.needsClipboard) Now(choice.index, choice.updated) else Ask(choice.index, choice.updated)
        }
    }
}
